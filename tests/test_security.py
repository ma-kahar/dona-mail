"""Forged, phishing and spam mail, the filters, and the blocked and trusted lists."""
import unittest

from test_accounts import ALEX, Base                     # also sets up the import path
from fake_server import make                             # noqa: E402
from donamail import security                              # noqa: E402


def check(sender="Ann <ann@example.org>", **more):
    return security.analyse(sender, **more)


class Detection(unittest.TestCase):
    def test_honest_mail_is_left_alone(self):
        for found in (check(subject="Lunch", text="See you at one. https://example.org/menu",
                            html='<a href="https://example.org/menu">menu</a>'),
                      check("PayPal <service@paypal.com>"), check("Amazon <no-reply@amazon.fr>"),
                      check("Gmail Team <no-reply@gmail.com>"), check("Kim <kim@ymail.com>")):
            self.assertEqual((found["level"], found["reasons"]), ("", []))

    def test_forged_senders(self):
        for sender in ("PayPal <help@secure-mail.xyz>", "Kim <kim@paypa1.com>", "Kim <kim@paypal-login.com>",
                       "boss@school.al <thief@evil.example>", "Kim <kim@rnicrosoft.com>"):
            self.assertEqual(check(sender)["level"], "danger", sender)
        known = {"arta hoxha": {"arta@school.al"}}
        self.assertEqual(check("Arta Hoxha <arta@freemail.example>", known=known)["level"], "caution")
        self.assertEqual(check(reply_to="x@other.example")["level"], "caution")

    def test_links_and_attachments(self):
        wrong = check(html='<a href="https://evil.example/login">www.yourbank.com</a>')
        self.assertEqual(wrong["level"], "danger")
        self.assertIn("https://evil.example/login", wrong["links"])
        self.assertEqual(check(html='<a href="http://192.168.1.9/a">open</a>')["level"], "caution")
        self.assertEqual(check(files=["invoice.pdf.exe"])["level"], "danger")
        self.assertEqual(check(files=["login.html"])["level"], "caution")
        self.assertEqual(check(text="Verify your account now https://example.org/x")["level"], "caution")

    def test_only_the_receiving_server_is_believed(self):
        verdict = lambda header: security.authentication(header, "gmail", "imap.gmail.com", "a@gmail.com")
        self.assertEqual(verdict("mx.google.com; spf=pass; dkim=pass; dmarc=pass"), "verified")
        self.assertEqual(verdict("mx.google.com; dmarc=fail"), "failed")
        self.assertEqual(verdict("mx.evil.example; dmarc=pass"), "unknown")
        self.assertEqual(verdict(""), "unknown")

    def test_trusting_a_sender_never_hides_a_forgery_or_a_program(self):
        safe = ["@secure-mail.xyz"]
        self.assertEqual(check("PayPal <help@secure-mail.xyz>", safe=safe)["level"], "")
        self.assertEqual(check("PayPal <help@secure-mail.xyz>", safe=safe, auth="failed")["level"], "danger")
        self.assertEqual(check("PayPal <help@secure-mail.xyz>", safe=safe, files=["a.exe"])["level"], "danger")


class Filters(Base):
    def inbox(self):
        return [r["subject"] for r in self.core.list(ALEX, "Inbox")["rows"]]

    def test_flags_show_in_the_list_and_the_message(self):
        self.server.deliver(ALEX, b"X-Spam-Flag: YES\r\n" + make("Win <w@example.test>", "Prize"))
        self.server.deliver(ALEX, make("PayPal <x@bad.example>", "Your account", day=2))
        rows = {r["subject"]: r for r in self.core.list(ALEX, "Inbox")["rows"]}
        self.assertTrue(rows["Prize"]["spam"])
        self.assertEqual(rows["Your account"]["level"], "danger")
        shown = self.core.open(ALEX, "Inbox", rows["Your account"]["uid"])
        self.assertIn("Paypal", shown["security"]["reasons"][0])

    def test_blocked_senders_and_rules_move_new_mail(self):
        self.server.deliver(ALEX, make("Pest <pest@ads.example>", "Buy now"))
        self.server.deliver(ALEX, make("News <news@list.example>", "Weekly offers", day=2))
        self.server.deliver(ALEX, make("Friend <friend@example.test>", "Hello", day=3))
        self.core.sender_list("blocked", "@ads.example")
        self.core.save_settings({"rules": [{"field": "subject", "text": "offers", "action": "archive"}]})
        self.assertEqual(self.inbox(), ["Hello"])
        self.assertEqual(len(self.server.mail[ALEX]["Junk"]), 1)
        self.assertEqual(len(self.server.mail[ALEX]["Archive"]), 1)

    def test_a_sender_is_on_one_list_at_a_time(self):
        self.core.sender_list("blocked", "a@b.example")
        self.core.sender_list("safe", "a@b.example")
        self.assertEqual((self.core.settings["blocked"], self.core.settings["safe"]), ([], ["a@b.example"]))


if __name__ == "__main__":
    unittest.main()
