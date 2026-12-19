"""A picture of one app window, for the window check and the README screenshots."""
import time


def capture(window, path):
    """Draws only the app window (PrintWindow), so nothing else on the screen is captured."""
    import ctypes
    from ctypes import wintypes
    from PIL import Image
    user, gdi = ctypes.windll.user32, ctypes.windll.gdi32
    for fn in (user.GetDC, user.FindWindowW, gdi.CreateCompatibleDC, gdi.CreateCompatibleBitmap, gdi.SelectObject):
        fn.restype = ctypes.c_void_p
    time.sleep(1.5)
    hwnd = ctypes.c_void_p(window.native.Handle.ToInt64())
    box = wintypes.RECT()
    user.GetWindowRect(hwnd, ctypes.byref(box))
    width, height = box.right - box.left, box.bottom - box.top
    screen = ctypes.c_void_p(user.GetDC(None))
    memory = ctypes.c_void_p(gdi.CreateCompatibleDC(screen))
    bitmap = ctypes.c_void_p(gdi.CreateCompatibleBitmap(screen, width, height))
    gdi.SelectObject(memory, bitmap)
    user.PrintWindow(hwnd, memory, 2)
    info = ctypes.create_string_buffer(
        (40).to_bytes(4, "little") + width.to_bytes(4, "little") + (-height).to_bytes(4, "little", signed=True)
        + (1).to_bytes(2, "little") + (32).to_bytes(2, "little") + bytes(24))
    pixels = ctypes.create_string_buffer(width * height * 4)
    gdi.GetDIBits(memory, bitmap, 0, height, pixels, info, 0)
    Image.frombuffer("RGB", (width, height), pixels, "raw", "BGRX", 0, 1).save(path)
    gdi.DeleteObject(bitmap)
    gdi.DeleteDC(memory)
    user.ReleaseDC(None, screen)
