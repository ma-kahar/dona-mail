"""Opens the real window against the fake server, clicks through it and reports.

    python tests/window_check.py [screenshot.png]
"""
import json
import shutil
import sys
import tempfile
import time
from email.message import EmailMessage
from pathlib import Path

sys.path[:0] = [str(Path(__file__).resolve().parent), str(Path(__file__).resolve().parent.parent)]

import webview                                    # noqa: E402

import fake_dav                                   # noqa: E402

from fake_server import PASSWORD, Server, make    # noqa: E402
from capture import capture                     # noqa: E402
from donamail import core, main                     # noqa: E402

server = Server()
server.point_core_here()
fake_dav.PASSWORD = PASSWORD
phone = fake_dav.Dav()
folder = Path(tempfile.mkdtemp())
(folder / "Student-Emails.md").write_text(
    "| 1 | Alex Carter | alex@donamail.com | Created |\n| 2 | Maria Lopez | maria@donamail.com | Created |\n")
engine = core.Core(app_dir=folder, data_dir=folder / "data")
engine.set_password("*", PASSWORD)
server.deliver("alex@donamail.com", make("Visa Office <visa@example.test>", "Visa appointment", day=2,
                                         body="Please bring your passport."))
server.deliver("alex@donamail.com", make("Admissions <adm@example.test>", "Your offer letter <b>not bold</b>",
                                         attach=True, day=3))
server.deliver("maria@donamail.com", make("Admissions <adm@example.test>", "Welcome", day=1))
rich = EmailMessage()
rich["From"], rich["To"], rich["Subject"] = "DonaMobility <team@example.test>", "maria@donamail.com", "Welcome pack"
rich["Date"] = "Fri, 04 Dec 2026 10:00:00 +0100"
rich.set_content("plain")
rich.add_alternative('<h2 style="color:#0f6cbd">Welcome to the course</h2><p onclick="window.parent.hacked=1">Read the '
                     '<a href="https://example.test/guide">student guide</a>.</p><script>window.parent.hacked=1</script>'
                     '<img src="https://example.test/track.gif" alt="tracker">', subtype="html")
server.deliver("maria@donamail.com", rich.as_bytes())
import base64
extra = EmailMessage()
extra["From"], extra["To"], extra["Subject"] = "Ann <ann@example.test>", "maria@donamail.com", "Holiday photo"
extra["Date"] = "Mon, 14 Dec 2026 10:00:00 +0100"
extra.set_content("See attached")
png = base64.b64decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhWpMIQAAAABJRU5ErkJggg==")
extra.add_attachment(png, maintype="image", subtype="png", filename="photo.png")
extra.add_attachment(b"%PDF-1.4\n1 0 obj<</Type/Catalog/Pages 2 0 R>>endobj 2 0 obj<</Type/Pages/Kids[]/Count 0>>endobj\n%%EOF",
                     maintype="application", subtype="pdf", filename="offer.pdf")
extra.add_attachment("BEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nUID:i1\r\nSUMMARY:Interview\r\nDTSTART:20261222T130000Z\r\n"
                     "END:VEVENT\r\nEND:VCALENDAR\r\n", subtype="calendar", filename="invite.ics")
try:                                          # real pixel sizes for the capture
    import ctypes
    ctypes.windll.shcore.SetProcessDpiAwareness(1)
except (AttributeError, OSError):
    pass
notes = []
main.webbrowser.open = lambda url: None          # never open pages in the real browser
api = main.create(engine, lambda title, body: notes.append((title, body)))
failures = []


def js(code):
    return api._window.evaluate_js(code)


def wait(condition, what):
    end = time.time() + 20
    while time.time() < end:
        if js(condition):
            print("ok  ", what)
            return
        time.sleep(0.1)
    failures.append(what)
    print("FAIL", what, "|", js("document.getElementById('toast').textContent"),
          "|", js("document.getElementById('status').textContent"))


def click(selector):
    js(f"document.querySelector({json.dumps(selector)}).click()")


def type_into(selector, text):
    js(f"(() => {{ const e = document.querySelector({json.dumps(selector)}); e.value = {json.dumps(text)};"
       "e.dispatchEvent(new Event('input', {bubbles: true})); })()")


