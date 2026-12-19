"""A small CalDAV and CardDAV server for tests: one user, one calendar, one address book."""
import base64
import re
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import unquote
from xml.sax.saxutils import escape

PASSWORD = "secret"
NS = 'xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav" xmlns:a="urn:ietf:params:xml:ns:carddav"'


class Dav:
    def __init__(self):
        self.items = {"/cal/default/": {}, "/book/default/": {}}       # collection: {path: (etag, text)}
        self.version = 0
        dav = self

        class Handler(BaseHTTPRequestHandler):
            def log_message(self, *args):
                pass

            def reply(self, code, body="", headers=None):
                data = body.encode()
                self.send_response(code)
                for key, value in (headers or {}).items():
                    self.send_header(key, value)
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                self.wfile.write(data)

            def begin(self):
                self.body = self.rfile.read(int(self.headers.get("Content-Length") or 0)).decode()
                expected = "Basic " + base64.b64encode(f"alex@donamail.com:{PASSWORD}".encode()).decode()
                if self.headers.get("Authorization") != expected:
                    self.reply(401)
                    return False
                self.path = unquote(self.path)
                return True

            def multi(self, entries):
                out = "".join(f"<d:response><d:href>{h}</d:href><d:propstat><d:prop>{p}</d:prop>"
                              "<d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>" for h, p in entries)
                self.reply(207, f'<?xml version="1.0"?><d:multistatus {NS}>{out}</d:multistatus>')

            def do_PROPFIND(self):
                if not self.begin():
                    return
                if self.path.startswith("/.well-known/"):
                    return self.reply(301, headers={"Location": "/"})
                if "current-user-principal" in self.body:
                    return self.multi([(self.path, "<d:current-user-principal><d:href>/me/</d:href></d:current-user-principal>")])
                if "calendar-home-set" in self.body:
                    return self.multi([(self.path, "<c:calendar-home-set><d:href>/cal/</d:href></c:calendar-home-set>")])
                if "addressbook-home-set" in self.body:
                    return self.multi([(self.path, "<a:addressbook-home-set><d:href>/book/</d:href></a:addressbook-home-set>")])
                if self.path in ("/cal/", "/book/"):
                    kind = "<c:calendar/>" if self.path == "/cal/" else "<a:addressbook/>"
                    return self.multi([(self.path + "default/", f"<d:resourcetype><d:collection/>{kind}</d:resourcetype>")])
                found = dav.items.get(self.path, {})
                self.multi([(self.path, "<d:resourcetype><d:collection/></d:resourcetype>")] +
                           [(p, f"<d:getetag>{e}</d:getetag><d:resourcetype/>") for p, (e, _) in found.items()])

            def do_REPORT(self):
                if not self.begin():
                    return
                tag = "c:calendar-data" if self.path.startswith("/cal/") else "a:address-data"
                found = dav.items[self.path]
                wanted = [unquote(h) for h in re.findall(r"<d:href>(.*?)</d:href>", self.body)]
                self.multi([(h, f"<d:getetag>{found[h][0]}</d:getetag><{tag}>{escape(found[h][1])}</{tag}>")
                            for h in wanted if h in found])

            def do_PUT(self):
                if not self.begin():
                    return
                found = dav.items[self.path.rsplit("/", 1)[0] + "/"]
                old = found.get(self.path)
                match = self.headers.get("If-Match")
                if (self.headers.get("If-None-Match") and old) or (match and (not old or old[0] != match)):
                    return self.reply(412)
                dav.put(self.path, self.body)
                self.reply(201)

            def do_DELETE(self):
                if not self.begin():
                    return
                dav.items[self.path.rsplit("/", 1)[0] + "/"].pop(self.path, None)
                self.reply(204)

        self.server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        threading.Thread(target=self.server.serve_forever, daemon=True).start()
        self.url = f"http://127.0.0.1:{self.server.server_address[1]}/"

    def put(self, path, text):
        self.version += 1
        self.items[path.rsplit("/", 1)[0] + "/"][path] = (f'"{self.version}"', text)

    @property
    def calendar(self):
        return self.items["/cal/default/"]

    @property
    def book(self):
        return self.items["/book/default/"]

    def close(self):
        self.server.shutdown()
        self.server.server_close()
