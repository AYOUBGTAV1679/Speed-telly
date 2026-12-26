"""Attach the real CameraAgent.jar to a real JVM running stand-in Minecraft/Forge classes.
This is NOT Minecraft: it exercises attach, protocol, class loading and failure paths."""
import glob, os, shutil, subprocess, sys, tempfile, time, zipfile
from pathlib import Path
ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))
import speed_telly_bridge as stb
from jvm_discovery import Candidate, VERIFIED

tmp = Path(tempfile.mkdtemp())
def compile_(src, out, cp=None):
    files = glob.glob(str(ROOT / "tools/fake_forge" / src / "**/*.java"), recursive=True)
    subprocess.check_call(["javac", "--release", "8", "-d", str(out)] + (["-cp", str(cp)] if cp else []) + files)
def jar(folder, target):
    with zipfile.ZipFile(target, "w") as z:
        for f in Path(folder).rglob("*.class"):
            z.write(f, f.relative_to(folder).as_posix())

compile_("boot", tmp / "boot"); compile_("game", tmp / "game"); compile_("core", tmp / "core", tmp / "game")
jar(tmp / "game", tmp / "game.jar"); jar(tmp / "core", tmp / "core.jar")

# The real agent, with only the embedded gameplay core swapped for the stand-in.
camera = tmp / "res" / "camera-agent"; camera.mkdir(parents=True)
with zipfile.ZipFile(ROOT / "camera-agent/CameraAgent.jar") as src, zipfile.ZipFile(camera / "CameraAgent.jar", "w") as out:
    for item in src.infolist():
        data = (tmp / "core.jar").read_bytes() if item.filename == "embedded-speedtelly.jar" else src.read(item)
        out.writestr(item.filename, data)
shutil.copy(ROOT / "camera-agent/AttachHelper.jar", camera)
stb._camera_resource = lambda name: str(camera / name)

with zipfile.ZipFile(ROOT / "camera-agent/CameraAgent.jar") as z:
    new = [n for n in z.namelist() if n.endswith(".class") and n != "module-info.class" and z.read(n)[7] > 52]
    assert not new, "classes too new for Java 8: %s" % new[:3]
ARCH = os.environ.get("TARGET_ARCH", "x64")

