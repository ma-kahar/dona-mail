"""Takes the README pictures from the real window, with invented people and a practice mail server.

    python tools/screenshots.py
"""
import shutil
import sys
import tempfile
import time
from email.message import EmailMessage
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path[:0] = [str(ROOT / "tests"), str(ROOT)]

import webview                                    # noqa: E402
from PIL import Image                             # noqa: E402

from capture import capture                       # noqa: E402
from fake_server import PASSWORD, Server          # noqa: E402
from donamail import core, main                   # noqa: E402

OUT = ROOT / "docs" / "screenshots"
ME, HOME = "alex@northwind.example", "alex@fabrikam.example"
server = Server()
server.point_core_here()
folder = Path(tempfile.mkdtemp())
engine = core.Core(app_dir=folder, data_dir=folder / "data")


def mail(to, sender, subject, text, day, html=None, flags=(), attach=None):
    msg = EmailMessage()
    msg["From"], msg["To"], msg["Subject"] = sender, to, subject
    msg["Date"] = f"{day} Dec 2026 {9 + day % 7:02d}:{day * 7 % 60:02d}:00 +0100"
    msg.set_content(text)
    if html:
        msg.add_alternative(html, subtype="html")
    if attach:
        msg.add_attachment(b"%PDF-1.4 sample", maintype="application", subtype="pdf", filename=attach)
    server.deliver(to, msg.as_bytes(), flags=flags)


SEEN = ("\\Seen",)
mail(ME, "Priya Raman <priya@northwind.example>", "Project plan for January",
     "Hi Alex, here is the plan we discussed.", 18,
     html="<p>Hi Alex,</p><p>Here is the plan we discussed. Three things for January:</p><ul>"
          "<li>Finish the new website by the 15th</li><li>Send the client proposal</li>"
          "<li>Book the team workshop</li></ul><p>Could you look at it before Monday?</p><p>Thanks,<br>Priya</p>",
     attach="January plan.pdf")
mail(ME, "Daniel Okafor <daniel@contoso.example>", "Meeting moved to Tuesday", "Can we meet on Tuesday at 10:00 instead?", 17)
mail(ME, "Sofia Marin <sofia@northwind.example>", "Photos from the workshop", "I have uploaded the photos.", 16, flags=SEEN)
mail(ME, "Lucas Weber <lucas@tailwind.example>", "Invoice 2026-118", "Please find this month's invoice.", 15,
     attach="Invoice-2026-118.pdf", flags=SEEN)
mail(HOME, "City Library <hello@library.example>", "Your books are due soon", "Two books are due next week.", 14, flags=SEEN)
mail(HOME, "Emma Lind <emma@fabrikam.example>", "Weekend plans", "Are you free on Saturday?", 13, flags=SEEN)
mail(ME, "PayPal <help@secure-mail.example>", "Your account is suspended", "Verify your account now.", 19,
     html='<p>Dear customer,</p><p>Your account is suspended. Verify your account within 24 hours:</p>'
          '<p><a href="https://login.evil.example/x">www.paypal.com</a></p>')

try:                                          # real pixel sizes for the pictures
    import ctypes
    ctypes.windll.shcore.SetProcessDpiAwareness(1)
except (AttributeError, OSError):
    pass
for address, name in ((ME, "Alex Morgan"), (HOME, "Alex at home")):
    engine.add_account({"address": address, "name": name, "provider": "purelymail"}, PASSWORD)
api = main.create(engine, lambda title, body: None)
for name, email, company, phone in (("Priya Raman", "priya@northwind.example", "Northwind", "+44 20 7946 0101"),
                                    ("Daniel Okafor", "daniel@contoso.example", "Contoso", "+44 20 7946 0102"),
                                    ("Sofia Marin", "sofia@northwind.example", "Northwind", "+44 20 7946 0103"),
                                    ("Lucas Weber", "lucas@tailwind.example", "Tailwind", "+44 20 7946 0104"),
                                    ("Emma Lind", "emma@fabrikam.example", "Fabrikam", "+44 20 7946 0105")):
    api._book.save_contact({"name": name, "emails": [email], "company": company, "phone": phone})
for title, kind, start, end in (("Team stand-up", "meeting", "07T09:30", "07T10:00"), ("Client call", "meeting", "09T14:00", "09T15:00"),
                                ("Flight to Lisbon", "flight", "11T07:45", "11T10:30"), ("Dentist", "appointment", "15T11:00", "15T11:45"),
                                ("Project review", "meeting", "18T15:00", "18T16:00"), ("Workshop", "other", "21T10:00", "21T16:00"),
                                ("Dinner booking", "booking", "23T19:30", "23T21:00")):
    api._book.save_event({"title": title, "type": kind, "start": f"2026-12-{start}", "end": f"2026-12-{end}"})


def js(code):
    return api._window.evaluate_js(code)


def wait(condition):
    end = time.time() + 20
    while not js(condition):
        if time.time() > end:
            raise RuntimeError(f"not reached: {condition}")
        time.sleep(0.1)


def shot(name):
    js("document.getElementById('toast').textContent = ''; document.getElementById('toast').classList.remove('show');"
       "document.getElementById('toast').hidden = true")
    path = OUT / f"{name}.png"
    capture(api._window, path)
    with Image.open(path) as picture:              # without the invisible resize borders of the window
        trimmed = picture.crop((8, 0, picture.width - 8, picture.height - 8))
    trimmed.save(path, optimize=True)
    js("document.getElementById('toast').hidden = false")
    print("saved", name)


def open_message(subject):
    wait(f"[...document.querySelectorAll('.row .subject')].some(n => n.textContent === {subject!r})")
    js(f"[...document.querySelectorAll('.row')].find(r => r.querySelector('.subject').textContent === {subject!r}).click()")
    wait(f"document.querySelector('.message h1')?.textContent === {subject!r}")
    time.sleep(1)


def take():
    try:
        OUT.mkdir(parents=True, exist_ok=True)
        open_message("Project plan for January")
        shot("inbox")
        open_message("Your account is suspended")
        shot("phishing-warning")
        js("showView('calendar'); setting({ calView: 'month' }).then(drawCalendar)")
        wait("!!document.querySelector('.month')")
        time.sleep(1)
        shot("calendar")
        js("showView('people'); drawPeople()")
        time.sleep(1)
        shot("contacts")
        js("showView('mail'); setting({ theme: 'dark' })")
        open_message("Project plan for January")
        shot("dark-mode")
        js("setting({ theme: 'light' }).then(() => addAccount())")
        wait("!!document.getElementById('newAddress')")
        js("(() => { const e = document.getElementById('newAddress'); e.value = 'you@gmail.com';"
           " e.dispatchEvent(new Event('input', {bubbles: true})); })()")
        shot("add-account")
    finally:
        api._window.destroy()


webview.start(take, private_mode=True)
shutil.rmtree(folder, ignore_errors=True)
