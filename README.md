# Dona Mail: a free, private email client for Windows

Dona Mail is an open-source desktop email client for Windows 10 and 11 with an Outlook-style layout.
It works with any IMAP and SMTP mailbox, includes a calendar and contacts, warns you about phishing
and forged senders, and keeps your mail on your own computer. No advertising, no tracking, no account
with us.

**[Download for Windows](https://github.com/ma-kahar/dona-mail/releases/latest)** ·
[What's new](CHANGELOG.md) · [Report a problem](https://github.com/ma-kahar/dona-mail/issues)

There is also a [native Android app](#android), not yet on Google Play.

![Dona Mail inbox with unified folders and reading pane](docs/screenshots/inbox.png)

## Why Dona Mail

- **Familiar:** ribbon, folder pane, message list and reading pane, in light or dark
- **One inbox for everything:** several IMAP accounts with unified folders and live updates
- **Safer:** scam warnings with plain reasons, blocked remote pictures, sender blocking and filters
- **Private:** passwords and cached mail are encrypted with Windows data protection

## Screenshots

| Phishing and spoofing warnings | Dark mode |
|---|---|
| ![Warning on a phishing email that imitates PayPal](docs/screenshots/phishing-warning.png) | ![Dona Mail in dark mode](docs/screenshots/dark-mode.png) |

| Calendar | Contacts |
|---|---|
| ![Month calendar with meetings, flights and bookings](docs/screenshots/calendar.png) | ![Contacts list](docs/screenshots/contacts.png) |

![Adding an IMAP email account](docs/screenshots/add-account.png)

*All names and messages in the pictures are invented.*

## Features

**Email**
- IMAP and SMTP with SSL/TLS or STARTTLS; unencrypted connections are not offered
- Server settings found from your email address, with manual entry when they cannot be
- Messages open at once: recent mail is downloaded ahead and kept encrypted on your PC
- Tells you when a new version is out and installs it when you choose
- Search, folders, favourites, drag and drop, flags, drafts that save themselves
- Rich text and HTML compose, templates for email signatures, grammar check
- Built-in viewer for pictures, PDF, audio, video and calendar invitations

**Security**
- Warnings for forged and look-alike senders, deceptive links and risky attachments
- Block list, trusted senders and your own filter rules
- Remote pictures stay blocked until you allow them; scripts in email never run

**Organise**
- Month, week, day and agenda calendar with reminders
- Contacts with vCard and CSV import and export
- Optional CalDAV and CardDAV sync with your phone

**Optional AI**
- Summaries, translation and reply suggestions with your own API key (several providers, or a local
  model). Nothing is sent until you ask.

## Install

1. Download `DonaMail-Setup-<version>.exe` from the [latest release](https://github.com/ma-kahar/dona-mail/releases/latest).
2. Run it. It installs for your user only and needs no administrator rights.

Windows 10 (1809) or newer with the Microsoft Edge WebView2 Runtime, which Windows 11 already has.
The installer is not code-signed yet, so Windows SmartScreen may show a warning: choose
**More info**, then **Run anyway**, only if you downloaded it from this page.

## Which email providers work?

| Provider | Works? | What you need |
|---|---|---|
| Your own domain, hosting providers, Purelymail, Hostinger | Yes | Mailbox password |
| Gmail, Yahoo, iCloud | Yes | An app password |
| Outlook.com, Hotmail, most Microsoft 365 | No | Microsoft no longer accepts passwords over IMAP |

## Android

A native Kotlin app for Android 8 and newer, in [`android/`](android). It is not on Google Play yet and
there is no ready-made APK to download. So far it has been tested on an emulator only.

| Inbox | Scam warning | Dark mode |
|---|---|---|
| ![Android inbox with several messages](android/play/screenshots/1-inbox.png) | ![Android warning on a phishing email](android/play/screenshots/2-scam-warning.png) | ![Android inbox in dark mode](android/play/screenshots/5-dark.png) |

*All names and messages in the pictures are invented.*

It finds the server settings from your address and has several accounts with a combined inbox, folders,
server search, swipe actions, formatted writing, designed signatures, filters, blocked and trusted senders,
attachments, a calendar and contacts with CalDAV/CardDAV sync, optional AI help and grammar check with your
own key, new-mail notifications (checked about every 15 minutes) and the same scam and link warnings.
The pictures above show the earlier design. See its [privacy policy](PRIVACY.md) and, to build
it, [PUBLISH.md](android/PUBLISH.md).

## Privacy

Dona Mail has no server of its own and collects nothing. Your mail goes only to your mail provider.
Data is sent elsewhere only when you use an optional feature: the grammar check (LanguageTool), an AI
service you set up, or phone sync with your own server. Two other things use the internet:

- When you add an account from a provider the app does not know, the domain of your address (the part
  after @) is used to ask the domain's own servers, Mozilla Thunderbird's settings list and
  Cloudflare's DNS service for the server settings. Your address and password are not sent to them.
- The app asks GitHub whether there is a newer version. Turn this off under Settings if you prefer.

 Data stays in `%LOCALAPPDATA%\DonaMail`;
uninstalling leaves that folder in place.

## Limits

No S/MIME or PGP encryption and no built-in virus scanner; keep Microsoft Defender on. Scam and spam
warnings are checks on your PC and can miss a careful attack or flag an honest message.

## Build from source

Python 3.14 on Windows.

```powershell
pip install -r requirements.txt
python run.py
python -m unittest discover -s tests
python tests/window_check.py shots      # opens the real window against a practice server
python tools/screenshots.py             # remakes the pictures above with invented data
.\build.ps1                             # needs Inno Setup 6
```

The Android app is built separately: see [PUBLISH.md](android/PUBLISH.md).

## Licence

[MIT](LICENSE). Built with pywebview, pythonnet and tzdata, which keep their own licences.
