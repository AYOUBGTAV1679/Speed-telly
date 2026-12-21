import sys, unittest
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import jvm_discovery as d

LWJGL = lambda pid, title="Minecraft 1.8.9": d.Window(10 + pid, pid, title, "LWJGL")
FORGE = "x -cp a.jar net.minecraft.launchwrapper.Launch --version 1.8.9 --gameDir C:\\g"

def proc(pid, exe=r"C:\j\bin\javaw.exe", cmd="", mods=("jvm.dll",), **kw):
    return dict(pid=pid, exe=exe, cmdline=cmd, modules=list(mods), arch="x64", **kw)

class Discovery(unittest.TestCase):
    def test_forge_launch(self):
        c = d.build_candidates([LWJGL(1)], [proc(1, cmd=FORGE, mods=["jvm.dll", "lwjgl64.dll"])])[0]
        self.assertEqual((c.status, c.mc_version, c.hwnd), (d.VERIFIED, "1.8.9", 11))

    def test_renamed_java_and_hidden_arguments(self):
        c = d.build_candidates([LWJGL(2)], [proc(2, exe=r"D:\L\game.exe", mods=["jvm.dll", "lwjgl.dll"])])[0]
        self.assertEqual(c.status, d.VERIFIED)

    def test_custom_title_without_window(self):
        self.assertEqual(d.build_candidates([], [proc(3, cmd=FORGE)])[0].status, d.VERIFIED)

    def test_unrelated_java_never_chosen(self):
        cs = d.build_candidates([], [proc(4, cmd="java -jar idea.jar")])
        self.assertEqual(cs[0].status, d.UNVERIFIED)
        with self.assertRaises(RuntimeError):
            d.choose(cs)
        with self.assertRaises(RuntimeError):
            d.choose(cs, 4)

    def test_other_lwjgl_game_needs_selection(self):
        cs = d.build_candidates([LWJGL(5, "Some Game")], [proc(5)])
        with self.assertRaises(RuntimeError):
            d.choose(cs)
        self.assertEqual(d.choose(cs, 5).pid, 5)

    def test_non_java_window_ignored(self):
        w = d.Window(1, 6, "Minecraft Launcher", "Chrome")
        self.assertEqual(d.build_candidates([w], [proc(6, exe="launcher.exe", mods=[])]), [])

    def test_two_instances(self):
        cs = d.build_candidates([], [proc(7, cmd=FORGE), proc(8, cmd=FORGE)])
        with self.assertRaises(RuntimeError):
            d.choose(cs)
        self.assertEqual(d.choose(cs, 8).pid, 8)

    def test_access_denied_and_disabled_attach(self):
        cs = d.build_candidates([LWJGL(9)], [proc(9, mods=[], denied=True)])
        self.assertEqual(cs[0].status, d.BLOCKED)
        c = d.build_candidates([], [proc(10, cmd=FORGE + " -XX:+DisableAttachMechanism")])[0]
        self.assertTrue(c.attach_disabled)

    def test_windows_scan_runs(self):
        if sys.platform == "win32":
            windows, processes = d._windows_scan()
            import subprocess, os
            self.assertTrue(processes)
            child = subprocess.Popen([sys.executable, "-c", "import time; time.sleep(20)", "marker-arg"])
            try:
                import time; time.sleep(1)
                found = [p for p in d._windows_scan()[1] if p["pid"] == child.pid]
                self.assertIn("marker-arg", found[0]["cmdline"])
                self.assertIn(found[0]["arch"], ("x64", "x86"))
            finally:
                child.kill()

if __name__ == "__main__":
    unittest.main()
