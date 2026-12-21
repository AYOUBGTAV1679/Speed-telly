@echo off
setlocal
cd /d %~dp0
where javac >nul 2>nul || (echo JDK compiler not found. Install JDK 17 or newer.& exit /b 1)
if not exist deps mkdir deps
if not exist deps\asm-9.7.1.jar (
  powershell -NoProfile -ExecutionPolicy Bypass -Command "Invoke-WebRequest -UseBasicParsing 'https://repo.maven.apache.org/maven2/org/ow2/asm/asm/9.7.1/asm-9.7.1.jar' -OutFile 'deps\asm-9.7.1.jar'"
  if errorlevel 1 exit /b 1
)
if not exist deps\jarjar-1.4.jar (
  powershell -NoProfile -ExecutionPolicy Bypass -Command "Invoke-WebRequest -UseBasicParsing 'https://repo.maven.apache.org/maven2/com/googlecode/jarjar/jarjar/1.4/jarjar-1.4.jar' -OutFile 'deps\jarjar-1.4.jar'"
  if errorlevel 1 exit /b 1
)
if exist build rmdir /s /q build
mkdir build\agent
mkdir build\attach
javac -encoding UTF-8 -source 8 -target 8 -cp deps\asm-9.7.1.jar -d build\agent src\dev\ayoub\stbcamera\*.java || exit /b 1
if not exist embedded-speedtelly.jar (echo Embedded Speed Telly Forge core is missing.& exit /b 1)
copy /y embedded-speedtelly.jar build\agent\embedded-speedtelly.jar >nul || exit /b 1
jar cfm CameraAgent-unshaded.jar manifest.mf -C build\agent . || exit /b 1
java -jar deps\jarjar-1.4.jar process asm-relocation-rules.txt CameraAgent-unshaded.jar CameraAgent.jar || exit /b 1
del CameraAgent-unshaded.jar
javac --add-modules jdk.attach -encoding UTF-8 -d build\attach attach\src\dev\ayoub\stbcamera\attach\AttachHelper.java || exit /b 1
jar cfe AttachHelper.jar dev.ayoub.stbcamera.attach.AttachHelper -C build\attach . || exit /b 1
echo Built CameraAgent.jar with private ASM namespace and AttachHelper.jar.
