"""Contacts, calendar, AI settings and live mail."""
import json
import shutil
import sys
import tempfile
import threading
import time
import unittest
from datetime import datetime, timedelta
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

sys.path[:0] = [str(Path(__file__).resolve().parent), str(Path(__file__).resolve().parent.parent)]

from fake_server import PASSWORD, Server, make            # noqa: E402
from donamail import ai, core, live, main, pim      # noqa: E402

ALEX = "alex@donamail.com"


def event(**more):
    return {"title": "Visa rendez-vous", "start": "2026-12-20T10:00", "end": "2026-12-20T11:00", **more}


class BookTests(unittest.TestCase):
    def setUp(self):
        self.folder = Path(tempfile.mkdtemp())
        self.cache = core.Cache(self.folder / "mail.db")
        self.book = pim.Book(self.cache)

    def tearDown(self):
        self.cache.db.close()
        shutil.rmtree(self.folder, ignore_errors=True)

    def test_contacts_are_stored_encrypted_and_can_be_changed(self):
        saved = self.book.save_contact({"name": "Arta Hoxha", "emails": "arta@example.al, a@example.al", "phone": "+355 1"})
        self.book.save_contact({**saved, "company": "Ambassade"})
        again = pim.Book(self.cache).contacts()
        self.assertEqual([(c["name"], c["company"], len(c["emails"])) for c in again], [("Arta Hoxha", "Ambassade", 2)])
        self.cache.db.execute("PRAGMA wal_checkpoint(FULL)")
        self.assertNotIn(b"Arta", (self.folder / "mail.db").read_bytes())
        self.book.delete_contact(saved["id"])
        self.assertEqual(self.book.contacts(), [])

    def test_vcard_and_csv_import_skip_people_already_there(self):
        self.book.save_contact({"name": "Known", "emails": ["known@example.test"]})
        cards = pim.write_vcards([{"name": "Known", "emails": ["KNOWN@example.test"]},
                                  {"name": "Zoë; Kola", "emails": ["zoe@example.test"], "notes": "line one\nline two"}])
        self.assertEqual(self.book.import_contacts(cards, "vcf"), {"added": 1, "skipped": 1})
        zoe = self.book.contacts()[1]
        self.assertEqual((zoe["name"], zoe["notes"]), ("Zoë; Kola", "line one\nline two"))
        sheet = "First Name,Last Name,E-mail Address,Mobile Phone\nIlir,Deda,ilir@example.test,069\n"
        self.assertEqual(self.book.import_contacts(sheet, "csv")["added"], 1)

    def test_repeating_events_expand_and_skip_impossible_days(self):
        self.book.save_event(event(title="Rent", start="2026-01-31T09:00", end="2026-01-31T10:00", repeat="monthly"))
        days = [e["start"][:10] for e in self.book.occurrences("2026-01-01", "2026-05-31")]
        self.assertEqual(days, ["2026-01-31", "2026-03-31", "2026-05-31"])
        self.book.save_event(event(title="Class", start="2020-01-06T09:00", end="2020-01-06T10:00", repeat="weekly"))
        week = self.book.occurrences("2026-12-21", "2026-12-27")
        self.assertEqual([e["start"] for e in week], ["2026-12-21T09:00"])

    def test_bad_events_are_refused(self):
        for bad in (event(title=" "), event(end="2026-12-19T10:00"), event(link="javascript:alert(1)")):
            with self.assertRaises(core.MailError):
                self.book.save_event(bad)

    def test_invitation_with_zone_alarm_and_cancel(self):
        ics = ("BEGIN:VCALENDAR\r\nMETHOD:REQUEST\r\nBEGIN:VEVENT\r\nUID:abc\r\nSUMMARY:Interview\\, part 1\r\n"
               "DTSTART;TZID=Romance Standard Time:20261222T140000\r\nDURATION:PT45M\r\n"
               "DESCRIPTION:Join https://teams.microsoft.com/l/meetup-join/xyz now\r\n"
               "BEGIN:VALARM\r\nDESCRIPTION:ignore me\r\nEND:VALARM\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n")
        found = pim.read_ics(ics)[0]
        expected = datetime.fromisoformat("2026-12-22T13:00+00:00").astimezone().strftime(pim.STAMP)
        self.assertEqual((found["title"], found["start"]), ("Interview, part 1", expected))
        self.assertIn("meetup-join", found["link"])
        self.assertEqual(self.book.import_events([found], ALEX)["added"], 1)
        self.assertEqual(self.book.import_events([found], ALEX)["updated"], 1)
        cancel = pim.read_ics(ics.replace("METHOD:REQUEST", "METHOD:CANCEL"))
        self.assertEqual(self.book.import_events(cancel)["removed"], 1)

    def test_export_reads_back(self):
        self.book.save_event(event(location="Tirana, Rruga 1", attendees="x@example.test", repeat="daily",
                                   until="2026-12-24", notes="é" * 100))
        self.book.save_event(event(title="Holiday", allDay=True, start="2026-12-24T00:00", end="2026-12-26T00:00"))
        back = {e["title"]: e for e in pim.read_ics(pim.write_ics(self.book._all("events")))}
        self.assertEqual(back["Visa rendez-vous"]["location"], "Tirana, Rruga 1")
        self.assertEqual((back["Visa rendez-vous"]["start"], back["Visa rendez-vous"]["until"]), ("2026-12-20T10:00", "2026-12-24"))
        self.assertEqual((back["Holiday"]["start"][:10], back["Holiday"]["end"][:10]), ("2026-12-24", "2026-12-26"))

    def test_a_reminder_fires_once(self):
        self.book.save_event(event(reminder=15))
        now = datetime(2026, 12, 20, 9, 46)
        self.assertEqual(self.book.due(now - timedelta(minutes=5)), [])
        self.assertEqual(len(self.book.due(now)), 1)
        self.assertEqual(self.book.due(now), [])


