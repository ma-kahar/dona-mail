"""Finds the server settings from an email address. Only the domain ever leaves this PC here."""
import json
import re
import socket
import ssl
import urllib.request
import xml.etree.ElementTree as xml
from concurrent.futures import ThreadPoolExecutor

from donamail.security import domain_of


def _pair(imap, smtp, port=465):
    return (imap, 993, "ssl", smtp, port, "starttls" if port == 587 else "ssl")


PROVIDERS = {
    "gmail": _pair("imap.gmail.com", "smtp.gmail.com"),
    "yahoo": _pair("imap.mail.yahoo.com", "smtp.mail.yahoo.com"),
    "icloud": _pair("imap.mail.me.com", "smtp.mail.me.com", 587),
    "outlook": _pair("outlook.office365.com", "smtp.office365.com", 587),
    "purelymail": _pair("imap.purelymail.com", "smtp.purelymail.com"),
    "hostinger": _pair("imap.hostinger.com", "smtp.hostinger.com"),
    "zoho": _pair("imap.zoho.com", "smtp.zoho.com"),
    "zoho.eu": _pair("imap.zoho.eu", "smtp.zoho.eu"),
    "titan": _pair("imap.titan.email", "smtp.titan.email"),
    "fastmail": _pair("imap.fastmail.com", "smtp.fastmail.com"),
    "namecheap": _pair("mail.privateemail.com", "mail.privateemail.com"),
    "godaddy": _pair("imap.secureserver.net", "smtpout.secureserver.net"),
    "yandex": _pair("imap.yandex.com", "smtp.yandex.com"),
    "ionos": _pair("imap.ionos.com", "smtp.ionos.com"),
    "gmx": _pair("imap.gmx.com", "mail.gmx.com", 587),
    "aol": _pair("imap.aol.com", "smtp.aol.com"),
    "ovh": _pair("ssl0.ovh.net", "ssl0.ovh.net"),
}
# who runs the mail of a domain, told by the name of its mail exchanger
EXCHANGERS = {
    "google.com": "gmail", "googlemail.com": "gmail", "protection.outlook.com": "outlook",
    "purelymail.com": "purelymail", "hostinger.com": "hostinger", "zoho.eu": "zoho.eu", "zoho.com": "zoho",
    "titan.email": "titan", "messagingengine.com": "fastmail", "privateemail.com": "namecheap",
    "secureserver.net": "godaddy", "yandex.net": "yandex", "kundenserver.de": "ionos", "ionos.com": "ionos",
    "icloud.com": "icloud", "yahoodns.net": "yahoo", "ovh.net": "ovh",
}
KEYS = ("imapHost", "imapPort", "imapSecurity", "smtpHost", "smtpPort", "smtpSecurity")
DOMAIN = re.compile(r"[a-z0-9-]+(\.[a-z0-9-]+)+")


class _Secure(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, request, fp, code, message, headers, url):
        if not url.lower().startswith("https://"):
            return None
        return super().redirect_request(request, fp, code, message, headers, url)


def fetch(url, accept=None):
    """The text at an HTTPS address, or None."""
    try:
        request = urllib.request.Request(url, headers={"Accept": accept or "*/*", "User-Agent": "DonaMail"})
        with urllib.request.build_opener(_Secure).open(request, timeout=5) as reply:
            return reply.read(200_000).decode("utf-8", "replace")
    except Exception:
        return None


def answers(host, port, security):
    """True when something answers there, with a certificate that matches the name."""
    try:
        with socket.create_connection((host, port), timeout=3) as plain:
            if security == "ssl":
                with ssl.create_default_context().wrap_socket(plain, server_hostname=host):
                    pass
        return True
    except (OSError, ValueError):
        return False


def _found(values, source, username=""):
    return {**dict(zip(KEYS, values)), "source": source, "username": username}


