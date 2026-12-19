"""Two-way calendar (CalDAV) and contacts (CardDAV) sync, so a phone shows the same data.

What syncs: the events of each account that is switched on. One of those accounts can also carry
the contacts and the "This PC" events. It signs in with the mailbox password, over HTTPS only.

Rules that protect data: a change made on both sides keeps both copies; only the details Dona Mail
knows are rewritten, so photos, extra phone numbers and alarms set on the phone stay; and a run
that would delete many items stops and asks first.
"""
import base64
import hashlib
import json
import re
import threading
import time
import urllib.error
import urllib.request
import uuid
import winreg
import xml.etree.ElementTree as ET
from datetime import datetime, timedelta, timezone
from urllib.parse import unquote, urljoin, urlsplit
from xml.sax.saxutils import escape as xml_escape

from donamail import pim
from donamail.core import MailError, read_json, write_json

SERVERS = {      # provider: (calendars, contacts)
    "purelymail": ("https://purelymail.com", "https://purelymail.com"),
    "icloud": ("https://caldav.icloud.com", "https://contacts.icloud.com"),
    "yahoo": ("https://caldav.calendar.yahoo.com", "https://carddav.address.yahoo.com"),
}
UNSUPPORTED = {"gmail": "Google only allows this with Google sign-in, which is not built yet.",
               "outlook": "Microsoft offers no standard calendar or contact sync (CalDAV or CardDAV).",
               "hostinger": "Hostinger Mail offers no calendar server. Enter one below if you have it."}
INTERVAL = 5 * 60
BATCH = 50
BIG_DELETE = 10
LOCAL = ("127.0.0.1", "localhost")
NS = {"d": "DAV:", "c": "urn:ietf:params:xml:ns:caldav", "a": "urn:ietf:params:xml:ns:carddav"}
XMLNS = 'xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav" xmlns:a="urn:ietf:params:xml:ns:carddav"'
FIELDS = {"events": ("title", "location", "notes", "link", "start", "end", "allDay", "repeat", "interval",
                     "until", "attendees", "reminder", "type", "reference"),
          "contacts": ("name", "emails", "phone", "company", "address", "notes", "birthday")}
KIND = {"events": ("calendar", ".ics", "text/calendar; charset=utf-8", "c:calendar-multiget", "c:calendar-data"),
        "contacts": ("addressbook", ".vcf", "text/vcard; charset=utf-8", "a:addressbook-multiget", "a:address-data")}


class Paused(MailError):
    pass


# ---------- the server ----------

class _NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None


_OPENER = urllib.request.build_opener(_NoRedirect)


def _family(host):
    return ".".join((host or "").split(".")[-2:])


