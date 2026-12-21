from pathlib import Path
import ast

ROOT = Path(__file__).resolve().parents[1]
APP = (ROOT / "speed_telly_bridge.py").read_text(encoding="utf-8")
JAVA = (ROOT / "camera-agent" / "src" / "dev" / "ayoub" / "stbcamera" / "GameCamera.java").read_text(encoding="utf-8")

# Parse the application, then inspect only Engine: Win32Backend is allowed to
# define mouse methods, but the automation engine must not call them for camera motion.
tree = ast.parse(APP)
engine = next(node for node in tree.body if isinstance(node, ast.ClassDef) and node.name == "Engine")
engine_text = "\n".join(APP.splitlines()[engine.lineno - 1:engine.end_lineno])

assert "CameraAgentClient" in APP
assert "CameraAgentClient(self.log)" in engine_text
assert "self.camera.rotate_degrees" in engine_text
assert "self.b.mouse_move(" not in engine_text, "camera movement still reaches Windows mouse injection"
assert "self.camera.disable()" in engine_text, "panic/release must relinquish camera ownership"
assert "def attach_camera(self)" in engine_text
assert "self.camera.connected()" in engine_text
assert "setAngles" in JAVA or "func_70082_c" in JAVA
assert "rotationYawHead" in JAVA and "prevRotationYawHead" in JAVA
assert "clearMouseDelta" in JAVA
assert "afterMouseXYChange" in JAVA
TRANSFORMER = (ROOT / "camera-agent" / "src" / "dev" / "ayoub" / "stbcamera" / "MouseHelperTransformer.java").read_text(encoding="utf-8")
assert "ClassFileTransformer" in TRANSFORMER
assert "afterMouseXYChange" in TRANSFORMER
assert 'new ServerSocket(port, 32, InetAddress.getByName("127.0.0.1"))' in (
    ROOT / "camera-agent" / "src" / "dev" / "ayoub" / "stbcamera" / "CameraServer.java"
).read_text(encoding="utf-8")
assert "while ((line = in.readLine()) != null)" in (
    ROOT / "camera-agent" / "src" / "dev" / "ayoub" / "stbcamera" / "CameraServer.java"
).read_text(encoding="utf-8")


assert "core_status" in APP
assert 'self.camera.core_status()' in APP
assert 'native[0] != "ACTIVE"' in APP
assert "installEmbeddedSpeedTelly" in JAVA
assert "embedded-speedtelly.jar" in JAVA
assert "CORE_STATUS" in (
    ROOT / "camera-agent" / "src" / "dev" / "ayoub" / "stbcamera" / "CameraServer.java"
).read_text(encoding="utf-8")

assert "CORE_PANIC" in (
    ROOT / "camera-agent" / "src" / "dev" / "ayoub" / "stbcamera" / "CameraServer.java"
).read_text(encoding="utf-8")
assert "requestCorePanic" in JAVA and "serviceCorePanic" in JAVA
assert "def panic_core(self)" in APP
assert "self.camera.panic_core()" in engine_text
assert "standalonePanic" in (
    ROOT / ".github" / "workflows" / "build.yml"
).read_text(encoding="utf-8")


PATCH = (ROOT / "tools" / "patch_embedded_core.ps1").read_text(encoding="utf-8")
WORKFLOW = (ROOT / ".github" / "workflows" / "build.yml").read_text(encoding="utf-8")
assert "GuardedConnection.class.isAssignableFrom" in PATCH
assert "standalonePanic" in PATCH and "MovementKeys.update(client)" in PATCH
assert "d0a73413beb503c942275294a475cc39cfc1e728" in WORKFLOW
assert "patch_embedded_core.ps1" in WORKFLOW
run_method = next(node for node in engine.body if isinstance(node, ast.FunctionDef) and node.name == "run")
run_text = "\\n".join(APP.splitlines()[run_method.lineno - 1:run_method.end_lineno])
assert "self.session()" not in run_text, "old Python macro must not run in parallel with native Speed Telly"
assert "NATIVE SPEED TELLY 1.7.13: ACTIVE" in APP

print("Camera Agent integration checks passed.")
