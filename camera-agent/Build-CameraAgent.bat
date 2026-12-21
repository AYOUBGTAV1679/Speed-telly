@echo off
setlocal
cd /d %~dp0
where javac >nul 2>nul || (echo JDK compiler not found.& exit /b 1)
if exist build rmdir /s /q build
mkdir build\agent build\attach
javac -encoding UTF-8 -source 8 -target 8 -d build\agent src\dev\ayoub\stbcamera\*.java || exit /b 1
jar cfm CameraAgent.jar manifest.mf -C build\agent . || exit /b 1
javac --add-modules jdk.attach -encoding UTF-8 -d build\attach attach\src\dev\ayoub\stbcamera\attach\AttachHelper.java || exit /b 1
jar cfe AttachHelper.jar dev.ayoub.stbcamera.attach.AttachHelper -C build\attach . || exit /b 1
echo Built CameraAgent.jar and AttachHelper.jar
