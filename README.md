# SpeedTellyBridge

A Windows controller for the existing Speed Telly movement workflow. Camera output is applied inside Minecraft through a Java Attach Agent; the application does not move the Windows mouse to rotate the in-game view.

## Camera control port

The camera output layer was checked against the supplied **Speed Telly 1.7.13 Forge 1.8.9** source:

- The target yaw/pitch is applied with the same `Entity#setAngles` conversion used by `SprintBridge.applyLook()`.
- `rotationYawHead` and `prevRotationYawHead` are synchronized using the original method's logic.
- While the Bridge owns the camera, a `MouseHelper` wrapper delegates the original mouse method and then drains `deltaX/deltaY`, matching the purpose of `SpeedTellyForge.ControlledMouse.mouseXYChange()`.
- On stop, the original mouse helper is restored. The wrapper is rechecked during camera updates so a replacement by another client component can be wrapped again.

## What remains unchanged

The Windows Bridge remains responsible for its existing movement schedule, curves, timing, key states, and B/V/N controls. The camera port changes the output mechanism only; it does not replace the Bridge's movement planner with the mod's full world-aware `TurnPath`/`BridgeAim` planning system.

## Requirements and verification

- Windows 10/11 x64.
- Minecraft 1.8.9 with a compatible Forge client runtime.
- A Java runtime with Attach API support for the attach helper (JDK 8 with `tools.jar`, or a supported newer JDK).
- The game and controller must run under the same Windows user. Keep Minecraft focused during playback.

Automated source-level tests and Windows packaging run in GitHub Actions. A successful CI build is not a substitute for an in-game test; Lunar Client runtime behavior must be verified separately.

## Build and downloads

The Windows EXE and support JARs are produced by the **SpeedTellyBridge Camera Agent - Windows EXE** workflow on the `feature/bridge-camera-agent-build` branch.

## License

Based on Speed Telly by DanielAtias. See the included GPL-3.0 license and notices.
