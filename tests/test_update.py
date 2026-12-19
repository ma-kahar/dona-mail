"""Run from the EMail folder:  python -m unittest discover -s tests"""
import hashlib
import shutil
import tempfile
import unittest
from io import BytesIO
from pathlib import Path
from unittest import mock

from donamail import core, discover, update

PAGE = f"{update.DOWNLOADS}v2.3/DonaMail-Setup-2.3.exe"
CONFIG = """<clientConfig><emailProvider id="x">
<incomingServer type="imap"><hostname>imap.%EMAILDOMAIN%</hostname><port>993</port>
<socketType>SSL</socketType><username>%EMAILLOCALPART%</username></incomingServer>
<outgoingServer type="smtp"><hostname>smtp.example.org</hostname><port>587</port>
<socketType>STARTTLS</socketType></outgoingServer></emailProvider></clientConfig>"""


def release(tag="v2.3", url=PAGE, digest="sha256:" + "a" * 64, **extra):
    return {"tag_name": tag, "body": "notes", "assets": [
        {"name": url.rsplit("/", 1)[1], "browser_download_url": url, "digest": digest}], **extra}


class UpdateTests(unittest.TestCase):
    def test_only_a_later_release_is_offered(self):
        self.assertEqual(update.newer(release(), "2.2")["version"], "2.3")
        self.assertIsNone(update.newer(release("v2.2.0"), "2.2"))
        self.assertIsNone(update.newer(release("v2.1"), "2.2"))
        self.assertEqual(update.newer(release("v2.10"), "2.9")["version"], "2.10")

    def test_drafts_other_sites_and_unlisted_digests_are_refused(self):
        self.assertIsNone(update.newer(release(prerelease=True), "2.2"))
        self.assertIsNone(update.newer(release(url="https://example.test/setup.exe"), "2.2"))
        self.assertIsNone(update.newer(release(digest=None), "2.2"))

    def test_a_download_that_does_not_match_is_not_kept(self):
        folder = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, folder, ignore_errors=True)
        info = {"version": "2.3", "asset": PAGE, "digest": hashlib.sha256(b"setup").hexdigest()}
        with mock.patch("urllib.request.urlopen", return_value=BytesIO(b"setup")):
            self.assertEqual(update.download(info, folder).read_bytes(), b"setup")
        with mock.patch("urllib.request.urlopen", return_value=BytesIO(b"other")):
            with self.assertRaises(core.MailError):
                update.download(info, folder)
        self.assertEqual(list(folder.iterdir()), [])


class DiscoverTests(unittest.TestCase):
    def test_published_settings_are_read(self):
        found = discover.parse_config(CONFIG, "sam@example.org")
        self.assertEqual((found["imapHost"], found["imapPort"], found["smtpPort"], found["smtpSecurity"]),
                         ("imap.example.org", 993, 587, "starttls"))
        self.assertEqual(found["username"], "sam")

    def test_unencrypted_or_hostile_answers_are_ignored(self):
        self.assertIsNone(discover.parse_config(CONFIG.replace("SSL<", "plain<"), "sam@example.org"))
        self.assertIsNone(discover.parse_config("<!DOCTYPE x>" + CONFIG, "sam@example.org"))
        self.assertIsNone(discover.parse_config("<html>404", "sam@example.org"))
        self.assertIsNone(discover.find("not an address"))


if __name__ == "__main__":
    unittest.main()
