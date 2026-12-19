"""Mail engine: accounts, passwords, IMAP with reconnect, a local cache, drafts and sending.

No user interface here, so all of it is covered by the automated tests.
"""
import base64
import ctypes
import email
import html
from html.parser import HTMLParser
import imaplib
import json
import mimetypes
import os
import re
import shutil
import smtplib
import sqlite3
import ssl
import sys
import threading
import time
import uuid
from ctypes import wintypes
from email import policy
from email.message import EmailMessage
from email.utils import formataddr, formatdate, getaddresses, make_msgid, parsedate_to_datetime
from pathlib import Path

from donamail import security

IMAP_HOST, IMAP_PORT = "imap.purelymail.com", 993
SMTP_HOST, SMTP_PORT = "smtp.purelymail.com", 465
FOLDERS = ["Inbox", "Sent", "Drafts", "Junk", "Trash", "Archive"]
# provider: (label, imap host, port, security, smtp host, port, security, save a copy in Sent)
# There is deliberately no unencrypted option.
PROVIDERS = {
    "purelymail": ("Purelymail", None, 993, "ssl", None, 465, "ssl", True),
    "gmail": ("Gmail", "imap.gmail.com", 993, "ssl", "smtp.gmail.com", 465, "ssl", False),
    "yahoo": ("Yahoo Mail", "imap.mail.yahoo.com", 993, "ssl", "smtp.mail.yahoo.com", 465, "ssl", True),
    "icloud": ("iCloud Mail", "imap.mail.me.com", 993, "ssl", "smtp.mail.me.com", 587, "starttls", True),
    "outlook": ("Outlook.com / Microsoft 365", "outlook.office365.com", 993, "ssl",
                "smtp.office365.com", 587, "starttls", False),
    "hostinger": ("Hostinger Mail", "imap.hostinger.com", 993, "ssl", "smtp.hostinger.com", 465, "ssl", True),
    "custom": ("Other (IMAP and SMTP)", "", 993, "ssl", "", 465, "ssl", True),
}
DOMAINS = {"gmail.com": "gmail", "googlemail.com": "gmail", "yahoo.com": "yahoo", "icloud.com": "icloud",
           "me.com": "icloud", "donamail.com": "purelymail",
           "ymail.com": "yahoo", "yahoo.co.uk": "yahoo", "yahoo.fr": "yahoo", "outlook.com": "outlook",
           "hotmail.com": "outlook", "live.com": "outlook", "msn.com": "outlook", "hotmail.co.uk": "outlook",
           "hotmail.fr": "outlook", "outlook.fr": "outlook", "live.co.uk": "outlook", "live.fr": "outlook"}
DEFAULT_SETTINGS = {"theme": "light", "accent": "#0f6cbd", "density": "comfortable", "pane": "right",
                    "folderWidth": 250, "listWidth": 380, "preview": True, "images": False,
                    "treeCollapsed": False, "closed": [], "favourites": None, "notify": True, "lang": "en-GB",
                    "translateTo": "English", "calView": "month", "calHidden": [],
                    "ribbonCompact": True, "showFavourites": True,
                    "scan": True, "updates": True, "junkDangerous": False, "blocked": [], "safe": [], "rules": []}
ALL = "__all__"
BATCH = 50
HEAD = 16384                    # how much of each message the list reads; smaller ones are complete
AHEAD = 40                      # recent messages downloaded before they are opened
AHEAD_SIZE = 2_000_000          # larger ones wait for a click
IDLE_LIMIT = 4 * 60             # a connection left this long may be dead without saying so

APP_DIR = (Path(sys.executable).resolve().parent if getattr(sys, "frozen", False)
           else Path(__file__).resolve().parent.parent)
DATA_DIR = Path(os.environ.get("LOCALAPPDATA", Path.home())) / "DonaMail"
OLD_DATA_DIR = DATA_DIR.parent / "NGStudentMail"


class MailError(Exception):
    """A problem explained in words the person using the app can act on."""


class LoginError(MailError):
    def __init__(self, address):
        super().__init__(f"{address}: the server refused the password.")
        self.address = address


OFFLINE = "Cannot reach the mail server. Check the internet connection."


# ---------- accounts and passwords ----------

def read_json(path, default):
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return default


_writing = threading.Lock()          # two saves from the screen can arrive at once


def write_json(path, value):
    with _writing:
        path.parent.mkdir(parents=True, exist_ok=True)
        temp = path.with_suffix(".tmp")
        temp.write_text(json.dumps(value, indent=2), encoding="utf-8")
        temp.replace(path)


def student_list(app_dir):
    """{address: name} from the table in Student-Emails.md, if that file is beside the app."""
    found = {}
    listing = app_dir / "Student-Emails.md"
    if listing.exists():
        for line in listing.read_text(encoding="utf-8-sig").splitlines():
            cells = [c.strip() for c in line.strip().strip("|").split("|")]
            if len(cells) == 4 and "@" in cells[2] and not cells[3].startswith("FAILED"):
                found[cells[2].lower()] = cells[1]
    return found


def provider_for(address):
    return DOMAINS.get(address.rsplit("@", 1)[-1], "custom")


class _Blob(ctypes.Structure):
    _fields_ = [("size", wintypes.DWORD), ("data", ctypes.POINTER(ctypes.c_char))]


def _dpapi(data, protect):
    """Encrypt or decrypt with Windows DPAPI: only this Windows user can read it back."""
    buf = ctypes.create_string_buffer(data, len(data))
    source = _Blob(len(data), ctypes.cast(buf, ctypes.POINTER(ctypes.c_char)))
    result = _Blob()
    crypt = ctypes.windll.crypt32
    call = crypt.CryptProtectData if protect else crypt.CryptUnprotectData
    if not call(ctypes.byref(source), None, None, None, None, 0, ctypes.byref(result)):
        raise ctypes.WinError()
    try:
        return ctypes.string_at(result.data, result.size)
    finally:
        ctypes.windll.kernel32.LocalFree(result.data)


class Passwords:
    """One per account. "*" is the shared password of the listed student mailboxes only."""

    def __init__(self, data_dir):
        self.file = data_dir / "passwords.bin"
        self.values = {}
        try:
            self.values = json.loads(_dpapi(self.file.read_bytes(), False))
        except (OSError, ValueError):
            pass

    def get(self, address, shared=False):
        # the shared password is never offered to another account or provider
        return self.values.get(address) or (self.values.get("*", "") if shared else "")

    def set(self, key, password):
        self.values[key] = password
        self.save()

    def remove(self, key):
        self.values.pop(key, None)
        self.save()

    def save(self):
        self.file.parent.mkdir(parents=True, exist_ok=True)
        temp = self.file.with_suffix(".tmp")
        temp.write_bytes(_dpapi(json.dumps(self.values).encode(), True))
        temp.replace(self.file)

    def forget(self):
        self.values = {}
        self.file.unlink(missing_ok=True)


# ---------- reading messages ----------

class _Text(HTMLParser):
    BLOCK = {"p", "div", "br", "tr", "li", "h1", "h2", "h3", "h4", "table", "blockquote"}

    def __init__(self):
        super().__init__()
        self.out, self.skip, self.links = [], 0, []

    def handle_starttag(self, tag, attrs):
        if tag in ("script", "style", "title"):
            self.skip += 1
        elif tag == "a":
            self.links.append(dict(attrs).get("href") or "")
        if tag in self.BLOCK:
            self.out.append("\n")

    def handle_endtag(self, tag):
        if tag in ("script", "style", "title"):
            self.skip = max(0, self.skip - 1)
        elif tag == "a" and self.links:
            link = self.links.pop()
            if link.startswith(("http://", "https://")):
                self.out.append(f" <{link}>")

    def handle_data(self, data):
        if not self.skip:
            self.out.append(re.sub(r"\s+", " ", data))