class AiTests(unittest.TestCase):
    def setUp(self):
        self.seen = seen = []

        class Handler(BaseHTTPRequestHandler):
            def log_message(self, *args):
                pass

            def reply(self, value, code=200):
                self.send_response(code)
                self.end_headers()
                self.wfile.write(json.dumps(value).encode())

            def do_GET(self):
                self.reply({"data": [{"id": "model-b"}, {"id": "model-a"}]})

            def do_POST(self):
                body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
                seen.append((self.headers.get("Authorization"), body))
                if body["model"] == "bad":
                    return self.reply({"error": {"message": "no such model"}}, 404)
                self.reply({"choices": [{"message": {"content": "<think>hm</think>Short summary"}}]})

        self.server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        threading.Thread(target=self.server.serve_forever, daemon=True).start()
        self.url = f"http://127.0.0.1:{self.server.server_address[1]}/v1"
        self.folder = Path(tempfile.mkdtemp())
        self.ai = ai.Assistant(self.folder)

    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()
        shutil.rmtree(self.folder, ignore_errors=True)

    def test_key_is_encrypted_and_never_returned(self):
        self.ai.configure("custom", "model-a", "sk-secret-123", self.url)
        self.assertNotIn("sk-secret-123", json.dumps(self.ai.state()))
        for path in self.folder.iterdir():
            self.assertNotIn(b"sk-secret-123", path.read_bytes())
        self.assertEqual(ai.Assistant(self.folder).models("custom"), ["model-a", "model-b"])

    def test_nothing_is_sent_without_consent(self):
        self.ai.configure("custom", "model-a", "k", self.url)
        with self.assertRaises(core.MailError):
            self.ai.task("summarize", "private text")
        self.assertEqual(self.seen, [])
        self.ai.allow("custom")
        self.assertEqual(self.ai.task("summarize", "private text"), "Short summary")
        self.assertEqual(self.seen[0][0], "Bearer k")

    def test_a_new_address_drops_the_old_key_and_consent(self):
        self.ai.configure("custom", "model-a", "k", self.url)
        self.ai.allow("custom")
        self.ai.configure("custom", "", "", "https://elsewhere.example/v1")
        self.assertFalse(next(p for p in self.ai.state()["providers"] if p["key"] == "custom")["saved"])
        self.assertEqual(self.ai.state()["consent"], [])
        with self.assertRaises(core.MailError):
            self.ai.configure("custom", "", "", "http://example.com/v1")

    def test_errors_are_readable(self):
        self.ai.configure("custom", "bad", "k", self.url)
        self.ai.allow("custom")
        with self.assertRaisesRegex(core.MailError, "no such model"):
            self.ai.task("reply", "hello")


class LiveTests(unittest.TestCase):
    def setUp(self):
        self.server = Server()
        self.server.point_core_here()
        self.folder = Path(tempfile.mkdtemp())
        (self.folder / "Student-Emails.md").write_text(f"| 1 | Alex | {ALEX} | Created |\n")
        self.core = core.Core(app_dir=self.folder, data_dir=self.folder / "data")
        self.core.set_password("*", PASSWORD)
        self.server.deliver(ALEX, make("old@example.test", "Already there"))
        self.notes = []
        self.live = live.Live(self.core, lambda title, body: self.notes.append((title, body)))

    def tearDown(self):
        self.live.stop()
        time.sleep(0.2)
        self.core.cache.db.close()
        shutil.rmtree(self.folder, ignore_errors=True)

    def test_new_mail_is_reported_at_once(self):
        self.live.ensure()
        time.sleep(1)
        self.assertEqual(self.notes, [])                       # old mail is not announced
        self.server.deliver(ALEX, make("Arta <arta@example.test>", "Just arrived", day=3))
        events = self.live.events(10)
        self.assertEqual((events[0]["type"], events[0]["account"], events[0]["new"]), ("mail", ALEX, 1))
        time.sleep(0.2)
        self.assertEqual(self.notes, [("Arta", "Just arrived\nAlex")])


class WindowApiTests(unittest.TestCase):
    """The pieces of the window's bridge that need no window."""

    def test_only_safe_files_are_handed_to_other_programs(self):
        for name in (".exe", ".bat", ".js", ".lnk", ".ps1", ".html", ".docm", ".svg"):
            self.assertNotIn(name, main.OPENABLE | set(main.IMAGES) | set(main.MEDIA))

    def test_page_holds_every_script_under_one_allowed_hash(self):
        text = main.page()
        self.assertNotIn("SCRIPT_HASH", text)
        for name in ("function drawCalendar", "function viewFile", "function drawTree"):
            self.assertIn(name, text)


if __name__ == "__main__":
    unittest.main()
