# Dona Mail for Android: privacy policy

Last updated: 19 December 2026

Dona Mail is an email app that connects your phone directly to your own mail server. The developer runs no server for it and receives no data from it.

**What the app handles, and where it stays**

- Your email address, password and server settings are stored on your phone, encrypted with a key held in the Android Keystore. They are sent only to your mail server, to sign in.
- Your messages and attachments travel between your phone and your mail server over an encrypted connection. The developer cannot see them.
- Recently received messages (downloaded ahead so they open at once), message lists, drafts, signatures, contacts, calendar events and any AI key are kept on your phone, encrypted the same way.
- Scam and spam checks run on your phone. Nothing is sent anywhere to be checked.
- There are no ads, analytics, tracking or crash reporting.

**When something else is contacted**

- **Finding server settings at sign-in.** For providers the app does not already know, the domain of your address (the part after @, never the whole address or your password) is used to ask your domain's own servers, Mozilla Thunderbird's public settings list (autoconfig.thunderbird.net) and Cloudflare's DNS service (cloudflare-dns.com).
- **Calendar and contact sync**, only if you turn it on: your events, contacts, user name and password go to the CalDAV/CardDAV server you chose, over HTTPS.
- **AI help**, only if you add your own key and press Summarize, Translate, Draft a reply or Improve: the text of that message goes to the AI service you chose, under your account and its terms.
- **Grammar check**, only after you allow it and press it: the words you wrote go to LanguageTool (languagetool.org). The signature and the quoted message are not sent.
- Pictures linked inside a message are not loaded unless you ask, or turn loading on in Settings. Loading them contacts the sender's picture server, which can then see your IP address and that the message was opened.
- A link you choose to open is opened by your browser.

**Permissions**

- Internet: to reach your mail server and the services above.
- Notifications: to tell you about new mail and calendar reminders.

**Removing your data**

Remove an account in Settings, or uninstall the app, and what it stored on the phone is deleted. Mail on your server is not touched.

**Contact**

Questions: https://github.com/ma-kahar/dona-mail/issues
