# SpeedTellyBridge

Standalone Windows input recorder and replay controller for Minecraft Java 1.8.9 (including Lunar Client). It does not require a Minecraft mod, Forge, Weave, OCR, F3, or camera aiming.

## Controls

- Press **R** once to start recording your real keyboard and mouse input.
- Press **R** again to stop and save the recording.
- Hold **B** to replay the saved input sequence.
- Release **B** at any time to stop playback and release synthetic keys and mouse buttons immediately.

The app records keyboard key-down/up events, relative mouse movement, mouse buttons, wheel events, and their timing. Recordings are stored in `%LOCALAPPDATA%\SpeedTellyBridge\last-recording.stbr`.

## Important limitations

This is timed input replay, not game-state automation. It does not inspect the world, read coordinates, aim at blocks, or correct the camera. Replay results depend on matching starting position, game focus, sensitivity, FPS, latency, and in-game conditions. Test in a safe singleplayer world first. Windows hooks observe input globally; the app does not suppress your physical input while recording.

## Build

`py -3 speed_telly_bridge.py`

For a standalone executable, use the GitHub Actions workflow. The app uses only the Python standard library plus Tkinter; no OCR or third-party runtime dependencies are required.

Based on Speed Telly by DanielAtias (GPL-3.0). See NOTICE.txt.
