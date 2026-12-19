"""A very small IMAP and SMTP server on this PC, for the tests. Nothing leaves the machine."""
import base64
import re
import select
import smtplib
import imaplib
import socket
import socketserver
import threading
from email.message import EmailMessage

from donamail import core

PASSWORD = "test-pass-123"


def make(sender, subject, body="Dear student,\n\nYour course starts in January.", attach=False,
         day=1, to="alex@donamail.com", cc=""):
    msg = EmailMessage()
    msg["From"], msg["To"], msg["Subject"] = sender, to, subject
    if cc:
        msg["Cc"] = cc
    msg["Date"] = f"Tue, {day:02d} Dec 2026 09:30:00 +0100"
    msg["Message-ID"] = f"<{day}.{abs(hash(subject))}@example.test>"
    msg.set_content(body)
    if attach:
        msg.add_attachment(b"%PDF-1.4 test", maintype="application", subtype="pdf", filename="offer.pdf")
    return msg.as_bytes()


class Server:
    def __init__(self):
        self.mail = {}          # account -> folder -> uid -> [flags, raw]
        self.sent = []          # (recipients, raw) accepted by SMTP
        self.tokens = set()     # access tokens AUTHENTICATE accepts
        self.validity = 1
        self.can_move = True
        self.commands = []      # names of the UID commands received
        self.next_uid = 100
        self.live = []
        self.imap_port = self._serve(self._imap_handler())
        self.smtp_port = self._serve(self._smtp_handler())

    def account(self, address):
        return self.mail.setdefault(address, {"INBOX": {}, "Sent": {}, "Trash": {}})

    def deliver(self, address, raw, folder="INBOX", flags=()):
        self.next_uid += 1
        self.account(address)[folder][self.next_uid] = [set(flags), raw]
        return self.next_uid

    def drop_connections(self):
        """What a server or a sleeping laptop does to an idle connection."""
        for sock in self.live:
            try:
                sock.shutdown(socket.SHUT_RDWR)
                sock.close()
            except OSError:
                pass
        self.live.clear()

    def point_core_here(self):
        core.IMAP_HOST = core.SMTP_HOST = "127.0.0.1"
        core.IMAP_PORT, core.SMTP_PORT = self.imap_port, self.smtp_port
        imaplib.IMAP4_SSL = lambda h, p, ssl_context=None, timeout=None: imaplib.IMAP4(h, p, timeout=timeout)
        smtplib.SMTP_SSL = lambda h, p, context=None, timeout=None, local_hostname=None: smtplib.SMTP(
            h, p, timeout=timeout, local_hostname=local_hostname)

    def _serve(self, handler):
        server = socketserver.ThreadingTCPServer(("127.0.0.1", 0), handler)
        server.daemon_threads = True
        threading.Thread(target=server.serve_forever, daemon=True).start()
        return server.server_address[1]

    def _imap_handler(outer):
        class Handler(socketserver.StreamRequestHandler):
            def put(self, data):
                self.wfile.write(data if isinstance(data, bytes) else (data + "\r\n").encode())

            def handle(self):
                outer.live.append(self.connection)
                try:
                    self.talk()
                except (OSError, ValueError):
                    pass

            def talk(self):
                self.put("* OK ready")
                folders, box = None, "INBOX"
                while True:
                    line = self.rfile.readline()
                    if not line:
                        return
                    line = line.decode("utf-8", "replace").rstrip("\r\n")
                    literal, data = re.search(r"\{(\d+)\}$", line), b""
                    if literal:
                        self.put("+ go")
                        data = self.rfile.read(int(literal.group(1)))
                        self.rfile.readline()
                    tag, cmd, *rest = line.split(" ", 2)
                    rest, cmd = (rest[0] if rest else ""), cmd.upper()
                    if cmd == "CAPABILITY":
                        # like Dovecot: MOVE and UIDPLUS are only named once signed in
                        extra = " MOVE UIDPLUS" if folders is not None and outer.can_move else ""
                        self.put("* CAPABILITY IMAP4rev1 IDLE" + extra)
                    elif cmd == "IDLE":
                        self.put("+ idling")
                        count = len(folders[box])
                        while True:
                            if select.select([self.connection], [], [], 0.05)[0]:
                                self.rfile.readline()                  # DONE
                                break
                            if len(folders[box]) != count:
                                count = len(folders[box])
                                self.put(f"* {count} EXISTS")
                    elif cmd == "LOGIN":
                        address, _, password = rest.partition(" ")
                        if password.strip('"') != PASSWORD:
                            self.put(tag + " NO bad password")
                            continue
                        folders = outer.account(address.strip('"'))
                    elif cmd == "AUTHENTICATE":
                        self.put("+ ")
                        sent = base64.b64decode(self.rfile.readline()).decode()
                        found = re.match(r"user=(.*?)\x01auth=Bearer (.*?)\x01\x01$", sent)
                        if not found or found.group(2) not in outer.tokens:
                            self.put(tag + " NO bad token")
                            continue
                        folders = outer.account(found.group(1))
                    elif cmd == "LIST":
                        for name in folders:
                            flag = {"Sent": "\\Sent", "Trash": "\\Trash"}.get(name, "")
                            self.put(f'* LIST ({flag}) "/" "{name}"')
                    elif cmd == "STATUS":
                        unseen = sum("\\Seen" not in v[0] for v in folders["INBOX"].values())
                        self.put(f'* STATUS "INBOX" (UNSEEN {unseen})')
                    elif cmd in ("SELECT", "EXAMINE"):
                        box = rest.strip('"')
                        self.put(f"* {len(folders[box])} EXISTS")
                        self.put(f"* OK [UIDVALIDITY {outer.validity}] ok")
                    elif cmd == "CREATE":
                        folders[rest.strip('"')] = {}
                    elif cmd == "APPEND":
                        outer.next_uid += 1
                        folders[rest.split('"')[1]][outer.next_uid] = [{"\\Seen"}, data]
                    elif cmd == "UID":
                        self.uid(folders, folders[box], rest, data)
                    elif cmd == "LOGOUT":
                        self.put(tag + " OK")
                        return
                    self.put(tag + " OK done")

            def uid(self, folders, messages, rest, data):
                sub, _, args = rest.partition(" ")
                sub = sub.upper()
                outer.commands.append(sub)
                if sub == "SEARCH" and args.startswith("UNSEEN"):
                    self.put("* SEARCH " + " ".join(str(u) for u, v in messages.items()
                                                     if not {"\\Seen", "\\Deleted"} & v[0]))
                    return
                if sub == "SEARCH" and args == "UNDELETED":
                    self.put("* SEARCH " + " ".join(str(u) for u, v in messages.items() if "\\Deleted" not in v[0]))
                    return
                if sub == "SEARCH" and args.startswith("UID "):
                    low = int(args[4:].split(":")[0])
                    self.put("* SEARCH " + " ".join(str(u) for u in messages if u >= low))
                    return
                if sub == "SEARCH":
                    self.put("* SEARCH " + " ".join(str(u) for u, v in messages.items()
                                                     if not data or data in v[1]))
                    return
                if sub == "EXPUNGE":
                    messages.pop(int(args), None)
                    return
                which, _, args = args.partition(" ")
                uids = sorted(messages) if which == "1:*" else [int(u) for u in which.split(",")]
                for number, uid in enumerate(uids, 1):
                    if uid not in messages:
                        continue
                    flags, raw = messages[uid]
                    if sub == "FETCH" and "RFC822.SIZE" in args:
                        self.put(f"* {number} FETCH (UID {uid} RFC822.SIZE {len(raw)})")
                    elif sub == "FETCH" and "BODY" not in args:
                        self.put(f"* {number} FETCH (UID {uid} FLAGS ({' '.join(flags)}))")
                    elif sub == "FETCH":
                        self.put(f"* {number} FETCH (UID {uid} FLAGS ({' '.join(flags)}) BODY[] {{{len(raw)}}}\r\n"
                                 .encode() + raw + b")\r\n")
                    elif sub == "STORE":
                        flag = re.search(r"\\\w+", args).group(0)
                        (flags.discard if args.startswith("-") else flags.add)(flag)
                    elif sub in ("MOVE", "COPY"):
                        folders[args.strip('"')][uid] = messages[uid]
                        if sub == "MOVE":
                            del messages[uid]
        return Handler

    def _smtp_handler(outer):
        class Handler(socketserver.StreamRequestHandler):
            def handle(self):
                put = lambda s: self.wfile.write((s + "\r\n").encode())
                put("220 hi")
                recipients = []
                while True:
                    line = self.rfile.readline().decode()
                    if not line:
                        return
                    upper = line.upper()
                    if upper.startswith("EHLO"):
                        put("250-x")
                        put("250 AUTH PLAIN")
                    elif upper.startswith("AUTH"):
                        put("235 ok")
                    elif upper.startswith("RCPT"):
                        recipients.append(line.split("<")[1].split(">")[0])
                        put("250 ok")
                    elif upper.startswith("DATA"):
                        put("354 go")
                        body = []
                        while (chunk := self.rfile.readline()) != b".\r\n":
                            body.append(chunk)
                        outer.sent.append((recipients, b"".join(body)))
                        recipients = []
                        put("250 ok")
                    elif upper.startswith("QUIT"):
                        put("221 bye")
                        return
                    else:
                        put("250 ok")
        return Handler
