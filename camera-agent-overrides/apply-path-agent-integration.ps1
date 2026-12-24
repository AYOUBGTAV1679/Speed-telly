param([Parameter(Mandatory=$true)][string]$SourceRoot)
$ErrorActionPreference = 'Stop'
$nl = [string][char]10

$agentPath = Join-Path $SourceRoot 'agent-src/dev/ayoub/replay/ReplayAgent.java'
$cameraPlanSource = Join-Path $PSScriptRoot 'CameraPathPlan.java'
if (!(Test-Path $cameraPlanSource)) { throw "Missing camera path planner: $cameraPlanSource" }
Copy-Item $cameraPlanSource (Join-Path $SourceRoot 'agent-src/dev/ayoub/replay/CameraPathPlan.java') -Force
$aimAdapterSource = Join-Path $PSScriptRoot 'BridgeAimRuntimeAdapter.java'
if (!(Test-Path $aimAdapterSource)) { throw "Missing BridgeAim runtime adapter: $aimAdapterSource" }
Copy-Item $aimAdapterSource (Join-Path $SourceRoot 'agent-src/dev/ayoub/replay/BridgeAimRuntimeAdapter.java') -Force
$motionSource = Join-Path $PSScriptRoot 'motion'
$motionTarget = Join-Path $SourceRoot 'agent-src/dev/ayoub/replay/motion'
New-Item -ItemType Directory -Path $motionTarget -Force | Out-Null
foreach ($name in @('AimRandom.java','BridgeCycle.java','BridgeAimPlanner.java','ClickCadence.java','FlatLine.java','OpeningLedgePlanner.java','SpeedFinishPlanner.java','SpeedPitch.java','TurnKeys.java','TurnPath.java')) {
    $source = Join-Path $motionSource $name
    if (!(Test-Path $source)) { throw "Missing Speed Telly camera core: $source" }
    Copy-Item $source (Join-Path $motionTarget $name) -Force
}
$agent = [IO.File]::ReadAllText($agentPath) -replace "\r\n", $nl
$field = '    private static volatile boolean mouseInstallFailed;'
if (!$agent.Contains('private static volatile CameraPathPlan cameraPath;')) {
    if (!$agent.Contains($field)) { throw 'ReplayAgent cameraPath field insertion point missing.' }
    $agent = $agent.Replace($field, $field + $nl + '    private static volatile CameraPathPlan cameraPath;')
}

