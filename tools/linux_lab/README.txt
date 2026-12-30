Linux lab: runs the original Minecraft 1.8.9 (obfuscated, like Lunar) on a virtual display, injects the camera agent
and drives the version-19 engine with X11 key and mouse events.

Needs: xvfb xdotool x11-xserver-utils imagemagick openjdk-17-jre liblwjgl-java liblwjgl-java-jni libasm-java python-xlib,
the MCP 1.8.9 repo (github.com/Marcelektro/MCP-919) for jars/versions, libraries and assets, and a world with cheats.
Build the agent: javac --release 8 camera-agent/src/dev/ayoub/stbcamera/*.java with asm on the classpath, then jar with manifest.mf.
The scripts expect /tmp/mccp_obf.txt (classpath), /tmp/natives (liblwjgl64.so, libopenal64.so), /tmp/CameraAgent.jar,
/tmp/AttachHelper.jar. Start with `. up.sh`, then `python3 chain.py flat 8 0 0`, then `bash down.sh`.
Note: background processes die when a shell call ends, so start everything inside one call.
Findings: on one CPU core the game runs ~15 ticks/s and ~12 fps, so absolute block counts are not comparable to a real PC.
