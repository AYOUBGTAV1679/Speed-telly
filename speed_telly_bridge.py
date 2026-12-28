#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
SPEED TELLY BRIDGE — standalone launcher for Speed Telly 1.7.13.

Attaches a Java Agent to a running Minecraft 1.8.9 + Forge JVM. The Agent
loads the pinned original Speed Telly Forge core into LaunchClassLoader at
runtime. No Speed Telly JAR is copied into the Minecraft mods directory.
The EXE itself only attaches, shows status, and requests an emergency stop.
"""
from __future__ import annotations

import hashlib
import os
import queue
import shutil
import socket
import subprocess
import sys
import tempfile
import threading
import time

import jvm_discovery
import game_input
import lunar_bridge
import openloop19
import mouse_look

APP_NAME = "SPEED TELLY BRIDGE — Standalone Launcher"
PORT = 47623


def _camera_resource(name: str) -> str:
    root = getattr(sys, "_MEIPASS", os.path.dirname(os.path.abspath(__file__)))
    return os.path.join(root, "camera-agent", name)


class CameraAgentClient:
    """Persistent loopback client plus dynamic JVM attachment."""
    def __init__(self):
        self._sock = None
        self._file = None
        self._lock = threading.RLock()
        self.last_error = "Camera Agent is not attached"

    @staticmethod
    def _no_window():
        return getattr(subprocess, "CREATE_NO_WINDOW", 0)

    @staticmethod
    def _java(arch):
        """The bundled runtime matching the target's bitness; a system JDK only for source runs."""
        root = getattr(sys, "_MEIPASS", os.path.dirname(os.path.abspath(__file__)))
        folder = "runtime-x86" if arch == "x86" else "runtime-x64"
        bundled = os.path.join(root, "camera-agent", folder, "bin", "java.exe")
        if os.path.isfile(bundled):
            return bundled
        if getattr(sys, "frozen", False):
            raise RuntimeError("The EXE is missing its bundled %s Java runtime" % folder)
        home = os.environ.get("JAVA_HOME")
        local = os.path.join(home, "bin", "java.exe" if os.name == "nt" else "java") if home else ""
        java = local if os.path.isfile(local) else shutil.which("java")
        if not java:
            raise RuntimeError("Set JAVA_HOME to a JDK")
        return java

    def _run_helper(self, arch, args, timeout=15):
        helper = _camera_resource("AttachHelper.jar")
        if not os.path.isfile(helper):
            raise RuntimeError("AttachHelper.jar is missing from the EXE package")
        command = [self._java(arch), "-Dfile.encoding=UTF-8", "--add-modules", "jdk.attach", "-cp", helper,
                   "dev.ayoub.stbcamera.attach.AttachHelper"] + list(args)
        try:
            done = subprocess.run(command, stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=timeout,
                                  creationflags=self._no_window())
        except subprocess.TimeoutExpired:
            raise RuntimeError("Java Attach timed out. Is Minecraft frozen or still starting?")
        out = done.stdout.decode("utf-8", "replace").strip()
        if done.returncode:
            err = done.stderr.decode("utf-8", "replace").strip()
            hint = ""
            if "AttachNotSupportedException" in err or "IOException" in err:
                hint = (" Check that Minecraft runs as the same Windows user, at the same Administrator "
                        "level, without -XX:+DisableAttachMechanism.")
            raise RuntimeError((err or out or "Attach helper failed") + hint)
        return out

    def probe(self, candidate):
        output = self._run_helper(candidate.arch, ["probe", str(candidate.pid)])
        return dict(line.split("=", 1) for line in output.splitlines() if "=" in line)

    @staticmethod
    def _stable_agent():
        """Copy the agent out of PyInstaller's temp folder: the game keeps the JAR open."""
        source = _camera_resource("CameraAgent.jar")
        if not os.path.isfile(source):
            raise RuntimeError("CameraAgent.jar is missing from the EXE package")
        with open(source, "rb") as handle:
            data = handle.read()
        base = os.environ.get("LOCALAPPDATA") or tempfile.gettempdir()
        folder = os.path.join(base, "SpeedTellyBridge")
        os.makedirs(folder, exist_ok=True)
        target = os.path.join(folder, "agent-%s.jar" % hashlib.sha256(data).hexdigest()[:16])
        if not os.path.isfile(target) or os.path.getsize(target) != len(data):
            with open(target, "wb") as handle:
                handle.write(data)
        if os.name == "nt" and not target.isascii():  # Java 8 attach can mangle non-ASCII paths
            import ctypes
            short = ctypes.create_unicode_buffer(1024)
            if ctypes.windll.kernel32.GetShortPathNameW(target, short, 1024):
                target = short.value
        return target

    def _close_socket(self):
        try:
            if self._file:
                self._file.close()
        except Exception:
            pass
        try:
            if self._sock:
                self._sock.close()
        except Exception:
            pass
        self._file = self._sock = None

    def _request(self, command, timeout=0.6):
        with self._lock:
            try:
                if self._sock is None:
                    self._sock = socket.create_connection(("127.0.0.1", PORT), timeout=timeout)
                    self._sock.settimeout(timeout)
                    self._file = self._sock.makefile("rwb")
                self._file.write((command.strip() + "\n").encode("ascii"))
                self._file.flush()
                line = self._file.readline()
                if not line:
                    raise OSError("Camera Agent closed the connection")
                return line.decode("utf-8", errors="replace").strip()
            except OSError as exc:
                self.last_error = str(exc)
                self._close_socket()
                return None

    def connected(self):
        return self._request("PING", 0.35) == "PONG|1.0"

    def core_status(self):
        raw = self._request("CORE_STATUS", 0.6)
        if raw and raw.startswith("CORE|"):
            parts = raw.split("|", 2)
            return parts[1], parts[2] if len(parts) > 2 else ""
        self.last_error = raw or "Embedded Speed Telly core is not responding"
        return None

    def status(self):
        raw = self._request("STATUS", 0.6)
        if not raw or not raw.startswith("OK|"):
            return None
        parts = raw.split("|")
        try:
            return {
                "yaw": float(parts[1]), "pitch": float(parts[2]),
                "screen_open": bool(int(parts[3])), "sequence": int(parts[4]),
                "x": float(parts[5]), "y": float(parts[6]), "z": float(parts[7]),
                "control": parts[8] if len(parts) > 8 else "FREE",
            }
        except (ValueError, IndexError):
            self.last_error = "Invalid Camera Agent status: " + raw
            return None

    def state(self):
        raw = self._request("STATE", 0.6)
        if not raw or not raw.startswith("STATE|"):
            return None
        return dict(part.split("=", 1) for part in raw.split("|")[1:] if "=" in part)

    def extra(self):
        raw = self._request("EXTRA", 0.6)
        if not raw or not raw.startswith("EXTRA|") or raw.count("=") < 5:
            return None
        return dict(part.split("=", 1) for part in raw.split("|")[1:] if "=" in part)

    def aim(self, yaw, pitch):
        """Set the view angles inside the game (read-only clients, own world only)."""
        return self._request("AIM %.4f %.4f" % (yaw, pitch), 0.4)

    def calibrate(self, x, y, z):
        """Teach the agent which block query means solid: true at (x,y,z), false above."""
        return self._request("CAL %d %d %d" % (x, y, z), 0.6).startswith("CAL|1")

    def solid(self, x, y, z):
        """True/False for a full block, None when the client cannot be asked."""
        return {"SOLID|1": True, "SOLID|0": False}.get(self._request("SOLID %d %d %d" % (x, y, z), 0.4))

    def frame(self):
        """One round trip: angles, position, ground, motion and crosshair (read-only clients)."""
        raw = self._request("FRAME", 0.4)
        if not raw or not raw.startswith("FRAME|") or raw.count("|") < 17:
            return None
        part = raw.split("|")
        try:
            extra = dict(item.split("=", 1) for item in part[9:] if "=" in item)
            return {"yaw": float(part[1]), "pitch": float(part[2]), "screen_open": bool(int(part[3])),
                    "x": float(part[5]), "y": float(part[6]), "z": float(part[7]),
                    "ground": extra["ground"] == "1", "my": float(extra["my"]),
                    "mx": float(extra.get("mx", 0)), "mz": float(extra.get("mz", 0)), "hit": int(extra["hit"]),
                    "side": int(extra["side"]), "bx": int(extra["bx"]), "by": int(extra["by"]), "bz": int(extra["bz"])}
        except (ValueError, KeyError, IndexError):
            return None

    def attach_for_diagnosis(self, candidate):
        try:
            return self.attach(candidate)
        except RuntimeError as exc:
            if "no net.minecraft.client.Minecraft" not in str(exc):
                raise
            return self.attach(candidate, "diag")

    def diagnose(self):
        raw = self._request("DIAG", 2.0)
        if not raw or not raw.startswith("DIAG"):
            raise RuntimeError("Attach first; the agent did not answer DIAG")
        folder = os.path.join(os.environ.get("LOCALAPPDATA") or tempfile.gettempdir(), "SpeedTellyBridge")
        os.makedirs(folder, exist_ok=True)
        path = os.path.join(folder, "diagnose.txt")
        with open(path, "w", encoding="utf-8") as handle:
            handle.write("\n".join(raw.split("|")) + "\n")
        return path, raw

    def watch(self, seconds=8):
        if not (self._request("WATCH %d" % int(seconds * 1000), 1.0) or "").startswith("OK|"):
            return None
        deadline = time.monotonic() + seconds + 4
        while time.monotonic() < deadline:
            time.sleep(0.5)
            raw = self._request("WATCH_RESULT", 1.0) or ""
            if raw.startswith("WATCH|") and raw != "WATCH|RUNNING":
                return raw
        return None

    def disable(self):
        """Release the agent camera and the embedded core's held inputs."""
        first = self._request("DISABLE", 0.5)
        return self.panic_core() and bool(first and first.startswith("OK|"))

    def attach(self, candidate, mode=None):
        if candidate.attach_disabled:
            raise RuntimeError("This launcher starts Java with -XX:+DisableAttachMechanism. "
                               "Remove it from the JVM arguments and restart Minecraft.")
        current = self.state()
        if current:
            if current.get("pid") == str(candidate.pid):
                return "Already attached to PID %d." % candidate.pid
            raise RuntimeError("Port %d belongs to another attached Minecraft (PID %s). Close it first."
                               % (PORT, current.get("pid")))
        result = self._run_helper(candidate.arch, ["attach", str(candidate.pid), self._stable_agent()] + (["mode=" + mode] if mode else []), 25)
        if "ATTACHED|" not in result:
            raise RuntimeError(result or "Attach helper did not confirm injection")
        deadline = time.monotonic() + 10.0
        while time.monotonic() < deadline:
            current = self.state()
            if current and current.get("pid") == str(candidate.pid):
                return "Agent running inside PID %d. Core starts once you are in a world." % candidate.pid
            time.sleep(0.2)
        raise RuntimeError("The JVM accepted the agent, but it did not answer on 127.0.0.1:%d. "
                           "If an older version was attached, restart Minecraft." % PORT)

    def panic_core(self):
        raw = self._request("CORE_PANIC", 0.6)
        return bool(raw and raw.startswith("OK|"))

    def close(self):
        try:
            self.panic_core()
        finally:
            try:
                self._request("DISABLE", 0.3)
            finally:
                with self._lock:
                    self._close_socket()


