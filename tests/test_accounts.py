"""Other providers, signatures and the notice under them."""
import shutil
import sys
import tempfile
import unittest
from pathlib import Path

sys.path[:0] = [str(Path(__file__).resolve().parent), str(Path(__file__).resolve().parent.parent)]

from fake_server import PASSWORD, Server                  # noqa: E402
from donamail import core                                   # noqa: E402

ALEX, KIM = "alex@donamail.com", "kim@outlook.com"


class Base(unittest.TestCase):
    def setUp(self):
        self.server = Server()
        self.server.point_core_here()
        self.folder = Path(tempfile.mkdtemp())
        (self.folder / "Student-Emails.md").write_text(f"| 1 | Alex | {ALEX} | Created |\n")
        self.core = core.Core(app_dir=self.folder, data_dir=self.folder / "data")
        self.core.set_password("*", PASSWORD)

    def tearDown(self):
        for box in self.core.boxes.values():
            box.disconnect()
        self.core.cache.db.close()
        shutil.rmtree(self.folder, ignore_errors=True)


class BadInputTests(Base):
    def add(self, address="new@example.test", password="x", **info):
        info = {"address": address, "provider": "custom", "imapHost": "127.0.0.1", "imapPort": "993",
                "smtpHost": "127.0.0.1", "smtpPort": "465", **info}
        self.core.add_account(info, password)

    def test_mistyped_settings_are_explained(self):
        for wrong in ({"imapHost": "a..b"}, {"smtpHost": "two words"}, {"imapPort": "99999"}, {"smtpPort": "²"}):
            with self.assertRaisesRegex(core.MailError, "server names|port"):
                self.add(**wrong)
        with self.assertRaisesRegex(core.MailError, "accented"):
            self.add("josé@example.test")

    def test_a_password_with_accents_does_not_crash(self):
        with self.assertRaises(core.MailError):
            self.add("new@donamail.com", "pässwörd€", provider="purelymail")

    def test_device_names_are_not_used_for_files(self):
        self.assertEqual((core.safe_name("CON"), core.safe_name("lpt1.txt"), core.safe_name("contract.pdf")),
                         ("_CON", "_lpt1.txt", "contract.pdf"))


class SignatureTests(Base):
    def test_providers_are_recognised(self):
        for address, provider in (("a@gmail.com", "gmail"), ("a@hotmail.com", "outlook"), ("a@yahoo.fr", "yahoo"),
                                  ("a@my-school.al", "custom")):
            self.assertEqual(core.provider_for(address), provider)

    def test_template_signature_keeps_its_layout_and_the_notice_switches(self):
        logo = "data:image/png;base64,iVBORw0KGgo="
        signature = (f'<table cellpadding="0"><tr><td style="border-right:2px solid #000000"><img src="{logo}" width="120">'
                     '</td><td><a href="tel:+3551">+355 1</a><script>x()</script></td></tr></table>')
        self.core.save_profile(ALEX, {"signature": signature, "signatureData": {"name": "Arta", "logo": logo},
                                      "disclaimer": "Private <b>\nSecond line", "disclaimerOn": False})
        draft = self.core.compose("new", ALEX)
        self.assertNotIn("Private", draft["html"])
        self.assertIn("Private &lt;b&gt;<br>Second line", draft["notice"])
        for part in ("<table", "border-right", 'href="tel:+3551"', logo):
            self.assertIn(part, draft["html"])
        self.assertNotIn("<script", draft["html"])
        self.core.save_profile(ALEX, {"disclaimerOn": True})
        draft = self.core.compose("new", ALEX)
        self.assertLess(draft["html"].index("<table"), draft["html"].index("dona-notice"))
        draft.update(to="b@example.test", subject="Signed")
        self.core.send(draft)
        raw = self.server.sent[0][1]
        self.assertIn(b"Content-ID", raw)                       # the logo travels inside the message
        self.assertNotIn(b"dona-notice", raw)

    def test_pasted_html_is_made_safe_and_keeps_the_marks(self):
        clean = self.core.clean_draft('<p style="color:red" onclick="x()">Hi</p><style>p{}</style><script>y()</script>'
                                      '<div id="dona-signature">A</div><div id="dona-notice">N</div>')
        for part in ('style="color:red"', 'id="dona-signature"', 'id="dona-notice"'):
            self.assertIn(part, clean)
        for part in ("onclick", "script", "p{}"):
            self.assertNotIn(part, clean)

    def test_each_account_can_differ_from_the_global_settings(self):
        self.core.save_profile(ALEX, {"signature": "<b>Arta</b>", "signatureNew": False, "notify": False, "lang": "fr"})
        self.assertNotIn("Arta", self.core.compose("new", ALEX)["html"])
        self.assertFalse(self.core.preference(ALEX, "notify"))
        self.core.save_profile(ALEX, {"notify": None, "signatureNew": True})
        self.assertTrue(self.core.preference(ALEX, "notify"))
        self.assertIn("Arta", self.core.compose("new", ALEX)["html"])
        account = next(a for a in self.core.state()["accounts"] if a["address"] == ALEX)
        self.assertEqual(account["lang"], "fr")


if __name__ == "__main__":
    unittest.main()