$commands = @'
        if (p.length == 25 && "SEGMENT".equalsIgnoreCase(p[0])) {
            long total = Long.parseLong(p[1]);
            long backStart = Long.parseLong(p[2]);
            long backEnd = Long.parseLong(p[3]);
            long forwardStart = Long.parseLong(p[4]);
            long forwardEnd = Long.parseLong(p[5]);
            float baseYaw = Float.parseFloat(p[6]);
            float turn = Float.parseFloat(p[7]);
            float startPitch = Float.parseFloat(p[8]);
            float middlePitch = Float.parseFloat(p[9]);
            float endPitch = Float.parseFloat(p[10]);
            double mix = Double.parseDouble(p[11]);
            boolean centered = "1".equals(p[12]);
            double rhythm = Double.parseDouble(p[13]);
            double timeBias = Double.parseDouble(p[14]);
            double pitchBow = Double.parseDouble(p[15]);
            boolean flatMode = "1".equals(p[16]);
            double flatBend = Double.parseDouble(p[17]);
            boolean speedPitchMode = "1".equals(p[18]);
            double pitchBias = Double.parseDouble(p[19]);
            boolean openingMode = "1".equals(p[20]);
            double flatSweepPeak = Double.parseDouble(p[21]);
            double openerFaceHeight = Double.parseDouble(p[22]);
            double openerCornerHeight = Double.parseDouble(p[23]);
            double openingLift = Double.parseDouble(p[24]);
            if (total < 1 || !finite(baseYaw) || !finite(turn) || !finite(startPitch)
                    || !finite(middlePitch) || !finite(endPitch) || !finite((float)mix)
                    || !finite((float)rhythm) || !finite((float)timeBias) || !finite((float)pitchBow)
                    || !finite((float)flatBend) || !finite((float)pitchBias) || !finite((float)flatSweepPeak)
                    || !finite((float)openerFaceHeight) || !finite((float)openerCornerHeight)
                    || !finite((float)openingLift)) return "ERR invalid-segment";
            final Object aimMinecraft = requireMinecraft();
            final float initialLaneYaw = baseYaw + turn;
            final AtomicReference<float[]> openerAim = new AtomicReference<float[]>();
            // Clear the prior face now; capture the upcoming runway on Minecraft's
            // main thread before the first camera frame changes the player heading.
            BridgeAimRuntimeAdapter.begin(aimMinecraft, null,
                    openingMode ? "OPENING" : flatMode ? "FLAT" : "SPEED", initialLaneYaw);
            final CountDownLatch aimCaptured = new CountDownLatch(1);
            schedule(aimMinecraft, new Runnable() {
                @Override public void run() {
                    try {
                        Object player = getPlayer(aimMinecraft);
                        BridgeAimRuntimeAdapter.begin(aimMinecraft, player,
                                openingMode ? "OPENING" : flatMode ? "FLAT" : "SPEED", initialLaneYaw);
                        if (openingMode && player != null) {
                            float approachYaw = BridgeAimRuntimeAdapter.adjustOpeningYaw(player, initialLaneYaw);
                            if (BridgeAimRuntimeAdapter.openingCanApproach(aimMinecraft, player, approachYaw)) {
                                int ticksAhead = (int)Math.max(0, Math.min(40, Math.round(backEnd / 400.0)));
                                openerAim.set(BridgeAimRuntimeAdapter.openingAim(
                                        aimMinecraft, player, approachYaw, openerFaceHeight, openingLift,
                                        ticksAhead, openerCornerHeight, false));
                            } else {
                                lastError = "OpeningLedge: no placeable face from the runway";
                            }
                        }
                    } catch (Throwable aimError) {
                        lastError = "BridgeAim/OpeningLedge capture: " + safe(aimError.getMessage());
                    } finally {
                        aimCaptured.countDown();
                    }
                }
            });
            if (!aimCaptured.await(1200L, TimeUnit.MILLISECONDS)) return "ERR main-thread-timeout";
            double openingCornerRadius = 0.0;
            double openingEntryRate = 0.0;
            if (openingMode) {
                float[] target = openerAim.get();
                if (target == null || target.length < 4) {
                    BridgeAimRuntimeAdapter.reset();
                    return "ERR opening-face-unreachable";
                }
                float correctedTurn = target[0] - baseYaw;
                correctedTurn %= 360.0f;
                if (correctedTurn >= 180.0f) correctedTurn -= 360.0f;
                if (correctedTurn < -180.0f) correctedTurn += 360.0f;
                turn = correctedTurn;
                middlePitch = target[1];
                openingCornerRadius = target[2];
                openingEntryRate = target[3];
            }
            cameraPath = new CameraPathPlan(total, backStart, backEnd, forwardStart, forwardEnd,
                    baseYaw, turn, startPitch, middlePitch, endPitch, mix, centered, rhythm,
                    timeBias, pitchBow, flatMode, flatBend, speedPitchMode, pitchBias,
                    openingMode, flatSweepPeak, openingCornerRadius, openingEntryRate);
            lastCameraCommandNanos = System.nanoTime();
            cameraOwned = true;
            return "SEGMENT_READY";
        }
        if ((p.length == 2 || p.length == 4 || p.length == 5 || p.length == 6 || p.length == 7 || p.length == 8 || p.length == 13 || p.length == 15 || p.length == 20) && "FRAME".equalsIgnoreCase(p[0])) {
            final CameraPathPlan plan = cameraPath;
            if (plan == null) return "ERR no-segment";
            final long sample = Long.parseLong(p[1]);
            final float[] pose = plan.poseAt(sample);
            final float pathYaw = pose[0];
            final float pitch = pose[1];
            final String aimPattern = p.length >= 4 ? p[2] : "DIRECT";
            final int aimIndex = p.length >= 4 ? Math.max(0, Integer.parseInt(p[3])) : 0;
            final int aimLeadTicks = p.length >= 5 ? Math.max(0, Math.min(4, Integer.parseInt(p[4]))) : 0;
            final float parsedMovementYaw = p.length >= 6 ? Float.parseFloat(p[5]) : Float.NaN;
            final float movementYaw = finite(parsedMovementYaw) ? parsedMovementYaw : pathYaw;
            final int recoveryRise = p.length >= 7 ? Math.max(1, Math.min(3, Integer.parseInt(p[6]))) : 1;
            final boolean capLast = (p.length == 8 || p.length >= 13) && "1".equals(p[7]);
            final boolean recoveringFromFour = p.length >= 13 && "1".equals(p[8]);
            final boolean fiveRecovery = p.length >= 13 && "1".equals(p[9]);
            final double lastLandingEdge = p.length >= 13 ? Double.parseDouble(p[10]) : Double.NaN;
            final int entryTicks = p.length >= 13 ? Math.max(0, Math.min(8, Integer.parseInt(p[11]))) : 4;
            final boolean fourthBlock = p.length >= 13 && "1".equals(p[12]);
            final float sightFraction = p.length >= 15 ? Math.max(0.0f, Math.min(1.0f, Float.parseFloat(p[13]))) : 0.5f;
            final float preferredDip = p.length >= 15 ? Math.max(0.0f, Math.min(12.0f, Float.parseFloat(p[14]))) : 4.0f;
            final int coastTicks = p.length == 20 ? Math.max(0, Math.min(12, Integer.parseInt(p[15]))) : 0;
            final int coastDelay = p.length == 20 ? Math.max(0, Math.min(12, Integer.parseInt(p[16]))) : 0;
            final int lateCoast = p.length == 20 ? Math.max(0, Math.min(12, Integer.parseInt(p[17]))) : 0;
            final int brakeTicks = p.length == 20 ? Math.max(0, Math.min(12, Integer.parseInt(p[18]))) : 0;
            final int strafeSign = p.length == 20 ? Math.max(-1, Math.min(1, Integer.parseInt(p[19]))) : 0;
            final Object mc = requireMinecraft();
            final AtomicReference<Float> appliedYaw = new AtomicReference<Float>(Float.valueOf(pathYaw));
            final AtomicReference<Float> appliedPitch = new AtomicReference<Float>(Float.valueOf(pitch));
            lastCameraCommandNanos = System.nanoTime();
            cameraOwned = true;
            final CountDownLatch completed = new CountDownLatch(1);
            final AtomicReference<String> failure = new AtomicReference<String>();
            schedule(mc, new Runnable() {
                @Override public void run() {
                    try {
                        try {
                            installControlledMouse(mc);
                            mouseInstallFailed = false;
                        } catch (Throwable mouseError) {
                            mouseInstallFailed = true;
                            lastError = "Camera will work, but mouse suppression failed: " + safe(mouseError.getMessage());
                        }
                        float yaw = "OPENING".equalsIgnoreCase(aimPattern)
                                ? BridgeAimRuntimeAdapter.adjustOpeningYaw(getPlayer(mc), pathYaw) : pathYaw;
                        appliedYaw.set(Float.valueOf(yaw));
                        applyLook(mc, yaw, pitch);
                        float aimedPitch = BridgeAimRuntimeAdapter.adjustPitch(mc, getPlayer(mc), yaw, pitch, aimPattern, aimIndex, aimLeadTicks, movementYaw, recoveryRise, capLast, sample / 400.0, recoveringFromFour, fiveRecovery, lastLandingEdge, entryTicks, fourthBlock, sightFraction, preferredDip, coastTicks, coastDelay, lateCoast, brakeTicks, strafeSign, plan, sample);
                        if (finite(aimedPitch)) {
                            appliedPitch.set(Float.valueOf(aimedPitch));
                            if (Math.abs(aimedPitch - pitch) > 0.001f) applyLook(mc, yaw, aimedPitch);
                        }
                        if (!mouseInstallFailed) lastError = "";
                    } catch (Throwable error) {
                        String message = error.getClass().getSimpleName() + ": " + safe(error.getMessage());
                        lastError = message;
                        failure.set(message);
                    } finally { completed.countDown(); }
                }
            });
            if (!completed.await(1200L, TimeUnit.MILLISECONDS)) return "ERR main-thread-timeout";
            if (failure.get() != null) return "ERR " + safe(failure.get());
            long[] motionPlan = BridgeAimRuntimeAdapter.classicMotionPlan();
            String motionSuffix = motionPlan == null ? "" : String.format(java.util.Locale.ROOT,
                    " PLAN %d %d %d %d %d %d %d %d %d", motionPlan[0], motionPlan[1], motionPlan[2],
                    motionPlan[3], motionPlan[4], motionPlan[5], motionPlan[6], motionPlan[7], motionPlan[8]);
            return "POSE " + String.format(java.util.Locale.ROOT, "%.6f %.6f", appliedYaw.get().floatValue(), appliedPitch.get().floatValue())
                    + (mouseInstallFailed ? " WARN" : " APPLIED") + motionSuffix;
        }
        if (p.length == 4 && "OPENING_AIM".equalsIgnoreCase(p[0])) {
            final float requestedBackYaw = Float.parseFloat(p[1]);
            final float backYaw = requestedBackYaw;
            final double preferredHeight = Double.parseDouble(p[2]);
            final double openingLift = Double.parseDouble(p[3]);
            if (!finite(backYaw) || !finite((float)preferredHeight) || !finite((float)openingLift)) return "ERR invalid-opening-aim";
            final Object mc = requireMinecraft();
            final AtomicReference<float[]> result = new AtomicReference<float[]>();
            final AtomicReference<String> failure = new AtomicReference<String>();
            final CountDownLatch completed = new CountDownLatch(1);
            lastCameraCommandNanos = System.nanoTime();
            cameraOwned = true;
            schedule(mc, new Runnable() {
                @Override public void run() {
                    try {
                        installControlledMouse(mc);
                        float correctedBackYaw = BridgeAimRuntimeAdapter.adjustOpeningYaw(getPlayer(mc), backYaw);
                        float[] aim = BridgeAimRuntimeAdapter.openingAim(mc, getPlayer(mc), correctedBackYaw,
                                Math.max(0.01, Math.min(0.99, preferredHeight)),
                                Math.max(0.1, Math.min(3.0, openingLift)), false);
                        if (aim != null) {
                            applyLook(mc, aim[0], aim[1]);
                            result.set(aim);
                        }
                    } catch (Throwable error) {
                        failure.set(error.getClass().getSimpleName() + ": " + safe(error.getMessage()));
                    } finally { completed.countDown(); }
                }
            });
            if (!completed.await(1200L, TimeUnit.MILLISECONDS)) return "ERR main-thread-timeout";
            if (failure.get() != null) return "ERR " + safe(failure.get());
            float[] aim = result.get();
            return aim == null ? "NO_AIM" : "POSE " + String.format(java.util.Locale.ROOT,
                    "%.6f %.6f", aim[0], aim[1]);
        }
        if (p.length == 1 && "OPENING_SETUP".equalsIgnoreCase(p[0])) {
            final Object mc = requireMinecraft();
            final AtomicReference<Integer> result = new AtomicReference<Integer>(Integer.valueOf(0));
            final CountDownLatch completed = new CountDownLatch(1);
            schedule(mc, new Runnable() {
                @Override public void run() {
                    try { result.set(Integer.valueOf(BridgeAimRuntimeAdapter.openingSetupAirInput(getPlayer(mc)))); }
                    catch (Throwable ignored) { }
                    finally { completed.countDown(); }
                }
            });
            if (!completed.await(1200L, TimeUnit.MILLISECONDS)) return "ERR main-thread-timeout";
            return "INPUT " + result.get().intValue();
        }
        if (p.length == 2 && "OPENING_DESCENDING".equalsIgnoreCase(p[0])) {
            final double flatTarget = Double.parseDouble(p[1]);
            if (!finite((float)flatTarget)) return "ERR invalid-opening-target";
            final Object mc = requireMinecraft();
            final AtomicReference<Integer> result = new AtomicReference<Integer>(Integer.valueOf(2));
            final CountDownLatch completed = new CountDownLatch(1);
            schedule(mc, new Runnable() {
                @Override public void run() {
                    try { result.set(Integer.valueOf(BridgeAimRuntimeAdapter.openingDescendingInput(getPlayer(mc),flatTarget))); }
                    catch (Throwable ignored) { }
                    finally { completed.countDown(); }
                }
            });
            if (!completed.await(1200L, TimeUnit.MILLISECONDS)) return "ERR main-thread-timeout";
            return "INPUT " + result.get().intValue();
        }
        if (p.length == 3 && "OPENING_HANDOFF".equalsIgnoreCase(p[0])) {
            final float laneYaw = Float.parseFloat(p[1]);
            final double flatTarget = Double.parseDouble(p[2]);
            if (!finite(laneYaw) || !finite((float)flatTarget)) return "ERR invalid-opening-handoff";
            final Object mc = requireMinecraft();
            final AtomicReference<String> result = new AtomicReference<String>("AIRBORNE");
            final CountDownLatch completed = new CountDownLatch(1);
            schedule(mc, new Runnable() {
                @Override public void run() {
                    try { result.set(BridgeAimRuntimeAdapter.openingTakeoffHandoff(
                            mc,getPlayer(mc),laneYaw,flatTarget)); }
                    catch (Throwable ignored) { result.set("INVALID"); }
                    finally { completed.countDown(); }
                }
            });
            if (!completed.await(1200L, TimeUnit.MILLISECONDS)) return "ERR main-thread-timeout";
            return result.get();
        }
        if (p.length == 12 && "REBOUND_PLAN".equalsIgnoreCase(p[0])) {
            double along=Double.parseDouble(p[1]), side=Double.parseDouble(p[2]);
            double alongSpeed=Double.parseDouble(p[3]), sideSpeed=Double.parseDouble(p[4]);
            double maxYaw=Double.parseDouble(p[5]), tail=Double.parseDouble(p[6]);
            double sideTarget=Double.parseDouble(p[7]), lead=Double.parseDouble(p[8]);
            double preferredYaw=Double.parseDouble(p[9]), inset=Double.parseDouble(p[10]);
            boolean centered="1".equals(p[11]);
            if(!finite((float)along)||!finite((float)side)||!finite((float)alongSpeed)
                    ||!finite((float)sideSpeed)||!finite((float)maxYaw)||!finite((float)tail)
                    ||!finite((float)sideTarget)||!finite((float)lead)||!finite((float)preferredYaw)
                    ||(!Double.isNaN(inset)&&!finite((float)inset))) return "ERR invalid-rebound";
            dev.ayoub.replay.motion.SpeedFinishPlanner.ClassicReboundPlanner.Launch plan =
                    dev.ayoub.replay.motion.SpeedFinishPlanner.ClassicReboundPlanner.choose(along,side,alongSpeed,sideSpeed,
                            maxYaw,tail,sideTarget,lead,preferredYaw,inset,centered);
            return "REBOUND "+plan.yaw+" "+(plan.diagonal?1:0)+" "+(plan.firstAirDiagonal?1:0)
                    +" "+(plan.thirdAirBack?1:0)+" "+(plan.secondAirSide?1:0)+" "+plan.cost;
        }
        if (p.length == 1 && "OPENING_PROFILE".equalsIgnoreCase(p[0])) {
            final Object mc = requireMinecraft();
            final AtomicReference<long[]> result = new AtomicReference<long[]>(new long[]{0L,0L,0L});
            final CountDownLatch completed = new CountDownLatch(1);
            schedule(mc, new Runnable() {
                @Override public void run() {
                    try { result.set(BridgeAimRuntimeAdapter.openingSetupProfile(mc,getPlayer(mc))); }
                    catch (Throwable ignored) { result.set(new long[]{0L,0L,0L}); }
                    finally { completed.countDown(); }
                }
            });
            if (!completed.await(1200L, TimeUnit.MILLISECONDS)) return "ERR main-thread-timeout";
            long[] profile=result.get();
            return "PROFILE "+profile[0]+" "+profile[1]+" "+profile[2];
        }
        if (p.length == 3 && "OPENING_DECISION".equalsIgnoreCase(p[0])) {
            final float approachYaw = Float.parseFloat(p[1]);
            final double flatTarget = Double.parseDouble(p[2]);
            if (!finite(approachYaw) || !finite((float)flatTarget)) return "ERR invalid-opening-decision";
            final Object mc = requireMinecraft();
            final AtomicReference<Boolean> result = new AtomicReference<Boolean>(Boolean.TRUE);
            final CountDownLatch completed = new CountDownLatch(1);
            schedule(mc, new Runnable() {
                @Override public void run() {
                    try { result.set(Boolean.valueOf(BridgeAimRuntimeAdapter.openingShouldJumpNow(
                            mc,getPlayer(mc),approachYaw,flatTarget))); }
                    catch (Throwable ignored) { }
                    finally { completed.countDown(); }
                }
            });
            if (!completed.await(1200L, TimeUnit.MILLISECONDS)) return "ERR main-thread-timeout";
            return result.get().booleanValue() ? "JUMP" : "WAIT";
        }
        if (p.length == 1 && "CLEAR_PATH".equalsIgnoreCase(p[0])) {
            cameraPath = null;
            BridgeAimRuntimeAdapter.reset();
            return "OK";
        }