class Client:
    def __init__(self, base, user, password):
        self.base = base.rstrip("/") + "/"
        parts = urlsplit(self.base)
        if parts.scheme != "https" and parts.hostname not in LOCAL:
            raise MailError("The calendar server address must start with https://")
        self.host, self.scheme = parts.hostname, parts.scheme
        self.auth = "Basic " + base64.b64encode(f"{user}:{password}".encode()).decode()

    def _safe(self, url):
        """The password goes only to the chosen server, or a sister host of the same domain."""
        parts = urlsplit(url)
        same = parts.hostname == self.host or (_family(parts.hostname) == _family(self.host)
                                              and self.host not in LOCAL)
        if parts.scheme != self.scheme or not same:
            raise MailError(f"The calendar server sent Dona Mail to another address ({parts.hostname}).")
        return url

    def request(self, method, url, body=None, headers=None, ok=(200, 201, 204, 207)):
        for _ in range(5):
            url = self._safe(urljoin(self.base, url))
            request = urllib.request.Request(url, data=body.encode() if body else None, method=method,
                                             headers={"Authorization": self.auth, "User-Agent": "DonaMail",
                                                      **(headers or {})})
            try:
                with _OPENER.open(request, timeout=30) as reply:
                    status, found, data = reply.status, reply.headers, reply.read(30_000_000)
            except urllib.error.HTTPError as error:
                status, found, data = error.code, error.headers, b""
            except (urllib.error.URLError, OSError):
                raise MailError("Could not reach the calendar server. Check the internet connection.")
            if status in (301, 302, 307, 308) and found.get("Location"):
                url = urljoin(url, found["Location"])
                continue
            if status == 401:
                raise MailError("The calendar server refused the password. With two-step sign-in, "
                                "use an app password.")
            if status not in ok:
                raise MailError(f"The calendar server answered {status} to {method}.")
            return status, found, data, url
        raise MailError("The calendar server keeps redirecting.")

    def xml(self, method, url, body, depth="0"):
        _, _, data, final = self.request(method, url, f'<?xml version="1.0" encoding="utf-8"?>{body}',
                                         {"Content-Type": "application/xml; charset=utf-8", "Depth": depth},
                                         ok=(207,))
        if b"<!DOCTYPE" in data or b"<!ENTITY" in data:
            raise MailError("The calendar server sent an unsafe reply.")
        try:
            root = ET.fromstring(data)
        except ET.ParseError:
            raise MailError("The calendar server sent a reply that cannot be read.")
        found = []
        for response in root.findall("d:response", NS):
            href = response.findtext("d:href", "", NS).strip()
            props = [p for s in response.findall("d:propstat", NS) if " 200 " in f"{s.findtext('d:status', '', NS)} "
                     for p in s.findall("d:prop", NS)]
            found.append((urljoin(final, href), props))
        return found

    @staticmethod
    def prop(props, path):
        for block in props:
            node = block.find(path, NS)
            if node is not None:
                return node
        return None

    def href(self, url, path):
        for _, props in self.xml("PROPFIND", url,
                                 f"<d:propfind {XMLNS}><d:prop><{path}/></d:prop></d:propfind>"):
            node = self.prop(props, path)
            if node is not None and node.findtext("d:href", "", NS):
                return urljoin(url, node.findtext("d:href", "", NS).strip())
        return None

    def collection(self, kind):
        """The calendar or address book to use, made if the account has none."""
        noun = KIND[kind][0]
        dav = "caldav" if kind == "events" else "carddav"
        try:
            principal = self.href(urljoin(self.base, f"/.well-known/{dav}"), "d:current-user-principal")
        except MailError as error:
            if "password" in str(error):
                raise
            principal = None
        principal = principal or self.href(self.base, "d:current-user-principal")
        if not principal:
            raise MailError("That server has no calendar or contacts service at this address.")
        home_prop = "c:calendar-home-set" if kind == "events" else "a:addressbook-home-set"
        home = self.href(principal, home_prop)
        if not home:
            raise MailError(f"That account has no {noun} on the server.")
        home = home.rstrip("/") + "/"
        tag = "c:calendar" if kind == "events" else "a:addressbook"
        found = []
        query = (f"<d:propfind {XMLNS}><d:prop><d:resourcetype/><d:current-user-privilege-set/>"
                 "<c:supported-calendar-component-set/></d:prop></d:propfind>")
        for url, props in self.xml("PROPFIND", home, query, "1"):
            types = self.prop(props, "d:resourcetype")
            if types is None or types.find(tag, NS) is None:
                continue
            parts = self.prop(props, "c:supported-calendar-component-set")
            if kind == "events" and parts is not None and \
                    "VEVENT" not in [c.get("name") for c in parts.findall("c:comp", NS)]:
                continue
            rights = self.prop(props, "d:current-user-privilege-set")
            if rights is not None and not any(rights.find(f"d:privilege/d:{r}", NS) is not None
                                              for r in ("write", "all", "write-content", "bind")):
                continue
            found.append(url.rstrip("/") + "/")
        if found:
            return min(found, key=lambda u: ("default" not in u.lower(), len(u), u))
        url = f"{home}donamail-{noun}/"
        if kind == "events":
            self.request("MKCALENDAR", url, f"<c:mkcalendar {XMLNS}><d:set><d:prop>"
                         "<d:displayname>Dona Mail</d:displayname></d:prop></d:set></c:mkcalendar>",
                         {"Content-Type": "application/xml"})
        else:
            self.request("MKCOL", url, f"<d:mkcol {XMLNS}><d:set><d:prop><d:resourcetype><d:collection/>"
                         "<a:addressbook/></d:resourcetype><d:displayname>Dona Mail</d:displayname>"
                         "</d:prop></d:set></d:mkcol>", {"Content-Type": "application/xml"})
        return url

    def listing(self, collection):
        """{path: etag} of everything in a collection."""
        found = {}
        query = f"<d:propfind {XMLNS}><d:prop><d:getetag/><d:resourcetype/></d:prop></d:propfind>"
        for url, props in self.xml("PROPFIND", collection, query, "1"):
            etag = self.prop(props, "d:getetag")
            types = self.prop(props, "d:resourcetype")
            if etag is not None and etag.text and (types is None or types.find("d:collection", NS) is None):
                found[_path(url)] = etag.text.strip()
        return found

    def fetch(self, collection, kind, paths):
        """{path: (etag, text)}"""
        _, _, _, report, data = KIND[kind]
        found = {}
        for start in range(0, len(paths), BATCH):
            hrefs = "".join(f"<d:href>{xml_escape(p)}</d:href>" for p in paths[start:start + BATCH])
            body = f"<{report} {XMLNS}><d:prop><d:getetag/><{data}/></d:prop>{hrefs}</{report}>"
            for url, props in self.xml("REPORT", collection, body, "1"):
                text, etag = self.prop(props, data), self.prop(props, "d:getetag")
                if text is not None and text.text:
                    found[_path(url)] = ((etag.text or "").strip() if etag is not None else "", text.text)
        return found


