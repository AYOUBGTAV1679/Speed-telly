#!/usr/bin/env python3
"""Patch the packaged source so SpeedTellyBridge works with stock Lunar/vanilla 1.8.9.

No Forge, Minecraft mod, loader, or files inside the game directory are required.
"""
from __future__ import annotations

import pathlib
import sys


ATTACH_SECTION = r'''def _java_candidates(preferred_exe=None):
    """Return Java runtimes capable of launching the Attach API helper."""
    import shutil

    candidates = []

    def add(path):
        if not path:
            return
        value = os.path.abspath(os.path.expandvars(os.path.expanduser(str(path))))
        if os.path.basename(value).lower() == "javaw.exe":
            value = os.path.join(os.path.dirname(value), "java.exe")
        if os.path.isfile(value) and value.lower() not in [item.lower() for item in candidates]:
            candidates.append(value)

    # Prefer the exact runtime used by the game, then standard/system runtimes.
    add(preferred_exe)
    java_home = os.environ.get("JAVA_HOME")
    if java_home:
        add(os.path.join(java_home, "bin", "java.exe" if IS_WIN else "java"))
    add(shutil.which("java.exe" if IS_WIN else "java"))

    # Lunar manages its own JRE/JDK here; the latest runtime is tried first.
    if IS_WIN:
        home = os.environ.get("USERPROFILE") or os.path.expanduser("~")
        lunar_root = os.path.join(home, ".lunarclient", "jre")
        found = []
        try:
            for root, _dirs, files in os.walk(lunar_root):
                if "java.exe" in [name.lower() for name in files]:
                    path = os.path.join(root, "java.exe")
                    try:
                        stamp = os.path.getmtime(path)
                    except OSError:
                        stamp = 0
                    found.append((stamp, path))
        except OSError:
            pass
        for _stamp, path in sorted(found, reverse=True):
            add(path)
    return candidates


def _find_java(preferred_exe=None):
    candidates = _java_candidates(preferred_exe)
    return candidates[0] if candidates else None


def _java_major(java):
    try:
        proc = subprocess.run([java, "-version"], capture_output=True, text=True, timeout=8)
        match = re.search(r'version "(?:1\.)?(\d+)', (proc.stderr or "") + (proc.stdout or ""))
        return int(match.group(1)) if match else None
    except Exception:
        return None


def _find_tools_jar(java):
    homes = []
    if os.environ.get("JAVA_HOME"):
        homes.append(os.environ["JAVA_HOME"])
    binary = os.path.dirname(os.path.abspath(java))
    homes.extend([os.path.dirname(binary), os.path.dirname(os.path.dirname(binary))])
    for home in homes:
        candidate = os.path.abspath(os.path.join(home, "lib", "tools.jar"))
        if os.path.isfile(candidate):
            return candidate
    return None


def _discover_lunar_game_process():
    """Find the actual Minecraft JVM using Windows process metadata, not Attach API list()."""
    if not IS_WIN:
        return None, "Lunar process discovery is available only in the Windows build."

    powershell = r"""
$ErrorActionPreference = 'Stop'
$items = @(Get-CimInstance -ClassName Win32_Process -Filter "Name='java.exe' OR Name='javaw.exe'" |
    Select-Object ProcessId, Name, ExecutablePath, CommandLine)
ConvertTo-Json -InputObject $items -Compress
"""
    try:
        proc = subprocess.run(
            ["powershell.exe", "-NoProfile", "-NonInteractive", "-Command", powershell],
            capture_output=True, text=True, timeout=12
        )
        if proc.returncode != 0:
            detail = (proc.stderr or proc.stdout or "CIM query failed").strip()
            return None, "Windows could not enumerate Java processes: " + detail
        raw = (proc.stdout or "").strip()
        if not raw:
            return None, "No java.exe/javaw.exe process is running. Open Lunar and enter a world first."
        data = json.loads(raw)
        processes = data if isinstance(data, list) else [data]
        processes = [item for item in processes if isinstance(item, dict)]
        candidates = []

        for item in processes:
            try:
                pid = int(item.get("ProcessId") or 0)
            except (TypeError, ValueError):
                continue
            name = str(item.get("Name") or "").lower()
            image = str(item.get("ExecutablePath") or "")
            command_line = str(item.get("CommandLine") or "")
            joined = (image + " " + command_line).lower()
            if pid <= 0 or name not in ("java.exe", "javaw.exe") or "attachhelper" in joined:
                continue

            score = 0
            normalized = joined.replace("/", "\\")
            if "\\.lunarclient\\jre\\" in normalized:
                score += 100
            if "com.moonsworth" in joined:
                score += 120
            if "net.minecraft.launchwrapper.launch" in joined:
                score += 120
            if "net.minecraft.client.main.main" in joined:
                score += 120
            if "lunarclient" in joined or "lunar client" in joined:
                score += 60
            if "minecraft" in joined:
                score += 40
            if "--gamedir" in joined or "--gameDir".lower() in joined:
                score += 20
            if "1.8.9" in joined:
                score += 10

            # A Lunar-managed Java executable is a useful signal even when the
            # client hides its command line from the current process token.
            if score > 0:
                candidates.append((score, pid, image, command_line))

        if not candidates:
            seen = " | ".join(
                "%s PID=%s %s" % (
                    item.get("Name", "java"),
                    item.get("ProcessId", "?"),
                    str(item.get("CommandLine") or item.get("ExecutablePath") or "")[:220]
                )
                for item in processes[:10]
            )
            return None, (
                "Java processes exist, but none could be identified as the Lunar/Minecraft game. "
                "Keep Lunar open in a world and retry. Detected: " + (seen or "process metadata unavailable")
            )

        candidates.sort(key=lambda value: value[0], reverse=True)
        top_score = candidates[0][0]
        best = [value for value in candidates if value[0] == top_score]
        if len(best) != 1:
            details = " | ".join(
                "PID=%s %s" % (value[1], (value[3] or value[2] or "Java process")[:180])
                for value in best
            )
            return None, (
                "Multiple Lunar/Minecraft Java processes match. Close duplicate game instances "
                "and retry. Matches: " + details
            )

        _score, pid, image, _command_line = best[0]
        return (pid, image), ""
    except subprocess.TimeoutExpired:
        return None, "Windows Java process discovery timed out."
    except Exception as error:
        return None, "Windows Java process discovery failed: %s: %s" % (
            type(error).__name__, error
        )


def attach_camera_agent(game_pid=None, game_java_exe=None):
    """Attach the in-process camera agent directly to Lunar's Java PID."""
    if not IS_WIN:
        return False, "Dynamic Java Attach is supported by this Windows build only."

    if not game_pid:
        discovered, error = _discover_lunar_game_process()
        if not discovered:
            return False, error
        game_pid, game_java_exe = discovered

    try:
        game_pid = int(game_pid)
    except (TypeError, ValueError):
        return False, "The selected Minecraft Java PID is invalid."
    if game_pid <= 0:
        return False, "The selected Minecraft Java PID is invalid."

    helper = _resource_path("AttachHelper.jar")
    agent = _resource_path("SpeedTellyCameraAgent.jar")
    if not os.path.isfile(helper) or not os.path.isfile(agent):
        return False, "Camera Agent files are missing. Extract the complete ZIP beside the EXE."

    runtimes = _java_candidates(game_java_exe)
    if not runtimes:
        return False, (
            "No Java runtime capable of running AttachHelper was found. "
            "The app checked Lunar's .lunarclient\\jre folder, JAVA_HOME and PATH."
        )

    failures = []
    for java in runtimes:
        major = _java_major(java)
        if major is None:
            failures.append("%s: could not determine Java version" % java)
            continue

        if major >= 9:
            command = [
                java, "--add-modules", "jdk.attach", "-cp", helper,
                "dev.ayoub.attach.AttachHelper", "--pid", str(game_pid), agent
            ]
        else:
            tools = _find_tools_jar(java)
            if not tools:
                failures.append("%s: Java 8 runtime has no tools.jar; trying next runtime" % java)
                continue
            command = [
                java, "-cp", tools + os.pathsep + helper,
                "dev.ayoub.attach.AttachHelper", "--pid", str(game_pid), agent
            ]

        try:
            proc = subprocess.run(command, capture_output=True, text=True, timeout=25)
            output = ((proc.stdout or "") + "\n" + (proc.stderr or "")).strip()
            if proc.returncode != 0:
                failures.append("%s: %s" % (java, output or "Attach API returned an error"))
                continue

            bridge = CameraBridge()
            deadline = time.time() + 10
            last_error = ""
            while time.time() < deadline:
                try:
                    bridge.connect()
                    state = bridge.command("STATUS")
                    bridge.close()
                    if state.startswith("READY") or state in ("NO_PLAYER", "WAITING"):
                        return True, "Camera Agent attached to Lunar/Minecraft PID %d: %s" % (
                            game_pid, state
                        )
                    last_error = "Agent status: " + state
                except Exception as error:
                    last_error = str(error)
                    bridge.close()
                    time.sleep(0.25)
            return False, (
                "Agent was loaded into PID %d, but its camera service did not become ready. %s %s"
                % (game_pid, output, last_error)
            )
        except subprocess.TimeoutExpired:
            failures.append("%s: Java Attach timed out; check Windows user/privilege level" % java)
        except Exception as error:
            failures.append("%s: %s: %s" % (java, type(error).__name__, error))

    return False, (
        "Could not attach Camera Agent to Lunar/Minecraft PID %d. "
        "No Minecraft mod or Forge is required; the direct Java Attach attempt failed:\n%s"
        % (game_pid, "\n".join(failures[-5:]))
    )


'''


