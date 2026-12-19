"""Contacts and calendar, kept encrypted on this PC, with vCard, CSV and iCalendar files."""
import csv
import io
import re
import threading
import time
import uuid
from datetime import date, datetime, timedelta, timezone
from zoneinfo import ZoneInfo

from donamail.core import MailError

TYPES = ("meeting", "appointment", "flight", "booking", "reminder", "other")
REPEATS = ("none", "daily", "weekly", "monthly", "yearly")
STAMP = "%Y-%m-%dT%H:%M"
# Outlook and Teams name time zones the Windows way
WINDOWS_ZONES = {
    "gmt standard time": "Europe/London", "romance standard time": "Europe/Paris",
    "w. europe standard time": "Europe/Berlin", "central europe standard time": "Europe/Budapest",
    "central european standard time": "Europe/Warsaw", "gtb standard time": "Europe/Athens",
    "turkey standard time": "Europe/Istanbul", "bangladesh standard time": "Asia/Dhaka",
    "india standard time": "Asia/Kolkata", "pakistan standard time": "Asia/Karachi",
    "arabian standard time": "Asia/Dubai", "china standard time": "Asia/Shanghai",
    "eastern standard time": "America/New_York", "central standard time": "America/Chicago",
    "pacific standard time": "America/Los_Angeles", "utc": "UTC",
}


def parse_time(text):
    return datetime.strptime(text, STAMP)


# ---------- the lines of .ics and .vcf files ----------

def unfold(text):
    """[(NAME, {parameters}, value)]"""
    text = re.sub(r"\r?\n[ \t]", "", text)
    found = []
    for line in text.splitlines():
        match = re.match(r'([\w\-.]+)((?:;[\w-]+(?:=(?:"[^"]*"|[^;:]*))?)*):(.*)$', line)
        if not match:
            continue
        name, raw, value = match.groups()
        params = {k.upper(): v.strip('"') for k, v in
                  re.findall(r';([\w-]+)=?("[^"]*"|[^;:]*)', raw)}
        found.append((name.rsplit(".", 1)[-1].upper(), params, value))
    return found


def unescape(value):
    return re.sub(r"\\(.)", lambda m: "\n" if m.group(1) in "nN" else m.group(1), value)


def escape(value):
    return (str(value).replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,")
            .replace("\r\n", "\\n").replace("\n", "\\n"))


def fold(line):
    out, chunk = [], ""
    for char in line:
        if len((chunk + char).encode()) > 73:
            out.append(chunk)
            chunk = " "
        chunk += char
    return "\r\n".join(out + [chunk])


# ---------- iCalendar ----------

def ics_time(params, value):
    """(local naive datetime, all day)"""
    value = value.strip()
    if params.get("VALUE") == "DATE" or re.fullmatch(r"\d{8}", value):
        return datetime.strptime(value[:8], "%Y%m%d"), True
    moment = datetime.strptime(value.rstrip("Z")[:15], "%Y%m%dT%H%M%S")
    zone = None
    if value.endswith("Z"):
        zone = timezone.utc
    elif params.get("TZID"):
        name = params["TZID"]
        try:
            zone = ZoneInfo(WINDOWS_ZONES.get(name.lower(), name))
        except Exception:
            zone = None                  # unknown zone: the clock time is kept
    if zone:
        moment = moment.replace(tzinfo=zone).astimezone().replace(tzinfo=None)
    return moment, False


def read_ics(text):
    """The events of a calendar file or invitation."""
    events, fields, depth = [], None, 0
    method = ""
    for name, params, value in unfold(text):
        if name == "METHOD":
            method = value.upper()
        if name == "BEGIN":
            if value.upper() == "VEVENT":
                fields, depth = [], 0
            elif fields is not None:
                depth += 1               # an alarm inside the event
            continue
        if name == "END":
            if value.upper() == "VEVENT" and fields is not None:
                event = _event_from(fields)
                if event:
                    event["cancelled"] = event["cancelled"] or method == "CANCEL"
                    events.append(event)
                fields = None
            elif fields is not None:
                depth -= 1
            continue
        if fields is not None and not depth:
            fields.append((name, params, value))
    return events