def _path(url):
    """The server may write the same address encoded or not, with or without the host."""
    return urllib.request.quote(unquote(urlsplit(url).path), safe="/@:._-~")


# ---------- the text of one item ----------

def local_zone():
    """The IANA name of this PC's time zone, or None."""
    try:
        with winreg.OpenKey(winreg.HKEY_LOCAL_MACHINE,
                            r"SYSTEM\CurrentControlSet\Control\TimeZoneInformation") as key:
            name = winreg.QueryValueEx(key, "TimeZoneKeyName")[0]
    except OSError:
        return None
    return pim.WINDOWS_ZONES.get(name.strip("\0 ").lower())


def logical_lines(text):
    return [line for line in re.sub(r"\r?\n[ \t]", "", text).splitlines() if line]


def prop_name(line):
    return re.split(r"[;:]", line, maxsplit=1)[0].rsplit(".", 1)[-1].upper()


def _master(lines):
    """(first, after last) line inside the main VEVENT: the one that is not a single changed day."""
    start = None
    for i, line in enumerate(lines):
        upper = line.upper()
        if upper == "BEGIN:VEVENT":
            start = i + 1
        elif upper == "END:VEVENT" and start is not None:
            if not any(prop_name(l) == "RECURRENCE-ID" for l in lines[start:i]):
                return start, i
            start = None
    return None


def _split_alarms(lines):
    own, alarms, depth = [], [], 0
    for line in lines:
        upper = line.upper()
        depth += upper.startswith("BEGIN:")
        (alarms if depth else own).append(line)
        depth -= upper.startswith("END:")
    return own, alarms


def _alarm_minutes(alarms):
    for line in alarms:
        if prop_name(line) == "TRIGGER":
            value = line.split(":", 1)[1].strip()
            found = re.fullmatch(r"-?P(?:(\d+)W)?(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?(?:\d+S)?)?", value)
            if found:
                w, d, h, m = (int(v or 0) for v in found.groups())
                return (w * 7 * 1440 + d * 1440 + h * 60 + m) if value.startswith("-") else 0
    return None


def parse(kind, raw):
    """The fields Dona Mail knows, as the book would store them; None if this is not such an item."""
    try:
        if kind == "contacts":
            cards = pim.read_vcards(raw)
            if not cards:
                return None
            item = pim.Book._contact({**cards[0], "id": ""})
            item["uid"] = next((pim.unescape(l.split(":", 1)[1]).strip() for l in logical_lines(raw)
                                if prop_name(l) == "UID"), "")
            return item
        lines = logical_lines(raw)
        span = _master(lines)
        if not span:
            return None
        own, alarms = _split_alarms(lines[span[0]:span[1]])
        event = pim.read_ics("\r\n".join(["BEGIN:VCALENDAR", "BEGIN:VEVENT", *own, "END:VEVENT",
                                          "END:VCALENDAR"]))[0]
        extra = {prop_name(l): pim.unescape(l.split(":", 1)[1]) for l in own if l.upper().startswith("X-DONAMAIL-")}
        event["type"] = extra.get("X-DONAMAIL-TYPE") or "appointment"
        event["reference"] = extra.get("X-DONAMAIL-REFERENCE", "")
        event["reminder"] = _alarm_minutes(alarms)
        if not re.match(r"https?://", event["link"], re.I):
            event["link"] = ""
        if event["end"] < event["start"]:
            event["end"] = event["start"]
        item = pim.Book._event({**event, "id": ""})
        item["cancelled"] = event["cancelled"]
        return item
    except (MailError, ValueError, IndexError, OverflowError):
        return None


