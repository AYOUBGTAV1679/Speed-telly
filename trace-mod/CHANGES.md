# Changes to the original Speed Telly (GPL-3.0-only)

Original work: Speed Telly mod by DanielAtias (https://github.com/DanielAtiasYT/speed-telly), Forge 1.8.9 source taken from release 1.7.13.

Modified on 2026-12-20:
- Added `TraceLog.java` (also streams the same data over UDP to 127.0.0.1:25577 for the companion app): records the mod's own movement (position, motion, camera yaw/pitch, key states, place-block clicks) into `.minecraft/speedtelly-trace/trace_*.csv`. It only records; it does not change what the mod does.
- `SpeedTellyForge.java`: calls `TraceLog.tick` / `TraceLog.frame`.
- `UseClick.java`: calls `TraceLog.mark("use")` when the mod fires a place-block click.

All original copyright, developer credit and license notices are kept (LICENSE, NOTICE). The matching source of this jar is this folder.
