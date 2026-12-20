"""Stand-in for Minecraft's camera, for CI tests only (NOT Minecraft).
Same mouse maths as the real game: degrees = counts * (sens*0.6+0.2)^3 * 8 * 0.15, pitch clamped to +-90.
Renders a horizon scene (sky / ground / pillars) so screen-based calibration has something to look at.
Writes the true yaw/pitch to fake_state.json every frame."""
import json, math, os, socket, sys, time
import numpy as np, pygame

SENS = float(os.environ.get("FAKE_SENS", "0.32"))
DPC = (SENS * 0.6 + 0.2) ** 3 * 8 * 0.15          # degrees per mouse count
W, H, WIN_W, WIN_H = 320, 180, 928, 532
F = (H / 2) / math.tan(math.radians(35))

pygame.init()
pygame.display.set_caption("Minecraft 1.8.9 (fake, CI test)")
screen = pygame.display.set_mode((WIN_W, WIN_H))
pygame.event.set_grab(True); pygame.mouse.set_visible(False)
pygame.mouse.get_rel()

rs = np.random.RandomState(7)
NB = 120                                           # 3-degree bins around the full circle
present = rs.rand(NB) < 0.55
height = rs.randint(10, 70, NB)
colour = rs.randint(40, 230, (NB, 3))
noise = rs.randn(720) * 14.0                       # unique ground detail every 0.5 degrees (no repeats inside 360)
sky_noise = rs.randn(720) * 5.0
yaw = 0.0; pitch = 0.0; good = bad = 0
u = np.arange(W) - W / 2 + 0.5
rows = (np.arange(H) + 0.5)[:, None]
clock = pygame.time.Clock()
state_path = os.environ.get("FAKE_STATE", "fake_state.json")
usock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM); seq = 0
import threading
ledge = [None]
def listen():
    rx = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try: rx.bind(("127.0.0.1", 25578))
    except OSError: return
    while True:
        try:
            t = rx.recvfrom(128)[0].decode().split()
            if t[0] == "SET": ledge[0] = (int(t[1]), int(t[2]), int(t[3]))
            elif t[0] == "CLEAR": ledge[0] = None
        except Exception: pass
threading.Thread(target=listen, daemon=True).start()
mode = {"mode": "search", "nonce": None}; fgood = 0
print("fake game up, sens", SENS, "dpc", DPC, flush=True)

def render():
    cy = yaw + np.degrees(np.arctan(u / F))
    bins = (np.floor((cy % 360) / 3).astype(int)) % NB
    nb = (np.floor((cy % 360) / 0.5).astype(int)) % 720
    p = max(-89.5, min(89.5, pitch))
    yh = H / 2 - F * math.tan(math.radians(p))
    img = np.zeros((H, W, 3), np.float32)
    sky = rows < yh
    sky_c = np.array([150, 195, 245], np.float32)[None, None, :] - rows[:, :, None] * 0.15 + sky_noise[nb][None, :, None]
    ground_tex = noise[nb][None, :] + 6 * np.sin(rows * 0.9)
    ground = np.array([60, 125, 50], np.float32)[None, None, :] + ground_tex[:, :, None]
    img[:] = np.where(sky[:, :, None], sky_c, ground)
    h = height[bins][None, :]
    pill = present[bins][None, :] & (rows >= yh - h) & (rows < yh)
    img = np.where(pill[:, :, None], colour[bins][None, :, :].astype(np.float32), img)
    # static HUD: crosshair + hotbar
    img[H // 2 - 4:H // 2 + 5, W // 2 - 1:W // 2 + 1] = 255; img[H // 2 - 1:H // 2 + 1, W // 2 - 4:W // 2 + 5] = 255
    img[H - 14:H - 2, W // 2 - 60:W // 2 + 60] = 70
    return np.clip(img, 0, 255).astype(np.uint8)

OUT = {0: (3, (0, 1)), 1: (4, (-1, 0)), 2: (2, (0, -1)), 3: (5, (1, 0))}
def forward_yaw():
    try: return float(json.load(open("fake_fwd.json"))["yaw"])
    except Exception: return 0.0
def face_target():
    return 60.0 + 0.4 * min(4, fgood // 3)             # first unplaced face (far outside any search range)
def crosshair():
    F = forward_yaw(); side, (ox, oz) = OUT[int(round((F % 360) / 90)) % 4]
    d = ((yaw - (F + 180)) + 180) % 360 - 180
    if mode["mode"] == "faces": ok = abs(d) < 3.0 and abs(pitch - face_target()) < 2.0
    else: ok = abs(d) < 20 and 72 <= pitch <= 78
    return ok, (ox, 64, oz), side

running = True
while running:
    for e in pygame.event.get():
        if e.type == pygame.QUIT: running = False
        if e.type == pygame.MOUSEBUTTONDOWN and e.button == 3:
            if crosshair()[0]:
                good += 1; fgood += 1 if mode["mode"] == "faces" else 0
            else: bad += 1
    try:
        mj = json.load(open("fake_mode.json"))
        if mj.get("nonce") != mode["nonce"]: mode.update(mj); fgood = 0
    except Exception: pass
    dx, dy = pygame.mouse.get_rel()
    yaw = (yaw + dx * DPC) % 360
    pitch = max(-90.0, min(90.0, pitch + dy * DPC))
    surf = pygame.surfarray.make_surface(render().swapaxes(0, 1))
    screen.blit(pygame.transform.scale(surf, (WIN_W, WIN_H)), (0, 0)); pygame.display.flip()
    try:
        with open(state_path, "w") as f: json.dump({"yaw": yaw, "pitch": pitch, "t": time.time(), "focused": bool(pygame.key.get_focused()), "good": good, "bad": bad}, f)
    except OSError:
        pass                                           # reader had the file open this frame; next frame wins
    if os.environ.get("FAKE_LINK", "1") == "1":
        seq += 1
        ok, blk, side = crosshair()
        lg = ledge[0] or (0, 0, 0)
        if mode["mode"] == "faces" and ledge[0]: fy = (((forward_yaw() + 180.0) + 180.0) % 360.0) - 180.0; fc = " ".join(f"{60.0 + 0.4 * i:.3f} {fy:.3f} {1 if fgood >= 3 * (i + 1) else 0}" for i in range(5)); fc = fc + " " + fc
        else: fc = " ".join(["NaN NaN 0"] * 10)
        try: usock.sendto(f"STB4 {yaw:.4f} {pitch:.4f} 0 {seq} 0.5 65.0 0.5 1 {1 if ok else 0} {blk[0]} {blk[1]} {blk[2]} {side if ok else -1} {lg[0]} {lg[1]} {lg[2]} {fc}".encode(), ("127.0.0.1", 25577))
        except OSError: pass
    clock.tick(60)
