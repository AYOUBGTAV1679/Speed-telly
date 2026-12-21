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

import glob
import os
import queue
import re
import shutil
import socket
import subprocess
import sys
import threading
import time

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
        self.java = None
        self.last_error = "Camera Agent is not attached"

    @staticmethod
    def _no_window():
        return getattr(subprocess, "CREATE_NO_WINDOW", 0)

    def _java_candidates(self):
        found = []
        home = os.environ.get("JAVA_HOME")
        if home:
            candidate = os.path.join(home, "bin", "java.exe")
            if os.path.isfile(candidate):
                found.append(candidate)
        path_java = shutil.which("java.exe") or shutil.which("java")
        if path_java:
            found.append(path_java)
        for base in (os.environ.get("ProgramFiles", r"C:\Program Files"),
                     os.environ.get("ProgramFiles(x86)", r"C:\Program Files (x86)")):
            for pattern in ("Eclipse Adoptium/*/bin/java.exe", "Java/jdk*/bin/java.exe",
                            "Microsoft/jdk*/bin/java.exe", "Zulu/*/bin/java.exe"):
                found.extend(p for p in glob.glob(os.path.join(base, pattern))
                             if os.path.isfile(p))
        return list(dict.fromkeys(found))

    def _run_helper(self, args, timeout=10):
        helper = _camera_resource("AttachHelper.jar")
        if not os.path.isfile(helper):
            raise RuntimeError("AttachHelper.jar is missing from the EXE package")
        errors = []
        for java in ([self.java] if self.java else self._java_candidates()):
            if not java:
                continue
            try:
                version = subprocess.run(
                    [java, "-version"], stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                    text=True, timeout=4, creationflags=self._no_window()
                )
                text_version = version.stderr or version.stdout or ""
                match = re.search(r'version "(?:1\\.)?(\\d+)', text_version)
                major = int(match.group(1)) if match else 8
                command = [java]
                classpath = helper
                if major >= 9:
                    command += ["--add-modules", "jdk.attach"]
                else:
                    jdk_home = os.path.dirname(os.path.dirname(java))
                    tools_jar = os.path.join(jdk_home, "lib", "tools.jar")
                    if os.path.isfile(tools_jar):
                        classpath += os.pathsep + tools_jar
                command += ["-cp", classpath,
                            "dev.ayoub.stbcamera.attach.AttachHelper"] + list(args)
                process = subprocess.run(
                    command, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                    text=True, timeout=timeout, creationflags=self._no_window()
                )
                if process.returncode == 0:
                    self.java = java
                    return (process.stdout or "").strip()
                errors.append("%s: %s" % (
                    java, (process.stderr or process.stdout or "Attach helper failed").strip()
                ))
                self.java = None
            except Exception as exc:
                errors.append("%s: %s" % (java, exc))
        raise RuntimeError(" | ".join(errors[-3:]) or
                           "A JDK with Java Attach API is required. Set JAVA_HOME to a JDK.")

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
                self._file.write((command.strip() + "\\n").encode("ascii"))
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

    def attach(self):
        if self.connected():
            return "Camera Agent is already attached."
        agent = _camera_resource("CameraAgent.jar")
        if not os.path.isfile(agent):
            raise RuntimeError("CameraAgent.jar is missing from the EXE package")
        output = self._run_helper(["list"], timeout=10)
        candidates = []
        for line in output.splitlines():
            parts = line.split("|", 1)
            if len(parts) != 2:
                continue
            pid, display_name = parts
            name = display_name.lower()
            score = sum(weight for token, weight in (
                ("net.minecraft", 5), ("launchwrapper", 5), ("minecraft", 4),
                ("lunar", 3), ("moonsworth", 3), ("clientmain", 2)
            ) if token in name)
            if score:
                candidates.append((score, pid, display_name))
        if not candidates:
            raise RuntimeError(
                "No Minecraft Java process found. Start Minecraft 1.8.9 + Forge and enter a world."
            )
        candidates.sort(reverse=True)
        _score, pid, display_name = candidates[0]
        result = self._run_helper(["attach", pid, agent], timeout=15)
        if "ATTACHED|" not in result:
            raise RuntimeError(result or "Attach helper did not confirm injection")
        deadline = time.monotonic() + 15.0
        while time.monotonic() < deadline:
            if self.connected():
                self.last_error = "connected"
                return "Camera Agent attached to PID %s (%s)." % (pid, display_name[:90])
            time.sleep(0.2)
        raise RuntimeError(
            "Agent injection was reported, but 127.0.0.1:%d did not answer. "
            "Check that you entered a Forge 1.8.9 world and that Java Attach is allowed." % PORT
        )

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
        "agent": False,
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
    root.geometry("700x540")
    root.minsize(620, 480)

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
        "Minecraft 1.8.9 + Forge 11.15.1.2318 is required. Open the game and enter a world, "
        "then attach. The original in-game B / V / N controls, camera paths, block placement "
        "logic and Right Shift settings screen are used."
    )
    tk.Label(root, text=note, bg=BG, fg=WARNING, wraplength=650,
             justify="center").pack(padx=18, pady=(0, 12))

    status_box = tk.Frame(root, bg=PANEL, padx=14, pady=12)
    status_box.pack(fill="x", padx=16, pady=6)
    agent_label = tk.Label(status_box, text="Agent: not attached", bg=PANEL,
                           fg=WARNING, font=("Segoe UI", 11, "bold"), anchor="w")
    agent_label.pack(fill="x")
    core_label = tk.Label(status_box, text="Speed Telly core: waiting", bg=PANEL,
                          fg=WARNING, font=("Segoe UI", 11, "bold"), anchor="w")
    core_label.pack(fill="x", pady=(5, 0))
    telemetry_label = tk.Label(status_box, text="Player: —", bg=PANEL, fg=FG,
                                font=("Consolas", 9), anchor="w")
    telemetry_label.pack(fill="x", pady=(7, 0))

    controls = tk.Frame(root, bg=BG)
    controls.pack(fill="x", padx=16, pady=10)

    log_frame = ttk.LabelFrame(root, text="Activity")
    log_frame.pack(fill="both", expand=True, padx=16, pady=(4, 10))
    log_box = tk.Text(log_frame, height=12, bg=PANEL, fg=FG, bd=0,
                      font=("Consolas", 9), wrap="word", padx=10, pady=8,
                      state="disabled")
    log_box.pack(fill="both", expand=True, padx=6, pady=6)

    def log(message):
        log_box.configure(state="normal")
        log_box.insert("end", message + "\\n")
        log_box.see("end")
        log_box.configure(state="disabled")

    def attach_worker():
        try:
            messages.put(("LOG", client.attach()))
        except Exception as exc:
            messages.put(("LOG", "Attach failed: " + str(exc)))
        finally:
            messages.put(("ATTACH_DONE",))

    def attach():
        if state["attaching"]:
            return
        state["attaching"] = True
        attach_button.configure(state="disabled")
        log("Looking for the Minecraft / Forge Java process…")
        threading.Thread(target=attach_worker, name="SpeedTellyAttach", daemon=True).start()

    def panic_worker():
        ok = client.panic_core()
        messages.put(("LOG", "Emergency stop requested in Minecraft." if ok
                      else "PANIC failed: Agent is not connected."))

    def panic():
        threading.Thread(target=panic_worker, name="SpeedTellyPanic", daemon=True).start()

    attach_button = ttk.Button(controls, text="Attach to Minecraft", command=attach)
    attach_button.pack(side="left", padx=(0, 8))
    ttk.Button(controls, text="PANIC — Emergency Stop", command=panic).pack(side="left")

    footer = (
        "When CORE ACTIVE appears, use B to start, V for Gain / 5BF, N for flats, "
        "and Right Shift for the original in-game settings."
    )
    tk.Label(root, text=footer, bg=BG, fg="#aeb4d6",
             wraplength=650, justify="center", font=("Segoe UI", 9)).pack(pady=(0, 10))

    def status_worker():
        while not state["closing"]:
            alive = client.connected()
            if alive:
                core = client.core_status()
                telemetry = client.status()
                messages.put(("STATE", True, core, telemetry))
            else:
                messages.put(("STATE", False, None, None))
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
            elif item[0] == "LOG":
                log(item[1])
            elif item[0] == "STATE":
                _kind, alive, core, telemetry = item
                state["agent"] = alive
                if alive:
                    agent_label.configure(text="Agent: attached to Minecraft", fg=GREEN)
                    core_state = core[0] if core else "DISCONNECTED"
                    if core_state == "ACTIVE":
                        core_label.configure(text="Speed Telly core: ACTIVE", fg=GREEN)
                    elif core_state.startswith(("ERROR", "PANIC_ERROR")):
                        core_label.configure(text="Speed Telly core: " + core_state, fg=RED)
                    else:
                        detail = core[1] if core else ""
                        label = core_state.replace("_", " ").lower()
                        core_label.configure(text="Speed Telly core: " + label, fg=WARNING)
                        if detail and core_state.startswith("ERROR"):
                            log("Core: " + detail)
                    if telemetry:
                        telemetry_label.configure(
                            text="Player  X={:.2f}  Y={:.2f}  Z={:.2f}   Yaw={:.1f}°  Pitch={:.1f}°".format(
                                telemetry["x"], telemetry["y"], telemetry["z"],
                                telemetry["yaw"], telemetry["pitch"]
                            )
                        )
                    else:
                        telemetry_label.configure(text="Player: waiting for world")
                    if core_state != state["core"]:
                        state["core"] = core_state
                        if core_state == "ACTIVE":
                            log("Native Speed Telly 1.7.13 loaded. Original in-game controls are ready.")
                        elif core_state.startswith("ERROR"):
                            log("Native core error: " + (core[1] if core else core_state))
                else:
                    agent_label.configure(text="Agent: not attached", fg=WARNING)
                    core_label.configure(text="Speed Telly core: waiting for attachment", fg=WARNING)
                    telemetry_label.configure(text="Player: —")
                    state["core"] = None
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
    poll()
    root.mainloop()


if __name__ == "__main__":
    main()
