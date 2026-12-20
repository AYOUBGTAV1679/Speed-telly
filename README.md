# Speed Telly Bridge (Windows Controller)

External controller for Minecraft Java 1.8.9 (Lunar Client / vanilla). Sends keyboard and mouse input through Windows; it does not inject code into the game.

The standalone path now reads the vanilla **F3 debug overlay** to obtain player XYZ, exact yaw/pitch, and the block under the crosshair. It calculates the intended BridgeAim face and only sends a placement click when the live F3 target block and inferred hit side match that exact face. If the debug information cannot be read, it stops instead of sending blind clicks.

## Before starting

1. Use Minecraft Java 1.8.9 in a world where this kind of automation is allowed.
2. Press **F3** and keep the debug overlay visible. The left side must show `XYZ`, `Facing` with yaw/pitch, and `Looking at` when the crosshair points at a block. Do not use reduced debug information.
3. In the app, set the same Minecraft mouse sensitivity and press **Auto-calibrate** while the F3 overlay is visible. Calibration measures real camera rotation from the game's displayed yaw.
4. Stand on the starting block, face the bridge direction, and hold **B** to start.

F3 must remain visible during the sequence. No Forge, Weave, or Speed Telly mod is needed for the standalone path. The optional StbLink path can still provide higher-frequency in-game telemetry.

## Controls

- Hold **B** to start a sequence.
- Hold **V** at start for the 5BF opener.
- Hold **N** for flats.
- Press **]** to switch turn direction.
- Hold **End** for panic stop.

Use only in singleplayer / your own world or where the server allows it.

## Tests and limitations

The Windows CI tests cover F3 text parsing, Minecraft 1.8.9 face geometry, ray-to-block-face checks, and the existing stand-in game regression. They do not replace a real Lunar Client 1.8.9 test. OCR timing and actual block placement still need to be verified in the user's game window.

Based on Speed Telly by DanielAtias (GPL-3.0). See NOTICE.txt.

## Get the exe

Open **Actions → Build Windows exe → latest run → Artifacts → SpeedTellyBridge-exe**.

## Run from source

`py -3 -m pip install -r requirements.txt` then `py -3 speed_telly_bridge.py`.