'@
$commands = $commands.TrimEnd([char]13, [char]10)
$lookMarker = '        if (p.length == 3 && "LOOK".equalsIgnoreCase(p[0])) {'
if (!$agent.Contains('if (p.length == 20 && "SEGMENT".equalsIgnoreCase(p[0]))')) {
    if (!$agent.Contains($lookMarker)) { throw 'ReplayAgent LOOK command insertion point missing.' }
    $agent = $agent.Replace($lookMarker, $commands + $nl + $lookMarker)
}
$releaseMarker = '            lastCameraCommandNanos = 0L;' + $nl + '            final Object mc = getMinecraft();'
if (!$agent.Contains('            cameraPath = null;' + $nl + '            final Object mc = getMinecraft();')) {
    if (!$agent.Contains($releaseMarker)) { throw 'ReplayAgent RELEASE insertion point missing.' }
    $agent = $agent.Replace($releaseMarker, '            lastCameraCommandNanos = 0L;' + $nl + '            cameraPath = null;' + $nl + '            BridgeAimRuntimeAdapter.reset();' + $nl + '            final Object mc = getMinecraft();')
}
$agent = $agent.Replace('ERR use PING, STATUS, STATE, LOOK yaw pitch, RELEASE', 'ERR use PING, STATUS, STATE, SEGMENT ..., FRAME sample, LOOK yaw pitch, CLEAR_PATH, RELEASE')
[IO.File]::WriteAllText($agentPath, $agent, [Text.UTF8Encoding]::new($false))