def body_text(msg):
    part = msg.get_body(preferencelist=("plain", "html"))
    if part is None:
        return ""
    try:
        text = part.get_content()
    except (LookupError, ValueError):
        text = (part.get_payload(decode=True) or b"").decode("utf-8", "replace")
    if part.get_content_type() == "text/html":
        parser = _Text()
        parser.feed(text)
        text = "".join(parser.out)
    return re.sub(r"\n[ \t]*\n(\s*\n)+", "\n\n", text).strip()


KEEP = set("a abbr address article aside b bdi bdo big blockquote br caption center cite code col colgroup dd "
           "del details dfn div dl dt em figcaption figure font footer h1 h2 h3 h4 h5 h6 header hr i img ins kbd "
           "li main mark nav ol p pre q s samp section small span strike strong sub summary sup table tbody td "
           "tfoot th thead tr tt u ul var".split())
DROP = set("script iframe object svg math template noscript title textarea select button frameset applet".split())
VOID = {"br", "img", "hr", "col"}
ATTRS = set("align alt bgcolor border cellpadding cellspacing color colspan dir face height lang rowspan size "
            "title valign width".split())
IMAGE_DATA = re.compile(r"data:image/(png|jpe?g|gif|webp);base64,[A-Za-z0-9+/=\s]+$", re.I)
BAD_CSS = re.compile(r"url\s*\(|expression|@import|\\|behavior|binding|position\s*:\s*fixed", re.I)


def notice_html(text):
    """The warning under a signature. The id lets the message editor switch it off again."""
    body = html.escape(text.strip()).replace("\n", "<br>")
    return ('<div id="dona-notice" style="margin-top:12px;padding-top:8px;border-top:1px solid #ccc;'
            f'font-size:11px;line-height:1.4;color:#777">{body}</div>')


class _Clean(HTMLParser):
    """Keeps only listed tags and attributes, so nothing in an email can run or phone home."""

    def __init__(self, remote, styles, cids):
        super().__init__()
        self.remote, self.styles, self.cids = remote, styles, cids
        self.out, self.open, self.drop, self.in_style, self.blocked = [], [], [], False, 0

    def handle_starttag(self, tag, attrs):
        if self.drop or tag in DROP:
            if tag not in VOID:
                self.drop.append(tag)
            return
        if tag == "style":
            self.in_style = True
            if self.styles:
                self.out.append("<style>")
            return
        if tag not in KEEP:
            return
        kept = {}
        for name, value in attrs:
            value = value or ""
            if name in ATTRS:
                kept[name] = value
            elif name == "style" and not BAD_CSS.search(value):
                kept[name] = value
            elif name == "class" and self.styles:
                kept[name] = value
            elif name == "href" and tag == "a" and re.match(r"\s*(https?:|mailto:|tel:)", value, re.I):
                kept["href"] = value.strip()
            elif name in ("src", "data-blocked-src") and tag == "img":
                value = value.strip()
                if value.lower().startswith("cid:"):
                    value = self.cids.get(value[4:], "")
                if IMAGE_DATA.match(value):
                    kept["src"] = value
                elif re.match(r"https?://", value, re.I):
                    kept["src" if self.remote else "data-blocked-src"] = value
                    self.blocked += not self.remote
        text = "".join(f' {k}="{html.escape(v)}"' for k, v in kept.items())
        self.out.append(f"<{tag}{text}>")
        if tag not in VOID:
            self.open.append(tag)

    def handle_endtag(self, tag):
        if self.drop:
            if tag == self.drop[-1]:
                self.drop.pop()
            return
        if tag == "style":
            if self.in_style and self.styles:
                self.out.append("</style>")
            self.in_style = False
            return
        if tag in self.open:              # also closes what is still open inside, keeping the page balanced
            while self.open:
                last = self.open.pop()
                self.out.append(f"</{last}>")
                if last == tag:
                    break

    def handle_data(self, data):
        if self.drop:
            return
        if self.in_style:
            if self.styles:
                self.out.append(re.sub(r"@import[^;]*;?|url\s*\([^)]*\)|\\|<", "", data, flags=re.I))
            return
        self.out.append(html.escape(data, quote=False))


def clean_html(source, remote=False, styles=False, cids=None):
    """(safe HTML, number of remote images held back)"""
    parser = _Clean(remote, styles, cids or {})
    parser.feed(source)
    parser.close()
    if parser.in_style and styles:
        parser.out.append("</style>")
    parser.out += [f"</{tag}>" for tag in reversed(parser.open)]
    return "".join(parser.out), parser.blocked


def html_to_text(source):
    parser = _Text()
    parser.feed(source)
    parser.close()
    return re.sub(r"\n[ \t]*\n(\s*\n)+", "\n\n", "".join(parser.out)).strip()


def display_html(msg, remote=False, styles=True):
    part = msg.get_body(preferencelist=("html", "plain"))
    if part is None:
        return "", 0
    if part.get_content_type() != "text/html":
        text = html.escape(body_text(msg), quote=False)
        text = re.sub(r'(https?://[^\s<>"]+)', r'<a href="\1">\1</a>', text)
        return f'<div style="white-space:pre-wrap">{text}</div>', 0
    try:
        source = part.get_content()
    except (LookupError, ValueError):
        source = (part.get_payload(decode=True) or b"").decode("utf-8", "replace")
    cids = {}
    for piece in msg.walk():
        kind = piece.get_content_type()
        if piece["Content-ID"] and kind.startswith("image/"):
            data = base64.b64encode(piece.get_payload(decode=True) or b"").decode()
            cids[str(piece["Content-ID"]).strip("<> ")] = f"data:{kind};base64,{data}"
    return clean_html(source, remote, styles, cids)


def decode_folder(name):
    """IMAP writes non-English folder names in a modified UTF-7."""
    def part(match):
        code = match.group(1)
        if not code:
            return "&"
        code = code.replace(",", "/")
        try:
            return base64.b64decode(code + "=" * (-len(code) % 4)).decode("utf-16-be")
        except ValueError:
            return match.group(0)
    return re.sub(r"&([^-]*)-", part, name)


def encode_folder(name):
    def part(match):
        code = base64.b64encode(match.group(0).encode("utf-16-be")).decode().rstrip("=")
        return "&" + code.replace("/", ",") + "-"
    return re.sub(r"[^\x20-\x7e]+", part, name.replace("&", "&-"))


def server_name_ok(name):
    return bool(re.fullmatch(r"[^\s./\\:@]+(\.[^\s./\\:@]+)*\.?", name)) and all(len(part) < 64 for part in name.split("."))


def plain_token(user, password):
    """Sign-in line for passwords with letters outside A-Z, which the ordinary commands cannot carry."""
    return f"\0{user}\0{password}".encode()


def safe_name(name):
    name = re.sub(r'[<>:"/\\|?*\x00-\x1f]', "_", name).strip(". ")
    if re.match(r"(?i)(con|prn|aux|nul|com\d|lpt\d)(\.|$)", name):     # names Windows keeps for devices
        name = "_" + name
    return name[:150] or "attachment"


def attachments(msg):
    """[(file name, bytes, content type)]"""
    found = []
    for i, part in enumerate(msg.iter_attachments(), 1):
        data = part.get_payload(decode=True)
        if data is None:                       # an attached email
            data = b"".join(p.as_bytes() for p in part.get_payload())
        found.append((safe_name(part.get_filename() or f"attachment-{i}"), data, part.get_content_type()))
    return found


def header(msg, name):
    """A header as text. A badly formed one must not stop the message from showing."""
    try:
        return str(msg[name] or "")
    except Exception:
        return ""


def summary(msg):
    try:
        when = parsedate_to_datetime(header(msg, "Date")).timestamp()
    except (TypeError, ValueError, OverflowError, OSError):
        when = 0
    try:
        preview = " ".join(body_text(msg).split())[:160]
    except Exception:                          # the list only fetches the start of a message
        preview = ""
    return (header(msg, "From"), header(msg, "To"), header(msg, "Subject") or "(no subject)", when, preview)