def parse_config(text, address):
    """The autoconfig XML that providers and Thunderbird's public list use. Encrypted servers only."""
    if not text or "<!DOCTYPE" in text or "<!ENTITY" in text:
        return None
    try:
        root = xml.fromstring(text)
    except xml.ParseError:
        return None
    local, _, domain = address.partition("@")

    def fill(value):
        return (value or "").strip().replace("%EMAILADDRESS%", address).replace(
            "%EMAILLOCALPART%", local).replace("%EMAILDOMAIN%", domain)

    def server(tag, kind):
        for node in root.iter(tag):
            if node.get("type") != kind:
                continue
            security = {"SSL": "ssl", "STARTTLS": "starttls"}.get((node.findtext("socketType") or "").upper())
            host, port = fill(node.findtext("hostname")), (node.findtext("port") or "").strip()
            if security and port.isdigit() and 0 < int(port) < 65536 and re.fullmatch(r"[A-Za-z0-9.-]+", host):
                return (host, int(port), security), fill(node.findtext("username"))

    incoming, outgoing = server("incomingServer", "imap"), server("outgoingServer", "smtp")
    if not (incoming and outgoing):
        return None
    user = incoming[1] if incoming[1].lower() != address.lower() else ""
    return _found(incoming[0] + outgoing[0], "published settings", user)


def records(domain, kind):
    text = fetch(f"https://cloudflare-dns.com/dns-query?name={domain}&type={kind}", "application/dns-json")
    try:
        return [str(a["data"]) for a in json.loads(text).get("Answer", [])]
    except (TypeError, ValueError, KeyError):
        return []


def by_exchanger(host):
    name = host.lower().rstrip(".")
    for suffix, provider in EXCHANGERS.items():
        if name == suffix or name.endswith("." + suffix):
            return PROVIDERS[provider]
    return None


def find(address):
    """{imapHost, ..., source, username}, or None when the settings have to be typed."""
    address = (address or "").strip().lower()
    local, _, domain = address.partition("@")
    if not local or not DOMAIN.fullmatch(domain):
        return None
    with ThreadPoolExecutor(6) as pool:
        pages = pool.map(fetch, [f"https://autoconfig.{domain}/mail/config-v1.1.xml",
                                 f"https://{domain}/.well-known/autoconfig/mail/config-v1.1.xml",
                                 f"https://autoconfig.thunderbird.net/v1.1/{domain}"])
        for page in pages:
            found = parse_config(page, address)
            if found:
                return found

        exchanger = ""
        mail = [line.split() for line in records(domain, "MX")]
        mail = sorted((int(p[0]), p[1]) for p in mail if len(p) == 2 and p[0].isdigit())
        if mail:
            exchanger = mail[0][1].rstrip(".").lower()
            known = by_exchanger(exchanger)
            if known:
                return _found(known, f"who handles mail for {domain}")
            base = domain_of(exchanger)
            if base != domain:
                found = parse_config(fetch(f"https://autoconfig.thunderbird.net/v1.1/{base}"), address)
                if found:
                    return found

        def service(name, security):
            entries = [line.split() for line in records(f"{name}.{domain}", "SRV")]
            entries = sorted((int(e[0]), int(e[2]), e[3].rstrip(".")) for e in entries
                             if len(e) == 4 and e[3] != "." and e[0].isdigit() and e[2].isdigit())
            return (entries[0][2], entries[0][1], security) if entries else None

        incoming = service("_imaps._tcp", "ssl")
        outgoing = service("_submissions._tcp", "ssl") or service("_submission._tcp", "starttls")
        # a record that points elsewhere could have been forged: only the same domain is used unasked
        if incoming and outgoing and all(domain_of(s[0]) == domain_of(domain) for s in (incoming, outgoing)):
            return _found(incoming + outgoing, "the domain's service records")

        def first(choices):
            for choice, ok in zip(choices, pool.map(lambda c: answers(*c), choices)):
                if ok:
                    return choice

        hosts = [f"imap.{domain}", f"mail.{domain}"]
        if exchanger and domain_of(exchanger) == domain_of(domain):
            hosts.append(exchanger)
        incoming = first([(host, 993, "ssl") for host in hosts])
        if not incoming:
            return None
        names = dict.fromkeys([f"smtp.{domain}", f"mail.{domain}", incoming[0]])
        outgoing = first([(h, p, s) for h in names for p, s in ((465, "ssl"), (587, "starttls"))])
        return _found(incoming + outgoing, f"servers found at {domain}") if outgoing else None