def launch():
    # PerfDisableSharedMem hides a JVM from VirtualMachine.list(), one cause of the old failure.
    p = subprocess.Popen([os.environ.get("TARGET_JAVA", "java"), "-XX:+PerfDisableSharedMem", "-cp", str(tmp / "boot"), "FakeLauncher",
                          str(tmp / "game.jar")], stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
    assert p.stdout.readline().strip() == "READY"
    return p

def wait(check, what):
    end = time.time() + 10
    while time.time() < end:
        value = check()
        if value:
            return value
        time.sleep(0.05)
    raise AssertionError("timeout: " + what)

def ok(name):
    print("PASS", name, flush=True)

game = launch(); other = None
client = stb.CameraAgentClient()
try:
    assert client.state() is None; ok("not attached before attach")
    if sys.platform == "win32":
        import jvm_discovery
        seen = [c for c in jvm_discovery.discover() if c.pid == game.pid]
        assert seen and seen[0].arch == ARCH, seen; ok("Windows discovery sees the JVM and its bitness")
    target = Candidate(game.pid, arch=ARCH, status=VERIFIED)
    assert client.probe(target)["main"] == "FakeLauncher"; ok("probe by PID")
    print(client.attach(target)); ok("attach by PID")
    assert client._request("PING") == "PONG|1.0"; ok("PING")
    s = wait(lambda: (lambda v: v if v and v["core_init"] == "1" else None)(client.state()), "core init")
    assert (s["pid"], s["core_loaded"], s["player"], s["core"], s["forge"]) == \
        (str(game.pid), "1", "1", "ACTIVE", "11.15.1.2318"), s; ok("core loaded + initialized")
    assert client._request("CORE_STATUS") == "CORE|ACTIVE"; ok("CORE_STATUS")
    at = lambda y, p: lambda: (lambda v: v and abs(v["yaw"] - y) < .5 and abs(v["pitch"] - p) < .5)(client.status())
    assert client._request("ENABLE") == "OK|ENABLED"; ok("ENABLE")
    assert client._request("LOOK 30 10") == "OK|LOOK"; wait(at(30, 10), "LOOK"); ok("LOOK")
    assert client._request("ROTATE 15 5") == "OK|ROTATE"; wait(at(45, 15), "ROTATE"); ok("ROTATE")
    assert client._request("TURN -20 0 200") == "OK|TURN"; wait(at(-20, 0), "TURN"); ok("TURN")
    assert client.disable(); wait(lambda: client.status()["control"] == "FREE", "disable"); ok("DISABLE")
    assert client._request("RESET") == "OK|RESET"; ok("RESET")
    assert client.panic_core(); ok("CORE_PANIC")
    client._request("LOOK 1 1"); client._close_socket()
    wait(lambda: client.status()["control"] == "FREE", "release on disconnect"); ok("release on disconnect + reconnect")
    assert "Already" in client.attach(target); ok("second attach is a no-op")
    other = launch()
    try:
        client.attach(Candidate(other.pid, arch=ARCH, status=VERIFIED)); raise AssertionError("wrong JVM accepted")
    except RuntimeError as exc:
        assert "another attached" in str(exc); ok("does not confuse two games")
finally:
    client.close(); game.kill()
    if other: other.kill()
    log = game.stdout.read()
assert "CORE_INIT" in log and "CORE_PANIC" in log and "Exception" not in log, log
ok("core really ran inside the target")

(tmp / "Plain.java").write_text("public class Plain{public static void main(String[] a)throws Exception{System.out.println(1);Thread.sleep(60000);}}")
subprocess.check_call(["javac", "--release", "8", "-d", str(tmp), str(tmp / "Plain.java")])
plain = subprocess.Popen([os.environ.get("TARGET_JAVA", "java"), "-cp", str(tmp), "Plain"], stdout=subprocess.PIPE); plain.stdout.readline()
try:
    stb.CameraAgentClient().attach(Candidate(plain.pid, arch=ARCH, status=VERIFIED)); raise AssertionError("accepted")
except RuntimeError as exc:
    assert "no net.minecraft.client.Minecraft" in str(exc), exc; ok("non-Minecraft JVM refused with reason")
finally:
    assert plain.poll() is None
    plain.kill()

# A Speed Telly already in mods/ must be refused, not loaded a second time.
shutil.copytree(tmp / "core", tmp / "withmod"); shutil.copytree(tmp / "game", tmp / "withmod", dirs_exist_ok=True)
jar(tmp / "withmod", tmp / "game.jar")
modded = launch()
try:
    third = stb.CameraAgentClient()
    third.attach(Candidate(modded.pid, arch=ARCH, status=VERIFIED))
    state_ = wait(lambda: (lambda v: v if v and v["core"].startswith("ERROR") else None)(third.state()), "duplicate refused")
    assert "mods folder" in state_["core"] and state_["core_init"] == "0", state_; ok("copy in mods refused")
    third.close()
finally:
    modded.kill()

# A client without Forge (like Lunar): attach works, core says why it cannot run, DIAG reports names.
shutil.copytree(tmp / "game", tmp / "nof"); shutil.rmtree(tmp / "nof" / "net" / "minecraftforge")
jar(tmp / "nof", tmp / "game.jar")
nof = launch()
try:
    c4 = stb.CameraAgentClient(); c4.attach(Candidate(nof.pid, arch=ARCH, status=VERIFIED))
    st = wait(lambda: (lambda v: v if v and v["core"].startswith("NO_FORGE") else None)(c4.state()), "NO_FORGE")
    assert st["core_init"] == "0" and st["player"] == "1", st
    assert c4._request("ENABLE") == "OK|ENABLED" and c4._request("LOOK 90 0") == "OK|LOOK"
    wait(lambda: abs(c4.status()["yaw"] - 90) < .5, "camera works without Forge"); ok("no-Forge client: camera works, core explains")
    path, raw = c4.diagnose()
    assert "ForgeVersion=0" in raw and "field_71439_g" in raw and "setAngles=1" in raw, raw; ok("DIAG report")
    c4.close()
finally:
    nof.kill()

# Obfuscated-name client (Lunar-like): normal attach is refused, diagnosis mode finds the Minecraft class by structure.
(tmp / "ave.java").write_text("public class ave{private static ave S=new ave();public String thing;public int h;public Object a(Runnable r){return null;}public static void main(String[] a)throws Exception{System.out.println(1);Thread.sleep(60000);}}")
subprocess.check_call(["javac", "--release", "8", "-d", str(tmp), str(tmp / "ave.java")])
lun = subprocess.Popen([os.environ.get("TARGET_JAVA", "java"), "-cp", str(tmp), "ave"], stdout=subprocess.PIPE); lun.stdout.readline()
try:
    c5 = stb.CameraAgentClient(); cand = Candidate(lun.pid, arch=ARCH, status=VERIFIED)
    print(c5.attach_for_diagnosis(cand))
    assert c5.state()["core"].startswith("DIAG_ONLY") and c5.state()["control"] == "0"
    assert c5._request("ENABLE").startswith("ERR"), "must not control a client it cannot drive"
    path, raw = c5.diagnose()
    assert "candidate=ave" in raw and "S S:ave" in raw and "a," in raw and "mc_named=0" in raw, raw; ok("obfuscated client: diagnosis finds the class")
    c5.close()
finally:
    lun.kill()

# Scrambled-name client with a player (Lunar-like): the agent reads the player by structure.
obf_dir = tmp / "obf"; obf_dir.mkdir()
subprocess.check_call(["javac", "--release", "8", "-d", str(obf_dir)] + glob.glob(str(ROOT / "tools/fake_forge/obf/*.java")))
ob = subprocess.Popen([os.environ.get("TARGET_JAVA", "java"), "-cp", str(obf_dir), "ave"], stdout=subprocess.PIPE, text=True)
assert ob.stdout.readline().strip() == "READY"
try:
    c6 = stb.CameraAgentClient(); print(c6.attach(Candidate(ob.pid, arch=ARCH, status=VERIFIED)))
    st = wait(lambda: (lambda v: v if v and v["player"] == "1" else None)(c6.state()), "obf player")
    assert st["core"].startswith("NO_FORGE") and st["control"] == "0", st
    a = wait(lambda: c6.status(), "obf status"); time.sleep(0.4); b = c6.status()
    assert abs(a["x"] - 100.6) < .01 and abs(a["y"] - 64) < .01 and abs(a["z"] + 20.25) < .01, a
    assert b["yaw"] != a["yaw"] and -90 <= a["pitch"] <= 90, (a, b)
    assert c6._request("LOOK 5 5").startswith("ERR|READ_ONLY"); ok("scrambled client: player position and angles read by structure")
    ex = c6.extra()
    assert ex and ex["ground"] == "1" and ex["my"] == "0.0000" and (ex["bx"], ex["by"], ex["bz"]) == ("3", "4", "5"), ex
    assert ex["hit"] in ("0", "1") and ex["side"] == "1", ex; ok("scrambled client: ground, motion and crosshair block position")
    fr = wait(lambda: c6.frame(), "FRAME")
    assert abs(fr["x"] - 100.6) < .01 and fr["ground"] and (fr["bx"], fr["by"], fr["bz"]) == (3, 4, 5) and not fr["screen_open"], fr
    ok("scrambled client: one-call FRAME for the bridge")
    w = c6.watch(2)
    assert w and "hit_field=1" in w and "hit_types_seen=[0, 1]" in w and "block_sides_seen=[1]" in w, w
    assert "1:toggles=" in w and "0:toggles=0" in w, w; ok("scrambled client: watch sees onGround toggles and crosshair hits")
    path, raw = c6.diagnose()
    assert "WORLDPROBE|found=1" in raw and "world=wld" in raw and "calibrated=1" in raw and "survivors=3" in raw, raw
    assert c6.calibrate(3, 63, 5) and c6.solid(3, 63, 5) is True and c6.solid(3, 70, 5) is False; ok("scrambled client: solid query calibrated, floor solid and sky empty")
    ok("scrambled client: world block probe finds solid-ground vs sky by structure")
    assert "obf=1" in raw and "obf_pos_base=1" in raw, raw; ok("scrambled client: DIAG entity dump")
    c6.close()
finally:
    ob.kill()
