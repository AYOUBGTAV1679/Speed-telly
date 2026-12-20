# Speed Telly Mod 1.7.13 for Forge 1.8.9

Hold **B** to start with a four-block flat and chain Classic speed tellies. Open the mod menu with **Right Shift**. You can rebind the controls in Minecraft under **Options → Controls**.

Use Minecraft **1.8.9**, Forge **11.15.1.2318**, and **Java 8**. Put the Forge JAR in the instance's `mods` directory. The mod runs on the client. Check the rules before using it on a server.

DanielAtias developed Speed Telly, GriGlow playtested it, and aliaggah is credited as security guardian. Please credit **Speed Telly Mod by DanielAtias** in your video description or pinned comment.

## Five-block flat opener

Hold **Gain** (default **V**) before starting with **B**. If the predicted 4BF landing reaches **.450** and the five blocks are reachable, the opener uses a **1.10s 5BF**. Otherwise it starts with the usual **1.05s 4BF**. Chained flats stay at four blocks.

Open **Offsets → 5BF** to adjust this opener separately or turn off **Gain key opens with 5BF**. The setting travels with your preset.

## Clutch - HH

Set **Speed Telly Mod: Clutch - HH** in Minecraft Controls first. It starts unbound. Keep holding **W** yourself as you approach the finish.

- **Tap** for a floor clutch. If the top route needs three blocks, the mod checks for a reachable two-block route one level lower.
- **Hold** for a clutch and a head hitter. You can hold the key during a speed and let the current segment finish. If the landing is already reachable, the mod can go straight to the head hitter.
- Release the key to stop automatic jump taps. You can still press Space yourself.
- The mod prefers a center anchor and checks both sides when needed. It can use full blocks, slabs, stairs and some other wide faces. It extends a ceiling by at most three blocks.
- Open **Offsets** and choose **Clutch** or **HH** for separate aim, height, spread and easing settings. Both sets save with your preset.

## Building the Forge JAR

With a JDK 8 installed, run `gradlew.bat build` from the extracted source directory on Windows. On macOS or Linux, use `java -classpath gradle/wrapper/gradle-wrapper.jar org.gradle.wrapper.GradleWrapperMain build`. The wrapper uses Gradle 2.7 and ForgeGradle 2.1. A first build needs access to their legacy dependencies. The JAR is written to `build/libs/`.

The source includes the signed credit artwork and the public certificate needed to verify it. The game builds with the existing Java pixel tables. To regenerate those tables, install Python and Pillow and run `python art/generate.py`. The signature verifies the original artwork.

## License

The mod is released under **GPL-3.0-only**. The [license](LICENSE) and [attribution notice](NOTICE) cover redistribution. The [official releases](https://github.com/DanielAtiasYT/speed-telly/releases) are maintained by DanielAtias.
