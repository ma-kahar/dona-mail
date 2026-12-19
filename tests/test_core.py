"""Run from the EMail folder:  python -m unittest discover -s tests"""
import shutil
import sys
import tempfile
import unittest
from pathlib import Path

sys.path[:0] = [str(Path(__file__).resolve().parent), str(Path(__file__).resolve().parent.parent)]

from fake_server import PASSWORD, Server, make  # noqa: E402
from donamail import core                          # noqa: E402

ALEX, MARIA = "alex@donamail.com", "maria@donamail.com"


class MailTests(unittest.TestCase):
    def setUp(self):
        self.server = Server()
        self.server.point_core_here()
        self.folder = Path(tempfile.mkdtemp())
        (self.folder / "Student-Emails.md").write_text(
            "| Reference | Student | Email | Status |\n|---|---|---|---|\n"
            f"| 1 | Alex Carter | {ALEX} | Created |\n| 2 | Maria Lopez | {MARIA} | Created |\n"
            "| 3 | Broken | broken@donamail.com | FAILED: x |\n", encoding="utf-8")
        self.core = self.start()
        self.core.set_password("*", PASSWORD)
        self.first = self.server.deliver(ALEX, make("Admissions <adm@example.test>", "Your offer përshëndetje",
                                                    attach=True, day=1))
        self.second = self.server.deliver(ALEX, make("Visa <visa@example.test>", "Visa notice", day=2,
                                                     cc="other@example.test"))
        self.server.account(MARIA)

    def tearDown(self):
        for box in self.core.boxes.values():
            self.settle(box)
            box.disconnect()
        self.core.cache.db.close()
        shutil.rmtree(self.folder, ignore_errors=True)

    def settle(self, box):
        """Wait for marks still on their way to the server."""
        for thread in box.marking:
            thread.join(10)

    def start(self):
        return core.Core(app_dir=self.folder, data_dir=self.folder / "data")

    def inbox(self, engine=None, **options):
        return (engine or self.core).list(ALEX, "Inbox", **options)

    def test_accounts_come_from_the_list_without_failed_ones(self):
        self.assertEqual(list(self.core.boxes), [ALEX, MARIA])

    def test_list_is_newest_first_with_unread_counts(self):
        result = self.inbox()
        self.assertEqual([r["subject"] for r in result["rows"]], ["Visa notice", "Your offer përshëndetje"])
        self.assertEqual(self.core.unread(), {ALEX: 2, MARIA: 0})
        self.assertEqual(result["errors"], [])

    def test_older_messages_load_on_request(self):
        for day in range(3, 10):
            self.server.deliver(ALEX, make("a@example.test", f"m{day}", day=day))
        result = self.inbox(limit=4)
        self.assertEqual((len(result["rows"]), result["total"]), (4, 9))
        self.assertEqual(len(self.inbox(limit=20)["rows"]), 9)

    def test_server_changes_reach_the_cache(self):
        self.inbox()
        folder = self.server.account(ALEX)["INBOX"]
        folder[self.first][0].add("\\Seen")
        del folder[self.second]
        rows = self.inbox()["rows"]
        self.assertEqual([(r["uid"], r["seen"]) for r in rows], [(self.first, 1)])

    def test_renumbered_folder_is_reloaded(self):
        self.inbox()
        self.server.validity = 2
        folder = self.server.account(ALEX)["INBOX"]
        folder.clear()
        self.server.deliver(ALEX, make("a@example.test", "after renumbering"))
        self.assertEqual([r["subject"] for r in self.inbox()["rows"]], ["after renumbering"])

    def test_dropped_connection_reconnects_by_itself(self):
        self.inbox()
        self.server.drop_connections()
        self.server.deliver(ALEX, make("a@example.test", "after the drop", day=5))
        result = self.inbox()
        self.assertEqual(result["errors"], [])
        self.assertEqual(result["rows"][0]["subject"], "after the drop")
        self.server.drop_connections()
        self.core.act(ALEX, "Inbox", self.first, "delete")
        self.assertIn(self.first, self.server.account(ALEX)["Trash"])

    def test_cached_mail_is_readable_offline(self):
        self.inbox()
        self.core.open(ALEX, "Inbox", self.first)
        again = self.start()
        core.IMAP_PORT = 1                       # nothing listens here
        result = self.inbox(again)
        self.assertEqual(len(result["rows"]), 2)
        self.assertIn("Cannot reach", result["errors"][0])
        self.assertIn("course starts", again.open(ALEX, "Inbox", self.first)["html"])
        again.cache.db.close()

    def test_wrong_password_names_the_mailbox(self):
        self.core.set_password("*", "wrong")
        self.assertIn(self.inbox()["login"], (ALEX,))

    def test_open_marks_read_and_lists_attachments(self):
        self.inbox()
        message = self.core.open(ALEX, "Inbox", self.first)
        self.assertEqual([a["name"] for a in message["attachments"]], ["offer.pdf"])
        self.settle(self.core.boxes[ALEX])
        self.assertIn("\\Seen", self.server.account(ALEX)["INBOX"][self.first][0])
        self.core.act(ALEX, "Inbox", self.first, "unread")
        self.assertNotIn("\\Seen", self.server.account(ALEX)["INBOX"][self.first][0])

    def test_downloaded_ahead_mail_opens_without_the_server(self):
        rows = self.inbox()["rows"]
        for thread in self.core.download_ahead(rows):
            thread.join(10)
        for box in self.core.boxes.values():
            box.disconnect()
        core.IMAP_PORT = 1                       # nothing listens here
        self.assertIn("course starts", self.core.open(ALEX, "Inbox", self.first)["html"])
        self.settle(self.core.boxes[ALEX])

    def test_marking_unread_wins_over_the_mark_still_being_sent(self):
        self.inbox()
        box = self.core.boxes[ALEX]
        with box.lock:                           # the background mark cannot start yet
            self.core.open(ALEX, "Inbox", self.first)
            self.core.act(ALEX, "Inbox", self.first, "unread")
        self.settle(box)
        self.assertNotIn("\\Seen", self.server.account(ALEX)["INBOX"][self.first][0])

    def test_archive_delete_and_permanent_delete(self):
        self.inbox()
        self.core.act(ALEX, "Inbox", self.first, "archive")
        self.core.act(ALEX, "Inbox", self.second, "delete")
        self.assertIn(self.first, self.server.account(ALEX)["Archive"])
        self.assertEqual(self.inbox()["rows"], [])
        self.core.list(ALEX, "Trash")
        self.core.act(ALEX, "Trash", self.second, "delete")
        self.assertEqual(self.server.account(ALEX)["Trash"], {})

    def test_delete_uses_what_the_server_offers_after_sign_in(self):
        self.inbox()
        self.core.act(ALEX, "Inbox", self.first, "delete")
        self.assertIn("MOVE", self.server.commands)
        self.assertNotIn(self.first, self.server.account(ALEX)["INBOX"])
        self.assertIn(self.first, self.server.account(ALEX)["Trash"])

    def test_deleted_mail_stays_gone_on_a_server_that_cannot_move(self):
        self.server.can_move = False
        self.inbox()
        self.core.act(ALEX, "Inbox", self.first, "delete")
        self.assertIn(self.first, self.server.account(ALEX)["Trash"])
        self.assertEqual([r["uid"] for r in self.inbox()["rows"]], [self.second])
        self.assertEqual(self.core.unread()[ALEX], 1)

    def test_search(self):
        self.assertEqual([r["uid"] for r in self.inbox(query="Visa")["rows"]], [self.second])

    def test_send_with_empty_cc_and_bcc(self):
        draft = self.core.compose("new", ALEX)
        draft.update(to="a@example.test", subject="Hello", html="<div>Hi</div>")
        self.assertEqual(self.core.send(draft), "")
        self.assertEqual(self.server.sent[0][0], ["a@example.test"])
        self.assertEqual(len(self.server.account(ALEX)["Sent"]), 1)
        self.assertEqual(self.core.drafts(), [])

    def test_bcc_is_delivered_but_not_shown(self):
        draft = self.core.compose("new", ALEX)
        draft.update(to="a@example.test;", bcc="secret@example.test", html="Hi")
        self.core.send(draft)
        recipients, raw = self.server.sent[0]
        self.assertEqual(recipients, ["a@example.test", "secret@example.test"])
        self.assertNotIn(b"secret@example.test", raw)

    def test_draft_survives_restart_and_failed_send(self):
        draft = self.core.compose("new", ALEX)
        draft.update(to="a@example.test", html="do not lose this")
        core.SMTP_PORT = 1
        with self.assertRaises(core.MailError):
            self.core.send(draft)
        again = self.start()
        self.assertEqual([d["preview"] for d in again.drafts()], ["do not lose this"])
        again.cache.db.close()

    def test_bad_address_is_not_sent(self):
        draft = self.core.compose("new", ALEX)
        draft.update(to="not an address")
        with self.assertRaises(core.MailError):
            self.core.send(draft)
        self.assertEqual(self.server.sent, [])

    def test_reply_all_and_forward(self):
        reply = self.core.compose("replyall", ALEX, "Inbox", self.second)
        self.assertEqual((reply["to"], reply["cc"], reply["subject"]),
                         ("Visa <visa@example.test>", "other@example.test", "Re: Visa notice"))
        forward = self.core.compose("forward", ALEX, "Inbox", self.first)
        self.assertEqual([f["name"] for f in forward["files"]], ["offer.pdf"])
        forward["to"] = "a@example.test"
        self.core.send(forward)
        self.assertIn(b"offer.pdf", self.server.sent[0][1])

    def test_passwords_are_stored_encrypted_and_sign_out_clears_cache(self):
        self.inbox()
        self.assertNotIn(PASSWORD.encode(), (self.folder / "data" / "passwords.bin").read_bytes())
        self.core.forget_passwords()
        self.assertEqual(self.core.rows(ALEX, "Inbox", 100), [])
        self.assertFalse((self.folder / "data" / "passwords.bin").exists())

    def everything_on_disk(self):
        return b"".join(p.read_bytes() for p in (self.folder / "data").rglob("*") if p.is_file())

    def test_mail_and_drafts_are_encrypted_on_this_pc(self):
        self.inbox()
        self.core.open(ALEX, "Inbox", self.first)
        draft = self.core.compose("forward", ALEX, "Inbox", self.first)
        draft.update(html="very private draft words")
        self.core.save_draft(draft)
        stored = self.everything_on_disk()
        for secret in (b"course starts", b"Visa notice", b"adm@example.test", b"very private", b"%PDF-1.4", PASSWORD.encode()):
            self.assertNotIn(secret, stored)

    def test_dangerous_html_is_removed(self):
        dirty = ('<p onclick="x()">ok<script>alert(1)</script><img src="x" onerror="y()">'
                 '<iframe src="//e"></iframe><a href="javascript:z()">l</a>'
                 '<div style="background:url(http://t)">d</div><form><input></form></div></div>'
                 '<img src="http://tracker.test/p.gif">')
        safe, blocked = core.clean_html(dirty)
        for bad in ("script", "onclick", "onerror", "iframe", "javascript", "url(", "<form", "<input"):
            self.assertNotIn(bad, safe)
        self.assertEqual(blocked, 1)
        self.assertNotIn(' src="http', safe)
        self.assertIn(' src="http', core.clean_html(safe, remote=True)[0])   # restored when sent on
        self.assertEqual(safe.count("<div"), safe.count("</div>"))

    def test_html_mail_with_signature_and_inline_picture(self):
        picture = "data:image/png;base64,iVBORw0KGgo="
        self.core.save_profile(ALEX, {"signature": f'<b>Alex</b><img src="{picture}"><script>x</script>'})
        draft = self.core.compose("new", ALEX)
        self.assertIn("<b>Alex</b>", draft["html"])
        self.assertNotIn("script", draft["html"])
        draft.update(to="a@example.test", subject="s", importance=True)
        self.core.send(draft)
        raw = self.server.sent[0][1]
        for part in (b"multipart/alternative", b"text/plain", b"text/html", b"Content-ID", b"cid:", b"Importance: High"):
            self.assertIn(part, raw)
        self.assertNotIn(b"data:image", raw)

    def test_student_password_is_never_offered_to_another_account(self):
        self.assertEqual(self.core.passwords.get("me@gmail.com"), "")
        with self.assertRaises(core.MailError):
            self.core.add_account({"address": "new@donamail.com"}, "wrong")
        self.assertNotIn("new@donamail.com", self.core.boxes)
        self.assertEqual(self.core.passwords.get("new@donamail.com"), "")

    def test_provider_is_chosen_from_the_address(self):
        self.assertEqual(core.provider_for("a@gmail.com"), "gmail")
        self.assertEqual(core.provider_for("a@company.test"), "custom")
        for name, values in core.PROVIDERS.items():
            self.assertIn(values[3], ("ssl", "starttls"), name)
            self.assertIn(values[6], ("ssl", "starttls"), name)

    def test_custom_folders_flags_and_moving(self):
        self.inbox()
        self.core.create_folder(ALEX, "Vis\u00eb docs")
        folder = self.core.folders()[ALEX][0]
        self.assertEqual(folder["name"], "Vis\u00eb docs")
        self.core.act(ALEX, "Inbox", self.second, "flag")
        self.assertEqual([r["flagged"] for r in self.inbox()["rows"]], [1, 0])
        self.core.act(ALEX, "Inbox", self.second, "move", folder["key"])
        self.assertEqual(len(self.core.list(ALEX, folder["key"])["rows"]), 1)

    def test_drafts_from_the_first_version_are_kept_and_old_cache_removed(self):
        import json, sqlite3
        data = self.folder / "data"
        old = sqlite3.connect(data / "cache.db")
        old.execute("CREATE TABLE drafts(id TEXT, data TEXT, updated REAL)")
        old.execute("INSERT INTO drafts VALUES(?,?,?)", ("a" * 32, json.dumps(
            {"id": "a" * 32, "account": ALEX, "body": "old <words>", "files": []}), 1.0))
        old.commit()
        old.close()
        again = self.start()
        self.assertEqual(again.drafts()[0]["preview"], "old <words>")
        self.assertFalse((data / "cache.db").exists())
        again.cache.db.close()

    def test_add_and_remove_mailbox(self):
        with self.assertRaises(core.MailError):
            self.core.remove_account(ALEX)
        self.core.add_account({"address": "Info@Donamail.com "}, PASSWORD)
        again = self.start()
        self.assertIn("info@donamail.com", again.boxes)
        again.cache.db.close()
        self.core.remove_account("info@donamail.com")
        self.assertNotIn("info@donamail.com", self.core.boxes)


if __name__ == "__main__":
    unittest.main()
