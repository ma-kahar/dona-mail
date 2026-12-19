"""Real-time mail: one extra IMAP connection per account waits in IDLE and reports changes.

The screen collects what happened with events(); notifications and reminders are raised here.
"""
import queue
import re
import threading

from donamail import core

IDLE_SECONDS = 5 * 60      # renewed before routers and servers drop a quiet connection
POLL_SECONDS = 30          # for servers that cannot IDLE


class Live:
    def __init__(self, engine, notify=None, book=None):
        self.core = engine
        self.notify = notify or (lambda title, body: None)
        self.book = book                  # the calendar, for reminders
        self.queue = queue.Queue()
        self.stopping = threading.Event()
        self.watchers = {}                # address -> (thread, stop event)
        self.reminders = None

    # ---------- what the screen asks for ----------

    def events(self, wait=25):
        """Blocks until something happened (or `wait` seconds passed)."""
        try:
            found = [self.queue.get(timeout=wait)]
        except queue.Empty:
            return []
        while not self.queue.empty():
            found.append(self.queue.get_nowait())
        return found

    def ensure(self):
        """Start watching accounts that have a password, stop watching removed ones."""
        wanted = {a for a, box in self.core.boxes.items() if box.secret()}
        for address in list(self.watchers):
            thread, stop = self.watchers[address]
            if address not in wanted or not thread.is_alive():
                stop.set()
                del self.watchers[address]
        for address in wanted - set(self.watchers):
            stop = threading.Event()
            thread = threading.Thread(target=self._watch, args=(address, stop), daemon=True)
            self.watchers[address] = (thread, stop)
            thread.start()
        if self.book and not self.reminders:
            self.reminders = threading.Thread(target=self._remind, daemon=True)
            self.reminders.start()

    def restart(self):
        """After a password change: every watcher signs in again."""
        for _, stop in self.watchers.values():
            stop.set()
        self.watchers = {}
        self.ensure()

    def stop(self):
        self.stopping.set()
        self.queue.put({"type": "stop"})       # releases the screen's waiting call
        for _, stop in self.watchers.values():
            stop.set()

    # ---------- one account ----------

    def _watch(self, address, stop):
        delay, last = 5, None
        while not (stop.is_set() or self.stopping.is_set()):
            box = self.core.boxes.get(address)
            if box is None:
                return
            # its own connection, so waiting never blocks reading or moving mail
            watcher = core.Mailbox(address, box.name, box.passwords, box.cache, box.profile, box.shared)
            try:
                watcher._connect()
                conn = watcher.conn
                core.check(conn.select("INBOX", readonly=True))
                if last is None:
                    last = max(self._uids(conn, "ALL"), default=0)
                else:
                    last = self._arrived(box, conn, last)      # what came in while disconnected
                delay = 5
                while not (stop.is_set() or self.stopping.is_set()):
                    self._wait(conn, stop)
                    if stop.is_set() or self.stopping.is_set():
                        break
                    last = self._arrived(box, conn, last)
            except core.LoginError:
                return
            except Exception:                  # offline, sleeping laptop, server restart: try again
                stop.wait(delay)
                delay = min(delay * 2, 120)
            finally:
                watcher.disconnect()

    def _wait(self, conn, stop):
        if "IDLE" not in conn.capabilities:
            stop.wait(POLL_SECONDS)
            conn.noop()
            return
        with conn.idle(duration=IDLE_SECONDS) as idler:
            for kind, _ in idler:
                if kind in ("EXISTS", "EXPUNGE", "FETCH"):
                    break
        conn.noop()                            # fails at once if the connection died while waiting

    @staticmethod
    def _uids(conn, *criteria):
        return [int(u) for u in core.check(conn.uid("SEARCH", *criteria))[0].split()]

    def _arrived(self, box, conn, last):
        """Report a change, and announce unread mail newer than `last`."""
        fresh = [u for u in self._uids(conn, "UID", f"{last + 1}:*") if u > last]
        unseen = []
        if fresh:
            data = core.check(conn.uid("FETCH", ",".join(map(str, fresh[-20:])),
                                       "(UID FLAGS BODY.PEEK[HEADER.FIELDS (FROM SUBJECT)])"))
            for i, part in enumerate(data):
                if not isinstance(part, tuple):
                    continue
                meta = part[0] + (data[i + 1] if i + 1 < len(data) and isinstance(data[i + 1], bytes) else b"")
                if re.search(rb"\\Seen", meta):
                    continue
                msg = core.email.message_from_bytes(part[1], policy=core.policy.default)
                found = re.search(rb"UID (\d+)", meta)
                unseen.append((int(found.group(1)) if found else 0, core.header(msg, "From"),
                               core.header(msg, "Subject") or "(no subject)"))
        if unseen and (self.core.settings["blocked"] or self.core.settings["rules"] or self.core.settings["junkDangerous"]):
            try:
                real = self.core.boxes.get(box.address, box)
                real.sync("Inbox", 50)
                moved = self.core.filter_inbox(real)
                unseen = [u for u in unseen if u[0] not in moved]      # filtered mail is not announced
            except core.MailError:
                pass
        self.queue.put({"type": "mail", "account": box.address, "new": len(unseen)})
        if unseen and self.core.preference(box.address, "notify"):
            if len(unseen) > 3:
                self.notify(f"{len(unseen)} new messages", box.name)
            else:
                for _, sender, subject in unseen:
                    people = core.split_addresses(sender)
                    who = (people[0][0] or people[0][1]) if people else sender
                    self.notify(who or "New message", f"{subject}\n{box.name}")
        return max([last, *fresh])

    # ---------- calendar reminders ----------

    def _remind(self):
        while not self.stopping.is_set():
            try:
                for item in self.book.due():
                    when = "All day" if item["allDay"] else item["start"][11:16]
                    text = " · ".join(filter(None, [f"{item['start'][:10]} {when}", item.get("location")]))
                    self.notify(f"Reminder: {item['title']}", text)
                    self.queue.put({"type": "reminder", "title": item["title"], "when": text})
            except Exception:
                pass                            # a damaged event must not stop later reminders
            self.stopping.wait(20)