$pyPath = Join-Path $SourceRoot 'speed_telly_bridge.py'
$py = [IO.File]::ReadAllText($pyPath) -replace "\r\n", $nl
$newMethods = @'
    def begin_segment(self, total_samples, back_start, back_end, forward_start, forward_end,
                      base_yaw, turn, start_pitch, middle_pitch, end_pitch, mix=1.0,
                      centered=False, rhythm=0.0, time_bias=0.0, pitch_bow=0.0,
                      flat_mode=False, flat_bend=3.0, speed_pitch_mode=False, pitch_bias=0.0,
                      opening_mode=False, flat_sweep_peak=0.65, opener_face_height=0.5,
                      opener_corner_height=0.5, opening_lift=1.5):
        values = (
            int(total_samples), int(back_start), int(back_end), int(forward_start), int(forward_end),
            float(base_yaw), float(turn), float(start_pitch), float(middle_pitch), float(end_pitch),
            float(mix), 1 if centered else 0, float(rhythm), float(time_bias), float(pitch_bow),
            1 if flat_mode else 0, float(flat_bend), 1 if speed_pitch_mode else 0, float(pitch_bias),
            1 if opening_mode else 0, float(flat_sweep_peak), float(opener_face_height),
            float(opener_corner_height), float(opening_lift)
        )
        command = "SEGMENT " + " ".join(str(v) for v in values)
        response = self.command(command)
        if response != "SEGMENT_READY":
            raise RuntimeError("Camera Agent segment setup: " + response)

    def frame(self, sample, aim_mode="DIRECT", aim_index=0, lead_ticks=0, movement_yaw=None,
              recovery_rise=1, cap_last=False, recovering_from_four=False,
              five_recovery=False, last_landing_edge=float("nan"), entry_ticks=4,
              fourth_block=False, sight_fraction=0.5, preferred_dip=4.0,
              coast_ticks=0, coast_delay=0, late_coast=0, brake_ticks=0, strafe_sign=0):
        mode = str(aim_mode).upper()
        if mode not in ("DIRECT", "FLAT", "FLAT_SPEED", "SPEED", "RECOVERY", "OPENING"):
            mode = "DIRECT"
        command = "FRAME %d %s %d %d" % (max(0, int(sample)), mode, max(0, int(aim_index)), max(0, min(4, int(lead_ticks))))
        motion_yaw = float(movement_yaw) if movement_yaw is not None else float("nan")
        motion_yaw_text = "NaN" if motion_yaw != motion_yaw else "%.6f" % motion_yaw
        landing_edge = float(last_landing_edge)
        landing_edge_text = "NaN" if landing_edge != landing_edge else "%.6f" % landing_edge
        command += " %s %d %d %d %d %s %d %d %.6f %.6f %d %d %d %d %d" % (
            motion_yaw_text, max(1, min(3, int(recovery_rise))), 1 if cap_last else 0,
            1 if recovering_from_four else 0, 1 if five_recovery else 0,
            landing_edge_text, max(0, min(8, int(entry_ticks))),
            1 if fourth_block else 0, max(0.0, min(1.0, float(sight_fraction))),
            max(0.0, min(12.0, float(preferred_dip))),
            max(0, min(12, int(coast_ticks))), max(0, min(12, int(coast_delay))),
            max(0, min(12, int(late_coast))), max(0, min(12, int(brake_ticks))),
            max(-1, min(1, int(strafe_sign))))
        response = self.command(command)
        parts = response.split()
        self.last_motion_plan = None
        if len(parts) >= 4 and parts[0] == "POSE":
            yaw, pitch = float(parts[1]), float(parts[2])
            if parts[3] == "WARN":
                self.warning = "MouseHelper suppression warning"
            plan_at = 5 if parts[3] == "WARN" else 4
            if len(parts) >= plan_at + 10 and parts[plan_at] == "PLAN":
                self.last_motion_plan = tuple(int(value) for value in parts[plan_at + 1:plan_at + 10])
            return yaw, pitch
        raise RuntimeError("Camera Agent frame: " + response)

    def rebound_plan(self, along, side, along_speed, side_speed, max_yaw,
                     tail=0.0, side_target=0.0, lead=0.0, preferred_yaw=-24.0,
                     inset=float("nan"), centered=False):
        values = (along, side, along_speed, side_speed, max_yaw, tail,
                  side_target, lead, preferred_yaw, inset)
        encoded = " ".join("NaN" if value != value else "%.7f" % float(value) for value in values)
        response = self.command("REBOUND_PLAN " + encoded + " " + ("1" if centered else "0"))
        parts = response.split()
        if len(parts) == 7 and parts[0] == "REBOUND":
            return (float(parts[1]), bool(int(parts[2])), bool(int(parts[3])),
                    bool(int(parts[4])), bool(int(parts[5])), float(parts[6]))
        raise RuntimeError("Camera Agent rebound planner: " + response)

    def opening_aim(self, back_yaw, preferred_height=0.5, opening_lift=1.5):
        command = "OPENING_AIM %.6f %.6f %.6f" % (float(back_yaw), float(preferred_height), float(opening_lift))
        response = self.command(command)
        parts = response.split()
        if len(parts) >= 3 and parts[0] == "POSE":
            return float(parts[1]), float(parts[2])
        if response == "NO_AIM":
            return None
        raise RuntimeError("Camera Agent opening aim: " + response)

    def opening_setup_profile(self):
        response = self.command("OPENING_PROFILE")
        parts = response.split()
        if len(parts) == 4 and parts[0] == "PROFILE":
            return int(parts[1]), int(parts[2]) / 1000.0, int(parts[3]) / 1000.0
        raise RuntimeError("Camera Agent opening setup profile: " + response)

    def opening_setup_input(self):
        response = self.command("OPENING_SETUP")
        parts = response.split()
        if len(parts) == 2 and parts[0] == "INPUT":
            return int(parts[1])
        raise RuntimeError("Camera Agent opening setup input: " + response)

    def opening_descending_input(self, flat_target=0.465):
        response = self.command("OPENING_DESCENDING %.6f" % float(flat_target))
        parts = response.split()
        if len(parts) == 2 and parts[0] == "INPUT":
            return int(parts[1])
        raise RuntimeError("Camera Agent opening descending input: " + response)

    def opening_should_jump(self, approach_yaw, flat_target=0.465):
        response = self.command("OPENING_DECISION %.6f %.6f" % (float(approach_yaw), float(flat_target)))
        if response == "JUMP":
            return True
        if response == "WAIT":
            return False
        raise RuntimeError("Camera Agent opening jump decision: " + response)

    def opening_takeoff_handoff(self, lane_yaw, flat_target=0.465):
        response = self.command("OPENING_HANDOFF %.6f %.6f" % (float(lane_yaw), float(flat_target)))
        if response in ("AIRBORNE", "WAIT", "READY", "INVALID"):
            return response
        raise RuntimeError("Camera Agent opening takeoff handoff: " + response)