MOTION_METHOD = r'''    def _travel_keys_to_world_yaw(self, desired_yaw, current_camera_yaw):
        delta = (float(desired_yaw) - float(current_camera_yaw) + 180.0) % 360.0 - 180.0
        sector = int(round(delta / 45.0))
        self.press("forward", abs(sector) <= 1)
        self.press("back", abs(sector) >= 3)
        self.press("left", -3 <= sector <= -1)
        self.press("right", 1 <= sector <= 3)

    def travel_keys_with_plan(self, yaw_deg, sample):
        """Apply the Java planner's coast window and predicted post-entry diagonal."""
        plan = getattr(self.camera, "last_motion_plan", None)
        if not plan or len(plan) != 9:
            self.travel_keys(yaw_deg)
            return
        try:
            early_coast, coast_delay, late_coast, brake_ticks, _cap_last, landing_ticks, strafe_sign, plan_sample, entry_wait = (
                int(value) for value in plan
            )
            sample = int(sample)
        except (TypeError, ValueError):
            self.travel_keys(yaw_deg)
            return

        tick = max(1, (max(0, sample - plan_sample) // 400) + 1)
        if landing_ticks <= 0 or tick > landing_ticks:
            self.travel_keys(yaw_deg)
            return

        early_window = tick > coast_delay and tick <= coast_delay + early_coast
        late_window = late_coast > 0 and tick > landing_ticks - late_coast
        if early_window or late_window:
            for key in ("forward", "back", "left", "right"):
                self.press(key, False)
            return

        entry_window = max(0, entry_wait) + 3
        if tick <= entry_window:
            self.travel_keys(yaw_deg)
            return

        movement_yaw = getattr(self, "segment_target_yaw", self.camera_base_yaw)
        diagonal_yaw = movement_yaw + 180.0 - max(-1, min(1, strafe_sign)) * 45.0
        current_camera_yaw = self.camera_base_yaw + float(yaw_deg)
        self._travel_keys_to_world_yaw(diagonal_yaw, current_camera_yaw)

'''


