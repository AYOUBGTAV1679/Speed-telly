Reference check for speed_finish.py against the real Speed Telly Java classes on real Minecraft 1.8.9.
1. Get MCP 1.8.9 (github.com/Marcelektro/MCP-919): bin/minecraft + jars/libraries = classpath.
2. javac Dump.java with -sourcepath <mod>/src/main/java:stubs:. (stubs replace the few Forge classes).
3. java Dump > /tmp/dump.txt, then python3 compare.py.
