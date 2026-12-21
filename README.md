# Speed Telly Bridge — standalone camera controller

Windows controller for Minecraft Java 1.8.9. The camera path is now applied **inside the Minecraft JVM** by a dynamically attached Java Agent. No Speed Telly or helper mod JAR needs to be installed in the `.minecraft/mods` folder, and the camera controller does not move the Windows desktop cursor.

## Camera-control architecture

1. Start Minecraft 1.8.9 and enter a world.
2. Launch `SpeedTellyBridge.exe`.
3. Click **Attach Camera (no mod)**. The app locates the Minecraft Java process and dynamically loads its bundled Camera Agent.
4. Confirm the log reports that the Camera Agent is connected.
5. Keep F3 visible for live position / target-face validation, arm the application, then hold **B** to run the configured bridge movement. Release B to stop; **End** or PANIC releases held inputs and camera ownership.

The Agent applies the same core look operation as Speed Telly's `SprintBridge.applyLook`: calculate yaw/pitch deltas and call the Minecraft player's `setAngles` path at the game's normal 0.15-degree scale, then synchronize `rotationYawHead` / `prevRotationYawHead`. A small runtime transformer adds the same post-read suppression used by SpeedTelly's ControlledMouse: it clears MouseHelper deltas immediately after vanilla reads them while the Agent owns the camera.

## Standalone agent requirements

- Minecraft Java 1.8.9 (Forge is not required by the Agent; the existing F3 face-validation path still needs the debug overlay enabled).
- A compatible JDK with the Java Attach API available to the same Windows user. Set `JAVA_HOME` to a JDK if the automatic lookup cannot find it.
- Dynamic attach must be supported by the launched JVM/client. Some launchers or JVM policies disable it; such cases fail closed and do not fall back to Windows mouse motion.

The Agent listens only on `127.0.0.1:47623`. It is bundled inside the EXE as data; no JAR is placed in the game's mods directory. Camera movement is disabled when the user releases B or triggers PANIC.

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