def _event_from(fields):
    one = {}
    for name, params, value in fields:
        one.setdefault(name, (params, value))
    if "DTSTART" not in one:
        return None
    try:
        start, all_day = ics_time(*one["DTSTART"])
        end = ics_time(*one["DTEND"])[0] if "DTEND" in one else None
    except ValueError:
        return None
    if end is None:
        span = re.fullmatch(r"P(?:(\d+)W)?(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?(?:\d+S)?)?",
                            one.get("DURATION", ({}, ""))[1])
        if span and any(span.groups()):
            w, d, h, m = (int(v or 0) for v in span.groups())
            end = start + timedelta(weeks=w, days=d, hours=h, minutes=m)
        else:
            end = start + (timedelta(days=1) if all_day else timedelta(hours=1))
    if all_day:
        end = max(start, end - timedelta(days=1))     # the file's end day is not included
    text = lambda key: unescape(one.get(key, ({}, ""))[1]).strip()
    event = {"uid": text("UID"), "title": text("SUMMARY") or "(no title)", "start": start.strftime(STAMP),
             "end": end.strftime(STAMP), "allDay": all_day, "location": text("LOCATION"),
             "notes": text("DESCRIPTION"), "link": text("URL"), "repeat": "none", "interval": 1,
             "until": "", "type": "meeting", "cancelled": text("STATUS").upper() == "CANCELLED",
             "attendees": ", ".join(v[7:] for n, _, v in fields
                                    if n == "ATTENDEE" and v.lower().startswith("mailto:"))}
    if not event["link"]:
        found = re.search(r"https://(?:meet\.google\.com|teams\.(?:microsoft|live)\.com|[\w.]*zoom\.us)/[^\s<>\"']+",
                          f"{event['location']}\n{event['notes']}\n{dict((n, v) for n, _, v in fields).get('X-GOOGLE-CONFERENCE', '')}")
        event["link"] = found.group(0) if found else ""
    event["skip"] = sorted({ics_time(params, v)[0].date().isoformat() for name, params, value in fields
                            if name == "EXDATE" for v in value.split(",") if v.strip()})
    rule = dict(p.split("=", 1) for p in one.get("RRULE", ({}, ""))[1].split(";") if "=" in p)
    repeat = rule.get("FREQ", "").lower()
    if repeat in REPEATS:
        event["repeat"] = repeat
        event["interval"] = int(rule.get("INTERVAL", "1") or 1)
        if rule.get("UNTIL"):
            event["until"] = f"{rule['UNTIL'][:4]}-{rule['UNTIL'][4:6]}-{rule['UNTIL'][6:8]}"
        partial = any(k.startswith("BY") and "," in v for k, v in rule.items())
        if rule.get("COUNT", "").isdigit():
            last = nth_start(start, repeat, event["interval"], int(rule["COUNT"]) - 1)
            event["until"] = last.date().isoformat()
        if partial:
            event["notes"] += "\n(This repeats on a pattern Dona Mail shows only partly.)"
    return event


def nth_start(start, repeat, interval, n):
    """The n-th repetition, or None when that day does not exist (the 31st of a short month)."""
    if repeat == "daily":
        return start + timedelta(days=n * interval)
    if repeat == "weekly":
        return start + timedelta(weeks=n * interval)
    months = n * interval * (12 if repeat == "yearly" else 1)
    year, month = divmod(start.month - 1 + months, 12)
    try:
        return start.replace(year=start.year + year, month=month + 1)
    except ValueError:
        return None