def signals(msg, account, provider, imap_host):
    """What the headers say about a message: who answers it, whether it was verified, spam marks."""
    return {"reply": header(msg, "Reply-To"),
            "auth": security.authentication(header(msg, "Authentication-Results"), provider, imap_host, account),
            "spam": security.marked_spam(header(msg, "X-Spam-Flag"), header(msg, "X-Spam-Status"))}


def split_addresses(value):
    value = (value or "").strip().replace(";", ",").strip(", ")
    # an empty value must not reach getaddresses: it would reject the whole list
    return [(n, a) for n, a in getaddresses([value]) if a] if value else []


# ---------- local cache ----------

class Cache:
    """Mail already seen, so the app opens at once and reads offline.

    Senders, subjects, previews, message bodies, drafts and draft attachments are encrypted
    for this Windows user. Addresses of your accounts, folder names, dates and read marks are not.
    """

    def __init__(self, path):
        path.parent.mkdir(parents=True, exist_ok=True)
        self.lock = threading.RLock()
        self.db = sqlite3.connect(path, check_same_thread=False)
        self.db.row_factory = sqlite3.Row
        self.db.executescript("""
            PRAGMA journal_mode=WAL;
            PRAGMA secure_delete=ON;
            CREATE TABLE IF NOT EXISTS messages(account TEXT, folder TEXT, uid INTEGER, seen INTEGER,
                flagged INTEGER, date REAL, meta BLOB, PRIMARY KEY(account, folder, uid));
            CREATE TABLE IF NOT EXISTS bodies(account TEXT, folder TEXT, uid INTEGER, raw BLOB,
                PRIMARY KEY(account, folder, uid));
            CREATE TABLE IF NOT EXISTS folders(account TEXT, folder TEXT, validity TEXT, total INTEGER,
                PRIMARY KEY(account, folder));
            CREATE TABLE IF NOT EXISTS tree(account TEXT PRIMARY KEY, data BLOB);
            CREATE TABLE IF NOT EXISTS drafts(id TEXT PRIMARY KEY, data BLOB, updated REAL);
        """)

    @staticmethod
    def lock_up(data):
        return _dpapi(data, True)

    @staticmethod
    def unlock(data):
        return _dpapi(data, False)

    def pack(self, value):
        return self.lock_up(json.dumps(value).encode())

    def unpack(self, blob):
        return json.loads(self.unlock(blob))

    def run(self, sql, args=()):
        with self.lock, self.db:
            return self.db.execute(sql, args).fetchall()

    def many(self, sql, rows):
        with self.lock, self.db:
            self.db.executemany(sql, rows)

    def drop(self, account, folder=None, uids=None):
        where, args = "account=?", [account]
        if folder:
            where, args = where + " AND folder=?", args + [folder]
        with self.lock, self.db:
            for table in ("messages", "bodies"):
                if uids is None:
                    self.db.execute(f"DELETE FROM {table} WHERE {where}", args)
                else:
                    self.db.executemany(f"DELETE FROM {table} WHERE {where} AND uid=?",
                                        [args + [u] for u in uids])
            if uids is None:
                self.db.execute(f"DELETE FROM folders WHERE {where}", args)


# ---------- one mailbox on the server ----------

def quote(name):
    return '"' + name.replace("\\", "\\\\").replace('"', '\\"') + '"'


def check(reply):
    status, data = reply
    if status != "OK":
        detail = b" ".join(d for d in data if isinstance(d, bytes)).decode("utf-8", "replace")
        raise MailError(f"The mail server refused the request. {detail}")
    return data


