# Changelog

## 2.4 (19 December 2026)

### Fixed
- Deleted messages no longer come back. On servers that only announce "move" after sign-in, a delete
  copied the message to Deleted Items and left the original in place. Android hides such messages too.

### New look, closer to Outlook
- One-line toolbar, "All Accounts" folders with accounts listed by address, a message list without
  pictures, reply buttons beside the date, and item and unread counts along the bottom

## 2.3 (19 December 2026)

### New
- A welcome screen on first start; the inbox opens once an email account has been added

## 2.2 (19 December 2026)

### Faster
- Messages open at once: recent mail is downloaded ahead of time, and opening no longer waits for the
  list to finish updating or for the server to mark it as read
- Delete, archive, flag and mark as read change on screen immediately

### New
- Server settings are found from your email address; type them by hand when they cannot be
- The installed app checks for new versions and can download and install them. Version 2.1 cannot do
  this, so install 2.2 once by hand.

### Fixed
- The window could not be moved, minimised or closed while Add account or another dialog was open
- On small or scaled screens the window and Add account did not fit
## 2.1 (19 December 2026): first public release

### New
- About window with version, release notes and a link to report problems
- Server settings fold away when the provider is recognised
- Installer shows the licence and carries version and publisher details

### Included in this release
- IMAP and SMTP accounts with unified folders and live updates
- Calendar, contacts and optional CalDAV and CardDAV sync
- HTML signatures, rich text and HTML compose, grammar check
- Warnings for phishing, forged senders and risky attachments; block list and filters
- Optional AI summaries, translation and reply suggestions with your own key

### Fixed since 2.0
- Neutral example text in the signature editor and sign-in messages

### Known limits
- Outlook.com and most Microsoft 365 mailboxes cannot be added
- No S/MIME or PGP; no built-in virus scanner
- The installer is not code-signed