def write_ics(events, organizer="", method="PUBLISH"):
    lines = ["BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:-//Dona Mail//EN", f"METHOD:{method}"]
    now = datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%SZ")
    for e in events:
        start, end = parse_time(e["start"]), parse_time(e["end"])
        lines += ["BEGIN:VEVENT", f"UID:{e.get('uid') or e['id'] + '@donamail'}", f"DTSTAMP:{now}"]
        if e["allDay"]:
            lines += [f"DTSTART;VALUE=DATE:{start:%Y%m%d}", f"DTEND;VALUE=DATE:{end + timedelta(days=1):%Y%m%d}"]
        else:
            utc = lambda m: m.astimezone(timezone.utc).strftime("%Y%m%dT%H%M%SZ")
            lines += [f"DTSTART:{utc(start)}", f"DTEND:{utc(end)}"]
        lines.append(f"SUMMARY:{escape(e['title'])}")
        notes = "\n".join(filter(None, [e.get("notes"), e.get("link"),
                                        e.get("reference") and f"Reference: {e['reference']}"]))
        for key, value in (("LOCATION", e.get("location")), ("DESCRIPTION", notes), ("URL", e.get("link"))):
            if value:
                lines.append(f"{key}:{escape(value) if key != 'URL' else value}")
        if e.get("repeat", "none") != "none":
            rule = f"RRULE:FREQ={e['repeat'].upper()};INTERVAL={e.get('interval', 1)}"
            if e.get("until"):
                rule += f";UNTIL={e['until'].replace('-', '')}T235959Z"
            lines.append(rule)
        if organizer:
            lines.append(f"ORGANIZER:mailto:{organizer}")
        for person in filter(None, (p.strip() for p in e.get("attendees", "").split(","))):
            address = re.search(r"[^\s<>,;]+@[^\s<>,;]+", person)
            if address:
                lines.append(f"ATTENDEE;RSVP=TRUE:mailto:{address.group(0)}")
        lines.append("END:VEVENT")
    lines.append("END:VCALENDAR")
    return "\r\n".join(fold(l) for l in lines) + "\r\n"


# ---------- contact files ----------

def read_vcards(text):
    people, card = [], None
    for name, params, value in unfold(text):
        if name == "BEGIN" and value.upper() == "VCARD":
            card = {"emails": []}
        elif name == "END" and value.upper() == "VCARD" and card is not None:
            people.append(card)
            card = None
        elif card is None:
            continue
        elif name == "FN":
            card["name"] = unescape(value)
        elif name == "N" and not card.get("name"):
            parts = value.split(";")
            card["name"] = " ".join(unescape(p) for p in (parts[1:2] + parts[:1]) if p)
        elif name == "EMAIL":
            card["emails"].append(unescape(value))
        elif name == "TEL":
            card.setdefault("phone", unescape(value).removeprefix("tel:"))
        elif name == "ORG":
            card["company"] = unescape(value.split(";")[0])
        elif name == "ADR":
            card["address"] = ", ".join(unescape(p) for p in value.split(";") if p)
        elif name == "NOTE":
            card["notes"] = unescape(value)
        elif name == "BDAY":
            card["birthday"] = value[:10]
    return people


def write_vcards(people):
    lines = []
    for p in people:
        lines += ["BEGIN:VCARD", "VERSION:3.0", f"FN:{escape(p['name'])}", f"N:{escape(p['name'])};;;;"]
        lines += [f"EMAIL:{escape(e)}" for e in p.get("emails", [])]
        for key, tag in (("phone", "TEL"), ("company", "ORG"), ("notes", "NOTE"), ("birthday", "BDAY")):
            if p.get(key):
                lines.append(f"{tag}:{escape(p[key])}")
        if p.get("address"):
            lines.append(f"ADR:;;{escape(p['address'])};;;;")
        lines.append("END:VCARD")
    return "\r\n".join(fold(l) for l in lines) + "\r\n"


def read_csv(text):
    """Exports from Outlook, Google, Thunderbird and similar: columns are found by their names."""
    people = []
    for row in csv.DictReader(io.StringIO(text)):
        row = {(k or "").strip().lower(): (v or "").strip() for k, v in row.items() if isinstance(v, str)}
        pick = lambda *names: next((row[n] for n in names if row.get(n)), "")
        name = pick("display name", "name", "full name") or " ".join(filter(None, [
            pick("first name", "given name"), pick("last name", "family name", "surname")]))
        emails = [v for k, v in row.items() if v and "@" in v and ("mail" in k) and "type" not in k]
        if name or emails:
            people.append({"name": name, "emails": emails,
                           "phone": pick("mobile phone", "mobile number", "phone 1 - value", "primary phone",
                                         "work phone", "home phone", "phone"),
                           "company": pick("company", "organization", "organization name", "organization 1 - name"),
                           "notes": pick("notes")})
    return people


