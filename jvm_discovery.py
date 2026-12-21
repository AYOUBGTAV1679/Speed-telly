"""Find Minecraft JVMs by window (HWND -> PID), loaded modules and command line.

Command lines contain access tokens: they are inspected here and never logged.
"""
from __future__ import annotations

import os
import re
import sys
from dataclasses import dataclass, field

VERIFIED, PROBABLE, UNVERIFIED, BLOCKED = "verified", "probable", "not Minecraft", "access denied"


@dataclass
class Window:
    hwnd: int
    pid: int
    title: str
    cls: str
    visible: bool = True


@dataclass
class Candidate:
    pid: int
    exe: str = ""
    arch: str = "?"
    title: str = ""
    hwnd: int = 0
    status: str = UNVERIFIED
    reason: str = ""
    mc_version: str = ""
    java_version: str = ""
    attach_disabled: bool = False
    evidence: list = field(default_factory=list)


def minecraft_version(title: str, cmdline: str) -> str:
    for pattern, text in ((r"--version[ =]\"?(\d+\.\d+(?:\.\d+)?)", cmdline),
                          (r"Minecraft\*? (\d+\.\d+(?:\.\d+)?)", title),
                          (r"versions[\\/](\d+\.\d+(?:\.\d+)?)", cmdline)):
        found = re.search(pattern, text or "", re.I)
        if found:
            return found.group(1)
    return ""


def classify(exe: str, cmdline: str, modules, windows) -> tuple:
    """Return (is_jvm, status, evidence). Pure function, so it is unit tested."""
    low = (cmdline or "").lower()
    mods = {m.lower() for m in modules}
    name = os.path.basename(exe.replace("\\", "/")).lower()
    is_jvm = "jvm.dll" in mods or name in ("java.exe", "javaw.exe")
    if not is_jvm:
        return False, UNVERIFIED, []
    evidence = []
    strong = any(t in low for t in ("net.minecraft.launchwrapper.launch", "net.minecraft.client.main.main",
                                    "fml.common.launcher.fmltweaker")) \
        or ("--assetindex" in low and "--version" in low)
    weak = "--gamedir" in low or ".minecraft" in low
    lwjgl = any(m.startswith("lwjgl") and m.endswith(".dll") for m in mods)
    lwjgl_window = any(w.cls == "LWJGL" for w in windows)
    titled = any("minecraft" in w.title.lower() for w in windows)
    for flag, label in ((strong, "Minecraft launch arguments"), (weak, "game directory"),
                        (lwjgl, "LWJGL native loaded"), (lwjgl_window, "LWJGL window"),
                        (titled, "Minecraft window title")):
        if flag:
            evidence.append(label)
    if strong or (titled and (lwjgl or lwjgl_window)) or (weak and lwjgl):
        return True, VERIFIED, evidence
    if lwjgl or lwjgl_window:
        return True, PROBABLE, evidence
    return True, UNVERIFIED, evidence


def choose(candidates, selected_pid=None) -> Candidate:
    """Pick the attach target; never silently guess between processes."""
    if selected_pid is not None:
        for c in candidates:
            if c.pid == selected_pid:
                if c.status in (VERIFIED, PROBABLE):
                    return c
                raise RuntimeError("PID %d cannot be verified as Minecraft (%s). Not attaching."
                                   % (c.pid, c.reason or c.status))
        raise RuntimeError("PID %d is no longer running. Press Refresh." % selected_pid)
    good = [c for c in candidates if c.status == VERIFIED]
    if len(good) == 1:
        return good[0]
    if good:
        raise RuntimeError("Several Minecraft instances found. Select one in the list, then attach.")
    if any(c.status == BLOCKED for c in candidates):
        raise RuntimeError("Minecraft's process cannot be opened. Run it and this EXE as the same "
                           "Windows user, both without (or both with) Administrator rights.")
    if any(c.status == PROBABLE for c in candidates):
        raise RuntimeError("Found an LWJGL Java window but could not confirm it is Minecraft. "
                           "Select it in the list if it is your game.")
    if candidates:
        raise RuntimeError("Java processes are running, but none looks like Minecraft.")
    raise RuntimeError("No Java (jvm.dll) process or Minecraft window is running.")