def replace_section(source: str, begin: str, end: str, replacement: str) -> str:
    start = source.find(begin)
    stop = source.find(end, start + len(begin))
    if start < 0 or stop < 0:
        raise RuntimeError("Could not locate source section: %s" % begin)
    return source[:start] + replacement + source[stop:]


def main(source_root: str) -> None:
    root = pathlib.Path(source_root)
    app = root / "speed_telly_bridge.py"
    source = app.read_text(encoding="utf-8")
    source = source.replace("\r\n", "\n")

    # Replace the old Attach API list()/--auto approach with direct PID attach.
    if "def _discover_lunar_game_process():" not in source:
        source = replace_section(
            source,
            "def _find_java():",
            "# ---------------------------------------------------------------- engine",
            ATTACH_SECTION
        )
    if 'AttachHelper", "--pid", str(game_pid), agent' not in source:
        raise RuntimeError("The direct --pid AttachHelper path was not installed.")

    # Restore the missing movement function called by Engine.segment().
    if "def travel_keys_with_plan(self, yaw_deg, sample):" not in source:
        marker = "    def pick(self, first):"
        if marker not in source:
            raise RuntimeError("Could not locate Engine.pick() insertion point.")
        source = source.replace(marker, MOTION_METHOD + marker, 1)

    turn_line = '        turn = cfg["turn_deg"] * rng.uniform(.97, 1.0) * sign'
    if "self.segment_target_yaw = self.camera_base_yaw + turn" not in source:
        if turn_line not in source:
            raise RuntimeError("Could not locate segment turn initialization.")
        source = source.replace(
            turn_line,
            turn_line + "\n        self.segment_target_yaw = self.camera_base_yaw + turn",
            1
        )

    # Stop a bad segment safely and release keys; do not let the Engine thread die.
    old_run = (
        '            if self.armed and self.b.game_foreground() and self.phys("key_main"):\n'
        '                self.session()\n'
        '                while self.phys("key_main") and not self.quit: time.sleep(0.02)'
    )
    new_run = (
        '            if self.armed and self.b.game_foreground() and self.phys("key_main"):\n'
        '                try:\n'
        '                    self.session()\n'
        '                except Exception as error:\n'
        '                    self.release_all()\n'
        '                    self.armed = False\n'
        '                    self.log("Sequence stopped safely: %s: %s" % (type(error).__name__, error))\n'
        '                while self.phys("key_main") and not self.quit: time.sleep(0.02)'
    )
    if "Sequence stopped safely:" not in source:
        if old_run not in source:
            raise RuntimeError("Could not locate Engine.run() session guard.")
        source = source.replace(old_run, new_run, 1)

    compile(source, str(app), "exec")
    app.write_text(source, encoding="utf-8")

    # Keep the setup guide accurate for the standalone Java Attach flow.
    readme_path = root / "README-AR.txt"
    if readme_path.exists():
        readme = readme_path.read_text(encoding="utf-8")
        line_sep = chr(10)
        old_requirements = line_sep.join([
            "- Java JDK يحتوي Attach API: Java 9+ مع jdk.attach، أو JDK 8 مع tools.jar.",
            "  JRE 8 وحده قد لا يحتوي الأدوات اللازمة للربط.",
            "- شغّل التطبيق واللعبة بنفس مستخدم Windows ونفس مستوى الصلاحيات."
        ])
        new_requirements = line_sep.join([
            "- لا يحتاج Forge أو مود أو Loader، ولا يضع أي ملفات داخل مجلد mods.",
            "- لا يشترط تثبيت Java منفصل: يحاول استخدام Java المرفق مع Lunar أولاً، ثم JAVA_HOME أو PATH.",
            "  يجب أن يحتوي runtime على Attach API؛ وإذا كان Attach معطلاً أو كانت صلاحيات العملية مختلفة فسيعرض التطبيق السبب.",
            "- شغّل التطبيق واللعبة بنفس مستخدم Windows ونفس مستوى الصلاحيات."
        ])
        if old_requirements in readme:
            readme = readme.replace(old_requirements, new_requirements, 1)
        if "لا يحتاج Forge أو مود أو Loader" not in readme:
            raise RuntimeError("Could not update README requirements for the standalone build.")
        readme_path.write_text(readme, encoding="utf-8")

    # Post-patch assertions: this is the packaged source, not the stale repo-root app.
    checks = {
        "CIM discovery": "def _discover_lunar_game_process():" in source,
        "Direct PID attach": 'AttachHelper", "--pid", str(game_pid), agent' in source,
        "Lunar runtime lookup": '".lunarclient' in source,
        "Missing movement method": "def travel_keys_with_plan(self, yaw_deg, sample):" in source,
        "Safe worker recovery": "Sequence stopped safely:" in source,
        "No auto attach": 'AttachHelper", "--auto", agent' not in source,
    }
    failed = [name for name, okay in checks.items() if not okay]
    if failed:
        raise RuntimeError("Patch validation failed: " + ", ".join(failed))

    print("Standalone Lunar fixes applied:")
    for name in checks:
        print("  PASS - " + name)


if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit("Usage: apply_standalone_lunar_fixes.py <SourceRoot>")
    main(sys.argv[1])
