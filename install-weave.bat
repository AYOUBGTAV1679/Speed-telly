@echo off
title Speed Telly Bridge - installer
set BASE=https://github.com/AYOUBGTAV1679/Speed-telly/releases/download/latest
set MODS=%USERPROFILE%\.weave\mods
set LDIR=%USERPROFILE%\weave
set LOADER=%LDIR%\weave-loader-1.4.1-all.jar

echo.
echo [1/4] Creating folders...
mkdir "%MODS%" 2>nul
mkdir "%LDIR%" 2>nul

echo [2/4] Downloading the mod files...
powershell -NoProfile -Command "[Net.ServicePointManager]::SecurityProtocol=[Net.SecurityProtocolType]::Tls12; $ErrorActionPreference='Stop'; Invoke-WebRequest '%BASE%/StbLink-1.0.jar' -OutFile '%MODS%\StbLink-1.0.jar'; Invoke-WebRequest '%BASE%/weave-v1_8-1.4.1.jar' -OutFile '%MODS%\weave-v1_8-1.4.1.jar'; Invoke-WebRequest '%BASE%/weave-loader-1.4.1-all.jar' -OutFile '%LOADER%'"
if errorlevel 1 goto fail

echo [3/4] Downloading the app to your Desktop...
powershell -NoProfile -Command "[Net.ServicePointManager]::SecurityProtocol=[Net.SecurityProtocolType]::Tls12; $ErrorActionPreference='Stop'; Invoke-WebRequest '%BASE%/SpeedTellyBridge.exe' -OutFile ([Environment]::GetFolderPath('Desktop') + '\SpeedTellyBridge.exe')"
if errorlevel 1 goto fail

echo [4/4] Copying the Lunar line to your clipboard...
echo -javaagent:%LOADER%| clip

echo.
echo ==================================================================
echo  DONE.  The line below is already COPIED. Paste it in Lunar:
echo  Lunar Client - Settings - Game Settings - JVM Arguments
echo.
echo  -javaagent:%LOADER%
echo ==================================================================
echo.
pause
exit /b 0

:fail
echo.
echo Download failed. Check your internet and run this file again.
pause
exit /b 1
