"""One blue bar, like Outlook: the Windows title bar is removed and the page draws the window buttons.

The window keeps its normal Windows frame underneath, so snapping, maximising and resizing by the
sides and bottom work as in other programs.
"""
import ctypes
from ctypes import wintypes

WM_NCCALCSIZE, WM_SYSCOMMAND = 0x0083, 0x0112
COMMANDS = {"minimise": 0xF020, "maximise": 0xF030, "restore": 0xF120, "close": 0xF060}

user32, comctl32 = ctypes.windll.user32, ctypes.windll.comctl32
SUBCLASSPROC = ctypes.WINFUNCTYPE(ctypes.c_ssize_t, wintypes.HWND, wintypes.UINT, wintypes.WPARAM,
                                  wintypes.LPARAM, ctypes.c_size_t, ctypes.c_size_t)
comctl32.SetWindowSubclass.argtypes = [wintypes.HWND, SUBCLASSPROC, ctypes.c_size_t, ctypes.c_size_t]
comctl32.DefSubclassProc.argtypes = [wintypes.HWND, wintypes.UINT, wintypes.WPARAM, wintypes.LPARAM]
comctl32.DefSubclassProc.restype = ctypes.c_ssize_t
user32.PostMessageW.argtypes = [wintypes.HWND, wintypes.UINT, wintypes.WPARAM, wintypes.LPARAM]
user32.IsZoomed.argtypes = [wintypes.HWND]
user32.SetWindowPos.argtypes = [wintypes.HWND, wintypes.HWND, ctypes.c_int, ctypes.c_int, ctypes.c_int,
                                ctypes.c_int, wintypes.UINT]


def _without_title(hwnd, message, wparam, lparam, _id, _data):
    if message == WM_NCCALCSIZE and wparam:
        rect = wintypes.RECT.from_address(lparam)        # the first field of NCCALCSIZE_PARAMS
        top = rect.top
        comctl32.DefSubclassProc(hwnd, message, wparam, lparam)
        if user32.IsZoomed(hwnd):                        # a maximised window hangs over the screen edge
            dpi = user32.GetDpiForWindow(hwnd)
            top += user32.GetSystemMetricsForDpi(33, dpi) + user32.GetSystemMetricsForDpi(92, dpi)
        rect.top = top
        return 0
    return comctl32.DefSubclassProc(hwnd, message, wparam, lparam)


_PROCEDURE = SUBCLASSPROC(_without_title)                # kept alive for as long as the program runs


def allow_dragging():
    """Lets the page mark its blue bar as the place to drag the window by. Call before any window."""
    try:
        from webview.platforms import edgechromium
        ready = edgechromium.EdgeChrome.on_webview_ready

        def on_ready(self, sender, args):
            if args.IsSuccess:                           # must be set before the page is loaded
                sender.CoreWebView2.Settings.IsNonClientRegionSupportEnabled = True
            ready(self, sender, args)
        edgechromium.EdgeChrome.on_webview_ready = on_ready
    except Exception:
        pass


def _handle(window):
    return window.native.Handle.ToInt64()


def fit(window):
    """A window larger than the screen cannot be reached to move it: keep it inside the free area."""
    try:
        from System import Action
        from System.Drawing import Rectangle, Size
        from System.Windows.Forms import Screen

        def apply():
            form = window.native
            area = Screen.FromControl(form).WorkingArea
            now = form.Bounds
            if (now.Left >= area.Left and now.Top >= area.Top and now.Right <= area.Right
                    and now.Bottom <= area.Bottom):
                return
            smallest = form.MinimumSize
            form.MinimumSize = Size(min(smallest.Width, area.Width), min(smallest.Height, area.Height))
            width, height = min(now.Width, area.Width), min(now.Height, area.Height)
            form.Bounds = Rectangle(area.Left + (area.Width - width) // 2, area.Top + (area.Height - height) // 2,
                                    width, height)
        window.native.Invoke(Action(apply))
    except Exception:
        pass


def remove_title_bar(window):
    try:
        from System import Action

        def apply():
            hwnd = _handle(window)
            comctl32.SetWindowSubclass(hwnd, _PROCEDURE, 1, 0)
            user32.SetWindowPos(hwnd, None, 0, 0, 0, 0, 0x0037)     # redraw the frame, nothing moves
        window.native.Invoke(Action(apply))
    except Exception:
        pass                                             # the normal title bar stays: still usable


def command(window, name):
    """Returns whether the window is maximised. The action itself happens just after."""
    hwnd = _handle(window)
    if name in COMMANDS:
        user32.PostMessageW(hwnd, WM_SYSCOMMAND, COMMANDS[name], 0)
    return bool(user32.IsZoomed(hwnd))