'@
if (!$py.Contains('    def begin_segment(')) {
    $lookAt = $py.IndexOf('    def look(self, yaw, pitch):')
    $releaseAt = $py.IndexOf('    def release(self):', $lookAt)
    if ($lookAt -lt 0 -or $releaseAt -lt 0) { throw 'Python camera method insertion range missing.' }
    $py = $py.Insert($releaseAt, $newMethods.TrimEnd() + $nl + $nl)
}
$newMotion = @'
        # Camera motion is evaluated in the game-side Java Agent; opener setup is checked against live collision geometry.
        is_opening = kind in ("opening", "opener4", "opener5")
        is_flat = kind in ("flat", "opening", "opener4", "opener5")
        total_samples = max(1, int(round(dur * 8000.0)))
        bs, be = int(round(b0 * 8000.0)), int(round(b1 * 8000.0))
        fs, fe = int(round(f0 * 8000.0)), int(round(f1 * 8000.0))
        mix = rng.uniform(0.0, 2.0)
        self.press("sprint", True)
        self.camera.begin_segment(total_samples, bs, be, fs, fe,
                                  self.camera_base_yaw, turn, p_start, pp, p_end,
                                  mix=mix, centered=(kind == "flat"),
                                  rhythm=rng.uniform(-.025, .025), time_bias=0.0,
                                  pitch_bow=0.0, flat_mode=is_flat,
                                  flat_bend=rng.uniform(2.0, 5.0),
                                  speed_pitch_mode=(not is_flat), pitch_bias=0.0,
                                  opening_mode=is_opening, flat_sweep_peak=rng.uniform(.59, .69),
                                  opener_face_height=rng.uniform(.16, .86),
                                  opener_corner_height=rng.uniform(.16, .86),
                                  opening_lift=rng.uniform(1.3, 1.7))
        opening_profile_mask = 0
        opening_setup_room = 0.0
        opening_edge_distance = 0.0
        opening_short_slab = False
        opening_planned_setup = False
        if is_opening:
            opening_profile_mask, opening_setup_room, opening_edge_distance = self.camera.opening_setup_profile()
            opening_short_slab = bool(opening_profile_mask & 2)
            opening_planned_setup = bool(opening_profile_mask & 4)
            if (opening_profile_mask & 9) == 9 and opening_setup_room < 1.0:
                self.log("OpeningLedge: bottom-slab lip has less than one block of safe setup runway")
                self.press("forward", False)
                self.press("back", False)
                self.press("jump", False)
                return
        if is_opening and jump:
            jump_ready = False
            jump_deadline = time.perf_counter() + 1.8
            approach_yaw = self.camera_base_yaw + turn
            if opening_short_slab:
                jump_ready = True
                if (opening_profile_mask & 8) and opening_setup_room > 0:
                    setback_deadline = time.perf_counter() + 2.0
                    initial_room = opening_setup_room
                    while not self.panic and self.hold_ok() and time.perf_counter() < setback_deadline:
                        mask_now, room_now, edge_now = self.camera.opening_setup_profile()
                        if edge_now < initial_room and not (mask_now & 16) and room_now >= edge_now + .02:
                            self.press("back", True)
                            self.press("forward", False)
                        else:
                            self.press("back", False)
                            self.press("forward", False)
                            break
                        time.sleep(.025)
            else:
                while not self.panic and self.hold_ok() and time.perf_counter() < jump_deadline:
                    camera_yaw, _ = self.camera.frame(0, "OPENING", 0, 0, approach_yaw, entry_ticks=3)
                    self.travel_keys(camera_yaw - self.camera_base_yaw)
                    if self.camera.opening_should_jump(approach_yaw, 0.465):
                        jump_ready = True
                        break
                    time.sleep(.025)
            self.press("back", False)
            if not jump_ready:
                self.log("OpeningLedge: runway did not reach a safe jump window; segment cancelled")
                self.press("jump", False)
                return
        t0 = time.perf_counter()
        jump_off = t0 + rng.uniform(.055, .085)
        if jump: self.press("jump", True)
        opening_setup_sent = False
        opening_setup_done = not opening_short_slab
        opening_setup_active = False
        opening_setup_key = 2
        opening_setup_until = 0.0
        opening_setup_next = jump_off
        opening_descending_sent = False
        opening_descending_key = 2
        opening_descending_until = 0.0
        opening_descending_next = 0.0
        opening_descending_active = False
        opening_handoff_ready = False
        opening_handoff_invalid = False
        opening_handoff_next = 0.0
