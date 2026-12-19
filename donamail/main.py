"""The desktop window. The screen is HTML in ui/, and it calls the methods of Api."""
import base64
import hashlib
import os
import re
import shutil
import sys
import traceback
import uuid
import webbrowser
from pathlib import Path

import webview

from donamail import ai, chrome, core, dav, discover, live, pim, update, winui

ROOT = Path(getattr(sys, "_MEIPASS", Path(__file__).resolve().parent.parent))
UI = ROOT / "donamail" / "ui"
VERSION = "2.2"
IMAGES = {".png": "image/png", ".jpg": "image/jpeg", ".jpeg": "image/jpeg", ".gif": "image/gif",
          ".webp": "image/webp", ".bmp": "image/bmp"}
MEDIA = {".mp3": "audio/mpeg", ".wav": "audio/wav", ".m4a": "audio/mp4", ".ogg": "audio/ogg",
         ".mp4": "video/mp4", ".webm": "video/webm"}
TEXT = {".txt", ".log", ".csv", ".md", ".json", ".xml", ".ics", ".vcf", ".eml"}
# only these may be handed to another program; anything that can run code is left to Save
OPENABLE = {".docx", ".xlsx", ".pptx", ".odt", ".ods", ".odp", ".rtf", ".zip", ".tif", ".tiff", ".heic"}


def page():
    """One self-contained page, so no local web server is needed."""
    text = (UI / "index.html").read_text(encoding="utf-8")
    script = "\n".join((UI / name).read_text(encoding="utf-8") for name in ("app.js", "pim.js", "extras.js", "sign.js"))
    # only this exact script may run: nothing typed, pasted or received can add another
    digest = base64.b64encode(hashlib.sha256(script.encode()).digest()).decode()
    return (text.replace("SCRIPT_HASH", digest)
                .replace("/*CSS*/", (UI / "app.css").read_text(encoding="utf-8"))
                .replace("/*JS*/", script))


def mark_from_internet(path):
    """Tell Windows the file came from outside, so Office opens it protected and SmartScreen checks it."""
    try:
        with open(f"{path}:Zone.Identifier", "w") as mark:
            mark.write("[ZoneTransfer]\nZoneId=3\n")
    except OSError:
        pass                              # a drive that cannot hold the mark, such as a USB stick


