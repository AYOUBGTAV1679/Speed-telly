# Speed Telly Bridge (Windows Controller)

External controller for Minecraft 1.8.9 (Lunar Client / vanilla). Sends keyboard and mouse input to the game window; nothing is injected.

Hold **B** to start, **V** at start for 5BF, **N** for flats, **]** turn direction, **End** panic.
Use only in singleplayer / your own world or where the server allows it.

Based on Speed Telly by DanielAtias (GPL-3.0). See NOTICE.txt.

## First run
1. Set **Sensitivity** (vanilla value, 0.5 = 100%).
2. Look level at the horizon in a scene with objects, press **Auto-calibrate** (no F3 needed).
3. Tick **ARMED**, go back to the game and hold **B**.

## Get the exe
Actions tab -> Build Windows exe -> latest run -> Artifacts -> SpeedTellyBridge-exe.

## Run from source
`py -3 -m pip install mss numpy` then `py -3 speed_telly_bridge.py`
