"""Calendar and contacts sync against a pretend server."""
import shutil
import sys
import tempfile
import unittest
from pathlib import Path

sys.path[:0] = [str(Path(__file__).resolve().parent), str(Path(__file__).resolve().parent.parent)]

from fake_dav import PASSWORD, Dav                    # noqa: E402
from donamail import core, dav, pim                     # noqa: E402

ALEX = "alex@donamail.com"
CAL, BOOK = "/cal/default/", "/book/default/"

PHONE_EVENT = """BEGIN:VCALENDAR
VERSION:2.0
BEGIN:VEVENT
UID:phone-1
SUMMARY:Dentist
DTSTART:20261222T090000Z
DTEND:20261222T093000Z
RRULE:FREQ=WEEKLY;INTERVAL=1
EXDATE:20261229T090000Z
X-APPLE-STRUCTURED-LOCATION:keep me
BEGIN:VALARM
ACTION:DISPLAY
TRIGGER:-PT10M
END:VALARM
END:VEVENT
END:VCALENDAR
"""
PHONE_CARD = """BEGIN:VCARD
VERSION:3.0
UID:card-1
FN:Arta Hoxha
N:Hoxha;Arta;;;
TEL;TYPE=CELL:+355 1
TEL;TYPE=HOME:+355 2
item1.EMAIL:arta@example.al
PHOTO;ENCODING=b;TYPE=JPEG:AAAA
END:VCARD
"""


class SyncTests(unittest.TestCase):
    def setUp(self):
        self.server = Dav()
        self.folder = Path(tempfile.mkdtemp())
        (self.folder / "Student-Emails.md").write_text(f"| 1 | Alex | {ALEX} | Created |\n")
        self.core = core.Core(app_dir=self.folder, data_dir=self.folder / "data")
        self.core.set_password("*", PASSWORD)
        self.book = pim.Book(self.core.cache)
        self.told = []
        self.sync = dav.Syncer(self.core, self.book, self.told.append)
        self.sync.configure([ALEX], ALEX, {ALEX: self.server.url})

    def tearDown(self):
        self.server.close()
        self.core.cache.db.close()
        shutil.rmtree(self.folder, ignore_errors=True)

    def run_sync(self, **more):
        status = self.sync.run(**more)["accounts"][0]["status"]
        self.assertEqual(status["error"], "", status)
        return status

    def events(self):
        return sorted(e["title"] for e in self.book._all("events"))

    def add(self, title="Visa", **more):
        return self.book.save_event({"title": title, "start": "2026-12-21T10:00", "end": "2026-12-21T11:00",
                                     "reminder": 30, **more})

    def only(self, collection):
        (path, (_, text)), = self.server.items[collection].items()
        return path, text

    def test_items_made_here_go_up_once(self):
        self.add(account="", reference="TK 100", type="flight")
        self.book.save_contact({"name": "Ilir Deda", "emails": ["ilir@example.test"]})
        self.assertEqual(self.run_sync()["up"], 2)
        self.assertIn("TRIGGER:-PT30M", self.only(CAL)[1])
        self.assertIn("N:Deda;Ilir;;;", self.only(BOOK)[1])
        again = self.run_sync()
        self.assertEqual((again["up"], again["down"]), (0, 0))
        self.assertEqual(self.book._all("events")[0]["account"], "")

    def test_phone_items_arrive_and_editing_keeps_phone_details(self):
        self.server.put(CAL + "a.ics", PHONE_EVENT)
        self.server.put(BOOK + "c.vcf", PHONE_CARD)
        self.assertEqual(self.run_sync()["down"], 2)
        self.assertEqual(self.told, [{"type": "sync"}])
        event, person = self.book._all("events")[0], self.book.contacts()[0]
        self.assertEqual((event["title"], event["repeat"], event["reminder"], event["account"]),
                         ("Dentist", "weekly", 10, ALEX))
        shown = [e["start"][:10] for e in self.book.occurrences("2026-12-22", "2027-01-05", [event])]
        self.assertEqual(shown, ["2026-12-22", "2027-01-05"])
        self.book.save_event({**event, "title": "Dentist, floor 2"})
        self.book.save_contact({**person, "company": "Ambassade", "phone": "+355 9"})
        self.assertEqual(self.run_sync()["up"], 2)
        ics, card = self.server.calendar[CAL + "a.ics"][1], self.server.book[BOOK + "c.vcf"][1]
        for kept in ("X-APPLE-STRUCTURED-LOCATION:keep me", "EXDATE:", "TRIGGER:-PT10M",
                     "DTSTART:20261222T090000Z", "UID:phone-1", "SUMMARY:Dentist\\, floor 2"):
            self.assertIn(kept, ics)
        for kept in ("PHOTO;", "TEL;TYPE=HOME:+355 2", "TEL;TYPE=CELL:+355 9", "item1.EMAIL:arta", "ORG:Ambassade"):
            self.assertIn(kept, card)
        self.assertNotIn("+355 1", card)

    def test_changes_and_deletions_travel_both_ways(self):
        mine = self.add()
        self.server.put(CAL + "p.ics", PHONE_EVENT)
        self.run_sync()
        path = next(p for p in self.server.calendar if p != CAL + "p.ics")
        self.server.put(path, self.server.calendar[path][1].replace("SUMMARY:Visa", "SUMMARY:Visa moved"))
        self.run_sync()
        self.assertEqual(self.events(), ["Dentist", "Visa moved"])
        self.book.delete_event(mine["id"])
        del self.server.calendar[CAL + "p.ics"]
        self.run_sync()
        self.assertEqual((self.events(), self.server.calendar), ([], {}))

    def test_a_change_on_both_sides_keeps_both(self):
        mine = self.add()
        self.run_sync()
        path, text = self.only(CAL)
        self.server.put(path, text.replace("SUMMARY:Visa", "SUMMARY:From phone"))
        self.book.save_event({**mine, "title": "From PC"})
        self.run_sync()
        self.run_sync()
        self.assertEqual(self.events(), ["From PC (copy from this PC)", "From phone"])
        self.assertEqual(len(self.server.calendar), 2)

    def test_switching_off_and_on_deletes_and_doubles_nothing(self):
        self.add(account=ALEX)
        self.book.save_contact({"name": "Ilir", "emails": ["ilir@example.test"]})
        self.run_sync()
        self.sync.configure([], "", {ALEX: self.server.url})
        self.sync.run()
        self.sync.configure([ALEX], ALEX, {ALEX: self.server.url})
        self.run_sync()
        self.assertEqual((len(self.events()), len(self.book.contacts()),
                          len(self.server.calendar), len(self.server.book)), (1, 1, 1, 1))

    def test_a_large_deletion_stops_and_asks(self):
        for n in range(12):
            self.add(f"E{n}")
        self.run_sync()
        self.server.calendar.clear()
        status = self.sync.run()["accounts"][0]["status"]
        self.assertTrue(status["paused"])
        self.assertEqual(len(self.events()), 12)
        self.run_sync(allow_delete=True)
        self.assertEqual(self.events(), [])

    def test_the_password_stays_on_one_secure_server(self):
        with self.assertRaises(core.MailError):
            dav.Client("http://example.com/", "a", "b")
        client = dav.Client("https://caldav.icloud.com", "a", "b")
        client._safe("https://p12-caldav.icloud.com/x")
        for bad in ("https://evil.example/x", "http://caldav.icloud.com/x"):
            with self.assertRaises(core.MailError):
                client._safe(bad)


if __name__ == "__main__":
    unittest.main()
