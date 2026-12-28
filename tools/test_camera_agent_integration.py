from pathlib import Path
import ast

ROOT = Path(__file__).resolve().parents[1]
APP = (ROOT / "speed_telly_bridge.py").read_text(encoding="utf-8")
JAVA = (ROOT / "camera-agent" / "src" / "dev" / "ayoub" / "stbcamera" / "GameCamera.java").read_text(encoding="utf-8")
SERVER = (ROOT / "camera-agent" / "src" / "dev" / "ayoub" / "stbcamera" / "CameraServer.java").read_text(encoding="utf-8")
JOIN_GUARD = (ROOT / "camera-agent" / "src" / "dev" / "ayoub" / "stbcamera" / "JoinGuardTransformer.java").read_text(encoding="utf-8")
BUILD = (ROOT / ".github" / "workflows" / "build.yml").read_text(encoding="utf-8")
AGENT_BUILD = (ROOT / "camera-agent" / "Build-CameraAgent.bat").read_text(encoding="utf-8")
RELOCATOR = (ROOT / "camera-agent" / "RelocateAsm.java").read_text(encoding="utf-8")
PATCH = (ROOT / "tools" / "patch_embedded_core.ps1").read_text(encoding="utf-8")
REQUIREMENTS = (ROOT / "requirements.txt").read_text(encoding="utf-8")

tree = ast.parse(APP)
main = next(node for node in tree.body if isinstance(node, ast.FunctionDef) and node.name == "main")
main_text = "\\n".join(APP.splitlines()[main.lineno - 1:main.end_lineno])
client_class = next(node for node in tree.body if isinstance(node, ast.ClassDef) and node.name == "CameraAgentClient")
client_methods = {node.name for node in client_class.body if isinstance(node, ast.FunctionDef)}

# The EXE is now only a native attach/status/panic launcher, not a second macro.
assert "CameraAgentClient(" in main_text
assert "client.attach(target)" in main_text and "client.disable()" in main_text
assert "client.state()" in main_text
assert "client.panic_core()" in main_text
assert "client.close()" in main_text
assert "Attach to Minecraft" in main_text
assert "PANIC" in main_text
# The only engine allowed is the version-19 one, and only when it is fed by the game's real view.
assert main_text.count("Engine(") == main_text.count("openloop19.Engine(") <= 1
assert "run.view = client.frame" in main_text
assert "run.aim = client.aim" in main_text
assert "ScreenStateReader" not in APP.split("def main():", 1)[0]
assert {"attach", "connected", "core_status", "panic_core", "close"} <= client_methods
assert "self.session()" not in main_text
assert "mss" not in REQUIREMENTS.lower() and "pytesseract" not in REQUIREMENTS.lower()

# The Java Agent attaches to Minecraft, but does not install a mod JAR in mods/.
assert "Agent-Class: dev.ayoub.stbcamera.CameraAgent" in (
    ROOT / "camera-agent" / "manifest.mf"
).read_text(encoding="utf-8")
assert "embedded-speedtelly.jar" in JAVA
assert "addURL" in JAVA and "LaunchClassLoader" in JAVA
assert "SpeedTellyForge" in JAVA and "FMLCommonHandler" in JAVA
assert "JoinGuardTransformer" in JAVA
assert "isModifiableClass(connecting)" in JAVA
assert "retransformClasses(connecting)" in JAVA
assert "patchedConstructors() != 2" in JAVA
assert "ServerJoinGuard" in JOIN_GUARD and "GuiConnecting" in JOIN_GUARD
assert "Expected 2 GuiConnecting guards" in JOIN_GUARD
assert "ServerJoinGuard" in JOIN_GUARD and '"deny"' in JOIN_GUARD

assert "CORE_STATUS" in SERVER and "CORE_PANIC" in SERVER
assert "requestCorePanic" in JAVA and "serviceCorePanic" in JAVA

# Ensure Minecraft view updates stay in-game and don't move the Windows desktop pointer.
assert "setAngles" in JAVA or "func_70082_c" in JAVA
assert "rotationYawHead" in JAVA and "prevRotationYawHead" in JAVA
assert "clearMouseDelta" in JAVA
# A GameCamera call injected into MouseHelper is unresolvable from LaunchClassLoader.
assert "afterMouseXYChange" not in JAVA
assert "ClassRemapper" in RELOCATOR and "dev/ayoub/stbcamera/asm/" in RELOCATOR
assert "RelocateAsm CameraAgent-unshaded.jar CameraAgent.jar" in AGENT_BUILD
assert "asm-commons-9.7.1.jar" in AGENT_BUILD

# The complete upstream Forge core is pinned and rebuilt reproducibly.
assert "d0a73413beb503c942275294a475cc39cfc1e728" in BUILD
assert "patch_embedded_core.ps1" in BUILD
assert "camera-agent/embedded-speedtelly.jar" in BUILD
assert "RelocateAsm.java" in BUILD and "RelocateAsm.java" in AGENT_BUILD
assert "standalonePanic" in PATCH and "MovementKeys.update(client)" in PATCH
assert "GuardedConnection.class.isAssignableFrom" in PATCH

# The launcher never runs the old Python automation and the build no longer bundles OCR.
assert "Install Tesseract" not in BUILD
assert "vendor/tesseract" not in BUILD
assert "screen_aim.py" not in BUILD
assert "self.session()" not in APP[APP.index("def main():"):]

print("Standalone Speed Telly integration checks passed.")
