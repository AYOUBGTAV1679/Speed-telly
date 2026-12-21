# Speed Telly Bridge — Standalone EXE

A Windows launcher that dynamically attaches a Java Agent to a running **Minecraft 1.8.9 + Forge 11.15.1.2318** client and loads the original **Speed Telly 1.7.13** gameplay core into the running JVM.

**No Speed Telly JAR is copied into the Minecraft `.minecraft/mods` folder.** The original code is bundled inside the EXE's Agent and loaded into Forge's `LaunchClassLoader` after you enter a world. This is an in-memory runtime integration; the gameplay code still executes inside Minecraft because its camera, movement, block placement and tick events belong to the game process.

## Run

1. Start Minecraft 1.8.9 with Forge 11.15.1.2318 (any launcher, 32 or 64-bit Java).
2. Open `SpeedTellyBridge.exe`. It lists Java processes found by window, loaded modules and launch arguments.
3. Select your game if there is more than one, then click **Attach to Minecraft**.
4. Enter a single-player world and wait for **Core state: ACTIVE**.
5. **B** is a toggle: press once to start, again to stop (opening a menu also stops it). **V**, **N**, **]** and **Right Shift** work as before. Remove any Speed Telly JAR from `mods` first.

**DISABLE** releases the agent camera and the core's held inputs (pressing B starts again). **PANIC** does the same immediately. No JDK is needed: minimal Java runtimes are inside the EXE. Run Minecraft and the EXE as the same Windows user at the same Administrator level. If you attached an older build, restart Minecraft first. Lunar and other non-Forge clients are not supported.

## What is carried over

The build pins the upstream source at commit `d0a73413beb503c942275294a475cc39cfc1e728` and compiles the entire Forge 1.8.9 module. This includes its camera yaw/pitch paths and pitch curves, tick/render timing, movement key ownership, click cadence, crosshair/raycast face validation, placement and block-stack logic, landing/rebound prediction, 4BF / 5BF / speed / flat flows, Clutch-HH, settings GUI, Offsets, and presets.

The standalone patch is reproducible in `tools/patch_embedded_core.ps1`: it adjusts the original server-policy readiness check for post-startup dynamic loading and adds a native emergency-stop guard. The Agent also retransforms both already-loaded `GuiConnecting` constructors at attach time to restore the original early blocked-server rejection; if it cannot patch both constructors, core activation fails closed. The pinned host digest and in-game policy checks remain in place.

## Requirements and limitations

- Minecraft **1.8.9 + Forge 11.15.1.2318**. Vanilla and Fabric are not supported by this build.
- The launcher must be able to attach to the Minecraft JVM. Some launchers or JVM configurations may disable dynamic attach.
- Test first in a private single-player world. PANIC asks the embedded core to stop on Minecraft's main thread, releases its owned use/movement inputs, and blocks another activation until B is released.

## Build

GitHub Actions builds the pinned upstream Forge core with Java 8, builds the Java Agent / Attach Helper with JDK 17, relocates the Agent's ASM classes into a private namespace to avoid conflicting with Forge's ASM runtime, runs integration checks, and packages the two helper JARs into a one-file EXE. The artifact also contains a corresponding source archive.

For a local Windows build, install JDK 17 and Python 3.12, build the pinned upstream core using the documented workflow steps, place the resulting `speed-telly-mod-1.7.13+forge1.8.9.jar` at `camera-agent/embedded-speedtelly.jar`, then run:

```bat
camera-agent\Build-CameraAgent.bat
py -3 -m pip install pyinstaller
py -3 -m PyInstaller --onefile --noconsole --name SpeedTellyBridge --add-data "camera-agent/CameraAgent.jar;camera-agent" --add-data "camera-agent/AttachHelper.jar;camera-agent" speed_telly_bridge.py
```

## Validation

`tools/test_agent_live.py` attaches the real agent to a JVM running stand-in Minecraft/Forge classes. It is not Minecraft. CI builds verify that the upstream Forge core is embedded in the Agent, the Agent's ASM classes are isolated from Forge's ASM namespace, both server-join guards are installed by the late-attach transformer, and the EXE plus corresponding source archive are packaged. **A live test inside Minecraft 1.8.9 has not yet been completed.** The first runtime check must confirm Attach, CORE ACTIVE, B/V/N, Right Shift, mouse stability, and PANIC recovery in a real Forge client. Do not treat CI success as proof of in-game behavior.

## Attribution and license

The embedded Speed Telly core is by DanielAtias; GriGlow is credited as playtester and aliaggah as security guardian. The original code is GPL-3.0-only. Keep `NOTICE.txt` and the included source/license information with redistributed builds. The standalone wrapper is not endorsed by the upstream author.
