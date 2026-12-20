# SpeedTellyBridge

Windows playback controller plus a separate Forge 1.8.9 in-game recorder.

## Recommended workflow: record in Minecraft

1. Install the **SpeedTelly Recorder** Forge 1.8.9 mod from `recorder-mod/`.
2. Launch Minecraft 1.8.9 with Forge.
3. Press **R** once in-game to start recording. A red `RECORDING` indicator appears.
4. Press **R** again to stop and save a compressed `.stbr` file under `.minecraft/speedtelly-recordings/`.
5. Open SpeedTellyBridge on Windows and choose **استيراد تسجيل المود .stbr**.
6. Hold **B** to replay; release **B** to stop. The Windows app sends the command to the in-game mod over localhost; the mod moves the Minecraft camera directly from recorded yaw/pitch and drives the game key bindings.

The recorder captures per-tick yaw/pitch, movement/jump/sprint/sneak state transitions, mouse button transitions, interaction annotations, and event timing. Playback is executed inside Minecraft, not through Windows mouse injection, so Raw Input clients no longer depend on synthetic desktop mouse movement.

## Components

- `recorder-mod/`: client-only Forge 1.8.9 recorder. It records only; it does not automate gameplay.
- `speed_telly_bridge.py`: Windows import/controller app. It sends START/STOP commands to the Forge mod on `127.0.0.1:47621`; it no longer injects mouse movement for playback.
- `.github/workflows/recorder-build.yml`: CI build for the Forge recorder JAR.

## Important limitations

Playback applies the recorded yaw/pitch directly to the local Minecraft player each client tick. The Forge 1.8.9 mod must be loaded for playback; this has not been verified in Lunar Client. Validate in a safe singleplayer world first.

State samples (`s`) drive camera playback; keyboard (`k`) and mouse-button (`b`) transitions are applied through Minecraft key bindings. Interaction annotations (`a`) and relative mouse deltas (`m`) are retained as metadata; `m` is not injected into Windows.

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
