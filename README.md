# SpeedTellyBridge

Windows controller for the existing Speed Telly movement workflow. Camera output is applied inside Minecraft through a Java Attach Agent. The Windows application does not move the desktop pointer to rotate the in-game view.

## Camera-control port

The port is based on the supplied **Speed Telly 1.7.13 Forge 1.8.9** source and keeps the existing Bridge's movement/input scheduler.

- Camera writes follow `SprintBridge.applyLook()`: the target yaw/pitch is converted through `Entity#setAngles(delta / 0.15f)`, and `rotationYawHead` / `prevRotationYawHead` are synchronized.
- `MouseHelper` ownership follows the role of `SpeedTellyForge.ControlledMouse`: the original mouse read runs, its look deltas are drained while the Agent owns the camera, and the original helper is restored on release. The wrapper is checked again during updates if another client component replaces it.
- Camera trajectories in the Agent use the original `TurnPath`, `FlatLine`, and `SpeedPitch` primitives, composed by `CameraPathPlan` using the mod's 8,000-samples/second timebase.
- `BridgeAimPlanner` is connected through a reflection-only Minecraft adapter. It uses the player's current ray-hit face and validates candidate pitch angles with the world's block ray trace. When the runtime does not expose compatible methods/fields, it leaves the planned pitch unchanged rather than failing playback.

## What is intentionally not replaced

The Bridge's existing movement timing, segment schedule, keyboard states, click/CPS behavior, and B/V/N controls remain in the Windows controller. This port does not transplant the complete world-physics prediction and future block-face selection state machine from the original `SprintBridge`; the aim adapter starts from the current vanilla ray-hit face instead. A successful CI build is not proof of identical behavior to the original mod.

## Requirements and verification

- Windows 10/11 x64.
- Minecraft 1.8.9 with a compatible client runtime; the game and controller should run as the same Windows user and privilege level.
- A Java runtime with Attach API support (JDK 8 with `tools.jar`, or a supported newer JDK).
- Keep Minecraft focused during playback.

GitHub Actions validates the Python bridge, Java camera/path/aim tests, Windows EXE packaging, and release files. Lunar Client runtime behavior still requires an in-game test; the CI runner does not launch the user's client.

## Build and downloads

The Windows EXE and support JARs are produced by the **SpeedTellyBridge Camera Agent - Windows EXE** workflow on `feature/bridge-camera-agent-build`. Download the `SpeedTellyBridge-CameraAgent-Windows` artifact from the latest successful run.

## License

Based on Speed Telly by DanielAtias. See the included GPL-3.0 license and notices.