'@
if (!$py.Contains('self.camera.begin_segment(')) {
    $startMotion = $py.IndexOf('        to_back, to_fwd = rng.choice(TO_BLOCKS), rng.choice(TO_FORWARD)')
    $jumpMarker = '        if jump: self.press("jump", True)'
    $jumpAt = $py.IndexOf($jumpMarker, $startMotion)
    if ($startMotion -lt 0 -or $jumpAt -lt $startMotion) { throw 'Python Engine.segment camera curve block not found.' }
    $endMotion = $jumpAt + $jumpMarker.Length
    $py = $py.Substring(0, $startMotion) + $newMotion.TrimEnd() + $py.Substring($endMotion)
}
$py = $py.Replace('            self.set_camera(yaw_at(t), pit_at(t))', '            lead_ticks = max(0, min(4, int(max(0.0, nxt - now) * 20.0 + 0.999)))
            aim_mode = "OPENING" if kind in ("opening", "opener4", "opener5") else "RECOVERY" if kind == "recovery" else "FLAT" if kind == "flat" else "SPEED"
            entry_ticks = 3 if kind == "speed4" else 4
            camera_yaw, camera_pitch = self.camera.frame(int(round(t * 8000.0)), aim_mode, clicks, lead_ticks, self.camera_base_yaw + turn, recovering_from_four=False, entry_ticks=entry_ticks, fourth_block=(kind == "speed4"))')
$py = $py.Replace('            self.travel_keys(yaw_at(max(0.0, t - lag)))', '            self.travel_keys_with_plan(camera_yaw - self.camera_base_yaw, int(round(t * 8000.0)))')
$py = $py.Replace('            if "jump" and now >= jump_off: self.press("jump", False)', '            if "jump" and now >= jump_off: self.press("jump", False)
            if is_opening and jump and opening_short_slab and not opening_setup_done and now >= jump_off and now >= opening_setup_next:
                opening_setup_key = self.camera.opening_setup_input()
                opening_setup_next = now + 0.05
                if opening_setup_key == 2:
                    opening_setup_done = True
                    opening_setup_active = False
                    opening_setup_sent = True
                else:
                    opening_setup_active = True
                    opening_setup_until = now + 0.05
                    opening_setup_sent = True
            if opening_setup_active and now < opening_setup_until:
                self.press("forward", opening_setup_key > 0)
                self.press("back", opening_setup_key < 0)
            elif opening_setup_active:
                opening_setup_active = False
                self.press("forward", False)
                self.press("back", False)
            if is_opening and jump and opening_planned_setup and not opening_descending_sent and now >= jump_off + 0.05 and now >= opening_descending_next:
                opening_descending_key = self.camera.opening_descending_input(0.465)
                opening_descending_next = now + 0.05
                if opening_descending_key != 2:
                    opening_descending_sent = True
                    opening_descending_until = now + 0.05
                    opening_descending_active = True
            if opening_descending_active and now < opening_descending_until:
                self.press("forward", opening_descending_key > 0)
                self.press("back", opening_descending_key < 0)
            elif opening_descending_active:
                opening_descending_active = False
                opening_descending_key = 2
            handoff_gate = ((not opening_short_slab and not opening_planned_setup)
                            or opening_descending_sent or (opening_short_slab and opening_setup_done))
            if is_opening and jump and handoff_gate and not opening_handoff_ready and not opening_handoff_invalid and now >= opening_handoff_next:
                handoff = self.camera.opening_takeoff_handoff(approach_yaw, 0.465)
                opening_handoff_next = now + 0.05
                if handoff == "READY":
                    opening_handoff_ready = True
                elif handoff == "INVALID":
                    opening_handoff_invalid = True
                    self.press("forward", False)
                    self.press("back", False)
                    self.press("left", False)
                    self.press("right", False)
                    self.press("jump", False)
                    self.log("OpeningLedge: final takeoff face is not placeable; movement keys released")' )
$py = $py.Replace('            self.set_camera(yaw_at(dur), pit_at(dur))', '            aim_mode = "OPENING" if kind in ("opening", "opener4", "opener5") else "RECOVERY" if kind == "recovery" else "FLAT" if kind == "flat" else "SPEED"
            entry_ticks = 3 if kind == "speed4" else 4
            self.camera.frame(total_samples, aim_mode, clicks, 0, self.camera_base_yaw + turn, recovering_from_four=False, entry_ticks=entry_ticks, fourth_block=(kind == "speed4"))')
if (!$py.Contains('    def opening_aim(self, back_yaw, preferred_height=0.5, opening_lift=1.5):') -or !$py.Contains('    def opening_setup_input(self):') -or !$py.Contains('    def opening_should_jump(self, approach_yaw, flat_target=0.465):') -or !$py.Contains('self.camera.begin_segment(') -or !$py.Contains('self.camera.frame(int(round(t * 8000.0)), aim_mode, clicks, lead_ticks, self.camera_base_yaw + turn, recovering_from_four=False, entry_ticks=entry_ticks, fourth_block=(kind == "speed4"))') -or !$py.Contains('opening_mode=is_opening') -or !$py.Contains('self.camera.opening_should_jump(approach_yaw, 0.465)') -or !$py.Contains('self.camera.opening_setup_profile()') -or !$py.Contains('self.camera.opening_setup_input()') -or !$py.Contains('opening_planned_setup') -or !$py.Contains('self.camera.opening_descending_input(0.465)') -or !$py.Contains('def rebound_plan(') -or !$py.Contains('self.travel_keys_with_plan(')) {
    throw 'Python camera client/Engine is missing an OpeningLedge query method or full Java camera path connection.'
}
[IO.File]::WriteAllText($pyPath, $py, [Text.UTF8Encoding]::new($false))

$engineHelper = @'
    def travel_keys_with_plan(self, yaw_deg, sample):
        self.travel_keys(yaw_deg)
        plan = self.camera.last_motion_plan
        if not plan or len(plan) < 9:
            return
        early_coast, coast_delay, late_coast, brake_ticks, cap_last, landing_ticks, strafe_sign, start_sample, entry_wait = plan
        relative = max(0, int(sample) - int(start_sample))
        physics_tick = 1 + relative // 400
        if brake_ticks > 0 and physics_tick <= brake_ticks:
            self.press("forward", False)
            self.press("back", True)
            self.press("left", strafe_sign > 0)
            self.press("right", strafe_sign < 0)
            return
        if ((coast_delay < physics_tick <= coast_delay + early_coast)
                or (late_coast > 0 and physics_tick > landing_ticks - late_coast)):
            self.press("forward", False)
            self.press("back", False)
            self.press("left", False)
            self.press("right", False)

'@
if (!$py.Contains('    def travel_keys_with_plan(self, yaw_deg, sample):')) {
    $pickMarker = '    def pick(self, first):'
    if (!$py.Contains($pickMarker)) { throw 'Engine key helper insertion point missing.' }
    $py = $py.Replace($pickMarker, $engineHelper + $pickMarker)
}
تم نقل أيضًا مخطط ClassicRebound إلى Java Agent كبحث مستقل عن yaw وW/diagonal ومدخلات الهواء الثلاثة، وأصبح متاحًا عبر REBOUND_PLAN وCameraBridge.rebound_plan. لم يُربط تلقائيًا بتسلسل Engine لأن نسخة محرك الدورة الأصلية لا تعرض بعد نقطة rebound-state موثوقة في واجهة Bridge؛ لا يتم تخمين لحظة تفعيله.`n$readmePath = Join-Path $SourceRoot 'README-AR.txt'
$readme = [IO.File]::ReadAllText($readmePath) -replace "\r\n", $nl
$oldPortNote = 'النقل يخص طبقة التحكم الفعلية بالكاميرا وإيقاف مدخل الماوس المتعارض. لم أنقل مخطط المود الكامل مثل TurnPath وBridgeAim وقرارات التصويب المعتمدة على هندسة العالم؛ منحنيات وتوقيتات برنامج Bridge تبقى كما هي.'
$newPortNote = 'تم نقل مسار TurnPath وFlatLine وSpeedPitch وBridgeAim إلى Java Agent داخل اللعبة. صار SpeedFinish يبحث تلقائيًا عن بدائل coast/brake ويختار خطة Classic، ثم يعيد توقيت التوقف والفرملة والاتجاه إلى محرك WASD؛ كما يستخدم توقع حركة مستقلًا لنوافذ Recovery 5/4/3. في OpeningLedge صار opener4/opener5 معروفين فعلًا، ويُفحص توقيت القفز ببيانات التصادم الحية، ثم يُطبّق setupAirInput وdescendingInput. أُضيف أيضًا landingSight: إسقاط حركة اللاعب عبر تصادمات 1.8.9 وحساب زاوية الأرض المتوقعة، ثم تشغيل easing الأصلي من SpeedPitch عند أول إطار طيران. كما نُقلت canApproach بمعاينة مواضع العين الثلاثة الأصلية والتحقق من الـraycast وإمكانية وضع البلوك. وتم الآن توصيل runwayContinues وatTakeoff بدورة Handoff الحية بعد الهبوط: ينتظر التطبيق حتى ينتهي دعم القدم الخلفية، ثم يحل وجه الإقلاع الفعلي، بما في ذلك عبور حافة الصف الجانبي، ويفحص قابلية وضع البلوك قبل اعتماد الوجه الجديد. نُقلت أيضًا بوابة shortSlabSetup: اكتشاف bottom-slab lip، حدّ runway الأقل من بلوك، ومسافة الرجوع المحمية، مع تكرار setupAirInput حتى الهبوط؛ أما plannedSetup فيستخدم descendingInput فقط عند انطباق شرطه. ما زالت بعض حالات SprintBridge الداخلية غير متاحة من واجهة Windows، ومنها preview.brakeDuration وapproachSideTick/approachBackTick وtightRebound handoff وclassicAfterFlat/recoveringAfterFlat، لذلك لا تزال بعض معاملات البحث افتراضية. لم يتم اختبار الحركة داخل Lunar/Minecraft 1.8.9 بعد. تم نقل مخطط ClassicRebound إلى Java Agent كبحث مستقل عن yaw وW/diagonal ومدخلات الهواء الثلاثة، وأصبح متاحًا عبر REBOUND_PLAN وCameraBridge.rebound_plan. لم يُربط تلقائيًا بتسلسل Engine لأن نسخة محرك الدورة الأصلية لا تعرض بعد نقطة rebound-state موثوقة في واجهة Bridge؛ لا يتم تخمين لحظة تفعيله.'
if ($readme.Contains($oldPortNote)) {
    $readme = $readme.Replace($oldPortNote, $newPortNote)
} elseif (!$readme.Contains('SpeedFinishPlanner مستقل عن Minecraft')) {
    $readme += $nl + 'ملحق نقل الكاميرا:' + $nl + $newPortNote + $nl
}
$oldTest = '- اختبار Java Agent القياسي على Mock Minecraft JVM: PASS.' + $nl + '- اختبار معادلة setAngles ومزامنة yaw-head على JVM تجريبية: PASS.'
$newTest = '- اختبار Java Agent على Mock Minecraft JVM: PASS.' + $nl + '- اختبارات TurnPath وFlatLine وSpeedPitch وBridgeAimPlanner: PASS.' + $nl + '- اختبار معادلة setAngles ومزامنة yaw-head: PASS.'
if ($readme.Contains($oldTest)) { $readme = $readme.Replace($oldTest, $newTest) }

[IO.File]::WriteAllText($readmePath, $readme, [Text.UTF8Encoding]::new($false))
Write-Host 'Connected the desktop controller to the original in-game camera path planner and updated release documentation.'
