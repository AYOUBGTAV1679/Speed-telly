# SpeedTellyBridge

Windows playback controller plus a separate Forge 1.8.9 in-game recorder.

## Recommended workflow: record in Minecraft

1. Install the **SpeedTelly Recorder** Forge 1.8.9 mod from `recorder-mod/`.
2. Launch Minecraft 1.8.9 with Forge.
3. Press **R** once in-game to start recording. A red `RECORDING` indicator appears.
4. Press **R** again to stop and save a compressed `.stbr` file under `.minecraft/speedtelly-recordings/`.
5. Open SpeedTellyBridge on Windows and choose **استيراد تسجيل المود .stbr**.
6. Hold **B** to replay; release **B** to stop and release held inputs.

The recorder captures per-tick yaw/pitch, inferred relative mouse deltas, movement/jump/sprint/sneak state transitions, mouse button transitions, interaction annotations, and event timing.

## Components

- `recorder-mod/`: client-only Forge 1.8.9 recorder. It records only; it does not automate gameplay.
- `speed_telly_bridge.py`: Windows import/playback app. Legacy desktop recording code remains as a fallback, but the recommended path is recording from inside Minecraft with the mod.
- `.github/workflows/recorder-build.yml`: CI build for the Forge recorder JAR.

## Important limitations

Camera yaw/pitch is converted to approximate relative mouse deltas using the current Minecraft sensitivity. Lunar Client's raw-input behavior and frame/tick timing can affect replay accuracy. The recorder does not guarantee pixel-perfect camera reproduction. Validate in a safe singleplayer world with the same sensitivity and settings before relying on a recording.

State samples (`s`) and interaction annotations (`a`) are retained in the file for analysis; the desktop player currently replays keyboard (`k`), mouse movement (`m`), and mouse-button (`b`) events.

## Build

Windows app:
```powershell
py -3 speed_telly_bridge.py
```

Forge recorder: use Java 8 and Gradle 2.14.1 from `recorder-mod/`:
```powershell
gradle build
```

The JAR is written to `recorder-mod/build/libs/`.

Based on Speed Telly by DanielAtias (GPL-3.0). See `NOTICE.txt`.