def press(selector):
    import clr                                       # noqa: F401  (pythonnet, already loaded by pywebview)
    from System import Action
    x, y = js(f"(() => {{ const r = document.querySelector({json.dumps(selector)}).getBoundingClientRect();"
              " return [r.x + r.width / 2, r.y + r.height / 2]; })()")
    view = api._window.native.browser.webview

    def send():
        for kind in ("mouseMoved", "mousePressed", "mouseReleased"):
            view.CoreWebView2.CallDevToolsProtocolMethodAsync("Input.dispatchMouseEvent", json.dumps(
                {"type": kind, "x": x, "y": y, "button": "left", "buttons": 1, "clickCount": 1}))
    view.Invoke(Action(send))


def shot(name):
    if len(sys.argv) > 1:
        capture(api._window, str(Path(sys.argv[1]) / name))


def check():
    try:
        wait("document.querySelectorAll('.row').length === 4", "all inboxes list four messages")
        js("window.confirm = () => true; window.errors = []; addEventListener('error', e => errors.push(e.message))")
        click(".row")
        wait("document.querySelector('.mailframe')?.contentDocument.body.textContent.includes('Welcome to the course')",
             "an HTML email is shown in its frame")
        wait("!!document.querySelector('.notice')", "remote pictures are held back")
        wait("!document.querySelector('.mailframe').contentDocument.querySelector('script, [onclick], img[src^=http]')"
             " && !window.hacked", "nothing from the email can run or phone home")
        js("window.confirm = (m) => { window.asked = m; return false; };"
           "document.querySelector('.mailframe').contentDocument.querySelector('a').click()")
        wait("(window.asked || '').includes('https://example.test/guide')", "a link asks before opening")
        js("window.confirm = () => true")
        shot("read.png")
        wait("parseInt(document.querySelector('.mailframe').style.height) > 100", "the frame fits its content")
        js("document.querySelectorAll('.row')[1].click()")
        wait("document.querySelector('.message h1')?.textContent.includes('<b>not bold</b>')",
             "markup in a subject stays text")
        click("[data-do=reply]")
        wait("!!document.getElementById('body')", "reply opens in the reading pane")
        js("(() => { const e = document.getElementById('body'); e.focus(); document.execCommand('insertText', false,"
           " 'Thank you.'); })()")
        wait("document.querySelector('.saved').textContent === 'Draft saved'", "the draft saves itself")
        js("document.getElementById('body').insertAdjacentHTML('beforeend', '<img src=x onerror=\"window.hacked=1\">')")
        time.sleep(0.5)
        wait("!window.hacked", "a pasted script handler cannot run")
        shot("compose.png")
        click(".compose .primary")
        wait("document.getElementById('toast').textContent === 'Message sent.'", "the reply is sent")
        if len(server.sent) != 1 or b"Thank you." not in server.sent[0][1]:
            failures.append("sent mail")
        time.sleep(1)
        js("document.querySelectorAll('.row')[1].click()")
        wait("!!document.querySelector('.message')", "first of two is open")
        js("document.querySelectorAll('.row')[2].dispatchEvent(new MouseEvent('click', {ctrlKey: true, bubbles: true}))")
        wait("document.getElementById('status').textContent === '2 selected'", "two messages can be selected")
        click("[data-do=toggleFlag]")
        wait("document.querySelectorAll('.row .marks svg').length === 2", "both are flagged")
        click("[data-do=move]")
        wait("!document.getElementById('menu').hidden", "the move menu opens")
        js("[...document.querySelectorAll('#menu button')].find(b => b.textContent === 'Archive').click()")
        wait("document.querySelectorAll('.row').length === 2", "both move to the archive")
        click("header [data-do=settings]")
        wait("document.getElementById('dialog').open", "settings open")
        js("[...document.querySelectorAll('.scopes button')].find(b => b.textContent === 'Account settings').click()")
        wait("document.querySelector('#dialog').textContent.includes('Display name')", "account settings")
        shot("accounts.png")
        js("[...document.querySelectorAll('.scopes button')].find(b => b.textContent === 'Global settings').click()")
        js("(() => { const s = document.querySelectorAll('.tabs + div .form select'); s[0].value = 'dark';"
           " s[0].onchange({target: s[0]}); s[1].value = 'bottom'; s[1].onchange({target: s[1]}); })()")
        js("document.querySelector('#dialog button[type=submit]').click()")
        wait("document.documentElement.dataset.theme === 'dark' && document.getElementById('content').className"
             ".includes('bottom')", "theme and reading pane change")
        click(".row")
        wait("!!document.querySelector('.message')", "message opens below the list")
        shot("dark.png")
        click("#rail [data-do=addAccount]")
        wait("!!document.getElementById('newAddress') && !document.querySelector('.providers, #dialog .pills')",
             "add account is one IMAP form")
        type_into("#newAddress", "someone@gmail.com")
        wait("document.querySelector('.servers input').value === 'imap.gmail.com'"
             " && document.querySelector('#dialog').textContent.includes('app password')", "known servers are filled in")
        shot("add.png")
        type_into("#newAddress", "new@example.test")
        for label, value in (("imapHost", "127.0.0.1"), ("imapPort", server.imap_port), ("smtpHost", "127.0.0.1"), ("smtpPort", server.smtp_port)):
            js("(() => { const s = document.querySelectorAll('.servers input');"
               f" s[{dict(imapHost=0, imapPort=1, smtpHost=2, smtpPort=3)[label]}].value = {json.dumps(str(value))}; }})()")
        type_into("#newPassword", "wrong")
        click("#dialog .wNext")
        wait("!document.querySelector('.wError').hidden && document.querySelector('.wError').textContent.includes('password')",
             "a wrong password is explained in place")
        shot("add-custom.png")
        type_into("#newPassword", PASSWORD)
        click("#dialog .wNext")
        wait("!!document.getElementById('openInbox')", "and the right one finishes with a success screen")
        shot("add-done.png")
        click("#openInbox")
        wait("S.accounts.some(a => a.address === 'new@example.test') && !document.getElementById('dialog').open", "the account is there")
        js("api('remove_account', 'new@example.test').then(loadState).then(() => choose('__all__', 'Inbox'))")
        wait("S.accounts.length === 2 && document.querySelectorAll('.row').length > 0", "and can be removed again")
        type_into("#search", "January")
        js("document.getElementById('searchForm').requestSubmit()")
        wait("document.querySelectorAll('.row').length === 1", "search finds by body text")
        server.deliver("maria@donamail.com", extra.as_bytes())
        js("document.getElementById('content').className = 'right'; setting({pane: 'right', theme: 'light'})")
        js("choose('__all__', 'Inbox')")
        wait("document.querySelectorAll('.row').length >= 1", "back to all inboxes")

        # folder pane
        click("header [data-do=toggleTree]")
        wait("document.querySelector('aside').offsetWidth < 70", "the folder pane shrinks to icons")
        shot("mini.png")
        click("header [data-do=toggleTree]")
        wait("document.querySelector('aside').offsetWidth > 150", "and widens again")
        js("[...document.querySelectorAll('.node.heading')][0].click()")
        wait("![...document.querySelectorAll('#tree .node .label')].some(n => n.textContent === 'All inboxes')",
             "favourites can be hidden")
        js("[...document.querySelectorAll('.node.heading')][0].click()")
        wait("[...document.querySelectorAll('#tree .node .label')].some(n => n.textContent === 'All inboxes')",
             "and shown again")

        click("[data-tab=view]")
        click("[data-do=toggleFavourites]")
        wait("![...document.querySelectorAll('#tree .node .label')].some(n => n.textContent === 'Favourites')",
             "Favourites can be removed altogether")
        click("[data-do=toggleFavourites]")
        wait("[...document.querySelectorAll('#tree .node .label')].some(n => n.textContent === 'Favourites')",
             "and brought back")
        click("[data-tab=home]")

        # live mail
        server.deliver("alex@donamail.com", make("Live <live@example.test>", "Pushed message", day=20,
                                                 to="alex@donamail.com"))
        wait("[...document.querySelectorAll('.row .subject')].some(n => n.textContent === 'Pushed message')",
             "new mail appears without pressing Sync")
        end = time.time() + 5
        while time.time() < end and not notes:
            time.sleep(0.1)
        if not notes:
            failures.append("notification")

        # calendar
        click("#rail [data-view=calendar]")
        wait("!!document.querySelector('.month')", "the month calendar opens")
        js("[...document.querySelectorAll('#calendarView .toolbar button')].find(b => b.textContent === 'New event').click()")
        wait("!!document.getElementById('eventTitle')", "new event form")
        type_into("#eventTitle", "Embassy rendez-vous")
        shot("event.png")
        js("document.querySelector('#dialog button[type=submit]').click()")
        wait("[...document.querySelectorAll('.month .chip')].some(n => n.textContent.includes('Embassy'))",
             "the event is on the calendar")
        shot("month.png")
        for mode in ("Week", "Day", "Agenda"):
            js(f"[...document.querySelectorAll('.segment button')].find(b => b.textContent === '{mode}').click()")
            wait("[...document.querySelectorAll('#calendarView .stage .chip')].some(n => n.textContent.includes('Embassy'))",
                 f"{mode} view shows it")
            shot(f"{mode}.png")
        js("[...document.querySelectorAll('.calName button')].find(b => b.textContent === 'Maria Lopez').click()")
        wait("!document.querySelector('#calendarView .stage .chip')", "one account's calendar alone")
        js("document.querySelector('.side > button').click()")
        wait("!!document.querySelector('#calendarView .stage .chip')", "unified calendar again")

        # contacts
        click("#rail [data-view=people]")
        wait("!!document.getElementById('peopleSearch')", "contacts open")
        js("[...document.querySelectorAll('#peopleView button')].find(b => b.textContent === 'New contact').click()")
        wait("!!document.getElementById('contactName')", "contact form")
        type_into("#contactName", "Arta Hoxha")
        type_into("#contactEmail", "arta@example.al")
        js("document.querySelector('#dialog button[type=submit]').click()")
        wait("document.querySelector('.detail h2')?.textContent === 'Arta Hoxha'", "the contact is saved")
        shot("people.png")
        wait("S.contacts.some(c => c.includes('arta@example.al'))",
             "and suggested when writing")

        # suggestions: typed, then clicked with the real mouse
        js("showView('mail'); compose('new')")
        wait("!!document.getElementById('to')", "a new message")
        js("document.getElementById('to').focus()")
        type_into("#to", "arta")
        wait("document.querySelector('.suggest button')?.textContent.includes('arta@example.al')", "a contact is suggested")
        shot("suggest.png")
        press(".suggest button")
        wait("document.getElementById('to').value.includes('<arta@example.al>, ') && S.draft.to.includes('arta@example.al')"
             " && !document.querySelector('.suggest')", "a click adds it")
        type_into("#to", js("document.getElementById('to').value") + "adm")
        wait("!!document.querySelector('.suggest button')", "a second person is suggested")
        js("document.getElementById('to').dispatchEvent(new KeyboardEvent('keydown', {key: 'Enter', bubbles: true}))")
        wait("document.getElementById('to').value.includes('arta@') && document.getElementById('to').value.includes('adm@')",
             "Enter adds it beside the first")
        click("#rail [data-view=people]")

        # a second "ready" must not double anything
        before = js("document.querySelectorAll('svg').length")
        js("window.dispatchEvent(new CustomEvent('pywebviewready'))")
        time.sleep(1.5)
        if js("document.querySelectorAll('header svg, #rail svg, .ribbon svg').length") != js(
                "document.querySelectorAll('header [data-icon], #rail [data-icon], .ribbon [data-icon]').length"):
            failures.append("doubled icons")

        # HTML code, and the grammar check with sentence rewrites
        js("showView('mail'); compose('new')")
        wait("!!document.querySelector('.compose .codeMode') && !!document.getElementById('body')", "a message to write")
        js("document.querySelector('.compose .codeMode').click()")
        wait("!!document.getElementById('bodyCode')", "the HTML code opens")
        type_into("#bodyCode", '<h2 style="color:#0b6a0b">Offer</h2><p onclick="window.parent.hacked=1">Me is happy for join.</p>'
                  "<style>body{display:none}</style><script>window.hacked=1</script>")
        shot("code.png")
        js("document.querySelector('.compose .codeMode').click()")
        wait("document.querySelector('#body h2')?.textContent === 'Offer' && !document.querySelector('#body style, #body script, #body [onclick]')"
             " && !window.hacked", "pasted HTML is shown, without anything that could run")
        api._ai.settings.update(grammarOk=True, provider="ollama", models={"ollama": "test"})
        api._ai.grammar = lambda text, language: []
        api._ai.complete = lambda system, text: ('[{"original": "Me is happy for join.", "better": "I am happy to join.",'
                                                 ' "why": "Subject pronoun and verb."}]')
        js("[...document.querySelectorAll('.compose button')].find(b => b.textContent === 'Check grammar').click()")
        wait("!!document.querySelector('.sentence')", "a sentence rewrite is suggested")
        shot("sentences.png")
        js("[...document.querySelectorAll('.sentence button')].find(b => b.textContent === 'Use this').click()")
        wait("document.getElementById('body').textContent.includes('I am happy to join.') && S.draft.html.includes('I am happy')",
             "and applied")
        api._ai.settings.update(grammarOk=False, provider="", models={})

        # protection
        bad = EmailMessage()
        bad["From"], bad["To"], bad["Subject"] = "PayPal <help@secure-mail.example>", "alex@donamail.com", "Your account is suspended"
        bad["Date"] = "Wed, 23 Dec 2026 10:00:00 +0100"
        bad.set_content("plain")
        bad.add_alternative('<p>Verify your account: <a href="https://evil.example/x">www.paypal.com</a></p>', subtype="html")
        server.deliver("alex@donamail.com", bad.as_bytes())
        js("showView('mail'); choose('__all__', 'Inbox')")
        wait("!!document.querySelector('.row .risk.danger')", "a scam is labelled in the list")
        js("[...document.querySelectorAll('.row')].find(r => r.querySelector('.risk.danger')).click()")
        wait("document.querySelector('.guard.danger')?.textContent.includes('Paypal')", "and explained in the message")
        shot("guard.png")
        js("window.confirm = (m) => { window.asked = m; return false; };"
           "document.querySelector('.mailframe').contentDocument.querySelector('a').click()")
        wait("(window.asked || '').startsWith('WARNING')", "its link warns before opening")
        js("window.confirm = () => true")
        js("openSettings('Security')")
        wait("!!document.getElementById('blockedEntry')", "security settings")
        type_into("#blockedEntry", "@secure-mail.example")
        js("[...document.querySelectorAll('#dialog .addRow button')].find(b => b.textContent === 'Add').click()")
        wait("S.settings.blocked.includes('@secure-mail.example')", "a domain can be blocked")
        shot("security.png")
        js("document.getElementById('dialog').close()")
        bad.replace_header("Subject", "Second attempt")
        server.deliver("alex@donamail.com", bad.as_bytes())
        js("choose('__all__', 'Inbox')")
        end = time.time() + 15
        while time.time() < end and not server.mail["alex@donamail.com"].get("Junk"):
            time.sleep(0.2)
        time.sleep(1)
        wait("![...document.querySelectorAll('.row .subject')].some(n => n.textContent === 'Second attempt')", "its new mail goes to Junk")

        # the blue bar stands in for the title bar
        import ctypes
        from ctypes import wintypes
        user = ctypes.windll.user32
        hwnd = wintypes.HWND(api._window.native.Handle.ToInt64())     # never another open Dona Mail

        def title_height():
            outer, inner = wintypes.RECT(), wintypes.POINT(0, 0)
            user.GetWindowRect(hwnd, ctypes.byref(outer))
            user.ClientToScreen(hwnd, ctypes.byref(inner))
            return inner.y - outer.top
        if title_height() > 2 and not user.IsZoomed(hwnd):
            failures.append(f"the title bar is still there ({title_height()} px)")
        if js("getComputedStyle(document.querySelector('header')).getPropertyValue('app-region')") != "drag":
            failures.append("the blue bar cannot drag the window")

        def until(test, what):
            end = time.time() + 10
            while time.time() < end and not test():
                time.sleep(0.1)
            print("ok  " if test() else "FAIL", what)
            if not test():
                failures.append(what)
        click("#maximise")
        until(lambda: user.IsZoomed(hwnd), "the maximise button works")
        wait("document.getElementById('maximise').title === 'Restore'", "and becomes restore")
        shot("maximised.png")
        click("#maximise")
        until(lambda: not user.IsZoomed(hwnd), "restore works")
        click("[data-window=minimise]")
        until(lambda: user.IsIconic(hwnd), "minimise works")
        user.PostMessageW(hwnd, 0x0112, 0xF120, 0)          # what a click on the taskbar sends
        time.sleep(1)
        shot("onebar.png")

        # ribbon
        click("#rail [data-view=mail]")
        click("[data-tab=view]")
        click("[data-do=paneRight]")
        wait("document.getElementById('content').className.includes('right')", "the View ribbon changes the layout")
        shot("ribbon-view.png")
        click("[data-do=paneBottom]")
        click("[data-tab=home]")
        shot("ribbon.png")
        click("[data-do=ribbonSize]")
        wait("document.getElementById('ribbon').classList.contains('simple')", "the ribbon can be made small")
        click("[data-do=ribbonSize]")

        # signatures
        click("[data-do=signatures]")
        wait("!!document.querySelector('.sigStudio .thumb')", "signature templates")
        js("(() => { const make = (w, h, c, t) => { const k = document.createElement('canvas'); k.width = w; k.height = h;"
           " const x = k.getContext('2d'); x.fillStyle = c; x.fillRect(0, 0, w, h); x.fillStyle = '#fff'; x.font = 'bold 44px Segoe UI';"
           " x.fillText(t, 20, h / 2 + 14); return k.toDataURL(); };"
           " const real = api; api = (n, ...a) => n === 'pick_image' ? Promise.resolve(window.nextPicture) : real(n, ...a);"
           " window.photoPicture = make(300, 300, '#8d6e63', 'Photo'); window.logoPicture = make(300, 90, '#0b6a0b', 'INSTITUTE'); })()")
        step = lambda name: js(f"document.querySelector('.steps [data-key={name}]').click()")
        step("images")
        for button, source in (("Choose photo", "photoPicture"), ("Choose logo", "logoPicture")):
            js(f"window.nextPicture = window.{source}; [...document.querySelectorAll('#dialog button')].find(b => b.textContent === '{button}').click()")
            time.sleep(0.6)
        shot("sign-images.png")
        values = {"details": (("name", "Arta Hoxha"), ("title", "Admissions Officer"), ("company", "Example Institute"),
                              ("phone", "+355 4 123"), ("website", "example.al"), ("mobile", "+355 69 123"),
                              ("whatsapp", "+355 69 123"), ("address", "Rruga e Durresit, Tirana"), ("tagline", "Study in Albania")),
                  "social": (("linkedin", "arta"), ("facebook", "arta"), ("instagram", "arta"), ("x", "arta"), ("youtube", "arta"))}
        for page, fields in values.items():
            step(page)
            for field, value in fields:
                js(f"document.querySelector('[data-add={field}]')?.click()")
                type_into(f"#sign_{field}", value)
            shot(f"sign-{page}.png")
        step("style")
        for template in ("modern", "minimal", "classic"):
            js(f"document.querySelector('.thumb[data-template={template}]').click()")
            wait("document.getElementById('signaturePreview').textContent.includes('Admissions Officer')", f"{template} preview")
            shot(f"sign-{template}.png")
        wait("S.accounts.some(a => a.signature.includes('Arta Hoxha') && a.signature.includes('Study in Albania'))",
             "the signature is saved as it is made")
        wait("S.accounts.some(a => a.signature.includes('data:image/png') && a.signatureData.photo)", "with photo and icons")
        js("document.querySelector('.modes [data-key=notice]').click()")
        wait("!!document.getElementById('noticeOn')", "the notice has its own page")
        js("document.getElementById('noticeOn').click()")
        wait("S.accounts.some(a => a.disclaimerOn)", "the notice is switched on")
        shot("notice.png")
        js("document.querySelector('.modes [data-key=code]').click()")
        wait("document.getElementById('signatureCode')?.value.includes('Arta Hoxha')", "the HTML code page")
        shot("sign-code.png")
        js("document.querySelector('.modes [data-key=template]').click()")
        js("document.querySelector('#dialog button[type=submit]').click()")
        js("S.account = S.accounts.find(a => a.disclaimerOn).address; compose('new')")
        wait("document.getElementById('body')?.textContent.includes('CONFIDENTIALITY') && "
             "document.getElementById('body').textContent.includes('Arta Hoxha')", "new mail has both")
        time.sleep(0.5)
        if "went wrong" in js("document.getElementById('toast').textContent"):
            failures.append("error while saving the signature")
        js("document.getElementById('body').scrollIntoView()")
        shot("signed.png")
        js("document.querySelector('.compose button.toggle').click()")
        wait("!document.getElementById('body').textContent.includes('CONFIDENTIALITY')", "the notice can be left off one mail")
        click("#rail [data-view=people]")

        # settings of one account
        js("openSettings('Preferences')")
        wait("document.querySelector('#dialog .picker select') && document.querySelector('#dialog').textContent.includes('Writing language')",
             "account settings have their own preferences")
        js("(() => { const s = document.querySelectorAll('.tabs + div select')[1]; s.value = 'fr'; s.onchange({target: s}); })()")
        wait("S.accounts.some(a => a.lang === 'fr')", "one account can write in French")
        shot("preferences.png")
        js("openSettings.length; document.getElementById('dialog').close()")

        # phone sync
        row = "document.querySelector('.syncRow')"
        js("openSettings('Phone sync')")
        wait(f"!!{row}", "phone sync settings")
        api.do_sync_configure([], "", {"alex@donamail.com": phone.url})
        js("document.getElementById('dialog').close()")
        time.sleep(0.5)
        js("openSettings('Phone sync')")
        wait(f"{row}?.querySelector('input[type=url]')?.value === {json.dumps(phone.url)}", "with the server address")
        js(f"{row}.querySelector('input[type=checkbox]').click()")
        wait(f"{row}.textContent.includes('Not synced yet') || {row}.textContent.includes('Synced at')", "an account is switched on")
        js("(() => { const s = document.querySelector('#dialog .form select'); s.value = 'alex@donamail.com'; s.onchange(); })()")
        wait("document.querySelector('#dialog .form select').value === 'alex@donamail.com'", "and carries the contacts")
        js("[...document.querySelectorAll('#dialog button')].find(b => b.textContent === 'Sync now').click()")
        wait(f"{row}.textContent.includes('Synced at')", "Sync now reports the result")
        time.sleep(0.5)
        shot("sync.png")
        if not (phone.calendar and phone.book):
            failures.append("nothing reached the phone server")
        js("document.getElementById('dialog').close()")

        # viewer
        click("#rail [data-view=mail]")
        js("document.querySelector('[data-do=mail]').click()")
        wait("[...document.querySelectorAll('.row .subject')].some(n => n.textContent.includes('Holiday photo'))",
             "the mail with files is listed")
        js("[...document.querySelectorAll('.row')].find(r => r.textContent.includes('Holiday photo')).click()")
        wait("document.querySelectorAll('.message .chips button').length >= 4", "attachments are listed")
        js("[...document.querySelectorAll('.chips button')].find(b => b.textContent.startsWith('photo.png')).click()")
        wait("!document.getElementById('viewer').hidden && !!document.querySelector('#viewer img')", "a picture opens in the app")
        shot("viewer.png")
        js("[...document.querySelectorAll('#viewer button')].find(b => b.textContent.startsWith('Close')).click()")
        count = len(webview.windows)
        js("[...document.querySelectorAll('.chips button')].find(b => b.textContent.startsWith('offer.pdf')).click()")
        end = time.time() + 10
        while time.time() < end and len(webview.windows) == count:
            time.sleep(0.1)
        if len(webview.windows) == count:
            failures.append("pdf window")
        else:
            time.sleep(2)
            webview.windows[-1].destroy()
            print("ok   a PDF opens in its own reader window")
        js("[...document.querySelectorAll('.chips button')].find(b => b.textContent === 'Add to calendar').click()")
        wait("document.getElementById('dialog').open && document.getElementById('dialog').textContent.includes('Interview')",
             "an invitation is shown before adding")
        js("document.querySelector('#dialog button[type=submit]').click()")
        wait("document.getElementById('toast').textContent.startsWith('Calendar: 1 added')", "and added")

        # AI and writing
        wait("!!document.querySelector('.aiBar')", "AI buttons on a message")
        js("[...document.querySelectorAll('.aiBar button')].find(b => b.textContent === 'Summarise').click()")
        wait("!!document.getElementById('aiKey') || document.querySelector('#dialog').textContent.includes('API key')",
             "without a service, AI settings open")
        time.sleep(0.5)
        shot("ai.png")
        js("document.querySelector('#dialog button[type=submit]').click()")
        click("[data-do=reply]")
        wait("!!document.getElementById('body') && document.getElementById('body').lang === 'en-GB'", "writing language is set")
        shot("reply.png")
        wait("errors.length === 0", "no script errors")
    except Exception as error:
        failures.append(str(error))
    finally:
        print("FAILED: " + ", ".join(failures) if failures else "window check passed")
        api._window.destroy()


webview.start(check, private_mode=True)
shutil.rmtree(folder, ignore_errors=True)
sys.exit(1 if failures else 0)