def _field_lines(kind, field, item):
    """(property names the field owns, the lines that hold it now)"""
    esc = pim.escape
    value = item.get(field)
    simple = {"title": "SUMMARY", "location": "LOCATION", "notes": "DESCRIPTION" if kind == "events" else "NOTE",
              "reference": "X-DONAMAIL-REFERENCE", "type": "X-DONAMAIL-TYPE", "company": "ORG",
              "birthday": "BDAY"}
    if field in simple:
        return (simple[field],), [f"{simple[field]}:{esc(value)}"] if value else []
    if field == "link":
        return ("URL",), [f"URL:{value}"] if value else []
    if field == "name":
        first, _, last = value.rpartition(" ")
        return ("FN", "N"), [f"FN:{esc(value)}", f"N:{esc(last)};{esc(first)};;;"]
    if field == "emails":
        return ("EMAIL",), [f"EMAIL;TYPE=INTERNET:{esc(e)}" for e in value]
    if field == "phone":
        return ("TEL",), [f"TEL;TYPE=CELL:{esc(value)}"] if value else []
    if field == "address":
        return ("ADR",), [f"ADR:;;{esc(value)};;;;"] if value else []
    if field == "attendees":
        found = [m.group(0) for p in value.split(",") if (m := re.search(r"[^\s<>,;]+@[^\s<>,;]+", p))]
        return ("ATTENDEE",), [f"ATTENDEE;RSVP=TRUE:mailto:{a}" for a in found]
    start, end = pim.parse_time(item["start"]), pim.parse_time(item["end"])
    repeating = item["repeat"] != "none"
    utc = lambda m: m.astimezone(timezone.utc).strftime("%Y%m%dT%H%M%SZ")
    if field == "start":                       # start, end and all day are written together
        names = ("DTSTART", "DTEND", "DURATION")
        if item["allDay"]:
            return names, [f"DTSTART;VALUE=DATE:{start:%Y%m%d}", f"DTEND;VALUE=DATE:{end + timedelta(days=1):%Y%m%d}"]
        if not repeating:
            return names, [f"DTSTART:{utc(start)}", f"DTEND:{utc(end)}"]
        # a repeating event keeps its clock time through summer and winter time
        zone = local_zone()
        head = f";TZID={zone}" if zone else ""
        return names, [f"DTSTART{head}:{start:%Y%m%dT%H%M%S}", f"DTEND{head}:{end:%Y%m%dT%H%M%S}"]
    if field == "repeat":
        if not repeating:
            return ("RRULE",), []
        rule = f"RRULE:FREQ={item['repeat'].upper()};INTERVAL={item['interval']}"
        if item["until"]:
            day = item["until"].replace("-", "")
            rule += f";UNTIL={day}" if item["allDay"] else f";UNTIL={day}T235959Z"
        return ("RRULE",), [rule]
    raise KeyError(field)


# fields that are written by one of these
TOGETHER = {"end": "start", "allDay": "start", "interval": "repeat", "until": "repeat"}


