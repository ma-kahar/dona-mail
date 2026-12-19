"""Windows extras: native notifications and allowing only one running copy."""
import ctypes
import os
import subprocess
import sys
import threading
from pathlib import Path

APP_ID = "DonaMobility.DonaMail"

# The title and text come from emails, so they are passed as environment variables and written
# into the notification as plain text nodes: they are never part of the script or the XML markup.
SCRIPT = r"""
$ErrorActionPreference = 'Stop'
[Windows.UI.Notifications.ToastNotificationManager, Windows.UI.Notifications, ContentType = WindowsRuntime] | Out-Null
$xml = [Windows.UI.Notifications.ToastNotificationManager]::GetTemplateContent('ToastText02')
$nodes = $xml.GetElementsByTagName('text')
$nodes.Item(0).AppendChild($xml.CreateTextNode($env:DONA_TITLE)) | Out-Null
$nodes.Item(1).AppendChild($xml.CreateTextNode($env:DONA_BODY)) | Out-Null
$toast = [Windows.UI.Notifications.ToastNotification]::new($xml)
[Windows.UI.Notifications.ToastNotificationManager]::CreateToastNotifier($env:DONA_APP).Show($toast)
"""


def register(icon=None):
    """Tell Windows the name (and picture) to show on notifications."""
    try:
        import winreg
        with winreg.CreateKey(winreg.HKEY_CURRENT_USER, rf"Software\Classes\AppUserModelId\{APP_ID}") as key:
            winreg.SetValueEx(key, "DisplayName", 0, winreg.REG_SZ, "Dona Mail")
            if icon and Path(icon).exists():
                winreg.SetValueEx(key, "IconUri", 0, winreg.REG_SZ, str(icon))
        ctypes.windll.shell32.SetCurrentProcessExplicitAppUserModelID(APP_ID)
    except (OSError, AttributeError, ImportError):
        pass


def show(title, body):
    """Returns at once; the notification is raised in the background."""
    def run():
        clean = lambda text: "".join(c for c in str(text) if c >= " " or c == "\n")[:250]
        env = {**os.environ, "DONA_TITLE": clean(title), "DONA_BODY": clean(body), "DONA_APP": APP_ID}
        powershell = Path(os.environ.get("SystemRoot", r"C:\Windows")) / "System32/WindowsPowerShell/v1.0/powershell.exe"
        try:
            subprocess.run([str(powershell), "-NoProfile", "-NonInteractive", "-Command", SCRIPT], env=env,
                           capture_output=True, timeout=30, creationflags=subprocess.CREATE_NO_WINDOW)
        except (OSError, subprocess.SubprocessError):
            pass
    threading.Thread(target=run, daemon=True).start()


def only_instance():
    """False if Dona Mail is already open; its window is then brought to the front."""
    if sys.platform != "win32":
        return True
    kernel, user = ctypes.windll.kernel32, ctypes.windll.user32
    only_instance.handle = kernel.CreateMutexW(None, False, "Local\\DonaMailRunning")
    if kernel.GetLastError() != 183:            # ERROR_ALREADY_EXISTS
        return True
    user.FindWindowW.restype = ctypes.c_void_p
    window = user.FindWindowW(None, "Dona Mail")
    if window:
        user.ShowWindow(ctypes.c_void_p(window), 9)
        user.SetForegroundWindow(ctypes.c_void_p(window))
    return False