class Mailbox:
    def __init__(self, address, name, passwords, cache, profile=None, shared=False):
        self.address, self.name = address, name
        self.passwords, self.cache = passwords, cache
        self.profile, self.shared = profile or {}, shared
        self.lock = threading.RLock()
        self.conn = None
        self.folders = {}
        self.used = 0                   # when the connection last answered
        self.pending = {}               # (folder, uid, column) -> a mark the server has not confirmed yet
        self.selected = None            # reader only: the folder open on its connection
        self._reader = None
        self.ahead = threading.Lock()   # one download-ahead at a time
        self.marking = []               # marks on their way to the server

    def reader(self):
        """A second connection for opening messages, so a click never waits behind a list update."""
        if self._reader is None:
            self._reader = Mailbox(self.address, self.name, self.passwords, self.cache, self.profile, self.shared)
        return self._reader

    def disconnect(self):
        if self._reader:
            self._reader.disconnect()
        conn, self.conn = self.conn, None
        if conn:
            try:
                conn.logout()
            except (imaplib.IMAP4.error, OSError):
                pass

    @property
    def provider(self):
        return self.profile.get("provider") or provider_for(self.address)

    def server(self):
        """(imap host, port, security, smtp host, port, security, keep a Sent copy)"""
        _, ih, ip, isec, sh, sp, ssec, keep = PROVIDERS[self.provider]
        if self.provider == "purelymail":
            ih, ip, sh, sp = IMAP_HOST, IMAP_PORT, SMTP_HOST, SMTP_PORT
        elif self.provider == "outlook":
            if DOMAINS.get(self.address.rsplit("@", 1)[-1]) == "outlook":
                sh = "smtp-mail.outlook.com"
        elif self.provider == "custom":
            p = self.profile
            ih, ip, isec = p["imapHost"], int(p["imapPort"]), p.get("imapSecurity") or "ssl"
            sh, sp, ssec = p["smtpHost"], int(p["smtpPort"]), p.get("smtpSecurity") or "ssl"
        return ih, ip, isec, sh, sp, ssec, keep

    def secret(self):
        return self.passwords.get(self.address, self.shared)

    def _connect(self):
        host, port, security = self.server()[:3]
        context = ssl.create_default_context()      # checks the certificate and the host name
        try:
            if security == "starttls":
                conn = imaplib.IMAP4(host, port, timeout=30)
                conn.starttls(ssl_context=context)
            else:
                conn = imaplib.IMAP4_SSL(host, port, ssl_context=context, timeout=30)
        except ssl.SSLError as error:
            raise MailError(f"{self.address}: could not make a secure connection ({error}).")
        user = self.profile.get("username") or self.address
        try:
            if (user + self.secret()).isascii():
                conn.login(user, self.secret())
            else:
                conn.authenticate("PLAIN", lambda _: plain_token(user, self.secret()))
        except imaplib.IMAP4.abort:
            raise
        except imaplib.IMAP4.error:
            raise LoginError(self.address)
        # many servers name MOVE and UIDPLUS only after sign-in; without them a delete
        # would leave the message where it was
        status, data = conn.capability()
        if status == "OK" and data and data[-1]:
            conn.capabilities = tuple(data[-1].decode("ascii", "replace").upper().split())
        self.folders = self._find_folders(conn)
        self.conn = conn

    def _find_folders(self, conn):
        """{key: server name}. Standard folders have fixed keys, the others "f:<server name>"."""
        entries = []
        for line in check(conn.list()):
            if isinstance(line, tuple):              # a name sent separately
                flags, name = re.match(rb"\((.*?)\)", line[0]).group(1), line[1]
            else:
                match = re.match(rb'\((.*?)\) (?:"(?:\\.|[^"])*"|NIL) (.*)', line or b"")
                if not match:
                    continue
                flags, name = match.groups()
                name = name.strip()
                if name.startswith(b'"') and name.endswith(b'"'):
                    name = re.sub(rb"\\(.)", rb"\1", name[1:-1])
            if b"\\noselect" not in flags.lower():
                entries.append((flags.decode(), name.decode("ascii", "replace")))
        found = {"Inbox": "INBOX"}
        for flags, name in entries:
            for label in FOLDERS[1:]:
                if "\\" + label in flags:
                    found[label] = name
        if "Archive" not in found:                   # Gmail keeps archived mail in "All Mail"
            found.update({"Archive": n for f, n in entries if "\\All" in f})
        common = {"Sent": ("Sent", "Sent Items"), "Junk": ("Junk", "Spam"), "Trash": ("Trash", "Deleted Items")}
        for label in FOLDERS[1:]:
            for _, name in entries:
                if label not in found and name in common.get(label, (label,)):
                    found[label] = name
        for flags, name in entries:
            if name.upper() != "INBOX" and name not in found.values():
                found["f:" + name] = name
        self.cache.run("INSERT OR REPLACE INTO tree VALUES(?,?)", (self.address, self.cache.pack(
            [k for k in found if k.startswith("f:")])))
        return found

    def create_folder(self, name):
        name = name.strip()
        if not name or any(c in name for c in '\r\n"*%\\'):
            raise MailError("Choose a folder name without quotes, backslashes, * or %.")

        def work(conn):
            check(conn.create(quote(encode_folder(name))))
            self.folders = self._find_folders(conn)
        self.session(work, retry=False)

    def session(self, work, retry=True):
        """Run work(conn). A dropped connection is reopened and, if safe to repeat, tried again."""
        with self.lock:
            attempts = 2 if retry else 1
            for attempt in range(attempts):
                try:
                    if self.conn is not None and time.monotonic() - self.used > IDLE_LIMIT:
                        self._abandon()         # waiting on a silently closed connection takes half a minute
                    if self.conn is None:
                        self._connect()
                    elif not retry:
                        self.conn.noop()       # find a dead connection before an unrepeatable step
                    result = work(self.conn)
                    self.used = time.monotonic()
                    return result
                except (imaplib.IMAP4.abort, OSError):
                    self.conn = None
                    if attempt == attempts - 1:
                        if not retry:
                            try:
                                self._connect()
                                return work(self.conn)
                            except (imaplib.IMAP4.abort, OSError):
                                self.conn = None
                        raise MailError(OFFLINE)
                except imaplib.IMAP4.error as error:
                    raise MailError(f"The mail server reported a problem: {error}")

    def _abandon(self):
        """Close without a goodbye, which a dead connection would never answer."""
        conn, self.conn = self.conn, None
        try:
            conn.shutdown()
        except (AttributeError, imaplib.IMAP4.error, OSError):
            pass

    def _select(self, conn, label, readonly=True):
        if label not in self.folders:
            return False
        check(conn.select(quote(self.folders[label]), readonly=readonly))
        validity = (conn.response("UIDVALIDITY")[1] or [None])[0]
        validity = validity.decode() if validity else ""
        known = self.cache.run("SELECT validity FROM folders WHERE account=? AND folder=?",
                               (self.address, label))
        if known and known[0]["validity"] != validity:
            self.cache.drop(self.address, label)          # the server renumbered this folder
        self.cache.run("INSERT INTO folders VALUES(?,?,?,0) ON CONFLICT(account,folder) "
                       "DO UPDATE SET validity=excluded.validity", (self.address, label, validity))
        return True

    def _store_headers(self, conn, label, uids):
        for start in range(0, len(uids), BATCH):
            chunk = ",".join(str(u) for u in uids[start:start + BATCH])
            data = check(conn.uid("FETCH", chunk, f"(UID FLAGS BODY.PEEK[]<0.{HEAD}>)"))
            rows = []
            for i, part in enumerate(data):
                if not isinstance(part, tuple):
                    continue
                # UID and FLAGS may come before or after the message block
                meta = part[0] + (data[i + 1] if i + 1 < len(data) and isinstance(data[i + 1], bytes) else b"")
                uid = int(re.search(rb"UID (\d+)", meta).group(1))
                msg = email.message_from_bytes(part[1], policy=policy.default)
                sender, to, subject, when, preview = summary(msg)
                about = signals(msg, self.address, self.provider, self.server()[0])
                part_html = msg.get_body(preferencelist=("html",))
                try:
                    about["html"] = part_html.get_content()[:12000] if part_html else ""
                except (LookupError, ValueError):
                    about["html"] = ""
                about["files"] = [f.get_filename() for f in msg.walk() if f.get_filename()][:20]
                if len(part[1]) < HEAD:          # the whole message: keep it, it opens without the server
                    self._keep(label, uid, part[1])
                rows.append((self.address, label, uid, b"\\Seen" in meta, b"\\Flagged" in meta, when,
                             self.cache.pack([sender, to, subject, preview, about])))
            self.cache.many("INSERT OR REPLACE INTO messages VALUES(?,?,?,?,?,?,?)", rows)

    def sync(self, label, want):
        """Make the cache match the server for the newest `want` messages of a folder."""
        def work(conn):
            if not self._select(conn, label):
                return
            # messages another program marked as deleted but has not removed yet are not shown
            server = sorted(int(u) for u in check(conn.uid("SEARCH", "UNDELETED"))[0].split())
            cached = {r["uid"] for r in self.cache.run(
                "SELECT uid FROM messages WHERE account=? AND folder=?", (self.address, label))}
            self.cache.drop(self.address, label, list(cached - set(server)))
            kept = cached & set(server)
            if kept:
                flags = []
                for line in check(conn.uid("FETCH", "1:*", "(UID FLAGS)")):
                    line = line[0] if isinstance(line, tuple) else line
                    found = re.search(rb"UID (\d+)", line or b"")
                    if found and int(found.group(1)) in kept:
                        uid = int(found.group(1))
                        flags.append((self.pending.get((label, uid, "seen"), b"\\Seen" in line),
                                      self.pending.get((label, uid, "flagged"), b"\\Flagged" in line),
                                      self.address, label, uid))
                self.cache.many("UPDATE messages SET seen=?, flagged=? "
                                "WHERE account=? AND folder=? AND uid=?", flags)
            newest = server[-want:]
            self._store_headers(conn, label, [u for u in reversed(newest) if u not in cached])
            self.cache.run("UPDATE folders SET total=? WHERE account=? AND folder=?",
                           (len(server), self.address, label))
        self.session(work)

    def search(self, label, text):
        """UIDs whose headers or body contain the text, searched on the server."""
        def work(conn):
            if not self._select(conn, label):
                return []
            conn.literal = text.encode()
            found = sorted(int(u) for u in check(conn.uid("SEARCH", "CHARSET", "UTF-8", "TEXT"))[0].split())
            found = found[-500:]
            cached = {r["uid"] for r in self.cache.run(
                "SELECT uid FROM messages WHERE account=? AND folder=?", (self.address, label))}
            self._store_headers(conn, label, [u for u in found if u not in cached])
            return found
        return self.session(work)

    def _keep(self, label, uid, raw):
        self.cache.run("INSERT OR REPLACE INTO bodies VALUES(?,?,?,?)",
                       (self.address, label, uid, self.cache.lock_up(raw)))

    def _download(self, label, uid):
        """Runs on the reader connection, which keeps its folder open between clicks."""
        def work(conn):
            if label not in self.folders:
                self.folders = self._find_folders(conn)
            for _ in range(2):
                if self.selected != (conn, label):
                    if not self._select(conn, label):
                        raise MailError("That folder no longer exists.")
                    self.selected = (conn, label)
                data = check(conn.uid("FETCH", str(uid), "(BODY.PEEK[])"))
                part = next((p for p in data if isinstance(p, tuple)), None)
                if part is not None:
                    return part[1]
                self.selected = None             # a message newer than the open folder knows
            raise MailError("That message is no longer on the server.")
        return self.session(work)

    def message(self, label, uid):
        """The full message, from the cache if it is already here."""
        row = self.cache.run("SELECT raw FROM bodies WHERE account=? AND folder=? AND uid=?",
                             (self.address, label, uid))
        if row:
            raw = self.cache.unlock(row[0]["raw"])
        else:
            raw = self.reader()._download(label, uid)
            self._keep(label, uid, raw)
        return email.message_from_bytes(raw, policy=policy.default)

    def warm(self):
        """Sign the reader in before it is needed."""
        self.reader().session(lambda conn: conn.noop())

    def download_ahead(self, label, uids):
        """Store messages before they are opened. One at a time, leaving the connection free between."""
        have = {r["uid"] for r in self.cache.run(
            "SELECT uid FROM bodies WHERE account=? AND folder=?", (self.address, label))}
        missing = [u for u in uids if u not in have]
        if not missing:
            return

        def sizes(conn):
            if not self._select(conn, label):
                return {}
            data = check(conn.uid("FETCH", ",".join(map(str, missing)), "(UID RFC822.SIZE)"))
            found = {}
            for line in data:
                line = line[0] if isinstance(line, tuple) else line or b""
                uid, size = re.search(rb"UID (\d+)", line), re.search(rb"RFC822\.SIZE (\d+)", line)
                if uid and size:
                    found[int(uid.group(1))] = int(size.group(1))
            return found
        known = self.session(sizes)
        for uid in missing:
            if known.get(uid, AHEAD_SIZE + 1) > AHEAD_SIZE:
                continue

            def one(conn, uid=uid):
                if not self._select(conn, label):
                    return None
                data = check(conn.uid("FETCH", str(uid), "(BODY.PEEK[])"))
                return next((p[1] for p in data if isinstance(p, tuple)), None)
            raw = self.session(one)
            if raw is not None:
                self._keep(label, uid, raw)

    def set_flag_later(self, label, uid, flag, on):
        """Mark it here at once and tell the server in the background."""
        column = {"Seen": "seen", "Flagged": "flagged"}[flag]
        self.pending[(label, uid, column)] = on
        self.cache.run(f"UPDATE messages SET {column}=? WHERE account=? AND folder=? AND uid=?",
                       (on, self.address, label, uid))

        def work():
            try:
                with self.lock:
                    if self.pending.get((label, uid, column)) == on:
                        self.set_flag(label, uid, flag, on)
            except Exception:
                pass                     # the next update shows what the server really has
            finally:
                self.pending.pop((label, uid, column), None)
        thread = threading.Thread(target=work, daemon=True)
        self.marking = [t for t in self.marking if t.is_alive()] + [thread]
        thread.start()

    def set_flag(self, label, uid, flag, on):
        column = {"Seen": "seen", "Flagged": "flagged"}[flag]

        def work(conn):
            if self._select(conn, label, readonly=False):
                check(conn.uid("STORE", str(uid), "+FLAGS" if on else "-FLAGS", "(\\" + flag + ")"))
        with self.lock:                          # a newer choice replaces one still waiting to be sent
            self.pending.pop((label, uid, column), None)
            self.session(work)
        self.cache.run(f"UPDATE messages SET {column}=? WHERE account=? AND folder=? AND uid=?",
                       (on, self.address, label, uid))

    @staticmethod
    def _remove(conn, uid):
        check(conn.uid("STORE", str(uid), "+FLAGS", r"(\Deleted)"))
        if "UIDPLUS" in conn.capabilities:
            check(conn.uid("EXPUNGE", str(uid)))

    def move(self, label, uid, target):
        def work(conn):
            if not self._select(conn, label, readonly=False):
                raise MailError("That folder no longer exists.")
            if target not in self.folders:
                if target.startswith("f:"):
                    raise MailError("That folder does not exist in this mailbox.")
                check(conn.create(quote(target)))
                self.folders[target] = target
            if "MOVE" in conn.capabilities:
                check(conn.uid("MOVE", str(uid), quote(self.folders[target])))
            else:
                check(conn.uid("COPY", str(uid), quote(self.folders[target])))
                self._remove(conn, uid)
        self.session(work, retry=False)
        self.cache.drop(self.address, label, [uid])

    def delete(self, label, uid):
        """Move to Deleted Items. From Deleted Items itself, delete for good."""
        if label != "Trash":
            self.move(label, uid, "Trash")
            return

        def work(conn):
            if self._select(conn, label, readonly=False):
                self._remove(conn, uid)
        self.session(work, retry=False)
        self.cache.drop(self.address, label, [uid])

    def unread(self):
        def work(conn):
            check(conn.select("INBOX", readonly=True))
            return len(check(conn.uid("SEARCH", "UNSEEN", "UNDELETED"))[0].split())
        count = self.session(work)
        reading = sum(1 for (label, _, column), on in list(self.pending.items())
                      if label == "Inbox" and column == "seen" and on)
        return max(0, count - reading)

    def send(self, msg):
        """Send, then keep a copy in Sent. Returns a warning if only the copy failed.

        Never retried by itself: a second attempt could deliver the message twice.
        """
        recipients = [a for h in ("To", "Cc", "Bcc") for _, a in split_addresses(header(msg, h))]
        host, port, security, keep = self.server()[3:]
        context = ssl.create_default_context()
        options = {"timeout": 60, "local_hostname": "[127.0.0.1]"}
        try:
            connection = (smtplib.SMTP(host, port, **options) if security == "starttls"
                          else smtplib.SMTP_SSL(host, port, context=context, **options))
            with connection as smtp:
                if security == "starttls":
                    smtp.starttls(context=context)
                try:
                    user = self.profile.get("username") or self.address
                    if (user + self.secret()).isascii():
                        smtp.login(user, self.secret())
                    else:
                        smtp.ehlo_or_helo_if_needed()
                        code, reply = smtp.docmd("AUTH", "PLAIN " + base64.b64encode(plain_token(user, self.secret())).decode())
                        if code != 235:
                            raise smtplib.SMTPAuthenticationError(code, reply)
                except smtplib.SMTPAuthenticationError:
                    raise LoginError(self.address)
                smtp.send_message(msg, self.address, recipients)
        except smtplib.SMTPRecipientsRefused as error:
            raise MailError("Not sent. The server refused: " + ", ".join(error.recipients))
        except smtplib.SMTPException as error:
            raise MailError(f"Not sent. The server answered: {error}")
        except OSError:
            raise MailError("Not sent: " + OFFLINE + " The draft is saved.")
        if not keep:                            # Gmail files sent mail by itself
            return ""
        try:
            def work(conn):
                if "Sent" not in self.folders:
                    check(conn.create("Sent"))
                    self.folders["Sent"] = "Sent"
                check(conn.append(quote(self.folders["Sent"]), r"(\Seen)", None, msg.as_bytes()))
            self.session(work, retry=False)
        except MailError as error:
            return f"The message was sent, but no copy could be saved in Sent Items. {error}"
        return ""