class Api:
    """Everything the screen may ask for. Names starting with _ are not reachable from it."""

    def __init__(self, engine, notify=None):
        self._core = engine
        self._window = None
        self._book = pim.Book(engine.cache)
        self._ai = ai.Assistant(engine.data_dir)
        self._live = live.Live(engine, notify or winui.show, self._book)
        engine.known = lambda: {c["name"].lower(): {e.lower() for e in c["emails"]} for c in self._book.contacts()
                                if c["name"] and c["emails"]}
        self._sync = dav.Syncer(engine, self._book, self._live.queue.put)
        self._update = None
        self._views = engine.data_dir / "view"
        shutil.rmtree(self._views, ignore_errors=True)      # copies made for viewing last time

    def call(self, name, args):
        try:
            method = getattr(self, "do_" + name)
            return {"ok": True, "data": method(*args)}
        except core.LoginError as error:
            return {"ok": False, "error": str(error), "login": error.address}
        except core.MailError as error:
            return {"ok": False, "error": str(error)}
        except Exception as error:
            self._log()
            return {"ok": False, "error": f"Something went wrong: {error}"}

    def _log(self):
        try:
            self._core.data_dir.mkdir(parents=True, exist_ok=True)
            with open(self._core.data_dir / "errors.log", "a", encoding="utf-8") as log:
                log.write(traceback.format_exc() + "\n")
        except OSError:
            pass

    def do_window(self, name):
        return chrome.command(self._window, name)

    def do_state(self):
        return {**self._core.state(), "folder": str(self._core.app_dir), "version": VERSION}

    def do_set_password(self, key, password):
        self._core.set_password(key, password)
        self._live.restart()

    def do_forget(self):
        self._core.forget_passwords()
        self._live.restart()

    def do_discover(self, address):
        return discover.find(address)

    def do_update_check(self, asked=False):
        if not (asked or self._core.settings["updates"]):
            return None
        self._update = update.check(VERSION)
        return self._update and {k: self._update[k] for k in ("version", "notes", "url")}

    def do_update_install(self):
        if not self._update:
            raise core.MailError("Check for updates first.")
        if not getattr(sys, "frozen", False):          # run from the source: the release page has it
            webbrowser.open(self._update["url"])
            return
        update.install_after_exit(update.download(self._update))
        chrome.command(self._window, "close")

    def do_add_account(self, info, password):
        self._core.add_account(info, password)
        self._live.ensure()

    def do_remove_account(self, address):
        self._core.remove_account(address)
        config = self._sync.config
        self._sync.configure([a for a in config["accounts"] if a != address], config["primary"], config["urls"])
        self._live.ensure()

    def do_watch(self):
        self._live.ensure()
        self._sync.start()

    def do_events(self):
        return self._live.events()

    def do_test_notification(self):
        self._live.notify("Dona Mail", "Notifications are working.")

    def do_save_profile(self, address, changes):
        self._core.save_profile(address, changes)

    def do_save_settings(self, changes):
        self._core.save_settings(changes)

    def do_folders(self):
        return self._core.folders()

    def do_create_folder(self, account, name):
        self._core.create_folder(account, name)

    def do_contacts(self):
        """Suggestions while typing: the contacts book first, then addresses seen in mail."""
        saved = [core.formataddr((c["name"] if c["name"] != e else "", e))
                 for c in self._book.contacts() for e in c["emails"]]
        have = {a.lower() for _, a in core.split_addresses(", ".join(saved))}
        seen = [v for v in self._core.contacts()
                if not {a.lower() for _, a in core.split_addresses(v)} & have]
        return saved + seen

    def do_list(self, account, label, limit, query, sync):
        result = self._core.list(account, label, limit, query, sync)
        if sync and not result["errors"]:
            self._core.download_ahead(result["rows"])
        return result

    def do_unread(self):
        return self._core.unread()

    def do_open(self, account, label, uid, remote=False):
        return self._core.open(account, label, uid, remote)

    def do_act(self, items, action, target=None):
        """items: [[account, folder, uid]]. Stops at the first failure and says how many were done."""
        for done, (account, label, uid) in enumerate(items):
            try:
                self._core.act(account, label, uid, action, target)
            except core.MailError as error:
                if not done:
                    raise
                raise core.MailError(f"Done for {done} of {len(items)} messages. {error}")

    def do_sender_list(self, which, entry, on=True):
        self._core.sender_list(which, entry, on)

    def do_open_link(self, url):
        if re.match(r"https?://", url or "", re.I):
            webbrowser.open(url)

    def do_pick_image(self):
        chosen = self._window.create_file_dialog(
            webview.FileDialog.OPEN, file_types=("Pictures (*.png;*.jpg;*.jpeg;*.gif;*.webp)",))
        if not chosen:
            return None
        path = Path(chosen[0])
        if path.stat().st_size > 8_000_000:
            raise core.MailError("Choose a picture smaller than 8 MB.")
        kind = {".jpg": "jpeg", ".jpeg": "jpeg", ".png": "png", ".gif": "gif", ".webp": "webp"}.get(
            path.suffix.lower())
        if not kind:
            raise core.MailError("Choose a PNG, JPG, GIF or WebP picture.")
        return f"data:image/{kind};base64,{base64.b64encode(path.read_bytes()).decode()}"

    def do_save_attachment(self, account, label, uid, index):
        name, data = self._core.attachment(account, label, uid, index)
        chosen = self._window.create_file_dialog(webview.FileDialog.SAVE, save_filename=name)
        if not chosen:
            return None
        path = chosen if isinstance(chosen, str) else chosen[0]
        try:
            Path(path).write_bytes(data)
        except OSError as error:
            raise core.MailError(f"Could not save the file: {error}")
        mark_from_internet(path)
        return path

    # ---------- phone sync ----------

    def do_sync_state(self):
        return self._sync.state()

    def do_sync_configure(self, accounts, primary, urls):
        self._sync.configure(accounts, primary, urls)
        return self._sync.state()

    def do_sync_now(self, allow_delete=False):
        return self._sync.run(allow_delete)

    # ---------- contacts ----------

    def do_people(self):
        return self._book.contacts()

    def do_save_contact(self, contact):
        saved = self._book.save_contact(contact)
        self._sync.poke()
        return saved

    def do_delete_contact(self, contact_id):
        self._book.delete_contact(contact_id)
        self._sync.poke()

    def _choose_file(self, types, limit=20_000_000):
        chosen = self._window.create_file_dialog(webview.FileDialog.OPEN, file_types=(types,))
        if not chosen:
            return None
        path = Path(chosen[0])
        try:
            if path.stat().st_size > limit:
                raise core.MailError("That file is too large.")
            data = path.read_bytes()
        except OSError as error:
            raise core.MailError(f"Could not read the file: {error}")
        try:
            return path, data.decode("utf-8-sig")
        except UnicodeDecodeError:
            return path, data.decode("cp1252", "replace")

    def _save_as(self, name, data):
        chosen = self._window.create_file_dialog(webview.FileDialog.SAVE, save_filename=name)
        if not chosen:
            return None
        path = chosen if isinstance(chosen, str) else chosen[0]
        try:
            Path(path).write_bytes(data)
        except OSError as error:
            raise core.MailError(f"Could not save the file: {error}")
        return path

    def do_import_contacts(self):
        chosen = self._choose_file("Contacts (*.vcf;*.csv)")
        if not chosen:
            return None
        path, text = chosen
        result = self._book.import_contacts(text, "vcf" if path.suffix.lower() == ".vcf" else "csv")
        self._sync.poke()
        return result

    def do_export_contacts(self):
        return self._save_as("contacts.vcf", pim.write_vcards(self._book.contacts()).encode())

    # ---------- calendar ----------

    def do_events_between(self, first, last):
        return self._book.occurrences(first, last)

    def do_event(self, event_id):
        return self._book.event(event_id)

    def do_save_event(self, event):
        saved = self._book.save_event(event)
        self._sync.poke()
        return saved

    def do_delete_event(self, event_id):
        self._book.delete_event(event_id)
        self._sync.poke()

    def do_import_calendar(self, account):
        chosen = self._choose_file("Calendar files (*.ics)")
        if not chosen:
            return None
        result = self._book.import_events(pim.read_ics(chosen[1]), account)
        self._sync.poke()
        return result

    def do_export_calendar(self):
        events = self._book._all("events")
        return self._save_as("calendar.ics", pim.write_ics(events).encode())

    def do_invitation(self, account, label, uid, index):
        """The events inside an attached invitation, shown before anything is added."""
        _, data = self._core.attachment(account, label, uid, index)
        return pim.read_ics(data.decode("utf-8", "replace"))

    def do_add_invitation(self, account, label, uid, index):
        result = self._book.import_events(self.do_invitation(account, label, uid, index), account)
        self._sync.poke()
        return result

    def do_invite(self, event_id, account):
        """A new message to the attendees with the event attached."""
        event = self._book.event(event_id)
        draft = self._core.compose("new", account)
        draft["to"] = event["attendees"]
        draft["subject"] = f"Invitation: {event['title']}"
        start = pim.parse_time(event["start"])
        lines = [event["title"], f"When: {start:%A %d %B %Y}" + ("" if event["allDay"] else f" at {start:%H:%M}"),
                 event["location"] and f"Where: {event['location']}", event["link"] and f"Join: {event['link']}",
                 event["notes"]]
        text = "".join(f"<div>{core.html.escape(l)}</div>" for l in lines if l).replace("\n", "<br>")
        draft["html"] = text + draft["html"]
        ics = pim.write_ics([event], organizer=draft["account"], method="REQUEST")
        draft["files"].append(self._core._keep_file(draft["id"], "invite.ics", ics.encode(), "text/calendar"))
        self._core.save_draft(draft)
        return draft

    # ---------- viewing attachments ----------

    def do_view_attachment(self, account, label, uid, index):
        """How the screen should show a file: {kind, name, ...}."""
        name, data = self._core.attachment(account, label, uid, index)
        suffix = Path(name).suffix.lower()
        if suffix == ".pdf" and data[:1024].find(b"%PDF") >= 0:
            self._open_pdf(name, data)
            return {"kind": "window", "name": name}
        if suffix in IMAGES or suffix in MEDIA:
            if len(data) > 40_000_000:
                return {"kind": "none", "name": name}
            mime = IMAGES.get(suffix) or MEDIA[suffix]
            return {"kind": mime.split("/")[0], "name": name,
                    "url": f"data:{mime};base64,{base64.b64encode(data).decode()}"}
        if suffix in TEXT:
            return {"kind": "text", "name": name, "text": data[:500_000].decode("utf-8", "replace")}
        return {"kind": "open" if suffix in OPENABLE else "none", "name": name}

    def _temporary(self, name, data):
        folder = self._views / uuid.uuid4().hex
        folder.mkdir(parents=True, exist_ok=True)
        path = folder / core.safe_name(name)
        path.write_bytes(data)
        return path

    def _open_pdf(self, name, data):
        """In its own window, with the PDF reader built into Windows WebView2."""
        path = self._temporary(name, data)
        window = webview.create_window(name, url=path.as_uri(), width=1000, height=800, text_select=True)
        window.events.closed += lambda: shutil.rmtree(path.parent, ignore_errors=True)

    def do_open_outside(self, account, label, uid, index):
        """Hand a document to the program Windows uses for it."""
        name, data = self._core.attachment(account, label, uid, index)
        if Path(name).suffix.lower() not in OPENABLE | {".pdf"}:
            raise core.MailError("This kind of file is only saved, never opened from an email.")
        path = self._temporary(name, data)
        mark_from_internet(path)
        os.startfile(path)

    # ---------- AI and grammar ----------

    def do_ai_state(self):
        return self._ai.state()

    def do_ai_configure(self, provider, model, key, custom_url=None):
        self._ai.configure(provider, model, key, custom_url)
        return self._ai.state()

    def do_ai_remove_key(self, provider):
        self._ai.remove_key(provider)
        return self._ai.state()

    def do_ai_models(self, provider):
        return self._ai.models(provider)

    def do_ai_allow(self, what):
        self._ai.allow(what)

    def do_ai_task(self, task, text, option=""):
        return self._ai.task(task, text, option)

    def do_ai_on_message(self, task, account, label, uid, option=""):
        msg = self._core.box(account).message(label, uid)
        text = (f"From: {core.header(msg, 'From')}\nSubject: {core.header(msg, 'Subject')}\n"
                f"Date: {core.header(msg, 'Date')}\n\n{core.body_text(msg)}")
        return self._ai.task(task, text, option)

    def do_ai_sentences(self, text, language):
        return self._ai.sentences(text, language)

    def do_grammar(self, text, language):
        return self._ai.grammar(text, language)

    def do_compose(self, mode, account, label=None, uid=None):
        return self._core.compose(mode, account, label, uid)

    def do_drafts(self, account):
        return self._core.drafts(account)

    def do_clean_html(self, source):
        return self._core.clean_draft(source)

    def do_save_draft(self, draft):
        self._core.save_draft(draft)

    def do_discard_draft(self, draft_id):
        self._core.discard_draft(draft_id)

    def do_attach(self, draft_id):
        chosen = self._window.create_file_dialog(webview.FileDialog.OPEN, allow_multiple=True)
        return [self._core.add_file(draft_id, path) for path in chosen or []]

    def do_send(self, draft):
        return self._core.send(draft)