def compose(kind, item, uid, raw=None):
    """The text to upload: the server's copy with only the changed details rewritten."""
    old = parse(kind, raw) if raw else None
    if old is None:
        raw = None
    if raw:
        lines = logical_lines(raw)
    elif kind == "events":
        lines = ["BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:-//Dona Mail//EN", "BEGIN:VEVENT", f"UID:{uid}",
                 "END:VEVENT", "END:VCALENDAR"]
    else:
        lines = ["BEGIN:VCARD", "VERSION:3.0", f"UID:{uid}", "END:VCARD"]
    if kind == "events":
        first, after = _master(lines)
    else:
        first, after = 1, len(lines) - 1
    own, alarms = _split_alarms(lines[first:after])

    changed = [f for f in FIELDS[kind] if old is None or old.get(f) != item.get(f)]
    for field in dict.fromkeys(TOGETHER.get(f, f) for f in changed):
        if field == "reminder":
            alarms = [] if item["reminder"] is None else [
                "BEGIN:VALARM", "ACTION:DISPLAY", f"DESCRIPTION:{pim.escape(item['title'])}",
                f"TRIGGER:-PT{item['reminder']}M", "END:VALARM"]
            continue
        names, fresh = _field_lines(kind, field, item)
        if field == "phone" and old:          # only the first number is shown, so only that one changes
            position = next((i for i, l in enumerate(own) if prop_name(l) == "TEL"), len(own))
            own[position:position + 1] = fresh
            continue
        if field == "address" and old:
            position = next((i for i, l in enumerate(own) if prop_name(l) == "ADR"), len(own))
            own[position:position + 1] = fresh
            continue
        own = [l for l in own if prop_name(l) not in names] + fresh
    if kind == "events":
        own = [l for l in own if prop_name(l) != "DTSTAMP"]
        own.insert(0, f"DTSTAMP:{datetime.now(timezone.utc):%Y%m%dT%H%M%SZ}")
    lines[first:after] = own + alarms
    return "\r\n".join(pim.fold(l) for l in lines) + "\r\n"


def digest(kind, item):
    return hashlib.sha256(json.dumps([item.get(f) for f in FIELDS[kind]]).encode()).hexdigest()


# ---------- keeping both sides the same ----------

