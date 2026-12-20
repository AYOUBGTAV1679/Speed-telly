import json, os, sys, time, traceback
sys.path.insert(0, ".")
import speed_telly_bridge as stb

OUT = "e2e_out"; os.makedirs(OUT, exist_ok=True)
os.environ["STB_DEBUG"] = "1"; sys.stderr = open(f"{OUT}/stderr.txt", "w", buffering=1)
logs = []
def log(m): logs.append(str(m)); print(m, flush=True)
res = {"checks": {}, "notes": []}

def truth():
    for _ in range(50):
        try:
            with open("fake_state.json") as f: d = json.load(f)
            if time.time() - d["t"] < 1.0: return d          # stale state = the stand-in game froze
            time.sleep(0.05)
        except Exception: time.sleep(0.05)
    raise RuntimeError("no fake_state.json")

def shot(name):
    try:
        import mss, mss.tools
        with mss.mss() as s: mss.tools.to_png(*(lambda g: (g.rgb, g.size))(s.grab(s.monitors[1])), output=f"{OUT}/{name}.png")
    except Exception as e: log(f"screenshot failed: {e}")

def check(name, ok, detail):
    res["checks"][name] = {"ok": bool(ok), "detail": detail}; log(f"CHECK {name}: {'PASS' if ok else 'FAIL'} - {detail}")
    print(f"::{'notice' if ok else 'error'}::CHECK {name}: {'PASS' if ok else 'FAIL'} - {detail}", flush=True)


def prepare():
    """CI only: the runner's own console steals focus and covers the game. Minimise it, pin the game on top."""
    import ctypes
    from ctypes import wintypes
    u = stb.U32
    EP = ctypes.WINFUNCTYPE(ctypes.c_bool, wintypes.HWND, wintypes.LPARAM)
    def cb(h, _):
        bf = ctypes.create_unicode_buffer(256); u.GetWindowTextW(h, bf, 256)
        if u.IsWindowVisible(h) and ("ProgramData" in bf.value or "System Properties" in bf.value): u.ShowWindow(h, 6)
        return True
    u.EnumWindows(EP(cb), 0)
    u.keybd_event(0x12, 0, 0, 0); u.keybd_event(0x12, 0, 2, 0)            # Alt tap: allows SetForegroundWindow
    u.ShowWindow(b.hwnd, 9); u.SetWindowPos(b.hwnd, -1, 20, 20, 0, 0, 0x0001 | 0x0040)
    b.focus_game(); time.sleep(0.4)
    return b.game_foreground()

def diag():
    import ctypes
    from ctypes import wintypes
    u = ctypes.windll.user32; k = ctypes.windll.kernel32
    sess = wintypes.DWORD(0); k.ProcessIdToSessionId(k.GetCurrentProcessId(), ctypes.byref(sess))
    lines = [f"session id {sess.value}", f"screen {u.GetSystemMetrics(0)}x{u.GetSystemMetrics(1)}", f"foreground hwnd {u.GetForegroundWindow()}"]
    try:
        hd = u.GetThreadDesktop(k.GetCurrentThreadId()); buf = ctypes.create_unicode_buffer(256); n = wintypes.DWORD(0)
        u.GetUserObjectInformationW(hd, 2, buf, 512, ctypes.byref(n)); lines.append(f"desktop name {buf.value}")
    except Exception as e: lines.append(f"desktop err {e}")
    wins = []
    EP = ctypes.WINFUNCTYPE(ctypes.c_bool, wintypes.HWND, wintypes.LPARAM)
    def cb(h, _):
        b = ctypes.create_unicode_buffer(256); u.GetWindowTextW(h, b, 256)
        if b.value: wins.append(f"{'V' if u.IsWindowVisible(h) else 'h'}:{b.value[:28]}")
        return True
    u.EnumWindows(EP(cb), 0); lines.append(f"{len(wins)} titled top-level windows: " + " ; ".join(w for w in wins if w.startswith("V") or "ine" in w or "ython" in w or "fake" in w.lower() or "pygame" in w.lower()))
    for l in lines: print("::notice::DIAG " + l, flush=True)

