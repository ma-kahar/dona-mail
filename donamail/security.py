"""Spotting forged, phishing and spam mail. Everything is checked on this PC; nothing is sent anywhere.

These are warnings from signs in the message, not a guarantee: a careful scam can pass every test,
and an honest mail can trip one. So the app explains each reason and lets the person decide.
"""
import re
from email.utils import getaddresses
from html.parser import HTMLParser
from urllib.parse import urlsplit

DANGER, CAUTION = "danger", "caution"

# brand: the other domains it writes from (its own name with any ending is accepted too)
BRANDS = {
    "paypal": (), "google": ("gmail.com", "googlemail.com", "youtube.com"), "netflix": (), "dropbox": (),
    "microsoft": ("microsoftonline.com", "office.com", "office365.com", "outlook.com", "live.com", "sharepoint.com"),
    "apple": ("icloud.com", "me.com"), "amazon": ("amazonses.com", "amazonaws.com"),
    "facebook": ("facebookmail.com", "meta.com"), "instagram": ("facebook.com", "meta.com"),
    "linkedin": (), "docusign": ("docusign.net",), "whatsapp": ("facebook.com",), "purelymail": (),
    "hostinger": (), "yahoo": (), "revolut": (), "fedex": (), "westernunion": (),
}
SHORTENERS = {"bit.ly", "tinyurl.com", "goo.gl", "t.co", "ow.ly", "is.gd", "buff.ly", "rebrand.ly", "cutt.ly", "shorturl.at"}
PROGRAMS = set(".exe .scr .com .pif .bat .cmd .ps1 .vbs .vbe .js .jse .wsf .hta .msi .msix .jar .lnk .reg .iso .img "
               ".vhd .cpl .dll .apk".split())
RISKY = set(".htm .html .shtml .svg .docm .xlsm .pptm .one".split())      # login pages and macros
PRESSURE = re.compile(
    r"verify (your|the) (account|identity|email)|confirm your (password|account|identity)|"
    r"password (will |has |is about to )?expire|account (has been |will be |is )?(suspended|locked|limited|closed)|"
    r"unusual (sign-?in|activity|login)|you have won|lottery|gift ?cards?|bitcoin|crypto ?wallet|"
    r"v[ée]rifiez votre compte|votre mot de passe expire|compte (a [ée]t[ée] )?suspendu", re.I)
BANK = re.compile(r"(new|changed|updated) (bank|payment) (account|details)|bank details (have|has) changed|"
                  r"nouvelles coordonn[ée]es bancaires", re.I)
SECOND_LEVEL = {"co", "com", "org", "net", "gov", "ac", "edu"}
NOT_DOMAINS = {"pdf", "doc", "docx", "xls", "xlsx", "jpg", "jpeg", "png", "gif", "zip", "html", "htm", "txt", "php"}


def domain_of(host):
    """"mail.example.co.uk" -> "example.co.uk"."""
    parts = (host or "").lower().strip(". ").split(".")
    keep = 3 if len(parts) > 2 and len(parts[-1]) == 2 and parts[-2] in SECOND_LEVEL else 2
    return ".".join(parts[-keep:])


def _plain(name):
    return name.replace("rn", "m").replace("vv", "w").translate(str.maketrans("015", "ols"))


def _one_apart(a, b):
    if abs(len(a) - len(b)) > 1 or a == b:
        return False
    if len(a) > len(b):
        a, b = b, a
    i = 0
    while i < len(a) and a[i] == b[i]:
        i += 1
    return a[i + (len(a) == len(b)):] == b[i + 1:]


def _is_brand(domain, brand):
    return domain.split(".")[0] == brand or domain in BRANDS[brand]


def lookalike(domain, trusted):
    """The well-known or familiar domain this one imitates, or ""."""
    familiar = set(trusted) | {f"{b}.com" for b in BRANDS} | {d for others in BRANDS.values() for d in others}
    if not domain or domain in familiar or any(_is_brand(domain, b) for b in BRANDS):
        return ""
    name = domain.split(".")[0]
    for other in sorted(familiar):
        wanted = other.split(".")[0]
        if name != wanted and (_plain(name) == _plain(wanted) or len(wanted) >= 6 and _one_apart(name, wanted)):
            return other
    for brand in BRANDS:                                      # "paypal-secure.com"
        if brand in re.split(r"[-_]", name) and name != brand:
            return f"{brand}.com"
    return ""


