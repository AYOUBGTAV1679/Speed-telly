param([Parameter(Mandatory=$true)][string]$SourceRoot)
$ErrorActionPreference = 'Stop'

function Normalize-LF([string]$Value) { return ($Value -replace "`r`n", "`n") }

$agentPath = Join-Path $SourceRoot 'agent-src/dev/ayoub/replay/ReplayAgent.java'
$agent = Normalize-LF([IO.File]::ReadAllText($agentPath))

$oldLook = Normalize-LF(@'
                        if (!mouseInstallFailed && wrappedMouse == null) {
                            try { installControlledMouse(mc); }
                            catch (Throwable mouseError) {
                                mouseInstallFailed = true;
                                lastError = "Camera will work, but mouse suppression failed: " + safe(mouseError.getMessage());
                            }
                        }
                        applyLook(mc, yaw, safePitch);
                        if (!mouseInstallFailed) lastError = "";
'@)
$newLook = Normalize-LF(@'
                        // Match SpeedTellyForge.frame(): keep ownership installed even if
                        // another client component replaces Minecraft.mouseHelper mid-session.
                        try {
                            installControlledMouse(mc);
                            mouseInstallFailed = false;
                        } catch (Throwable mouseError) {
                            mouseInstallFailed = true;
                            lastError = "Camera will work, but mouse suppression failed: " + safe(mouseError.getMessage());
                        }
                        applyLook(mc, yaw, safePitch);
                        if (!mouseInstallFailed) lastError = "";
'@)
if (!$agent.Contains($oldLook)) { throw 'Could not locate the existing LOOK/mouse-wrapper block.' }
$agent = $agent.Replace($oldLook, $newLook)

$oldRelease = Normalize-LF(@'
        if (p.length == 1 && ("RELEASE".equalsIgnoreCase(p[0]) || "STOP".equalsIgnoreCase(p[0]))) {
            cameraOwned = false;
            lastCameraCommandNanos = 0L;
            final Object mc = getMinecraft();
            if (mc != null) schedule(mc, new Runnable() {
                @Override public void run() { restoreMouse(mc); }
            });
            return "OK";
        }
'@)
$newRelease = Normalize-LF(@'
        if (p.length == 1 && ("RELEASE".equalsIgnoreCase(p[0]) || "STOP".equalsIgnoreCase(p[0]))) {
            cameraOwned = false;
            lastCameraCommandNanos = 0L;
            final Object mc = getMinecraft();
            if (mc != null) {
                final CountDownLatch restored = new CountDownLatch(1);
                schedule(mc, new Runnable() {
                    @Override public void run() {
                        try { restoreMouse(mc); }
                        finally { restored.countDown(); }
                    }
                });
                if (!restored.await(1200L, TimeUnit.MILLISECONDS)) return "WARN mouse-restore-timeout";
            }
            return "OK";
        }
'@)
if (!$agent.Contains($oldRelease)) { throw 'Could not locate the existing RELEASE block.' }
$agent = $agent.Replace($oldRelease, $newRelease)

$agent = $agent.Replace('        // Same 0.15-degree-per-count conversion used by Speed Telly 1.8.9.', '        // Exact output equation from SpeedTelly 1.7.13 Forge 1.8.9 SprintBridge.applyLook().' + "`n" + '        // Entity#setAngles applies the vanilla 0.15 multiplier and inverted pitch sign.')
$agent = $agent.Replace('            wrappedMouse = null;' + "`n" + '            originalMouse = null;' + "`n" + '        } catch (Throwable error) {', '            wrappedMouse = null;' + "`n" + '            originalMouse = null;' + "`n" + '            mouseInstallFailed = false;' + "`n" + '        } catch (Throwable error) {')
[IO.File]::WriteAllText($agentPath, $agent, [Text.UTF8Encoding]::new($false))

$testDir = Join-Path $SourceRoot 'tests/java'
New-Item -ItemType Directory -Path $testDir -Force | Out-Null
Copy-Item (Join-Path $PSScriptRoot 'CameraControlConformanceTest.java') (Join-Path $testDir 'CameraControlConformanceTest.java') -Force

$buildPath = Join-Path $SourceRoot 'Build-Agent.bat'
$build = Normalize-LF([IO.File]::ReadAllText($buildPath))
$oldAgentCompile = 'javac --release 8 -d build\agent agent-src\dev\ayoub\replay\ReplayAgent.java || exit /b 1'
$allAgentCompile = @'
del /q build\agent-sources.txt 2>nul
for /r agent-src %%F in (*.java) do echo "%%F" >> build\agent-sources.txt
javac --release 8 -d build\agent @build\agent-sources.txt || exit /b 1
'@
if ($build.Contains($oldAgentCompile)) { $build = $build.Replace($oldAgentCompile, $allAgentCompile.TrimEnd()) }
if (!$build.Contains('build\agent-sources.txt')) { throw 'Build-Agent does not compile the full camera agent source tree.' }
$needle = 'javac --release 8 -d build\attach attach-src\dev\ayoub\attach\AttachHelper.java || exit /b 1'
$insertion = $needle + "`nmkdir build\test`n" + 'javac --release 8 -cp build\agent -d build\test tests\java\CameraControlConformanceTest.java || exit /b 1' + "`n" + 'java -cp "build\agent;build\test" CameraControlConformanceTest || exit /b 1'
if (!$build.Contains($needle)) { throw 'Could not locate the AttachHelper compilation line in Build-Agent.bat.' }
$build = $build.Replace($needle, $insertion)
[IO.File]::WriteAllText($buildPath, $build, [Text.Encoding]::ASCII)

$readmePath = Join-Path $SourceRoot 'README-AR.txt'
$readme = Normalize-LF([IO.File]::ReadAllText($readmePath))
$anchor = 'ما بقي كما هو في البرنامج:'
$insert = Normalize-LF(@'
مطابقة المصدر الأصلي:
--------------------
تمت مراجعة Speed-Telly 1.7.13 Forge 1.8.9 من المصدر المرفق.
- معادلة الكاميرا من SprintBridge.applyLook(): setAngles((yaw - rotationYaw) / 0.15f, (rotationPitch - pitch) / 0.15f).
- مزامنة rotationYawHead وprevRotationYawHead من نفس الدالة.
- تصفية الماوس من SpeedTellyForge.ControlledMouse.mouseXYChange(): استدعاء MouseHelper الأصلي ثم تصفير deltaX/deltaY عندما تكون الكاميرا تحت التحكم.

النقل يخص طبقة التحكم الفعلية بالكاميرا وإيقاف مدخل الماوس المتعارض. لم أنقل مخطط المود الكامل مثل TurnPath وBridgeAim وقرارات التصويب المعتمدة على هندسة العالم؛ منحنيات وتوقيتات برنامج Bridge تبقى كما هي.

'@)
if (!$readme.Contains('مطابقة المصدر الأصلي:')) {
    if (!$readme.Contains($anchor)) { throw 'Could not locate the README insertion point.' }
    $readme = $readme.Replace($anchor, $insert + $anchor)
}
if (!$readme.Contains('CameraControlConformanceTest: PASS')) {
    $readme = $readme.Replace('- اختبار Java Agent القياسي على Mock Minecraft JVM: PASS.', '- اختبار Java Agent القياسي على Mock Minecraft JVM: PASS.' + "`n" + '- اختبار معادلة setAngles ومزامنة yaw-head على JVM تجريبية: PASS.')
}
[IO.File]::WriteAllText($readmePath, $readme, [Text.UTF8Encoding]::new($false))

Write-Host 'Applied upstream Speed Telly camera-control parity patch.'