# ---------- everything together ----------

class Core:
    def __init__(self, app_dir=APP_DIR, data_dir=DATA_DIR, old_data_dir=None):
        self.app_dir, self.data_dir = Path(app_dir), Path(data_dir)
        if old_data_dir or Path(data_dir) == DATA_DIR:
            self._upgrade(Path(old_data_dir or OLD_DATA_DIR))
        self.passwords = Passwords(self.data_dir)
        self.cache = Cache(self.data_dir / "mail.db")
        self._move_old_drafts()
        self.settings = {**DEFAULT_SETTINGS, **read_json(self.data_dir / "settings.json", {})}
        self.profiles = read_json(self.data_dir / "profiles.json", {})
        for address in read_json(self.data_dir / "accounts.json", []):     # first version's format
            self.profiles.setdefault(address, {"added": True, "provider": "purelymail"})
        self.boxes = {}
        for address, name in student_list(self.app_dir).items():
            self._open_box(address, name, True)
        for address, profile in self.profiles.items():
            if profile.get("added") and address not in self.boxes:
                self._open_box(address, address, False)

    def _open_box(self, address, name, shared):
        profile = self.profiles.get(address, {})
        self.boxes[address] = Mailbox(address, profile.get("name") or name, self.passwords, self.cache,
                                      profile, shared)

    def _upgrade(self, old):
        """Bring passwords, added mailboxes and drafts over from the earlier app."""
        if old.exists() and not self.data_dir.exists():
            self.data_dir.mkdir(parents=True)
            for name in ("passwords.bin", "accounts.json", "cache.db", "cache.db-wal"):
                if (old / name).exists():
                    shutil.copy2(old / name, self.data_dir / name)

    def _move_old_drafts(self):
        """The first cache was not encrypted: keep its drafts, then remove the copy of it."""
        old = self.data_dir / "cache.db"
        if not old.exists():
            return
        try:
            db = sqlite3.connect(old)
            try:
                for draft_id, data, updated in db.execute("SELECT id, data, updated FROM drafts"):
                    draft = json.loads(data)
                    draft["html"] = html.escape(draft.pop("body", "")).replace("\n", "<br>")
                    draft["files"] = []
                    self.cache.run("INSERT OR IGNORE INTO drafts VALUES(?,?,?)",
                                   (draft_id, self.cache.pack(draft), updated))
            finally:
                db.close()
        except (sqlite3.Error, ValueError):
            return
        for suffix in ("", "-wal", "-shm"):
            Path(str(old) + suffix).unlink(missing_ok=True)

    def box(self, address):
        if address not in self.boxes:
            raise MailError("That mailbox is not in the list.")
        return self.boxes[address]

    def preference(self, account, name):
        """An account's own choice, or the global one when it has none."""
        own = self.boxes[account].profile.get(name) if account in self.boxes else None
        return self.settings.get(name) if own is None else own

    def chosen(self, account):
        return list(self.boxes.values()) if account == ALL else [self.box(account)]

    # accounts and settings

    def state(self):
        accounts = [{"address": b.address, "name": b.name, "added": bool(b.profile.get("added")),
                     "provider": b.provider, "photo": b.profile.get("photo", ""),
                     "signature": b.profile.get("signature", ""),
                     "signatureData": b.profile.get("signatureData", {}),
                     "disclaimer": b.profile.get("disclaimer", ""),
                     "disclaimerOn": bool(b.profile.get("disclaimerOn")),
                     "signatureNew": b.profile.get("signatureNew", True),
                     "signatureReply": b.profile.get("signatureReply", True),
                     # None and "" mean: as in the global settings
                     "notify": b.profile.get("notify"), "images": b.profile.get("images"),
                     "lang": b.profile.get("lang", ""),
                     "signedIn": bool(b.secret())} for b in self.boxes.values()]
        providers = [{"key": k, "label": v[0]} for k, v in PROVIDERS.items()]
        return {"accounts": accounts, "settings": self.settings, "providers": providers, "domains": DOMAINS,
                "signedIn": any(a["signedIn"] for a in accounts)}

    def save_settings(self, changes):
        self.settings.update({k: v for k, v in changes.items() if k in DEFAULT_SETTINGS})
        write_json(self.data_dir / "settings.json", self.settings)

    def save_profile(self, address, changes):
        box = self.box(address)
        profile = self.profiles.setdefault(address, {})
        if "name" in changes:
            profile["name"] = " ".join(changes["name"].split())
            box.name = profile["name"] or address
        if "photo" in changes:
            if changes["photo"] and not IMAGE_DATA.match(changes["photo"]):
                raise MailError("That picture could not be used.")
            profile["photo"] = changes["photo"]
        if "signature" in changes:
            profile["signature"] = clean_html(changes["signature"], remote=True)[0]
        if "signatureData" in changes:                    # what the template form was filled with
            pictures = ("logo", "photo", "photoSource")
            data = {str(k)[:30]: str(v)[:600] for k, v in dict(changes["signatureData"]).items() if k not in pictures}
            for name in pictures:
                picture = changes["signatureData"].get(name, "")
                if picture and IMAGE_DATA.match(picture) and len(picture) < 400_000:
                    data[name] = picture
            profile["signatureData"] = data
        if "disclaimer" in changes:
            profile["disclaimer"] = str(changes["disclaimer"]).strip()[:4000]
        if "disclaimerOn" in changes:
            profile["disclaimerOn"] = bool(changes["disclaimerOn"])
        for name in ("signatureNew", "signatureReply"):
            if name in changes:
                profile[name] = bool(changes[name])
        for name in ("notify", "images"):
            if name in changes:
                profile[name] = None if changes[name] is None else bool(changes[name])
        if "lang" in changes:
            profile["lang"] = str(changes["lang"])[:10]
        box.profile = profile
        write_json(self.data_dir / "profiles.json", self.profiles)

    def set_password(self, key, password):
        self.passwords.set(key, password)
        for box in self.boxes.values():
            box.disconnect()

    def add_account(self, info, password):
        """Signs in once before saving, so a wrong setting is reported while it can be fixed."""
        address = info.get("address", "").strip().lower()
        if not re.fullmatch(r"[^@\s]+@[^@\s]+\.[^@\s]+", address):
            raise MailError("That is not an email address.")
        if not address.isascii():
            raise MailError("Addresses with accented or non-Latin letters are not supported yet.")
        if address in self.boxes:
            raise MailError("That account is already in the list.")
        provider = info.get("provider") or provider_for(address)
        if not password:
            raise MailError("Enter the password for that account.")
        if provider not in PROVIDERS:
            raise MailError("Unknown provider.")
        profile = {"added": True, "provider": provider, "name": " ".join(info.get("name", "").split())}
        if provider == "gmail":
            password = password.replace(" ", "")          # Google shows app passwords in groups
        if provider == "custom":
            for key in ("imapHost", "imapPort", "imapSecurity", "smtpHost", "smtpPort", "smtpSecurity",
                        "username"):
                profile[key] = str(info.get(key, "")).strip()
            if not (server_name_ok(profile["imapHost"]) and server_name_ok(profile["smtpHost"])):
                raise MailError("Check the incoming and outgoing server names.")
            for key in ("imapPort", "smtpPort"):
                if not (profile[key].isascii() and profile[key].isdigit() and 0 < int(profile[key]) < 65536):
                    raise MailError("A port is a number between 1 and 65535.")
        box = Mailbox(address, profile["name"] or address, self.passwords, self.cache, profile)
        self.passwords.values[address] = password
        try:
            box.session(lambda conn: None)
        except MailError:
            self.passwords.values.pop(address, None)
            self.cache.run("DELETE FROM tree WHERE account=?", (address,))
            raise
        self.passwords.save()
        self.profiles[address] = profile
        write_json(self.data_dir / "profiles.json", self.profiles)
        self.boxes[address] = box

    def remove_account(self, address):
        if not self.box(address).profile.get("added"):
            raise MailError("This account comes from Student-Emails.md. Remove it from that file.")
        self.profiles.pop(address, None)
        write_json(self.data_dir / "profiles.json", self.profiles)
        (self.data_dir / "accounts.json").unlink(missing_ok=True)
        self.passwords.remove(address)
        self.cache.drop(address)
        self.cache.run("DELETE FROM tree WHERE account=?", (address,))
        self.boxes.pop(address).disconnect()

    def forget_passwords(self):
        """Also clears the cached mail, so signing out leaves nothing readable behind."""
        self.passwords.forget()
        for box in self.boxes.values():
            box.disconnect()
            self.cache.drop(box.address)

    def folders(self):
        """The extra folders of each account, as last seen on the server."""
        return {row["account"]: [{"key": k, "name": decode_folder(k[2:])} for k in self.cache.unpack(row["data"])]
                for row in self.cache.run("SELECT * FROM tree")}

    def create_folder(self, account, name):
        self.box(account).create_folder(name)

    def contacts(self):
        """Addresses seen in cached mail, for suggestions while typing."""
        found = {}
        for row in self.cache.run("SELECT meta FROM messages ORDER BY date DESC LIMIT 2000"):
            sender, to = self.cache.unpack(row["meta"])[:2]
            for name, address in split_addresses(sender) + split_addresses(to):
                found.setdefault(address.lower(), formataddr((name, address)))
        return sorted(found.values())[:500]

    # listing

    def rows(self, account, label, limit, uids=None, text=""):
        boxes = {b.address: b for b in self.chosen(account)}
        marks = ",".join("?" * len(boxes))
        found = self.cache.run(f"SELECT * FROM messages WHERE folder=? AND account IN ({marks}) "
                               "ORDER BY date DESC, uid DESC", [label, *boxes])
        rows = []
        known = self.known()
        for r in found:
            if len(rows) >= limit:
                break
            if uids is not None and (r["account"], r["uid"]) not in uids:
                continue
            sender, to, subject, preview, *about = self.cache.unpack(r["meta"])
            if text and text.lower() not in f"{sender} {to} {subject} {preview}".lower():
                continue
            found_out = self.verdict(sender, subject, preview, about[0] if about else {},
                                     known) if label not in ("Sent", "Drafts") else None
            rows.append({"level": found_out["level"] if found_out else "",
                         "spam": bool(found_out and found_out["spam"]),
                         "account": r["account"], "folder": label, "uid": r["uid"], "seen": r["seen"],
                         "flagged": r["flagged"], "date": r["date"], "sender": sender, "recipient": to,
                         "subject": subject, "preview": preview, "name": boxes[r["account"]].name})
        return rows

    def list(self, account, label, limit=100, query="", sync=True):
        errors, uids = [], set()
        offline_search = bool(query) and not sync

        def one(box):
            try:
                if query:
                    uids.update((box.address, u) for u in box.search(label, query))
                else:
                    box.sync(label, limit)
            except MailError as error:
                errors.append(error)
            except Exception as error:         # one broken mailbox must not hide the others
                errors.append(MailError(f"{box.address}: {error}"))

        boxes = self.chosen(account)
        if sync and label == "Inbox" and not query:
            one_box = one

            def one(box):
                one_box(box)
                self.filter_inbox(box)
        if sync:
            threads = [threading.Thread(target=one, args=(b,), daemon=True) for b in boxes]
            for thread in threads:
                thread.start()
            for thread in threads:
                thread.join()
        if query and sync and not errors:
            rows = self.rows(account, label, limit, uids=uids)
        else:
            rows = self.rows(account, label, limit, text=query if (offline_search or errors) else "")
        total = 0
        for box in boxes:
            found = self.cache.run("SELECT total FROM folders WHERE account=? AND folder=?",
                                   (box.address, label))
            total += found[0]["total"] if found else 0
        login = next((e.address for e in errors if isinstance(e, LoginError)), None)
        return {"rows": rows, "total": len(uids) if query and sync else total,
                "errors": sorted({str(e) for e in errors}), "login": login}

    def unread(self):
        counts = {}

        def one(box):
            try:
                counts[box.address] = box.unread()
            except Exception:                  # list() is where problems are reported
                pass
        threads = [threading.Thread(target=one, args=(b,), daemon=True) for b in self.boxes.values()]
        for thread in threads:
            thread.start()
        for thread in threads:
            thread.join()
        return counts

    def download_ahead(self, rows):
        """After a list update: fetch the newest messages in the background so a click shows them at once."""
        wanted = {}
        for row in rows[:AHEAD]:
            wanted.setdefault((row["account"], row["folder"]), []).append(row["uid"])
        threads = []
        for (account, label), uids in wanted.items():
            box = self.boxes.get(account)
            if not box or not box.ahead.acquire(blocking=False):
                continue

            def work(box=box, label=label, uids=uids):
                try:
                    box.warm()
                    box.download_ahead(label, uids)
                except Exception:
                    pass                     # only a head start: opening still works without it
                finally:
                    box.ahead.release()
            threads.append(threading.Thread(target=work, daemon=True))
            threads[-1].start()
        return threads

    # protection and filters

    def known(self):
        """{name: addresses} of people in the contacts book, so an impostor can be noticed. Set by the app."""
        return {}

    def verdict(self, sender, subject, text, about, known, html=None, files=None):
        if not self.settings["scan"]:
            about = {"spam": about.get("spam")}
        found = security.analyse(
            sender, about.get("reply", ""), subject, about.get("html", "") if html is None else html, text,
            about.get("files", []) if files is None else files, about.get("auth", "unknown"), about.get("spam"),
            known, set(self.boxes), self.settings["safe"], self.settings["blocked"])
        if not self.settings["scan"]:
            found.update(level="", reasons=[], links={})
        return found

    def action_for(self, row):
        """What the blocked list and your filter rules want done with a new message, or None."""
        address = next((a.lower() for _, a in split_addresses(row["sender"])), "")
        if security.listed(address, self.settings["blocked"]):
            return "junk"
        values = {"from": row["sender"], "to": row["recipient"], "subject": row["subject"]}
        for rule in self.settings["rules"]:
            if rule.get("text") and rule["text"].lower() in values.get(rule.get("field"), "").lower():
                return rule.get("action")
        if self.settings["junkDangerous"] and row["level"] == security.DANGER:
            return "junk"
        return None

    def filter_inbox(self, box):
        """Apply the filters to unread mail in the Inbox. Returns the uids moved away."""
        moved = set()
        if not (self.settings["blocked"] or self.settings["rules"] or self.settings["junkDangerous"]):
            return moved
        done = self.__dict__.setdefault("_filtered", set())
        for row in self.rows(box.address, "Inbox", 200):
            key = (box.address, row["uid"])
            if row["seen"] or key in done:
                continue
            action = self.action_for(row)
            try:
                if action in ("junk", "archive", "trash"):
                    self.act(box.address, "Inbox", row["uid"], "delete" if action == "trash" else action)
                    moved.add(row["uid"])
                elif action in ("flag", "read"):
                    self.act(box.address, "Inbox", row["uid"], action)
                done.add(key)
            except MailError:
                pass                              # tried again at the next check
        return moved

    def sender_list(self, which, entry, on=True):
        """Add to or remove from the blocked or trusted senders: an address or "@domain"."""
        entry = (entry or "").strip().lower()
        if which not in ("blocked", "safe") or not re.fullmatch(r"([^@\s]+)?@[^@\s]+\.[^@\s]+", entry):
            raise MailError("Enter an email address, or @ and a domain.")
        if on and which == "blocked" and entry.lstrip("@") in {a for a in self.boxes}:
            raise MailError("That is your own address.")
        lists = {name: [e for e in self.settings[name] if e != entry] for name in ("blocked", "safe")}
        if on:
            lists[which].append(entry)
        else:
            lists = {name: lists[name] if name == which else self.settings[name] for name in lists}
        self.save_settings(lists)
        self.__dict__.pop("_filtered", None)

    # one message

    def open(self, account, label, uid, remote=False):
        box = self.box(account)
        msg = box.message(label, uid)
        known = self.cache.run("SELECT seen, date FROM messages WHERE account=? AND folder=? AND uid=?",
                               (account, label, uid))
        if known and not known[0]["seen"]:
            box.set_flag_later(label, uid, "Seen", True)
        remote = bool(remote or self.preference(account, "images"))
        body, blocked = display_html(msg, remote)
        names = [n for n, _, _ in attachments(msg)]
        try:
            part_html = msg.get_body(preferencelist=("html",))
            source = part_html.get_content() if part_html else ""
        except (LookupError, ValueError):
            source = ""
        found = None
        if label not in ("Sent", "Drafts"):
            about = signals(msg, box.address, box.provider, box.server()[0])
            found = self.verdict(header(msg, "From"), header(msg, "Subject"), body_text(msg), about,
                                 self.known(), source, names)
        return {
            "security": found,
            "remote": remote,
            "from": header(msg, "From"), "to": header(msg, "To"), "cc": header(msg, "Cc"),
            "subject": header(msg, "Subject") or "(no subject)", "html": body, "blocked": blocked,
            "date": known[0]["date"] if known else 0,
            "attachments": [{"index": i, "name": n, "size": len(d)}
                            for i, (n, d, _) in enumerate(attachments(msg))],
        }

    def attachment(self, account, label, uid, index):
        name, data, _ = attachments(self.box(account).message(label, uid))[index]
        return name, data

    def act(self, account, label, uid, action, target=None):
        box = self.box(account)
        if action == "delete":
            box.delete(label, uid)
        elif action in ("archive", "junk", "move"):
            folder = {"archive": "Archive", "junk": "Junk"}.get(action, target)
            if not folder:
                raise MailError("Choose a folder.")
            if folder != label:
                box.move(label, uid, folder)
        elif action in ("read", "unread"):
            box.set_flag(label, uid, "Seen", action == "read")
        elif action in ("flag", "unflag"):
            box.set_flag(label, uid, "Flagged", action == "flag")
        else:
            raise MailError("Unknown action.")

    # drafts and sending

    def compose(self, mode, account, label=None, uid=None):
        """A new draft: blank, or prefilled as a reply or forward, with the account's signature."""
        box = self.box(account)
        signature = box.profile.get("signature", "")
        draft = {"id": uuid.uuid4().hex, "account": box.address, "to": "", "cc": "", "bcc": "",
                 "subject": "", "html": "<div><br></div>", "files": [], "extra": {}, "importance": False}
        if signature and box.profile.get("signatureNew" if mode == "new" else "signatureReply", True):
            draft["html"] += f'<div><br></div><div id="dona-signature">{signature}</div>'
        notice = box.profile.get("disclaimer", "")
        draft["notice"] = notice_html(notice) if notice else ""
        if notice and box.profile.get("disclaimerOn"):
            draft["html"] += draft["notice"]
        if mode == "new":
            return draft
        msg = box.message(label, uid)
        subject = header(msg, "Subject")
        about = [("From", header(msg, "From")), ("Sent", header(msg, "Date")), ("To", header(msg, "To")),
                 ("Subject", subject)]
        head = "".join(f"<b>{k}:</b> {html.escape(v)}<br>" for k, v in about if v)
        original = display_html(msg, remote=False, styles=False)[0]
        draft["html"] += f"<div><br></div><hr><div>{head}</div><div><br></div><div>{original}</div>"
        if mode == "forward":
            draft["subject"] = subject if subject.lower().startswith("fwd:") else "Fwd: " + subject
            for name, data, kind in attachments(msg):
                draft["files"].append(self._keep_file(draft["id"], name, data, kind))
            return draft
        draft["subject"] = subject if subject.lower().startswith("re:") else "Re: " + subject
        source = "To" if label in ("Sent", "Drafts") else ("Reply-To" if header(msg, "Reply-To") else "From")
        to = split_addresses(header(msg, source))
        draft["to"] = ", ".join(formataddr(p) for p in to)
        if mode == "replyall":
            seen = {a.lower() for _, a in to} | {box.address}
            cc = []
            for name, address in split_addresses(header(msg, "To")) + split_addresses(header(msg, "Cc")):
                if address.lower() not in seen:
                    seen.add(address.lower())
                    cc.append(formataddr((name, address)))
            draft["cc"] = ", ".join(cc)
        if header(msg, "Message-ID"):
            draft["extra"] = {"In-Reply-To": header(msg, "Message-ID"),
                              "References": f"{header(msg, 'References')} {header(msg, 'Message-ID')}".strip()}
        return draft

    def clean_draft(self, source):
        """Pasted HTML made safe for the editor, keeping the marks on the signature and the notice."""
        marks = ("dona-signature", "dona-notice")
        for mark in marks:
            source = source.replace(f'id="{mark}"', f'title="{mark}"')
        result = clean_html(source, remote=True)[0]
        for mark in marks:
            result = result.replace(f'title="{mark}"', f'id="{mark}"')
        return result

    def _keep_file(self, draft_id, name, data, kind):
        """Copy an attachment into the draft, so moving the original later does not break it."""
        if not re.fullmatch(r"[0-9a-f]{32}", draft_id):
            raise MailError("Bad draft.")
        folder = self.data_dir / "draft_files" / draft_id / uuid.uuid4().hex
        folder.mkdir(parents=True, exist_ok=True)
        path = folder / safe_name(name)
        path.write_bytes(self.cache.lock_up(data))
        return {"name": path.name, "path": str(path), "size": len(data), "type": kind}

    def add_file(self, draft_id, source):
        source = Path(source)
        kind = mimetypes.guess_type(source.name)[0] or "application/octet-stream"
        try:
            return self._keep_file(draft_id, source.name, source.read_bytes(), kind)
        except OSError as error:
            raise MailError(f"Could not read {source.name}: {error}")

    def save_draft(self, draft):
        self.cache.run("INSERT OR REPLACE INTO drafts VALUES(?,?,?)",
                       (draft["id"], self.cache.pack(draft), time.time()))

    def drafts(self, account=ALL):
        found = [dict(self.cache.unpack(r["data"]), updated=r["updated"])
                 for r in self.cache.run("SELECT * FROM drafts ORDER BY updated DESC")]
        for draft in found:
            draft["preview"] = html_to_text(draft["html"])[:160]
        return [d for d in found if account == ALL or d["account"] == account]

    def discard_draft(self, draft_id):
        self.cache.run("DELETE FROM drafts WHERE id=?", (draft_id,))
        if re.fullmatch(r"[0-9a-f]{32}", draft_id):
            shutil.rmtree(self.data_dir / "draft_files" / draft_id, ignore_errors=True)

    def send(self, draft):
        self.save_draft(draft)                 # nothing typed is lost if sending fails
        box = self.box(draft["account"])
        people = [p for k in ("to", "cc", "bcc") for p in split_addresses(draft[k])]
        if not people or any("@" not in a for _, a in people):
            raise MailError("Enter a valid email address in To, Cc or Bcc.")
        try:
            msg = EmailMessage()
            msg["From"] = formataddr((box.name, box.address))
            for name in ("To", "Cc", "Bcc"):
                value = draft[name.lower()].strip().replace(";", ",").strip(", ")
                if value:
                    msg[name] = value
            msg["Subject"] = draft["subject"]
            msg["Date"] = formatdate(localtime=True)
            msg["Message-ID"] = make_msgid(domain=box.address.split("@")[1])
            for name, value in draft.get("extra", {}).items():
                if name in ("In-Reply-To", "References"):
                    msg[name] = " ".join(value.split())
            if draft.get("importance"):
                msg["Importance"], msg["X-Priority"] = "High", "1"
            body = clean_html(draft["html"], remote=True)[0]
            images = []

            def inline(match):
                cid = make_msgid(domain=box.address.split("@")[1])
                images.append((match.group(1), base64.b64decode(match.group(2)), cid))
                return f'src="cid:{cid[1:-1]}"'
            body = re.sub(r'src="data:image/([a-z]+);base64,([^"]+)"', inline, body)
            msg.set_content(html_to_text(body) + "\n")
            msg.add_alternative('<html><body style="font-family:Segoe UI,Arial,sans-serif;font-size:11pt">'
                                f"{body}</body></html>", subtype="html")
            for sub, data, cid in images:          # pictures travel inside the message
                msg.get_payload()[1].add_related(data, "image", sub, cid=cid)
            for file in draft["files"]:
                main, sub = file["type"].split("/", 1)
                if main in ("message", "multipart"):
                    main, sub = "application", "octet-stream"
                msg.add_attachment(self.cache.unlock(Path(file["path"]).read_bytes()), maintype=main, subtype=sub,
                                   filename=file["name"])
        except (ValueError, OSError) as error:
            raise MailError(f"Not sent: {error}")
        warning = box.send(msg)
        self.discard_draft(draft["id"])
        return warning