class _Links(HTMLParser):
    def __init__(self):
        super().__init__()
        self.links, self.current, self.trackers = [], None, 0

    def handle_starttag(self, tag, attrs):
        attrs = dict(attrs)
        if tag == "a" and attrs.get("href"):
            self.current = [attrs["href"].strip(), ""]
            self.links.append(self.current)
        elif tag == "img" and re.match(r"https?:", attrs.get("src") or attrs.get("data-blocked-src") or "", re.I):
            self.trackers += attrs.get("width") in ("0", "1") and attrs.get("height") in ("0", "1")

    def handle_endtag(self, tag):
        if tag == "a":
            self.current = None

    def handle_data(self, data):
        if self.current:
            self.current[1] += data


def check_link(url, text, sender_domain=""):
    """(level, why) for one link, or None."""
    try:
        parts = urlsplit(url)
        host = (parts.hostname or "").lower()
    except ValueError:
        return DANGER, "A link has a broken web address."
    if parts.scheme.lower() not in ("http", "https") or not host:
        return None
    target = domain_of(host)
    shown = re.match(r"\s*(?:https?://)?((?:[\w-]+\.)+[a-z]{2,})(?=[/:?#\s]|$)", text or "", re.I)
    if shown and shown.group(1).rsplit(".", 1)[-1].lower() not in NOT_DOMAINS:
        wanted = domain_of(shown.group(1))
        if wanted != target and not (sender_domain and target == sender_domain):
            return DANGER, f"A link shows {wanted} but really opens {target}."
    if "@" in parts.netloc:
        return DANGER, f"A link hides where it goes: it really opens {host}."
    if re.fullmatch(r"[\d.]+|[0-9a-f:]+", host):
        return CAUTION, f"A link goes to a bare internet address ({host}) instead of a name."
    if any(label.startswith("xn--") for label in host.split(".")) or not host.isascii():
        return CAUTION, f"A link uses look-alike foreign letters ({host})."
    fake = lookalike(target, [])
    if fake:
        return DANGER, f"A link goes to {target}, which imitates {fake}."
    if target in SHORTENERS:
        return CAUTION, f"A shortened link ({target}) hides its real destination."
    return None


def authentication(header, provider, imap_host, account):
    """"verified", "failed", "weak" or "unknown", from what the receiving server wrote.

    Only the top header counts, and only when it names this mailbox's own provider:
    anything else could have been written by the sender.
    """
    value = " ".join((header or "").split())
    if not value:
        return "unknown"
    server = value.split(";")[0].split(" ")[0]
    ours = {domain_of(imap_host), domain_of(account.rsplit("@", 1)[-1])}
    ours |= {"gmail": {"google.com"}, "outlook": {"outlook.com", "microsoft.com"}, "yahoo": {"yahoo.com"},
             "purelymail": {"purelymail.com"}, "icloud": {"icloud.com", "apple.com"}}.get(provider, set())
    if not (domain_of(server) in ours or provider == "outlook" and "=" in server):
        return "unknown"
    found = {}
    for check, result in re.findall(r"\b(spf|dkim|dmarc)=(\w+)", value, re.I):
        found.setdefault(check.lower(), result.lower())
    if found.get("dmarc") == "fail":
        return "failed"
    if found.get("dmarc") == "pass":
        return "verified"
    if found.get("spf") in ("fail", "softfail") and found.get("dkim") != "pass":
        return "weak"
    return "unknown"


def listed(address, entries):
    """Is the address, or its whole domain ("@example.com"), in a blocked or trusted list?"""
    address = address.lower()
    return any(address == e or e.startswith("@") and address.endswith(e) for e in entries)


