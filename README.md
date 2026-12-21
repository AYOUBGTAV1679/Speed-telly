# Speed Telly Bridge — standalone EXE for Forge 1.8.9

Windows EXE that dynamically attaches the original Speed Telly 1.7.13 Forge 1.8.9 gameplay core to an already-running Minecraft JVM. The original Speed Telly JAR is embedded inside the EXE's Java Agent; it is **not installed in the instance's mods folder**.

## Use

1. Launch Minecraft **1.8.9 with Forge 11.15.1.2318** and enter a world.
2. Launch `SpeedTellyBridge.exe` and click **Attach Camera (no mod)**.
3. Wait until the log reports that the native Speed Telly core is active.
4. Press the in-game **B** key. The original core handles the sequence. The EXE does not run a second macro beside it.
5. Use the original in-game controls and settings: **V** for the Gain / five-block opener and queued speed, **N** for flats, **]** to change direction, **Right Shift** for the settings screen, and the original Clutch-HH / preset / offset controls.

## What is embedded

The build pins the original upstream Forge 1.8.9 source at commit `d0a73413beb503c942275294a475cc39cfc1e728` and compiles that complete module into the Camera Agent. This preserves the original in-game movement, camera path, pitch curves, click cadence, block-face targeting and raycasts, landing/rebound prediction, 4BF / 5BF / speed / flat sequences, Clutch-HH logic, settings screens, offsets and presets.

The runtime loader adds the embedded JAR to Forge's LaunchClassLoader and manually registers the original Forge event handler after Forge has started. The camera Agent separately provides dynamic attach and camera telemetry. No Speed Telly JAR is copied to `.minecraft/mods`.

**Compatibility:** this embedded core is specifically for Minecraft 1.8.9 + Forge 11.15.1.2318. It does not make vanilla or Fabric 1.8.9 clients compatible. The game must support Java Attach API and be launched under the same Windows account as the EXE.

## Safety / recovery

Use a private single-player world for initial testing. The core owns Minecraft's movement bindings and camera while a sequence is active; release B or use the original game's stop/release behavior to relinquish control. The external app's PANIC / End path also requests the embedded core's main-thread emergency stop, releases its owned movement/use inputs, and waits for B to be released before another sequence can start. The original in-game core also retains its per-tick session checks.

The EXE does not move the Windows desktop cursor. Camera motion is applied inside Minecraft; the original core's ControlledMouse wrapper suppresses game mouse deltas while it owns the view.

## Validation status

Compilation and static tests are not a substitute for a live Minecraft test. The automated workflow builds the embedded Forge core, the Camera Agent and the Windows EXE. A real-client check is still required for attaching on the user's launcher, confirming the native core status, testing B/V/N and Right Shift, verifying the cursor remains still, and checking release/PANIC recovery.

## Build

GitHub Actions on branch `feature/standalone-camera-control` builds the Java Agent and Attach Helper, runs Python / OCR / integration checks, and packages both JARs into the one-file Windows EXE.

For local Windows builds, install JDK 17 and Python 3.12, then run:

```bat
camera-agent\Build-CameraAgent.bat
py -3 -m pip install -r requirements.txt pyinstaller
py -3 -m PyInstaller --onefile --noconsole --name SpeedTellyBridge --hidden-import mss --hidden-import numpy --hidden-import pytesseract --collect-submodules mss --collect-all PIL --add-data "vendor/tesseract;vendor/tesseract" --add-data "camera-agent/CameraAgent.jar;camera-agent" --add-data "camera-agent/AttachHelper.jar;camera-agent" speed_telly_bridge.py
```

## Validation status

CI compilation and static integration tests do not replace a live test in Minecraft 1.8.9. Verify attach, a small camera turn, mouse restoration, and PANIC behavior in a private single-player world before using the movement automation. No success claim is made for a live client until that test is performed.

The project retains the source attribution and license notice for the Speed Telly-derived work. See `NOTICE.txt`, `trace-mod/LICENSE`, and `camera-agent/README-AR.md`.