class Syncer:
    def __init__(self, engine, book, notify=None):
        """notify(dict) tells the screen that something changed."""
        self.core, self.book = engine, book
        self.notify = notify or (lambda event: None)
        self.file = engine.data_dir / "dav.json"
        self.config = {"accounts": [], "primary": "", "urls": {}, "status": {}, **read_json(self.file, {})}
        self.cache = engine.cache
        self.cache.run("CREATE TABLE IF NOT EXISTS dav(account TEXT, kind TEXT, href TEXT, item TEXT, "
                       "etag TEXT, data BLOB, PRIMARY KEY(account, kind, href))")
        self.lock = threading.RLock()
        self.wake = threading.Event()
        self.stopping = threading.Event()
        self.thread = None

    def save(self):
        write_json(self.file, self.config)

    def state(self):
        rows = []
        for address, box in self.core.boxes.items():
            custom = self.config["urls"].get(address, "")
            rows.append({"address": address, "name": box.name, "on": address in self.config["accounts"],
                         "url": custom, "server": custom or SERVERS.get(box.provider, ("",))[0],
                         "why": "" if custom or box.provider in SERVERS else
                         UNSUPPORTED.get(box.provider, "Enter the address of your calendar server below."),
                         "status": self.config["status"].get(address)})
        return {"accounts": rows, "primary": self.config["primary"]}

    def configure(self, accounts, primary, urls):
        urls = {a: u.strip() for a, u in urls.items() if a in self.core.boxes and u.strip()}
        for url in urls.values():
            Client(url, "", "")                                  # refuses an unsafe address
        accounts = [a for a in accounts if a in self.core.boxes
                    and (a in urls or self.core.boxes[a].provider in SERVERS)]
        primary = primary if primary in accounts else ""
        with self.lock:
            before = self.config
            for address in set(before["accounts"]) | set(accounts):
                changed = ((address in before["accounts"]) != (address in accounts)
                           or (address == before["primary"]) != (address == primary)
                           or before["urls"].get(address, "") != urls.get(address, ""))
                if changed:
                    # forgotten, not deleted: the next run pairs items up again
                    self.cache.run("DELETE FROM dav WHERE account=?", (address,))
                    before["status"].pop(address, None)
            self.config.update(accounts=accounts, primary=primary, urls=urls)
            self.save()
        self.poke()

    # ---------- when ----------

    def start(self):
        if not self.thread:
            self.thread = threading.Thread(target=self._loop, daemon=True)
            self.thread.start()

    def poke(self):
        """Something changed here: sync soon."""
        self.wake.set()

    def stop(self):
        self.stopping.set()
        self.wake.set()

    def _loop(self):
        while not self.stopping.is_set():
            try:
                self.run()
            except Exception:
                pass                                   # run() records its own errors
            self.wake.wait(INTERVAL)
            self.wake.clear()
            self.stopping.wait(2)                      # several quick edits go up together

    def run(self, allow_delete=False):
        changed = 0
        with self.lock:
            for address in list(self.config["accounts"]):
                box = self.core.boxes.get(address)
                if self.stopping.is_set() or box is None or not box.secret():
                    continue
                status = {"at": time.time(), "error": "", "paused": False, "up": 0, "down": 0}
                try:
                    kinds = ["events"] + (["contacts"] if address == self.config["primary"] else [])
                    for kind in kinds:
                        custom = self.config["urls"].get(address)
                        base = custom or SERVERS[box.provider][kind == "contacts"]
                        client = Client(base, box.profile.get("username") or address, box.secret())
                        self._one(client, address, kind, status, allow_delete)
                except Paused as error:
                    status.update(error=str(error), paused=True)
                except MailError as error:
                    status["error"] = str(error)
                except Exception as error:
                    status["error"] = f"Sync failed: {error}"
                changed += status["down"]
                self.config["status"][address] = status
            self.save()
        if changed:
            self.notify({"type": "sync"})
        return self.state()

    # ---------- one calendar or address book ----------

    def _local(self, address, kind):
        if kind == "contacts":
            return {c["id"]: c for c in self.book.contacts()}
        primary = address == self.config["primary"]
        return {e["id"]: e for e in self.book._all("events")
                if e["account"] == address or (primary and not e["account"])}

    def _remember(self, address, kind, href, item_id, etag, raw, mark):
        self.cache.run("INSERT OR REPLACE INTO dav VALUES(?,?,?,?,?,?)",
                       (address, kind, href, item_id, etag, self.cache.pack({"raw": raw, "hash": mark})))

    def _forget(self, address, kind, href):
        self.cache.run("DELETE FROM dav WHERE account=? AND kind=? AND href=?", (address, kind, href))

    def _save_local(self, kind, address, remote, old=None):
        """Put the server's version into the book, keeping what only this PC knows."""
        values = {k: v for k, v in remote.items() if k not in ("id", "account", "cancelled", "uid")}
        if kind == "contacts":
            return self.book.save_contact({**values, "id": old["id"] if old else ""})
        keep = {"id": old["id"], "account": old["account"], "uid": old["uid"] or remote["uid"]} if old else \
               {"id": "", "account": address, "uid": remote["uid"]}
        return self.book.save_event({**values, **keep})

    def _delete_local(self, kind, item_id):
        (self.book.delete_event if kind == "events" else self.book.delete_contact)(item_id)

    def _upload(self, client, address, kind, collection, href, item, old_raw=None, etag=None):
        _, suffix, mime, _, _ = KIND[kind]
        uid = item.get("uid") or f"{item['id']}@donamail"
        headers = {"Content-Type": mime}
        headers.update({"If-Match": etag} if etag else {} if href else {"If-None-Match": "*"})
        if not href:
            href = _path(f"{collection}{uuid.uuid4().hex}{suffix}")
        text = compose(kind, item, uid, old_raw)
        status, reply, _, _ = client.request("PUT", urljoin(collection, href), text, headers,
                                             ok=(200, 201, 204, 412))
        if status == 412:                      # changed on the server this very moment: next run
            self.poke()
            return
        stored = client.fetch(collection, kind, [href]).get(href)
        new_etag, raw = stored if stored else (reply.get("ETag", ""), text)
        self._remember(address, kind, href, item["id"], new_etag, raw, digest(kind, item))

    def _one(self, client, address, kind, status, allow_delete):
        collection = client.collection(kind)
        remote = client.listing(collection)
        local = self._local(address, kind)
        rows = {r["href"]: (r["item"], r["etag"], self.cache.unpack(r["data"])) for r in self.cache.run(
            "SELECT * FROM dav WHERE account=? AND kind=?", (address, kind))}

        gone_here, gone_there = [], []
        for href, (item_id, etag, saved) in rows.items():
            item = local.get(item_id)
            if item is None and remote.get(href) == etag:
                gone_here.append(href)
            elif item is not None and href not in remote and digest(kind, item) == saved["hash"]:
                gone_there.append(href)
        removals = len(gone_here) + len(gone_there)
        if not allow_delete and ((removals >= BIG_DELETE and removals * 2 > len(rows))
                                 or (not remote and len(rows) >= 5 and gone_there)):
            raise Paused(f"Sync is paused: it would delete {removals} {'events' if kind == 'events' else 'contacts'}. "
                         "Press “Delete them” only if you removed them on purpose.")

        wanted = [h for h, etag in remote.items() if h not in rows or rows[h][1] != etag]
        fetched = client.fetch(collection, kind, wanted)

        for href, (item_id, etag, saved) in rows.items():
            item = local.get(item_id)
            there = remote.get(href)
            edited = item is not None and digest(kind, item) != saved["hash"]
            if there is None:
                if item is not None and not edited:
                    self._delete_local(kind, item_id)
                    status["down"] += 1
                    local.pop(item_id)
                self._forget(address, kind, href)          # an edited one is uploaded again below
                continue
            if there != etag:
                got = fetched.get(href)
                theirs = parse(kind, got[1]) if got else None
                if theirs is None:
                    continue
                if theirs.get("cancelled"):
                    theirs = None
                if theirs and edited and digest(kind, theirs) != digest(kind, item):
                    self._keep_copy(kind, item)            # both changed: nothing is thrown away
                    local = {**local, **self._local(address, kind)}
                if theirs:
                    current = self._local(address, kind).get(item_id)
                    stored = self._save_local(kind, address, theirs, current)
                    local.pop(item_id, None)
                    self._remember(address, kind, href, stored["id"], got[0], got[1], digest(kind, stored))
                    status["down"] += 1
                continue
            if item is None:                               # deleted here
                client.request("DELETE", urljoin(collection, href), headers={"If-Match": etag} if etag else None,
                               ok=(200, 204, 404, 412))
                self._forget(address, kind, href)
                status["up"] += 1
            elif edited:
                self._upload(client, address, kind, collection, href, item, saved["raw"], etag)
                status["up"] += 1

        # new on the server
        paired = {r["item"] for r in self.cache.run("SELECT item FROM dav WHERE kind=?", (kind,))}
        spare = {i: v for i, v in self._local(address, kind).items() if i not in paired}
        for href in remote:
            if href in rows or href not in fetched:
                continue
            etag, raw = fetched[href]
            theirs = parse(kind, raw)
            if theirs is None or theirs.get("cancelled"):
                continue
            twin = next((i for i, v in spare.items() if self._same(kind, v, theirs)), None)
            if twin is None:
                stored = self._save_local(kind, address, theirs)
                status["down"] += 1
            else:
                mine = spare.pop(twin)
                if digest(kind, mine) != digest(kind, theirs):
                    self._keep_copy(kind, mine)
                    stored = self._save_local(kind, address, theirs, mine)
                    status["down"] += 1
                else:
                    stored = mine
            self._remember(address, kind, href, stored["id"], etag, raw, digest(kind, stored))

        # new here
        paired = {r["item"] for r in self.cache.run("SELECT item FROM dav WHERE kind=?", (kind,))}
        for item_id, item in self._local(address, kind).items():
            if item_id not in paired:
                self._upload(client, address, kind, collection, None, item)
                status["up"] += 1

    @staticmethod
    def _same(kind, mine, theirs):
        uid = theirs.get("uid")
        if uid and uid in (mine.get("uid"), f"{mine['id']}@donamail"):
            return True
        if kind == "contacts":
            return (mine["name"].lower(), sorted(e.lower() for e in mine["emails"])) == \
                   (theirs["name"].lower(), sorted(e.lower() for e in theirs["emails"]))
        return False

    def _keep_copy(self, kind, item):
        if kind == "contacts":
            self.book.save_contact({**item, "id": "", "name": f"{item['name']} (copy from this PC)"})
        else:
            self.book.save_event({**item, "id": "", "uid": "", "title": f"{item['title']} (copy from this PC)"})
