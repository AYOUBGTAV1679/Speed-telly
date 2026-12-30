#!/bin/bash
pkill Xvfb 2>/dev/null; pkill -f net.minecraft.client.main.Main 2>/dev/null; sleep 1
Xvfb :99 -screen 0 1024x600x24 +extension GLX +extension RANDR +extension XTEST +render -noreset >/tmp/xvfb.log 2>&1 &
sleep 2
export DISPLAY=:99 LIBGL_ALWAYS_SOFTWARE=1 MESA_GL_VERSION_OVERRIDE=3.0
cd /tmp
/usr/lib/jvm/java-17-openjdk-amd64/bin/java -Xmx1400m --add-opens java.base/java.nio=ALL-UNNAMED --add-opens java.base/sun.nio.ch=ALL-UNNAMED -Djava.library.path=/tmp/natives -cp "$(cat /tmp/mccp_obf.txt)" net.minecraft.client.main.Main --version 1.8.9 --accessToken 0 --userProperties {} --gameDir /tmp/mcgame --assetsDir /tmp/mcp/jars/assets --assetIndex 1.8 --username Dev --width 320 --height 180 > /tmp/mc.log 2>&1 &
MC_PID=$!
for i in $(seq 1 90); do grep -q 'Created: .*textures-atlas' /tmp/mc.log 2>/dev/null && break; sleep 1; done
sleep 3
/usr/lib/jvm/java-21-openjdk-amd64/bin/java --add-modules jdk.attach -jar /tmp/AttachHelper.jar attach $MC_PID /tmp/CameraAgent.jar 2>&1 | tail -1