def _menus(window):
    """Right-click menus (spelling suggestions, copy, paste) are off by default in pywebview."""
    try:
        from System import Action
        view = window.native.webview

        def enable():
            view.CoreWebView2.Settings.AreDefaultContextMenusEnabled = True
        window.native.Invoke(Action(enable))
    except Exception:
        pass


def create(engine, notify=None):
    api = Api(engine, notify)
    chrome.allow_dragging()
    api._window = webview.create_window("Dona Mail", html=page(), js_api=api, width=1360, height=860,
                                        min_size=(900, 560), text_select=True)
    api._window.events.loaded += lambda: _menus(api._window)
    api._window.events.loaded += lambda: chrome.fit(api._window)
    api._window.events.loaded += lambda: chrome.remove_title_bar(api._window)

    def closing():
        api._live.stop()
        api._sync.stop()
        for other in list(webview.windows):
            if other is not api._window:          # open PDF windows close with the app
                other.destroy()
    api._window.events.closed += closing
    return api


def main():
    if not winui.only_instance():
        return
    engine = core.Core()
    icon = engine.data_dir / "dona.ico"
    try:
        engine.data_dir.mkdir(parents=True, exist_ok=True)
        shutil.copy2(ROOT / "assets" / "dona.ico", icon)
    except OSError:
        pass
    winui.register(icon)
    create(engine)
    webview.start(private_mode=True, debug=bool(os.environ.get("DONAMAIL_DEBUG")))
