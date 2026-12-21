@echo off
setlocal
cd /d %~dp0
where javac >nul 2>nul || (echo JDK compiler not found. Install JDK 17 or newer.& exit /b 1)
if not exist deps mkdir deps
if not exist deps\asm-9.7.1.jar (
  powershell -NoProfile -ExecutionPolicy Bypass -Command "Invoke-WebRequest -UseBasicParsing 'https://repo.maven.apache.org/maven2/org/ow2/asm/asm/9.7.1/asm-9.7.1.jar' -OutFile 'deps\asm-9.7.1.jar'"
  if errorlevel 1 exit /b 1
)
if exist build rmdir /s /q build
mkdir build\agent
mkdir build\attach
javac -encoding UTF-8 -source 8 -target 8 -cp deps\asm-9.7.1.jar -d build\agent src\dev\ayoub\stbcamera\*.java || exit /b 1
pushd build\agent
jar xf ..\..\deps\asm-9.7.1.jar || (popd & exit /b 1)
if exist META-INF\MANIFEST.MF del META-INF\MANIFEST.MF
popd
if not exist embedded-speedtelly.jar (echo Embedded Speed Telly Forge core is missing.& exit /b 1)
copy /y embedded-speedtelly.jar build\agent\embedded-speedtelly.jar >nul || exit /b 1
jar cfm CameraAgent.jar manifest.mf -C build\agent . || exit /b 1
javac --add-modules jdk.attach -encoding UTF-8 -d build\attach attach\src\dev\ayoub\stbcamera\attach\AttachHelper.java || exit /b 1
jar cfe AttachHelper.jar dev.ayoub.stbcamera.attach.AttachHelper -C build\attach . || exit /b 1
echo Built CameraAgent.jar and AttachHelper.jar (ASM embedded).