def main():
    import tkinter as tk
    from tkinter import ttk

    messages = queue.Queue()
    client = CameraAgentClient()
    state = {
        "core": None,
        "attaching": False,
        "closing": False,
        "poll_thread": None,
    }

    BG = "#101326"
    PANEL = "#1a2039"
    FG = "#edf0ff"
    ACCENT = "#9b8cff"
    GREEN = "#7cf0b0"
    WARNING = "#ffca72"
    RED = "#ff7f91"

    root = tk.Tk()
    root.title(APP_NAME)
    root.configure(bg=BG)
    root.geometry("760x960")
    root.minsize(640, 700)

    style = ttk.Style()
    style.theme_use("clam")
    style.configure("TFrame", background=BG)
    style.configure("TLabel", background=BG, foreground=FG)
    style.configure("TButton", background=PANEL, foreground=FG, padding=8)
    style.configure("TLabelFrame", background=BG, foreground=ACCENT)
    style.configure("TLabelFrame.Label", background=BG, foreground=ACCENT)

    tk.Label(root, text="SPEED TELLY", bg=BG, fg=FG,
             font=("Segoe UI", 23, "bold")).pack(pady=(15, 0))
    tk.Label(root, text="Standalone EXE • No Speed Telly JAR in mods",
             bg=BG, fg=ACCENT, font=("Segoe UI", 10, "bold")).pack(pady=(0, 12))

    note = (
        "Minecraft 1.8.9 + Forge 11.15.1.2318 is required. Select your game and attach; "
        "the core starts when you enter a world. The original in-game B / V / N controls, camera paths, block placement "
        "logic and Right Shift settings screen are used."
    )
    tk.Label(root, text=note, bg=BG, fg=WARNING, wraplength=650,
             justify="center").pack(padx=18, pady=(0, 12))

    picker = ttk.LabelFrame(root, text="Minecraft windows / processes")
    picker.pack(fill="x", padx=16, pady=4)
    columns = (("title", "Window title", 230), ("pid", "PID", 60), ("arch", "Arch", 45),
               ("java", "Java", 80), ("mc", "MC", 50), ("status", "Detection", 100))
    tree = ttk.Treeview(picker, columns=[c[0] for c in columns], show="headings", height=3,
                        selectmode="browse")
    for key, heading, width in columns:
        tree.heading(key, text=heading)
        tree.column(key, width=width, stretch=key == "title")
    tree.pack(fill="x", padx=6, pady=(6, 2))
    path_label = tk.Label(picker, text="Java path: —", bg=BG, fg=FG, font=("Consolas", 8),
                          anchor="w", justify="left", wraplength=690)
    path_label.pack(fill="x", padx=6, pady=(0, 4))
    found = {}

    def show_path(_event=None):
        picked = tree.selection()
        c = found.get(int(picked[0])) if picked else None
        path_label.configure(text="Java path: %s\nEvidence: %s" % (c.exe, c.reason or "none") if c else "Java path: —")

    tree.bind("<<TreeviewSelect>>", show_path)

    status_box = tk.Frame(root, bg=PANEL, padx=14, pady=8)
    status_box.pack(fill="x", padx=16, pady=4)
    rows = {}
    for key, label in (("jvm", "Minecraft process"), ("agent", "Agent attached"), ("server", "Camera server"),
                       ("core_loaded", "Core loaded"), ("core_init", "Core initialized"),
                       ("player", "Player / world"), ("control", "Camera control"), ("core", "Core state")):
        rows[key] = (label, tk.Label(status_box, text=label + ": —", bg=PANEL, fg=WARNING,
                                     font=("Segoe UI", 9, "bold"), anchor="w", justify="left", wraplength=690))
        rows[key][1].pack(fill="x")
    telemetry_label = tk.Label(status_box, text="Player: —", bg=PANEL, fg=FG,
                               font=("Consolas", 9), anchor="w")
    telemetry_label.pack(fill="x", pady=(4, 0))

    extra_label = tk.Label(status_box, text="", bg=PANEL, fg=FG, font=("Consolas", 9), anchor="w")
    extra_label.pack(fill="x")

    def set_row(key, value, good):
        label, widget = rows[key]
        widget.configure(text="%s: %s" % (label, value), fg=GREEN if good else WARNING)

    mouse_frame = ttk.LabelFrame(root, text="Mouse look test (for clients without Forge, e.g. Lunar)")
    mouse_frame.pack(fill="x", padx=16, pady=4)
    stop_mouse = threading.Event()

    def mouse_job(delta_yaw=None, level=False):
        try:
            picked = tree.selection()
            cand = found.get(int(picked[0])) if picked else None
            messages.put(("LOG", "Click INTO the game now (Esc not needed). Starting in 4 s..."))
            time.sleep(4.0)
            look = state.setdefault("mouse", mouse_look.MouseLook(client.status, cancelled=stop_mouse.is_set))
            look.cancelled = stop_mouse.is_set
            now = client.status()
            if not now:
                raise RuntimeError("Not attached, or no player yet")
            target_yaw = mouse_look.wrap(now["yaw"] + delta_yaw) if delta_yaw is not None else None
            result = look.turn_to(yaw=target_yaw, pitch=0.0 if level else None)
            messages.put(("LOG", "Mouse look reached yaw %.1f pitch %.1f (%.4f deg/count)" % (
                result["yaw"], result["pitch"], abs(look.deg_x))))
        except Exception as exc:
            messages.put(("LOG", "Mouse look failed: " + str(exc)))

    def run_mouse(**kw):
        stop_mouse.clear()
        threading.Thread(target=mouse_job, kwargs=kw, name="SpeedTellyMouse", daemon=True).start()

    for label, kw in (("Turn left 45°", dict(delta_yaw=-45.0)), ("Turn right 45°", dict(delta_yaw=45.0)),
                      ("Look level", dict(level=True))):
        ttk.Button(mouse_frame, text=label, command=lambda kw=kw: run_mouse(**kw)).pack(side="left", padx=6, pady=6)

    bridge_frame = ttk.LabelFrame(root, text="EXPERIMENTAL Lunar bridge (own logic, not the original mod) — F9 or Esc stops")
    bridge_frame.pack(fill="x", padx=16, pady=4)
    bridge_stop = threading.Event()
    bridge_running = threading.Event()

    def bridge_job(countdown=True):
        keys = game_input.Keys()
        try:
            picked = tree.selection()
            cand = found.get(int(picked[0])) if picked else None
            if countdown:
                messages.put(("LOG", "Stand at the edge, hold blocks, face the way to bridge, click INTO the game. Start in 5 s; B/F9/Esc stops."))
            for _ in range(50 if countdown else 0):
                if bridge_stop.is_set():
                    return
                time.sleep(0.1)
            first = client.frame()
            if not first or first["screen_open"]:
                raise RuntimeError("The game is not in focus with the mouse captured")
            heading = lunar_bridge.snap_heading(first["yaw"])
            messages.put(("LOG", "Heading %d deg. Go." % heading))
            bridge = lunar_bridge.LunarBridge(client.frame, keys, client.aim, heading, solid=client.solid, calibrate=client.calibrate,
                                              log=lambda m: messages.put(("LOG", m)))
            while not bridge_stop.is_set() and bridge.step():
                if game_input.emergency_key_down():
                    bridge.stop("F9 pressed")
                    break
                if cand and cand.hwnd and game_input.foreground_window() not in (0, cand.hwnd):
                    bridge.stop("the game window lost focus")
                    break
                time.sleep(0.008)
            if bridge_stop.is_set():
                bridge.stop("stopped from the EXE")
        except Exception as exc:
            messages.put(("LOG", "Bridge failed: " + str(exc)))
        finally:
            keys.release_all()
            bridge_running.clear()

    def start_bridge(countdown=True):
        if bridge_running.is_set():
            return
        bridge_running.set()
        bridge_stop.clear()
        threading.Thread(target=bridge_job, args=(countdown,), name="SpeedTellyLunarBridge", daemon=True).start()

    engine = {"run": None}

    def b_key_job():
        """Lunar only (with Forge, B belongs to the embedded mod): run the version-19 engine. It reads the game
        and puts the camera at exact angles inside it (no mouse movement). Hold B to run, END stops."""
        while not state["closing"]:
            if engine["run"] is None and str(state["core"]).startswith("NO_FORGE"):
                backend = openloop19.Win32Backend() if sys.platform == "win32" else openloop19.Backend()
                run = openloop19.Engine(backend, openloop19.load_cfg(), lambda m: messages.put(("LOG", m)))
                run.view = client.frame
                run.aim = client.aim
                folder = os.path.join(os.path.expanduser("~"), "Desktop")
                trace = os.path.join(folder if os.path.isdir(folder) else tempfile.gettempdir(), "SpeedTelly-trace.txt")
                if run.open_trace(trace): messages.put(("LOG", "trace file (send it if something looks wrong): " + trace))
                run.armed = True
                run.start()
                engine["run"] = run
                messages.put(("LOG", "Lunar mode ready: hold B to run, END to stop, ] changes the turn side."))
            time.sleep(0.25)
        if engine["run"] is not None:
            engine["run"].quit = True

    ttk.Button(bridge_frame, text="Start bridge (5 s countdown)", command=start_bridge).pack(side="left", padx=6, pady=6)
    ttk.Button(bridge_frame, text="Stop", command=bridge_stop.set).pack(side="left", padx=6, pady=6)

    controls = tk.Frame(root, bg=BG)
    controls.pack(fill="x", padx=16, pady=10)

    log_frame = ttk.LabelFrame(root, text="Activity")
    log_frame.pack(fill="both", expand=True, padx=16, pady=(4, 10))
    log_box = tk.Text(log_frame, height=5, bg=PANEL, fg=FG, bd=0,
                      font=("Consolas", 9), wrap="word", padx=10, pady=8,
                      state="disabled")
    log_box.pack(fill="both", expand=True, padx=6, pady=6)

    def log(message):
        log_box.configure(state="normal")
        log_box.insert("end", message + "\n")
        log_box.see("end")
        log_box.configure(state="disabled")

    def scan():
        candidates = jvm_discovery.discover()
        for c in candidates:
            if c.status in (jvm_discovery.VERIFIED, jvm_discovery.PROBABLE) and not c.attach_disabled:
                try:
                    info = client.probe(c)
                    c.java_version = info.get("java.version", "")
                    main_class = info.get("main", "")
                    if main_class.startswith(("net.minecraft.", "cpw.mods.")):
                        c.status = jvm_discovery.VERIFIED
                        c.reason += ", JVM main class " + main_class
                except Exception as exc:
                    c.reason += ", probe failed: " + str(exc)
        messages.put(("PROCESSES", candidates))
        return candidates

    def work(selected, do_attach):
        try:
            candidates = scan()
            if do_attach:
                target = jvm_discovery.choose(candidates, selected)
                messages.put(("LOG", client.attach(target)))
        except Exception as exc:
            messages.put(("LOG", ("Attach failed: " if do_attach else "Refresh failed: ") + str(exc)))
        finally:
            messages.put(("ATTACH_DONE",))

    def start(do_attach):
        if state["attaching"]:
            return
        state["attaching"] = True
        attach_button.configure(state="disabled")
        refresh_button.configure(state="disabled")
        picked = tree.selection()
        selected = int(picked[0]) if picked else None
        threading.Thread(target=work, args=(selected, do_attach), name="SpeedTellyAttach", daemon=True).start()

    def disable_worker():
        messages.put(("LOG", "Control disabled; inputs released." if client.disable()
                      else "DISABLE failed: Agent is not connected."))

    def diagnose_worker():
        try:
            if not client.state():
                picked = tree.selection()
                target = jvm_discovery.choose(list(found.values()), int(picked[0]) if picked else None)
                messages.put(("LOG", client.attach_for_diagnosis(target)))
            path, raw = client.diagnose()
            st = client.state() or {}
            if st.get("core", "").startswith("NO_FORGE"):
                messages.put(("LOG", "Watching 8 s: jump a few times and look at the floor and a wall NOW."))
                raw2 = client.watch()
                with open(path, "a", encoding="utf-8") as handle:
                    handle.write("\n" + "\n".join((raw2 or "WATCH|no result").split("|")) + "\n")
            try:
                os.startfile(path)
            except Exception:
                pass
            messages.put(("LOG", "Diagnostics saved to " + path))
            messages.put(("LOG", "Report opened in Notepad; send a photo of it."))
        except Exception as exc:
            messages.put(("LOG", "Diagnose failed: " + str(exc)))

    def disable():
        threading.Thread(target=disable_worker, name="SpeedTellyDisable", daemon=True).start()

    def panic_worker():
        ok = client.panic_core()
        messages.put(("LOG", "Emergency stop requested in Minecraft." if ok
                      else "PANIC failed: Agent is not connected."))

    def panic():
        stop_mouse.set()
        bridge_stop.set()
        threading.Thread(target=panic_worker, name="SpeedTellyPanic", daemon=True).start()

    refresh_button = ttk.Button(controls, text="Refresh", command=lambda: start(False))
    refresh_button.pack(side="left", padx=(0, 8))
    attach_button = ttk.Button(controls, text="Attach to Minecraft", command=lambda: start(True))
    attach_button.pack(side="left", padx=(0, 8))
    ttk.Button(controls, text="DISABLE", command=disable).pack(side="left", padx=(0, 8))
    ttk.Button(controls, text="Diagnose", command=lambda: threading.Thread(target=diagnose_worker, daemon=True).start()).pack(side="left", padx=(0, 8))
    ttk.Button(controls, text="PANIC — Emergency Stop", command=panic).pack(side="left")

    footer = (
        "When CORE ACTIVE appears, press B once to start and again to stop, V for Gain / 5BF, N for flats, "
        "and Right Shift for the original in-game settings."
    )
    tk.Label(root, text=footer, bg=BG, fg="#aeb4d6",
             wraplength=650, justify="center", font=("Segoe UI", 9)).pack(pady=(0, 10))

    def status_worker():
        while not state["closing"]:
            current = client.state()
            messages.put(("STATE", current, client.status() if current else None, client.extra() if current else None))
            time.sleep(0.6)

    def poll():
        if state["closing"]:
            return
        while True:
            try:
                item = messages.get_nowait()
            except queue.Empty:
                break
            if item[0] == "ATTACH_DONE":
                state["attaching"] = False
                attach_button.configure(state="normal")
                refresh_button.configure(state="normal")
            elif item[0] == "LOG":
                log(item[1])
            elif item[0] == "PROCESSES":
                previous = tree.selection()
                tree.delete(*tree.get_children())
                found.clear()
                for c in item[1]:
                    found[c.pid] = c
                    tree.insert("", "end", iid=str(c.pid), values=(
                        c.title or "(no window)", c.pid, c.arch, c.java_version or "?", c.mc_version or "?", c.status))
                good = [c for c in item[1] if c.status == jvm_discovery.VERIFIED]
                if previous and int(previous[0]) in found:
                    tree.selection_set(previous[0])
                elif len(good) == 1:
                    tree.selection_set(str(good[0].pid))
                show_path()
                set_row("jvm", "detected" if good else "not verified", bool(good))
                log("Found %d Java process(es), %d verified as Minecraft." % (len(item[1]), len(good)))
            elif item[0] == "STATE":
                _kind, info, telemetry, extra = item
                info = info or {}
                set_row("agent", "yes, PID " + info["pid"] if info else "no", bool(info))
                set_row("server", "running" if info else "not running", bool(info))
                for key, yes, no in (("core_loaded", "yes", "no"), ("core_init", "yes", "no"),
                                     ("player", "available", "waiting for world"), ("control", "ACTIVE", "idle")):
                    on = info.get(key) == "1"
                    set_row(key, yes if on else no, on)
                core = info.get("core", "waiting for attachment")
                detail = "  (Minecraft %s, Forge %s)" % (info["mc"], info["forge"]) if info.get("mc") else ""
                set_row("core", core + detail, core == "ACTIVE")
                if core.startswith("NO_FORGE"):
                    rows["core"][1].configure(fg=RED)
                telemetry_label.configure(
                    text="Player  X={x:.2f}  Y={y:.2f}  Z={z:.2f}   Yaw={yaw:.1f}°  Pitch={pitch:.1f}°".format(**telemetry)
                    if telemetry else "Player: —")
                sides = ("down", "UP", "north", "south", "west", "east")
                if extra:
                    hit = int(extra["hit"])
                    aim = "BLOCK %s face of (%s, %s, %s)" % (sides[int(extra["side"])] if 0 <= int(extra["side"]) < 6 else "?",
                                                           extra["bx"], extra["by"], extra["bz"]) if hit == 1 else ("entity" if hit == 2 else "nothing")
                    extra_label.configure(text="Ground: %s   Motion Y: %.3f   Crosshair: %s" % (
                        "YES" if extra["ground"] == "1" else "no", float(extra["my"]), aim))
                else:
                    extra_label.configure(text="")
                if core != state["core"]:
                    state["core"] = core
                    if info:
                        log("Core: " + core)
        root.after(150, poll)

    def close():
        state["closing"] = True
        try:
            client.close()
        except Exception:
            pass
        root.destroy()

    root.protocol("WM_DELETE_WINDOW", close)
    threading.Thread(target=status_worker, name="SpeedTellyStatus", daemon=True).start()
    threading.Thread(target=b_key_job, name="SpeedTellyBKey", daemon=True).start()
    start(False)
    poll()
    root.mainloop()


if __name__ == "__main__":
    main()