# ---------------------------------------------------------------- Windows API
def _windows_scan():
    import ctypes
    from ctypes import wintypes as W

    u = ctypes.WinDLL("user32", use_last_error=True)
    k = ctypes.WinDLL("kernel32", use_last_error=True)
    nt = ctypes.WinDLL("ntdll")
    EnumProc = ctypes.WINFUNCTYPE(W.BOOL, W.HWND, W.LPARAM)
    u.EnumWindows.argtypes = [EnumProc, W.LPARAM]
    u.GetWindowThreadProcessId.argtypes = [W.HWND, ctypes.POINTER(W.DWORD)]
    u.GetWindowTextW.argtypes = [W.HWND, W.LPWSTR, ctypes.c_int]
    u.GetClassNameW.argtypes = [W.HWND, W.LPWSTR, ctypes.c_int]
    u.IsWindowVisible.argtypes = [W.HWND]

    class PE(ctypes.Structure):
        _fields_ = [("dwSize", W.DWORD), ("cntUsage", W.DWORD), ("pid", W.DWORD),
                    ("heap", ctypes.c_size_t), ("mod", W.DWORD), ("threads", W.DWORD),
                    ("parent", W.DWORD), ("pri", ctypes.c_long), ("flags", W.DWORD),
                    ("name", ctypes.c_wchar * 260)]

    class ME(ctypes.Structure):
        _fields_ = [("dwSize", W.DWORD), ("mid", W.DWORD), ("pid", W.DWORD), ("g", W.DWORD),
                    ("p", W.DWORD), ("base", ctypes.c_void_p), ("size", W.DWORD),
                    ("handle", W.HMODULE), ("name", ctypes.c_wchar * 256), ("path", ctypes.c_wchar * 260)]

    class US(ctypes.Structure):
        _fields_ = [("length", W.USHORT), ("maximum", W.USHORT), ("buffer", ctypes.c_void_p)]

    k.CreateToolhelp32Snapshot.restype = W.HANDLE
    k.CreateToolhelp32Snapshot.argtypes = [W.DWORD, W.DWORD]
    for fn in (k.Process32FirstW, k.Process32NextW):
        fn.argtypes = [W.HANDLE, ctypes.POINTER(PE)]
    for fn in (k.Module32FirstW, k.Module32NextW):
        fn.argtypes = [W.HANDLE, ctypes.POINTER(ME)]
    k.OpenProcess.restype = W.HANDLE
    k.OpenProcess.argtypes = [W.DWORD, W.BOOL, W.DWORD]
    k.CloseHandle.argtypes = [W.HANDLE]
    k.QueryFullProcessImageNameW.argtypes = [W.HANDLE, W.DWORD, W.LPWSTR, ctypes.POINTER(W.DWORD)]
    k.IsWow64Process.argtypes = [W.HANDLE, ctypes.POINTER(W.BOOL)]
    nt.NtQueryInformationProcess.argtypes = [W.HANDLE, ctypes.c_int, ctypes.c_void_p,
                                             W.ULONG, ctypes.POINTER(W.ULONG)]
    invalid = ctypes.c_void_p(-1).value

    windows = []

    @EnumProc
    def visit(hwnd, _):
        pid = W.DWORD()
        u.GetWindowThreadProcessId(hwnd, ctypes.byref(pid))
        title, cls = ctypes.create_unicode_buffer(512), ctypes.create_unicode_buffer(256)
        u.GetWindowTextW(hwnd, title, 512)
        u.GetClassNameW(hwnd, cls, 256)
        visible = bool(u.IsWindowVisible(hwnd))
        if cls.value == "LWJGL" or (visible and title.value):
            windows.append(Window(int(hwnd or 0), pid.value, title.value, cls.value, visible))
        return True

    u.EnumWindows(visit, 0)

    def walk(flags, pid, entry, first, nxt, get):
        snap = invalid
        for _ in range(5):
            snap = k.CreateToolhelp32Snapshot(flags, pid)
            if snap != invalid or ctypes.get_last_error() != 24:  # ERROR_BAD_LENGTH: retry
                break
        if snap == invalid:
            return []
        out = []
        try:
            item = entry()
            item.dwSize = ctypes.sizeof(item)
            ok = first(snap, ctypes.byref(item))
            while ok:
                out.append(get(item))
                ok = nxt(snap, ctypes.byref(item))
        finally:
            k.CloseHandle(snap)
        return out

    processes = []
    for pid, name in walk(2, 0, PE, k.Process32FirstW, k.Process32NextW, lambda e: (e.pid, e.name)):
        if pid == os.getpid() or pid == 0:
            continue
        info = {"pid": pid, "exe": name, "cmdline": "", "arch": "?", "denied": False,
                "modules": walk(0x18, pid, ME, k.Module32FirstW, k.Module32NextW, lambda m: m.name)}
        handle = k.OpenProcess(0x1000, False, pid)  # PROCESS_QUERY_LIMITED_INFORMATION
        if not handle:
            info["denied"] = True
        else:
            try:
                path, size = ctypes.create_unicode_buffer(32768), W.DWORD(32768)
                if k.QueryFullProcessImageNameW(handle, 0, path, ctypes.byref(size)):
                    info["exe"] = path.value
                wow = W.BOOL()
                if k.IsWow64Process(handle, ctypes.byref(wow)):
                    info["arch"] = "x86" if wow.value else "x64"
                need = W.ULONG()
                nt.NtQueryInformationProcess(handle, 60, None, 0, ctypes.byref(need))
                if need.value:
                    buf = ctypes.create_string_buffer(need.value)
                    if nt.NtQueryInformationProcess(handle, 60, buf, need, ctypes.byref(need)) == 0:
                        text = US.from_buffer(buf)
                        info["cmdline"] = ctypes.wstring_at(text.buffer, text.length // 2)
            finally:
                k.CloseHandle(handle)
        processes.append(info)
    return windows, processes


def build_candidates(windows, processes) -> list:
    result = []
    for p in processes:
        own = [w for w in windows if w.pid == p["pid"]]
        is_jvm, status, evidence = classify(p["exe"], p.get("cmdline", ""), p.get("modules", []), own)
        lwjgl_window = any(w.cls == "LWJGL" for w in own)
        if p.get("denied") and (lwjgl_window or os.path.basename(p["exe"]).lower() in ("java.exe", "javaw.exe")):
            is_jvm, status = True, BLOCKED
        if not is_jvm:
            continue
        best = sorted(own, key=lambda w: (w.cls != "LWJGL", not w.visible))
        title = best[0].title if best else ""
        disabled = "-xx:+disableattachmechanism" in p.get("cmdline", "").lower()
        result.append(Candidate(
            pid=p["pid"], exe=p["exe"], arch=p.get("arch", "?"), title=title,
            hwnd=best[0].hwnd if best else 0, status=status, evidence=evidence,
            reason=", ".join(evidence), attach_disabled=disabled,
            mc_version=minecraft_version(title, p.get("cmdline", ""))))
    order = {VERIFIED: 0, PROBABLE: 1, BLOCKED: 2, UNVERIFIED: 3}
    return sorted(result, key=lambda c: (order[c.status], c.pid))


def discover() -> list:
    if sys.platform != "win32":
        raise RuntimeError("Window discovery requires Windows")
    return build_candidates(*_windows_scan())
