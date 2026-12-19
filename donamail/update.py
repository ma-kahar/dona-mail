"""New versions: asks GitHub for the latest release, checks the download and hands it to the installer."""
import hashlib
import json
import os
import subprocess
import tempfile
import urllib.request
from pathlib import Path

from donamail import core

REPOSITORY = "ma-kahar/dona-mail"
LATEST = f"https://api.github.com/repos/{REPOSITORY}/releases/latest"
DOWNLOADS = f"https://github.com/{REPOSITORY}/releases/download/"
LIMIT = 200_000_000


def number(version):
    parts = str(version).lstrip("vV").split(".")
    try:
        found = [int(p) for p in parts]
    except ValueError:
        return ()
    while found and found[-1] == 0:             # "2.2.0" is "2.2"
        found.pop()
    return tuple(found)


def newer(release, current):
    """{version, notes, url, asset, digest} if the release is a later version with an installer, else None."""
    version = str(release.get("tag_name", "")).lstrip("vV")
    if release.get("draft") or release.get("prerelease") or not number(version) > number(current):
        return None
    for asset in release.get("assets", []):
        url, digest = str(asset.get("browser_download_url", "")), str(asset.get("digest") or "")
        if (str(asset.get("name", "")).endswith(".exe") and url.startswith(DOWNLOADS)
                and digest.startswith("sha256:")):
            return {"version": version, "notes": str(release.get("body") or "")[:2000],
                    "url": f"https://github.com/{REPOSITORY}/releases/tag/{release['tag_name']}",
                    "asset": url, "digest": digest[7:].lower()}
    return None


def check(current):
    request = urllib.request.Request(LATEST, headers={"Accept": "application/vnd.github+json",
                                                      "User-Agent": "DonaMail"})
    try:
        with urllib.request.urlopen(request, timeout=10) as reply:
            return newer(json.loads(reply.read(500_000)), current)
    except (OSError, ValueError):
        raise core.MailError("Could not check for updates. Check the internet connection.")


def download(info, folder=None):
    """The installer, only if it is exactly the file the release lists."""
    folder = Path(folder or tempfile.mkdtemp(prefix="donamail-update-"))
    path = folder / f"DonaMail-Setup-{'.'.join(map(str, number(info['version'])))}.exe"
    total, digest = 0, hashlib.sha256()
    request = urllib.request.Request(info["asset"], headers={"User-Agent": "DonaMail"})
    try:
        with urllib.request.urlopen(request, timeout=60) as reply, open(path, "wb") as file:
            while chunk := reply.read(1 << 20):
                total += len(chunk)
                if total > LIMIT:
                    raise core.MailError("The download is larger than expected.")
                digest.update(chunk)
                file.write(chunk)
    except OSError:
        path.unlink(missing_ok=True)
        raise core.MailError("The update could not be downloaded. Try again later.")
    if digest.hexdigest() != info["digest"]:
        path.unlink(missing_ok=True)
        raise core.MailError("The downloaded file does not match the release, so it was not run.")
    return path


def install_after_exit(path):
    """Starts the installer once this program has closed, as it cannot replace a running one."""
    powershell = Path(os.environ.get("SystemRoot", r"C:\Windows")) / "System32/WindowsPowerShell/v1.0/powershell.exe"
    script = ("Wait-Process -Id $env:DONA_PID -Timeout 60 -ErrorAction SilentlyContinue; "
              "Start-Process -FilePath $env:DONA_SETUP")
    subprocess.Popen([str(powershell), "-NoProfile", "-NonInteractive", "-Command", script],
                     env={**os.environ, "DONA_PID": str(os.getpid()), "DONA_SETUP": str(path)},
                     creationflags=subprocess.CREATE_NO_WINDOW)