# ---------- storage ----------

class Book:
    """Contacts and events in the same encrypted database as the mail cache."""

    def __init__(self, cache):
        self.cache = cache
        self.lock = threading.RLock()
        cache.db.executescript("""
            CREATE TABLE IF NOT EXISTS contacts(id TEXT PRIMARY KEY, data BLOB);
            CREATE TABLE IF NOT EXISTS events(id TEXT PRIMARY KEY, data BLOB);
            CREATE TABLE IF NOT EXISTS reminded(key TEXT PRIMARY KEY, at REAL);
        """)
        self._memo = {}

    def _all(self, table):
        with self.lock:
            if table not in self._memo:          # decrypting every row on every draw is slow
                self._memo[table] = [self.cache.unpack(r["data"])
                                     for r in self.cache.run(f"SELECT data FROM {table}")]
            return [dict(x) for x in self._memo[table]]

    def _put(self, table, items):
        with self.lock:
            self.cache.many(f"INSERT OR REPLACE INTO {table} VALUES(?,?)",
                            [(i["id"], self.cache.pack(i)) for i in items])
            self._memo.pop(table, None)

    def _delete(self, table, item_id):
        with self.lock:
            self.cache.run(f"DELETE FROM {table} WHERE id=?", (item_id,))
            self._memo.pop(table, None)

    # contacts

    def contacts(self):
        return sorted(self._all("contacts"), key=lambda c: c["name"].lower())

    @staticmethod
    def _contact(raw):
        text = lambda key, size=300: str(raw.get(key) or "").strip()[:size]
        emails = raw.get("emails") or []
        if isinstance(emails, str):
            emails = re.split(r"[,;\s]+", emails)
        emails = list(dict.fromkeys(e.strip() for e in emails if "@" in str(e)))
        name = " ".join(text("name").split()) or (emails[0] if emails else "")
        if not name:
            raise MailError("Enter a name or an email address.")
        item_id = str(raw.get("id") or "")
        return {"id": item_id if re.fullmatch(r"[0-9a-f]{32}", item_id) else uuid.uuid4().hex, "name": name,
                "emails": emails, "phone": text("phone", 60), "company": text("company"),
                "address": text("address", 500), "notes": text("notes", 4000), "birthday": text("birthday", 10)}

    def save_contact(self, raw):
        item = self._contact(raw)
        self._put("contacts", [item])
        return item

    def delete_contact(self, item_id):
        self._delete("contacts", item_id)

    def import_contacts(self, text, kind):
        found = read_vcards(text) if kind == "vcf" else read_csv(text)
        existing = self.contacts()
        known = {e.lower() for c in existing for e in c["emails"]}
        names = {c["name"].lower() for c in existing if not c["emails"]}
        fresh = []
        for raw in found:
            try:
                item = self._contact({**raw, "id": ""})
            except MailError:
                continue
            if any(e.lower() in known for e in item["emails"]) or (not item["emails"] and item["name"].lower() in names):
                continue
            known |= {e.lower() for e in item["emails"]}
            names.add(item["name"].lower())
            fresh.append(item)
        self._put("contacts", fresh)
        return {"added": len(fresh), "skipped": len(found) - len(fresh)}

    # events

    def event(self, item_id):
        found = next((e for e in self._all("events") if e["id"] == item_id), None)
        if not found:
            raise MailError("That event no longer exists.")
        return found

    @staticmethod
    def _event(raw):
        text = lambda key, size=500: str(raw.get(key) or "").strip()[:size]
        title = " ".join(text("title").split())
        if not title:
            raise MailError("Give the event a title.")
        all_day = bool(raw.get("allDay"))
        try:
            start = parse_time(text("start"))
            end = parse_time(text("end") or text("start"))
        except ValueError:
            raise MailError("Enter a start date and time.")
        if all_day:
            start, end = start.replace(hour=0, minute=0), end.replace(hour=0, minute=0)
        if end < start:
            raise MailError("The event ends before it starts.")
        link = text("link", 1000)
        if link and not re.match(r"https?://", link, re.I):
            raise MailError("The meeting link must start with https://")
        reminder = raw.get("reminder")
        item_id = str(raw.get("id") or "")
        return {"id": item_id if re.fullmatch(r"[0-9a-f]{32}", item_id) else uuid.uuid4().hex,
                "uid": text("uid"), "account": text("account"), "title": title,
                "type": raw.get("type") if raw.get("type") in TYPES else "other",
                "start": start.strftime(STAMP), "end": end.strftime(STAMP), "allDay": all_day,
                "location": text("location"), "link": link, "notes": text("notes", 8000),
                "attendees": text("attendees", 4000), "reference": text("reference", 200),
                "repeat": raw.get("repeat") if raw.get("repeat") in REPEATS else "none",
                "skip": [str(d)[:10] for d in raw.get("skip") or []][:500],
                "interval": max(1, min(int(raw.get("interval") or 1), 99)), "until": text("until", 10),
                "reminder": None if reminder in (None, "") else max(0, min(int(reminder), 40320))}

    def save_event(self, raw):
        item = self._event(raw)
        self._put("events", [item])
        return item

    def delete_event(self, item_id):
        self._delete("events", item_id)

    def import_events(self, events, account=""):
        """Events that carry an identifier already known are updated, not doubled."""
        known = {e["uid"]: e for e in self._all("events") if e.get("uid")}
        added = changed = removed = 0
        for raw in events:
            old = known.get(raw.get("uid"))
            if raw.get("cancelled"):
                if old:
                    self.delete_event(old["id"])
                    removed += 1
                continue
            keep = {"id": old["id"], "account": old["account"], "reminder": old["reminder"]} if old else \
                   {"id": "", "account": account, "reminder": 15}
            self.save_event({**raw, **keep})
            added += not old
            changed += bool(old)
        return {"added": added, "updated": changed, "removed": removed}

    def occurrences(self, first, last, events=None):
        """Every showing of every event between two dates (inclusive), repeats expanded."""
        first = date.fromisoformat(first) if isinstance(first, str) else first
        last = date.fromisoformat(last) if isinstance(last, str) else last
        found = []
        for event in events if events is not None else self._all("events"):
            start, end = parse_time(event["start"]), parse_time(event["end"])
            length = end - start
            repeat, interval = event.get("repeat", "none"), event.get("interval", 1)
            until = date.fromisoformat(event["until"]) if event.get("until") else last
            skip = 0
            if repeat in ("daily", "weekly"):        # jump close to the range: old events repeat many times
                step = interval * (7 if repeat == "weekly" else 1)
                skip = max(0, (first - length - timedelta(days=1) - start.date()).days // step)
            for n in range(skip, skip + 1500):
                moment = start if repeat == "none" else nth_start(start, repeat, interval, n)
                if moment is None:
                    continue
                if moment.date() > last or (repeat != "none" and moment.date() > until):
                    break
                if (moment + length).date() >= first and moment.date().isoformat() not in event.get("skip", ()):
                    found.append({**event, "start": moment.strftime(STAMP), "end": (moment + length).strftime(STAMP)})
                if repeat == "none":
                    break
        return sorted(found, key=lambda e: (e["start"], e["title"]))

    def due(self, now=None):
        """Events whose reminder time has come and has not been shown yet."""
        now = now or datetime.now()
        events = [e for e in self._all("events") if e.get("reminder") is not None]
        found = []
        for item in self.occurrences(now.date() - timedelta(days=1), now.date() + timedelta(days=29), events):
            start = parse_time(item["start"])
            if item["allDay"]:
                start = start.replace(hour=9)          # all-day reminders count back from 9:00
            alert = start - timedelta(minutes=item["reminder"])
            if not alert <= now <= start + timedelta(minutes=30):
                continue
            key = f"{item['id']}|{item['start']}|{item['reminder']}"
            if self.cache.run("SELECT 1 FROM reminded WHERE key=?", (key,)):
                continue
            self.cache.run("INSERT OR REPLACE INTO reminded VALUES(?,?)", (key, time.time()))
            found.append(item)
        return found
