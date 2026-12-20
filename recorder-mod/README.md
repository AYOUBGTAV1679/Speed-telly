# SpeedTelly Recorder — Forge 1.8.9

Separate client-only recorder; it does not automate gameplay.

- Press **R** to start recording.
- Press **R** again to stop and save.
- A red **RECORDING** indicator appears on the HUD.
- Files are saved under `.minecraft/speedtelly-recordings/`.

Captures per-client-tick yaw/pitch and movement/jump/sprint/sneak states, mouse button transitions, block interaction annotations, and relative millisecond timestamps.

Build with Java 8 and Gradle 2.14.1 from this directory using `gradle build`. The output JAR is in `build/libs/`.

The `.stbr` file is zlib-compressed JSON using the SpeedTellyBridge event-array envelope. Event types `s` (state samples) and `a` (interaction annotations) require corresponding desktop-app import/playback support. Yaw/pitch are recorded as game state; exact replay through Windows input still requires calibration and testing on the target client.