import subprocess
env = dict(os.environ, FAKE_SENS="0.32")
game = subprocess.Popen([sys.executable, "tools/fake_mc.py"], env=env, stdout=open(f"{OUT}/fake.out", "w"), stderr=open(f"{OUT}/fake.err", "w"))
time.sleep(6)
try:
    diag()
    b = stb.Win32Backend()
    for _ in range(60):
        if b.refresh(): break
        time.sleep(0.5)
    check("window_found", b.hwnd, b.title)
    cfg = dict(stb.DEFAULTS); cfg["sens"] = 0.5; cfg["use_link"] = False   # phase A: screen assist only. Wrong sensitivity on purpose (game uses 0.32)
    eng = stb.Engine(b, cfg, log)
    b.linear_mouse(True); prepare(); time.sleep(1.0)
    res["notes"].append(f"foreground after focus_game: {b.game_foreground()}; game focused (SDL): {truth().get('focused')}")
    log(res["notes"][-1]); shot("0_start")

    log(f"game in foreground: {prepare()}"); eng.zero_pitch(25); time.sleep(0.6); t0 = truth(); shot("1_before_calibration")
    log(f"before calibration: asked 25, real pitch {t0['pitch']:.1f}")
    check("uncalibrated_is_wrong", abs(t0["pitch"] - 25) > 8, f"real pitch {t0['pitch']:.1f} (wanted 25)")

    prepare(); eng.auto_calibrate(); time.sleep(0.6); shot("2_after_calibration")
    exp = ((0.5 * .6 + .2) ** 3) / ((0.32 * .6 + .2) ** 3)
    check("scale_measured", abs(cfg["mouse_scale"] - exp) / exp < 0.06, f"mouse_scale {cfg['mouse_scale']} expected {exp:.3f}")

    log(f"game in foreground: {prepare()}"); eng.zero_pitch(25); time.sleep(0.6); t1 = truth(); shot("3_pitch25")
    check("pitch_after_calibration", abs(t1["pitch"] - 25) < 3.0, f"real pitch {t1['pitch']:.2f} (wanted 25)")

    y0 = truth()["yaw"]; eng.b.mouse_move(int(round(90 * eng.cpd())), 0); time.sleep(0.6); y1 = truth()["yaw"]
    d = (y1 - y0 + 180) % 360 - 180
    check("yaw_90_turn", abs(d - 90) < 3.0, f"turned {d:.1f} deg (wanted 90)")

    if eng.vision_on():
        r = eng.pitch_error(truth()["pitch"])
        check("vision_pitch", r is not None and abs(r[0]) < 3.0, f"error vs real pitch: {None if r is None else round(r[0], 2)} (measured {None if r is None else round(r[1], 1)})")
    else:
        check("vision_pitch", False, "vision unavailable (mss/numpy missing?)")

    log(f"game in foreground: {prepare()}")
    eng.zero_pitch(27); time.sleep(0.3); yaw_ref = truth()["yaw"]
    b.game_foreground = lambda: True                              # math test: do not depend on runner focus rules
    for i in range(3):
        eng.segment("opener4" if i == 0 else "speed", jump=False); time.sleep(0.4)
        t = truth(); dy = (t["yaw"] - yaw_ref + 180) % 360 - 180
        check(f"segment{i}", 12 <= t["pitch"] <= 42 and abs(dy) < 8, f"pitch {t['pitch']:.1f} (expect 20-34), yaw drift {dy:.1f}")
    shot("4_after_segments")

    # ---------------- phase B: direct link (UDP angles from the game), wrong scale again
    cfg["use_link"] = True; cfg["mouse_scale"] = 1.0; cfg["calibrated"] = False; eng.pitch_deg = 25.0
    prepare(); linked = False
    for _ in range(40):
        if eng.link.angles() is not None: linked = True; break
        time.sleep(0.1)
    check("B_link_connected", linked, "UDP angles received from the stand-in game" if linked else "no UDP packets")
    if linked:
        prepare(); ok = eng.link_calibrate()
        check("B_link_scale", ok and abs(cfg["mouse_scale"] - exp) / exp < 0.02, f"mouse_scale {cfg['mouse_scale']} expected {exp:.3f}")
        prepare(); eng.zero_pitch(33); time.sleep(0.5)
        check("B_link_pitch", abs(truth()["pitch"] - 33) < 1.0, f"real pitch {truth()['pitch']:.2f} (wanted 33)")
        yaw_ref2 = truth()["yaw"]; eng.yaw_ref = None
        for i in range(4):
            eng.segment("opener4" if i == 0 else "speed", jump=False); time.sleep(0.3)
            t = truth(); dy = (t["yaw"] - yaw_ref2 + 180) % 360 - 180
            check(f"B_segment{i}", 15 <= t["pitch"] <= 38 and abs(dy) < 3, f"pitch {t['pitch']:.1f}, yaw drift {dy:.2f}")
        shot("5_link_phase_end")

        # ---------------- phase C: crosshair aiming (STB2 packet: block under the crosshair)
        def run_segments(aim):
            cfg["crosshair_aim"] = aim; cfg["face_pitch"] = False; prepare()
            json.dump({"yaw": truth()["yaw"]}, open("fake_fwd.json", "w")); time.sleep(0.3)
            eng.init_bridge(); eng.yaw_ref = None; eng.zero_pitch(27); time.sleep(0.3)
            g0, b0 = truth()["good"], truth()["bad"]
            for i in range(5): eng.segment("opener4" if i == 0 else "speed", jump=False); time.sleep(0.2)
            time.sleep(0.4); t2 = truth(); return t2["good"] - g0, t2["bad"] - b0
        gb, bb = run_segments(False)
        log(f"crosshair_aim OFF: {gb} clicks on a valid face, {bb} wasted")
        gv, bv = run_segments(True)
        check("C_crosshair_aim", gv >= 10 and bv <= 2, f"aim ON: {gv} valid clicks, {bv} wasted (aim OFF was {gb} valid, {bb} wasted)")

        # ---------------- phase D: exact face pitch from the mod (STB3), face far outside the search range
        cfg["crosshair_aim"] = True; cfg["face_pitch"] = True; prepare()
        json.dump({"mode": "faces", "nonce": time.time()}, open("fake_mode.json", "w")); time.sleep(0.5)
        json.dump({"yaw": truth()["yaw"]}, open("fake_fwd.json", "w")); time.sleep(0.3)
        eng.init_bridge(); eng.rec_start(); eng.yaw_ref = None; eng.zero_pitch(27); eng.align_yaw(); time.sleep(0.4)
        g0, b0 = truth()["good"], truth()["bad"]
        for i in range(6): eng.segment("opener4" if i == 0 else "speed", jump=False); time.sleep(0.2)
        time.sleep(0.4); t3 = truth(); gd, bd = t3["good"] - g0, t3["bad"] - b0
        check("D_face_aim", gd >= 10 and bd <= 3, f"exact face pitch+yaw: {gd} valid clicks, {bd} wasted (face at 60-62 deg and yaw tolerance 3 deg: only the exact aim can hit)")
        eng.rec_stop(); rows = open(eng.rec_path).read().splitlines()
        check("D_run_log", len(rows) > 30 and any("seg speed end" in r for r in rows), f"{len(rows)} rows in {os.path.basename(eng.rec_path)}")
        import shutil; shutil.copy(eng.rec_path, f"{OUT}/sample_run_log.csv")
except Exception:
    log(traceback.format_exc()); res["notes"].append("exception: " + traceback.format_exc()[-600:])
finally:
    try: b.linear_mouse(False)
    except Exception: pass
    res["pass"] = bool(res["checks"]) and all(c["ok"] for c in res["checks"].values())
    json.dump(res, open(f"{OUT}/result.json", "w"), indent=2); open(f"{OUT}/log.txt", "w").write("\n".join(logs))
    log("E2E RESULT: " + ("PASS" if res["pass"] else "FAIL"))
    print("::notice::E2E RESULT: " + ("PASS" if res["pass"] else "FAIL"), flush=True)
    try:
        game.terminate()
    except Exception: pass
    try:
        for n in res["notes"]: print("::notice::NOTE " + n.replace("\n", " | ")[:400], flush=True)
        stb.U32.PostMessageW(b.hwnd, 0x10, 0, 0)               # close the stand-in game window
    except Exception: pass