def analyse(sender, reply_to="", subject="", html="", text="", files=(), auth="unknown", spam=False,
            known=None, own=(), safe=(), blocked=()):
    """{level, spam, verified, reasons: [text], links: {url: why}, trackers, address}.

    known: {person's name in lower case: {their addresses}}; own: your addresses.
    """
    # read the address the way it is shown: a badly written sender must not slip past as "no address"
    angle = re.match(r"(.*?)<([^<>]*)>\s*$", sender or "", re.S)
    name, address = (angle.group(1).strip().strip('"'), angle.group(2)) if angle else ("", (sender or "").strip())
    address = address.strip().lower()
    domain = domain_of(address.rsplit("@", 1)[-1]) if "@" in address else ""
    known = known or {}
    trusted = listed(address, safe)
    reasons, links, parser = [], {}, _Links()

    def flag(level, why):
        if (level, why) not in reasons:
            reasons.append((level, why))

    if auth == "failed":
        flag(DANGER, f"The sender could not be verified: {domain or 'the domain'} did not send this message. It may be forged.")
    elif auth == "weak":
        flag(CAUTION, "The server this came from is not one the sender's domain allows.")

    if not trusted:
        shown = re.search(r"[\w.+-]+@[\w-]+\.[\w.-]+", name or "")
        if shown and shown.group(0).lower() != address:
            flag(DANGER, f"The name shows {shown.group(0)} but the message is from {address}.")
        familiar = {domain_of(a.rsplit("@", 1)[-1]) for a in own} | {
            domain_of(a.rsplit("@", 1)[-1]) for addresses in known.values() for a in addresses}
        fake = lookalike(domain, familiar)
        if fake:
            flag(DANGER, f"The sender's domain {domain} imitates {fake}.")
        squashed = re.sub(r"[^a-z]", "", (name or "").lower())
        words = set(re.findall(r"[a-z]+", (name or "").lower()))
        for brand in BRANDS:
            if (brand in words or squashed == brand) and domain and not _is_brand(domain, brand):
                flag(DANGER, f"It calls itself {brand.title()} but is sent from {domain}.")
        theirs = known.get(" ".join((name or "").lower().split()))
        if theirs and address not in theirs and address not in own:
            flag(CAUTION, f"You know {name}, but this is not their usual address.")
        answer = getaddresses([reply_to]) if reply_to else []
        if answer and "@" in answer[0][1] and domain_of(answer[0][1].rsplit("@", 1)[-1]) != domain:
            flag(CAUTION, f"A reply would go to a different address: {answer[0][1]}.")

    if html:
        parser.feed(html)
        if not trusted:
            for url, label in parser.links[:200]:
                found = check_link(url, label, domain)
                if found:
                    links[url] = found[1]
                    flag(*found)

    words = f"{subject}\n{text}"[:20000]
    has_link = bool(parser.links) or bool(re.search(r"https?://", text or ""))
    if not trusted and PRESSURE.search(words) and has_link:
        flag(CAUTION, "It presses you to act on an account, password or prize through a link, as scams do.")
    if BANK.search(words):
        flag(CAUTION, "It speaks of new bank or payment details. Confirm them by phone before paying anything.")

    for file in files:
        ending = "." + file.rsplit(".", 1)[-1].lower() if "." in file else ""
        if ending in PROGRAMS:
            flag(DANGER, f"The attachment {file} is a program. Do not run it.")
        elif ending in RISKY:
            flag(CAUTION, f"The attachment {file} can hold a fake sign-in page or macros.")

    level = DANGER if any(r[0] == DANGER for r in reasons) else CAUTION if reasons else ""
    return {"level": level, "spam": bool(spam) or listed(address, blocked), "trusted": trusted,
            "verified": auth == "verified", "reasons": [why for _, why in sorted(reasons, key=lambda r: r[0] != DANGER)],
            "links": links, "trackers": parser.trackers, "address": address}


def marked_spam(flag, status):
    """What the provider's own spam filter wrote."""
    return (flag or "").strip().lower() == "yes" or (status or "").strip().lower().startswith("yes")
