#!/usr/bin/env python3
"""Prefer the real javaw.exe game window, not Lunar's Electron launcher window."""
from pathlib import Path
import sys


def main(source_root: str) -> None:
    app = Path(source_root) / "speed_telly_bridge.py"
    source = app.read_text(encoding="utf-8").replace("\r\n", "\n")

    cls = source.find("    class Win32Backend(Backend):")
    if cls < 0:
        raise RuntimeError("Win32Backend class not found.")
    start = source.find("        def refresh(self):", cls)
    end = source.find("        def focus_game(self):", start)
    if start < 0 or end < 0:
        raise RuntimeError("Win32Backend.refresh() section not found.")

    replacement = r'''        @staticmethod
        def _owner_info(hwnd):
            pid = wintypes.DWORD(0)
            U32.GetWindowThreadProcessId(hwnd, ctypes.byref(pid))
            if not pid.value:
                return None, ""
            kernel = ctypes.windll.kernel32
            kernel.OpenProcess.argtypes = [wintypes.DWORD, wintypes.BOOL, wintypes.DWORD]
            kernel.OpenProcess.restype = wintypes.HANDLE
            kernel.QueryFullProcessImageNameW.argtypes = [
                wintypes.HANDLE, wintypes.DWORD, wintypes.LPWSTR,
                ctypes.POINTER(wintypes.DWORD)
            ]
            kernel.QueryFullProcessImageNameW.restype = wintypes.BOOL
            kernel.CloseHandle.argtypes = [wintypes.HANDLE]
            kernel.CloseHandle.restype = wintypes.BOOL
            handle = kernel.OpenProcess(0x1000, False, pid.value)
            if not handle:
                return int(pid.value), ""
            try:
                size = wintypes.DWORD(32768)
                buffer = ctypes.create_unicode_buffer(size.value)
                if kernel.QueryFullProcessImageNameW(handle, 0, buffer, ctypes.byref(size)):
                    return int(pid.value), buffer.value
                return int(pid.value), ""
            finally:
                kernel.CloseHandle(handle)

        def refresh(self):
            found = []
            foreground = U32.GetForegroundWindow()

            def cb(hwnd, _):
                if not U32.IsWindowVisible(hwnd):
                    return True
                title = self._title(hwnd)
                lowered = title.lower()
                if "minecraft" not in lowered and "lunar" not in lowered:
                    return True
                pid, image = self._owner_info(hwnd)
                executable = os.path.basename(image).lower()
                # Lunar's launcher is not the game. Only Java-owned game windows
                # are accepted, so keyboard input cannot be sent to the launcher.
                if executable not in ("java.exe", "javaw.exe"):
                    return True
                score = 100
                if "minecraft" in lowered:
                    score += 50
                if hwnd == foreground:
                    score += 1000
                found.append((score, hwnd, title, pid, image))
                return True

            U32.EnumWindows(EnumProc(cb), 0)
            if found:
                found.sort(key=lambda item: item[0], reverse=True)
                _score, self.hwnd, self.title, self.pid, self.java_exe = found[0]
            else:
                self.hwnd, self.title, self.pid, self.java_exe = None, "", None, None
            return self.hwnd

'''
    source = source[:start] + replacement + source[end:]

    # Record PID/runtime on the Windows backend, and pass them to both attach paths.
    init_marker = "        def __init__(self):\n            super().__init__()\n            try: ctypes.windll.winmm.timeBeginPeriod(1)"
    init_replacement = (
        "        def __init__(self):\n"
        "            super().__init__()\n"
        "            self.pid = None\n"
        "            self.java_exe = None\n"
        "            try: ctypes.windll.winmm.timeBeginPeriod(1)"
    )
    if "self.java_exe = None" not in source:
        if init_marker not in source:
            raise RuntimeError("Win32Backend.__init__() marker not found.")
        source = source.replace(init_marker, init_replacement, 1)

    source = source.replace(
        "attach_camera_agent()",
        'attach_camera_agent(getattr(self.b, "pid", None), getattr(self.b, "java_exe", None))'
    )

    compile(source, str(app), "exec")
    required = [
        "def _owner_info(hwnd):",
        'executable not in ("java.exe", "javaw.exe")',
        'attach_camera_agent(getattr(self.b, "pid", None), getattr(self.b, "java_exe", None))'
    ]
    for item in required:
        if item not in source:
            raise RuntimeError("Window/PID patch verification failed: " + item)

    app.write_text(source, encoding="utf-8", newline="\n")
    print("PASS - keyboard focus is restricted to the Java game window")
    print("PASS - exact window-owner PID/runtime is supplied to Java Attach")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit("Usage: apply_lunar_game_window_pid.py <SourceRoot>")
    main(sys.argv[1])
