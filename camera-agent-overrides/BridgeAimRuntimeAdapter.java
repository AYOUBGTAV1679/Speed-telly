package dev.ayoub.replay;

import dev.ayoub.replay.motion.BridgeAimPlanner;
import dev.ayoub.replay.motion.SpeedFinishPlanner;
import dev.ayoub.replay.motion.OpeningLedgePlanner;
import dev.ayoub.replay.motion.TurnPath;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Reflection adapter for the Minecraft 1.8.9 parts of BridgeAim.
 * It captures the launch side once, derives later target faces using the original
 * BridgeAim face sequences, and validates the pitch window with World.rayTraceBlocks.
 */
public final class BridgeAimRuntimeAdapter {
    private static final double DEFAULT_REACH = 4.5;
    private static BridgeAimPlanner.Face launchFace;
    private static OpeningLedgePlanner.Runway plannedOpeningRunway;
    private static boolean openingShortSlabSetup;
    private static BridgeAimPlanner.Pattern activePattern = BridgeAimPlanner.Pattern.DIRECT;
    private static int previousIndex = -1;
    private static boolean launchCaptureAttempted;
    private static SpeedFinishPlanner.Trajectory cachedTrajectory;
    private static SpeedFinishPlanner.ClassicPlan cachedClassicPlan;
    private static SpeedFinishPlanner.ClassicSearchResult cachedClassicSearch;
    private static SpeedFinishPlanner.RecoveryPlan cachedRecoveryPlan;
    private static int cachedPlanIndex = -1;
    private static double cachedPlanFrameTick;
    private static long cachedPlanFrameSample;
    private static float openingYawOffset;
    private static boolean openingYawOffsetReady;

    private BridgeAimRuntimeAdapter() { }

    public static synchronized void reset() {
        launchFace = null;
        plannedOpeningRunway = null;
        openingShortSlabSetup = false;
        activePattern = BridgeAimPlanner.Pattern.DIRECT;
        previousIndex = -1;
        launchCaptureAttempted = false;
        cachedTrajectory = null;
        cachedClassicPlan = null;
        cachedClassicSearch = null;
        cachedRecoveryPlan = null;
        cachedPlanIndex = -1;
        cachedPlanFrameTick = 0.0;
        cachedPlanFrameSample = 0L;
        openingYawOffset = 0.0f;
        openingYawOffsetReady = false;
    }

    /**
     * Capture the original Minecraft crosshair face before the desktop path starts
     * writing camera angles. This mirrors SprintBridge.aimAtTakeoffFace(), which
     * stores the takeoff block and face once instead of re-learning them mid-turn.
     */
    public static synchronized void begin(Object minecraft, Object player, String patternName) {
        float laneYaw = Float.NaN;
        try { if (player != null) laneYaw = (float)component(player,new String[]{"rotationYaw","field_70177_z"}); }
        catch (Throwable ignored) { }
        begin(minecraft, player, patternName, laneYaw);
    }

    public static synchronized void begin(Object minecraft, Object player, String patternName, float openingLaneYaw) {
        reset();
        activePattern = parsePattern(patternName);
        launchCaptureAttempted = true;
        if (minecraft == null || player == null) return;
        try {
            BridgeAimPlanner.Face face = faceFromHit(playerRayTrace(player, interactionRange(minecraft, player)));
            if ("OPENING".equalsIgnoreCase(patternName) && finite(openingLaneYaw)) {
                OpeningLedgePlanner.Runway runway = upcomingOpening(worldOf(minecraft), player, openingLaneYaw);
                if (runway != null) {
                    plannedOpeningRunway = runway;
                    launchFace = new BridgeAimPlanner.Face(runway.ledge.x, runway.ledge.y,
                            runway.ledge.z, runway.outwardX, 0, runway.outwardZ);
                }
            }
            if (launchFace == null && horizontal(face)) launchFace = face;
            else if (launchFace == null && "OPENING".equalsIgnoreCase(patternName) && face != null && finite(openingLaneYaw)) {
                // OpeningLedge is a side face along the chosen runway. If the
                // initial crosshair sampled the top, recover that side from the
                // actual approach heading rather than learning a later moving hit.
                double radians = Math.toRadians(openingLaneYaw);
                double dx = -Math.sin(radians), dz = Math.cos(radians);
                int sx = Math.abs(dx) >= Math.abs(dz) ? (dx >= 0 ? 1 : -1) : 0;
                int sz = sx == 0 ? (dz >= 0 ? 1 : -1) : 0;
                launchFace = new BridgeAimPlanner.Face(face.x, face.y, face.z, sx, 0, sz);
            }
            if ("OPENING".equalsIgnoreCase(patternName) && horizontal(launchFace) && finite(openingLaneYaw)) {
                double x=component(player,new String[]{"posX","field_70165_t"});
                double y=component(player,new String[]{"posY","field_70163_u"});
                double z=component(player,new String[]{"posZ","field_70161_v"});
                float currentYaw=(float)component(player,new String[]{"rotationYaw","field_70177_z"});
                BridgeAimPlanner.Vec3 velocity=entityVelocity(player);
                float corrected=OpeningLedgePlanner.approachYaw(
                        new OpeningLedgePlanner.Vec3(x,y,z),currentYaw,
                        new OpeningLedgePlanner.Vec3(velocity.x,velocity.y,velocity.z),
                        launchFace.x,launchFace.z,openingLaneYaw,launchFace.sx,launchFace.sz);
                openingYawOffset=corrected-openingLaneYaw;
                openingYawOffsetReady=true;
            }
        } catch (Throwable ignored) {
            // Keep the capture locked; a later FRAME must not bind a face after yaw moved.
        }
    }

    public static synchronized float adjustPitch(final Object minecraft, final Object player,
                                                  final float yaw, final float currentPitch,
                                                  String patternName, int index, int leadTicks) {
        return adjustPitch(minecraft, player, yaw, currentPitch, patternName, index, leadTicks, yaw, 1, false);
    }

    public static synchronized float adjustPitch(final Object minecraft, final Object player,
                                                  final float yaw, final float currentPitch,
                                                  String patternName, int index, int leadTicks,
                                                  float movementYaw) {
        return adjustPitch(minecraft, player, yaw, currentPitch, patternName, index, leadTicks,
                movementYaw, 1, false);
    }

    public static synchronized float adjustPitch(final Object minecraft, final Object player,
                                                  final float yaw, final float currentPitch,
                                                  String patternName, int index, int leadTicks,
                                                  float movementYaw, int recoveryRise, boolean capLast) {
        return adjustPitch(minecraft, player, yaw, currentPitch, patternName, index, leadTicks,
                movementYaw, recoveryRise, capLast, 0.0);
    }

    public static synchronized float adjustPitch(final Object minecraft, final Object player,
                                                  final float yaw, final float currentPitch,
                                                  String patternName, int index, int leadTicks,
                                                  float movementYaw, int recoveryRise, boolean capLast,
                                                  double frameTick) {
        return adjustPitch(minecraft,player,yaw,currentPitch,patternName,index,leadTicks,
                movementYaw,recoveryRise,capLast,frameTick,false,false,Double.NaN,4,false,.5f,4.0f,
                0,0,0,0,0);
    }

    /** Backwards-compatible entry point for older camera clients. */
    public static synchronized float adjustPitch(final Object minecraft, final Object player,
                                                  final float yaw, final float currentPitch,
                                                  String patternName, int index, int leadTicks,
                                                  float movementYaw, int recoveryRise, boolean capLast,
                                                  double frameTick, boolean recoveringFromFour,
                                                  boolean fiveRecovery, double lastLandingEdge,
                                                  int entryTicks, boolean fourthBlock,
                                                  float sightFraction, float preferredDip,
                                                  int coastTicks, int coastDelay, int lateCoast,
                                                  int brakeTicks, int strafeSign) {
        return adjustPitch(minecraft,player,yaw,currentPitch,patternName,index,leadTicks,movementYaw,
                recoveryRise,capLast,frameTick,recoveringFromFour,fiveRecovery,lastLandingEdge,
                entryTicks,fourthBlock,sightFraction,preferredDip,coastTicks,coastDelay,lateCoast,
                brakeTicks,strafeSign,null,0L);
    }

    /** Runtime entry point receives the current source TurnPath and frame sample. */
    public static synchronized float adjustPitch(final Object minecraft, final Object player,
                                                  final float yaw, final float currentPitch,
                                                  String patternName, int index, int leadTicks,
                                                  float movementYaw, int recoveryRise, boolean capLast,
                                                  double frameTick, boolean recoveringFromFour,
                                                  boolean fiveRecovery, double lastLandingEdge,
                                                  int entryTicks, boolean fourthBlock,
                                                  float sightFraction, float preferredDip,
                                                  int coastTicks, int coastDelay, int lateCoast,
                                                  int brakeTicks, int strafeSign,
                                                  CameraPathPlan pathPlan, long pathSample) {
        if (patternName != null && "OPENING".equalsIgnoreCase(patternName))
            return openingGroundPitch(minecraft,player,currentPitch,pathPlan,pathSample);
        if (minecraft == null || player == null || !finite(yaw) || !finite(currentPitch)
                || !finite(movementYaw)) return currentPitch;
        final BridgeAimPlanner.Pattern pattern = parsePattern(patternName);
        if (pattern != activePattern) {
            cachedTrajectory = null;
            cachedClassicPlan = null;
            cachedClassicSearch = null;
            cachedRecoveryPlan = null;
            cachedPlanIndex = -1;
            // The original mod keeps one BridgeAim for the full takeoff/placement
            // sequence. Changing the face pattern must not replace that anchor.
            activePattern = pattern;
            previousIndex = -1;
        }
        if (index == 0 && previousIndex > 0) {
            cachedTrajectory = null;
            cachedClassicPlan = null;
            cachedClassicSearch = null;
            cachedRecoveryPlan = null;
            cachedPlanIndex = -1;
        }
        previousIndex = Math.max(0, index);
        try {
            final Object world = readField(minecraft, new String[]{"theWorld", "field_71441_e"});
            if (world == null) return currentPitch;
            double reach = interactionRange(minecraft, player);
            Object currentHit = playerRayTrace(player, reach);
            BridgeAimPlanner.Face hitFace = faceFromHit(currentHit);
            if (launchFace == null && !launchCaptureAttempted && hitFace != null && horizontal(hitFace)) {
                launchFace = hitFace;
                launchCaptureAttempted = true;
            }
            if (launchFace == null) return currentPitch;

            // Match SprintBridge.aimNextBlock(): capLast changes the contact
            // order; recovery uses the selected rise from SpeedFinish.Recovery.
            int selectedRise = Math.max(1, recoveryRise);
            boolean selectedCapLast = capLast;
            BridgeAimPlanner.Pattern targetPattern = pattern;
            float preferredPitch = currentPitch;
            if (pattern == BridgeAimPlanner.Pattern.SPEED || pattern == BridgeAimPlanner.Pattern.RECOVERY) {
                // Retry trajectory capture until the player/world reflection data is
                // actually available. A transient null on the first render must not
                // permanently disable SpeedFinish for the remainder of the bridge.
                if (cachedTrajectory == null) {
                    final int sourceSign = pathPlan != null
                            ? (pathPlan.isCenteredPlacement() ? 0 : pathPlan.sourceReturnSign())
                            : (strafeSign == 0 ? 1 : strafeSign);
                    final int classicEntry = Math.max(3,Math.min(4,entryTicks));
                    final boolean recoveryContext = recoveringFromFour
                            || pattern == BridgeAimPlanner.Pattern.RECOVERY;
                    if (pattern == BridgeAimPlanner.Pattern.SPEED && pathPlan != null) {
                        SpeedFinishPlanner.ClassicSearchConfig config =
                                new SpeedFinishPlanner.ClassicSearchConfig(classicEntry,
                                        Math.max(0,brakeTicks),8,0,sourceSign,true,
                                        pathPlan.isCenteredPlacement(),recoveryContext,false,
                                        false,fourthBlock,0.0,0.0,0.0,0.0);
                        cachedClassicSearch = SpeedFinishPlanner.planClassic(config,
                                new SpeedFinishPlanner.TrajectoryFactory() {
                            @Override public SpeedFinishPlanner.Trajectory create(int waitTicks,
                                    int candidateCoast,int candidateDelay,int candidateLateCoast,
                                    int candidateBrake,int candidateSign) {
                                return captureTrajectory(player,movementYaw,currentPitch,reach,launchFace,
                                        sightFraction,preferredDip,candidateCoast,candidateDelay,
                                        candidateLateCoast,candidateBrake,candidateSign,pathPlan,
                                        pathSample,waitTicks,recoveryContext);
                            }
                        });
                        if (cachedClassicSearch != null) {
                            cachedTrajectory = cachedClassicSearch.trajectory;
                            cachedClassicPlan = cachedClassicSearch.look;
                        }
                    } else {
                        SpeedFinishPlanner.Trajectory captured =
                                captureTrajectory(player,movementYaw,currentPitch,reach,launchFace,
                                        sightFraction,preferredDip,coastTicks,coastDelay,lateCoast,
                                        brakeTicks,sourceSign,pathPlan,pathSample,
                                        Math.max(0,Math.min(8,entryTicks)-3),recoveryContext);
                        if (captured != null) {
                            cachedTrajectory = captured;
                            cachedClassicPlan = SpeedFinishPlanner.classicLook(cachedTrajectory,
                                    Math.max(0,Math.min(8,entryTicks)),fourthBlock);
                        }
                    }
                    if (cachedTrajectory != null) {
                        // SprintBridge.recoveryClassic() constructs an independent model
                        // for every entry=5,4,3 and ranks those different forecasts.
                        SpeedFinishPlanner.Trajectory[] entryTrajectories =
                                new SpeedFinishPlanner.Trajectory[6];
                        for (int entry = 5; entry >= 3; entry--) {
                            entryTrajectories[entry] = captureTrajectory(player,movementYaw,currentPitch,
                                    reach,launchFace,sightFraction,preferredDip,0,0,0,0,sourceSign,
                                    pathPlan,pathSample,entry-3,recoveryContext);
                        }
                        cachedRecoveryPlan = SpeedFinishPlanner.planRecovery(entryTrajectories,
                                recoveryContext,fiveRecovery,lastLandingEdge);
                        cachedPlanFrameTick = frameTick;
                        cachedPlanFrameSample = pathSample;
                        cachedPlanIndex = index;
                    }
                }
                if (pattern == BridgeAimPlanner.Pattern.SPEED && cachedClassicPlan != null) {
                    selectedCapLast = cachedClassicPlan.capLast;
                    preferredPitch = cachedClassicPlan.pitchAt(Math.max(0.0, frameTick - cachedPlanFrameTick) + Math.max(0, leadTicks));
                } else if ((pattern == BridgeAimPlanner.Pattern.RECOVERY
                        || pattern == BridgeAimPlanner.Pattern.SPEED && cachedClassicPlan == null)
                        && cachedRecoveryPlan != null) {
                    // A SpeedFinish recovery is the original fallback when no five-face
                    // Classic look can be fitted into the predicted airborne window.
                    targetPattern = BridgeAimPlanner.Pattern.RECOVERY;
                    selectedRise = cachedRecoveryPlan.rise;
                    selectedCapLast = cachedRecoveryPlan.capLast;
                    preferredPitch = cachedRecoveryPlan.pitchAt(Math.max(0.0, frameTick - cachedPlanFrameTick) + Math.max(0, leadTicks));
                }
            }
            final int faceIndex = targetPattern == BridgeAimPlanner.Pattern.SPEED
                    ? speedPlacementFaceIndex(index, selectedCapLast) : Math.max(0, index);
            final BridgeAimPlanner.Face target = targetPattern == BridgeAimPlanner.Pattern.DIRECT
                    ? (hitFace == null ? launchFace : hitFace)
                    : BridgeAimPlanner.faceFor(launchFace, targetPattern, faceIndex, selectedRise);
            if (target == null) return currentPitch;

            Object eyeObject = playerEye(player);
            if (eyeObject == null) return currentPitch;
            final BridgeAimPlanner.Vec3 currentEye = vector(eyeObject);
            final BridgeAimPlanner.Vec3 velocity = entityVelocity(player);
            // Keep the live view heading for ray tests, but extrapolate movement
            // with the segment's placement heading as SprintBridge.predictedAirEye does.
            double movementRadians = Math.toRadians(movementYaw);
            double viewRadians = Math.toRadians(yaw);
            final BridgeAimPlanner.Vec3 acceleration = new BridgeAimPlanner.Vec3(
                    Math.sin(movementRadians) * .0196, 0.0, -Math.cos(movementRadians) * .0196);
            final BridgeAimPlanner.Vec3 eye = BridgeAimPlanner.predictedAirEye(
                    currentEye, velocity, acceleration, Math.max(0, Math.min(4, leadTicks)), true, null);
            final BridgeAimPlanner.Vec3 outward = new BridgeAimPlanner.Vec3(launchFace.sx, 0, launchFace.sz);
            final BridgeAimPlanner.Vec3 heading = new BridgeAimPlanner.Vec3(-Math.sin(viewRadians), 0, Math.cos(viewRadians));
            float candidate = BridgeAimPlanner.pitch(eye, target, outward, heading, .5,
                    finite(preferredPitch) ? preferredPitch : currentPitch, reach, new BridgeAimPlanner.Raycaster() {
                @Override public BridgeAimPlanner.Face raycast(BridgeAimPlanner.Vec3 start,
                                                                BridgeAimPlanner.Vec3 end) {
                    try {
                        return faceFromHit(worldRayTrace(world, start, end));
                    } catch (Throwable ignored) {
                        return null;
                    }
                }
            });
            return finite(candidate) ? candidate : currentPitch;
        } catch (Throwable ignored) {
            // Fail-safe for client mappings without the expected 1.8.9 reflection surface.
            return currentPitch;
        }
    }

    /** Mirrors SprintBridge.aimNextBlock()'s dynamic contact order. */
    public static int speedPlacementFaceIndex(int placementIndex) {
        return speedPlacementFaceIndex(placementIndex, false);
    }

    public static int speedPlacementFaceIndex(int placementIndex, boolean capLast) {
        if (placementIndex < 0 || placementIndex > 4) return -1;
        if (capLast) return placementIndex;
        switch (placementIndex) {
            case 0: return 0;
            case 1: return 1;
            case 2: return 2;
            case 3: return 4;
            case 4: return 3;
            default: return -1;
        }
    }

    /**
     * Run OpeningLedge.find() against Minecraft's actual collision shapes and
     * ray trace. The returned pose is meant for the opener's final aim frame.
     */
    public static synchronized float[] openingAim(Object minecraft, Object player,
                                                   float backYaw, double preferredHeight,
                                                   boolean live) {
        return openingAim(minecraft, player, backYaw, preferredHeight, 1.5, live);
    }

    public static synchronized float[] openingAim(Object minecraft, Object player,
                                                   float backYaw, double preferredHeight,
                                                   double openingLift, boolean live) {
        return openingAim(minecraft,player,backYaw,preferredHeight,openingLift,0,live);
    }

    public static synchronized float[] openingAim(Object minecraft, Object player,
                                                   float backYaw, double preferredHeight,
                                                   double openingLift, int ticksAhead, boolean live) {
        return openingAim(minecraft,player,backYaw,preferredHeight,openingLift,ticksAhead,.5,live);
    }

    public static synchronized float[] openingAim(Object minecraft, Object player,
                                                   float backYaw, double preferredHeight,
                                                   double openingLift, int ticksAhead,
                                                   double cornerHeight, boolean live) {
        if (minecraft == null || player == null || launchFace == null || !horizontal(launchFace)
                || !finite((float)openingLift) || !finite((float)cornerHeight)
                || ticksAhead < 0 || ticksAhead > 40)
            return null;
        try {
            Object world = readField(minecraft, new String[]{"theWorld", "field_71441_e"});
            Object eyeObject = playerEye(player);
            if (world == null || eyeObject == null) return null;
            BridgeAimPlanner.Vec3 eye = vector(eyeObject);
            if (ticksAhead > 0) {
                BridgeAimPlanner.Vec3 velocity = entityVelocity(player);
                for (int tick=0;tick<ticksAhead;tick++) {
                    eye=eye.add(velocity);
                    velocity=new BridgeAimPlanner.Vec3(velocity.x,(velocity.y-.08)*.98,velocity.z);
                }
            }
            final List<OpeningLedgePlanner.LocalBox> shape = collisionShape(world, player, launchFace);
            if (shape.isEmpty()) return null;
            final double reach = interactionRange(minecraft, player);
            final Object[] lastRawHit = new Object[1];
            OpeningLedgePlanner.Angles aim = OpeningLedgePlanner.findAngles(
                    new OpeningLedgePlanner.Block(launchFace.x, launchFace.y, launchFace.z),
                    launchFace.sx, launchFace.sz, shape.toArray(new OpeningLedgePlanner.LocalBox[shape.size()]),
                    new OpeningLedgePlanner.Vec3(eye.x, eye.y, eye.z), backYaw, reach,
                    preferredHeight, live, new OpeningLedgePlanner.Raycaster() {
                        @Override public OpeningLedgePlanner.Hit raycast(OpeningLedgePlanner.Vec3 start,
                                                                          OpeningLedgePlanner.Vec3 end) {
                            try {
                                Object raw = worldRayTrace(world,
                                        new BridgeAimPlanner.Vec3(start.x, start.y, start.z),
                                        new BridgeAimPlanner.Vec3(end.x, end.y, end.z));
                                lastRawHit[0] = raw;
                                BridgeAimPlanner.Face face = faceFromHit(raw);
                                Object hitVector = readField(raw, new String[]{"hitVec", "field_72307_f"});
                                if (hitVector == null) hitVector = invokeNoArgs(raw, new String[]{"getHitVec"});
                                if (face == null || hitVector == null) return null;
                                BridgeAimPlanner.Vec3 point = vector(hitVector);
                                return new OpeningLedgePlanner.Hit(face,
                                        new OpeningLedgePlanner.Vec3(point.x, point.y, point.z));
                            } catch (Throwable ignored) { return null; }
                        }
                    }, new OpeningLedgePlanner.PlacementValidator() {
                        @Override public boolean canPlace(OpeningLedgePlanner.Hit hit, boolean requestedLive) {
                            try { return canPlaceOpening(world, player, hit, lastRawHit[0], requestedLive, reach); }
                            catch (Throwable ignored) { return false; }
                        }
                    });
            if (aim == null) return null;
            // SprintBridge raises the camera above the exact visible collision
            // point before beginning the opener stroke. Preserve that look point
            // instead of stopping on the block's contact point.
            BridgeAimPlanner.Vec3 ray = lookVector(aim.pitch, aim.yaw, reach);
            Object elevatedHit = worldRayTrace(world, eye, eye.add(ray));
            Object hitVector = readField(elevatedHit, new String[]{"hitVec", "field_72307_f"});
            if (hitVector == null) hitVector = invokeNoArgs(elevatedHit, new String[]{"getHitVec"});
            if (hitVector == null) return null;
            BridgeAimPlanner.Vec3 contact = vector(hitVector);
            double highY = contact.y + openingLift;
            double dx = contact.x - eye.x, dz = contact.z - eye.z;
            double horizontal=Math.sqrt(dx*dx+dz*dz);
            float raisedPitch = (float)Math.toDegrees(Math.atan2(-(highY-eye.y),horizontal));
            double topPitch=Math.toDegrees(Math.atan2(-((highY-eye.y)+1.75-openingLift),horizontal));
            double cornerRadius=Math.min(2.3+2.0*cornerHeight,Math.max(0.0,raisedPitch-topPitch));
            double entryRate=(4.0+3.0*preferredHeight)/TurnPath.SAMPLES_PER_TICK;
            return finite(raisedPitch) ? new float[]{aim.yaw, raisedPitch,
                    (float)cornerRadius,(float)entryRate} : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** Live source OpeningLedge.canApproach() preview with 1.8.9 collision boxes. */
    public static synchronized boolean openingCanApproach(Object minecraft,Object player,float approachYaw) {
        if(minecraft==null||player==null||launchFace==null||!horizontal(launchFace)||!finite(approachYaw))return false;
        try {
            Object world=worldOf(minecraft),eyeObject=playerEye(player);
            if(world==null||eyeObject==null)return false;
            BridgeAimPlanner.Vec3 eye=vector(eyeObject);
            final List<OpeningLedgePlanner.LocalBox> shape=collisionShape(world,player,launchFace);
            if(shape.isEmpty())return false;
            final double reach=interactionRange(minecraft,player);
            final Object[] lastRawHit=new Object[1];
            return OpeningLedgePlanner.canApproach(
                    new OpeningLedgePlanner.Runway(
                            new OpeningLedgePlanner.Block(launchFace.x,launchFace.y,launchFace.z),
                            launchFace.sx,launchFace.sz),
                    new OpeningLedgePlanner.Vec3(eye.x,eye.y,eye.z),approachYaw,
                    shape.toArray(new OpeningLedgePlanner.LocalBox[shape.size()]),reach,
                    new OpeningLedgePlanner.Raycaster() {
                        @Override public OpeningLedgePlanner.Hit raycast(OpeningLedgePlanner.Vec3 start,
                                                                          OpeningLedgePlanner.Vec3 end) {
                            try {
                                Object raw=worldRayTrace(world,
                                        new BridgeAimPlanner.Vec3(start.x,start.y,start.z),
                                        new BridgeAimPlanner.Vec3(end.x,end.y,end.z));
                                lastRawHit[0]=raw;
                                BridgeAimPlanner.Face face=faceFromHit(raw);
                                Object hitVector=readField(raw,new String[]{"hitVec","field_72307_f"});
                                if(hitVector==null)hitVector=invokeNoArgs(raw,new String[]{"getHitVec"});
                                if(face==null||hitVector==null)return null;
                                BridgeAimPlanner.Vec3 point=vector(hitVector);
                                return new OpeningLedgePlanner.Hit(face,
                                        new OpeningLedgePlanner.Vec3(point.x,point.y,point.z));
                            } catch(Throwable ignored) { return null; }
                        }
                    },new OpeningLedgePlanner.PlacementValidator() {
                        @Override public boolean canPlace(OpeningLedgePlanner.Hit hit,boolean requestedLive) {
                            try { return canPlaceOpening(world,player,hit,lastRawHit[0],requestedLive,reach); }
                            catch(Throwable ignored) { return false; }
                        }
                    });
        } catch(Throwable ignored) { return false; }
    }



    /**
     * Snapshot the source opener's short-slab/planned-setup state from the live
     * player and collision world. Bit 0=onBottomLip, bit 1=shortSlabSetup,
     * bit 2=plannedSetup, bit 3=stationaryLip, bit 4=collidedHorizontally.
     * Distances are returned in thousandths of a block to keep the wire protocol
     * integer-only and deterministic.
     */
    public static synchronized long[] openingSetupProfile(Object minecraft,Object player) {
        if(minecraft==null||player==null||launchFace==null||!horizontal(launchFace))
            return new long[]{0L,0L,0L};
        try {
            Object world=worldOf(minecraft);
            if(world==null)return new long[]{0L,0L,0L};
            double x=component(player,new String[]{"posX","field_70165_t"});
            double y=component(player,new String[]{"posY","field_70163_u"});
            double z=component(player,new String[]{"posZ","field_70161_v"});
            BridgeAimPlanner.Vec3 velocity=entityVelocity(player);
            OpeningLedgePlanner.Block footing=currentFooting(world,player);
            boolean onBottomLip=footing!=null&&footing.x==launchFace.x
                    &&footing.y==launchFace.y&&footing.z==launchFace.z;
            boolean partial=!isFullCube(world,launchFace);
            boolean bottom=bottomSlab(world,launchFace);
            boolean shortSlab=onBottomLip&&partial&&bottom;
            boolean planned=y>=launchFace.y+2.0;
            boolean stationary=onBottomLip&&Math.sqrt(velocity.x*velocity.x+velocity.z*velocity.z)<.10;
            Object collided=readField(player,new String[]{"isCollidedHorizontally","field_70123_F"}); // mapping fallback below
            boolean collidedHorizontally=Boolean.TRUE.equals(collided);
            if(!collidedHorizontally) {
                Object alternate=readField(player,new String[]{"isCollidedHorizontally","field_701 collid"});
                collidedHorizontally=Boolean.TRUE.equals(alternate);
            }
            double setupRoom=0.0;
            double edgeDistance=OpeningLedgePlanner.distanceToEdge(
                    new OpeningLedgePlanner.Vec3(x,y,z),
                    new OpeningLedgePlanner.Block(launchFace.x,launchFace.y,launchFace.z),
                    launchFace.sx,launchFace.sz);
            if(onBottomLip) {
                final Object probeWorld=world;
                final Object probePlayer=player;
                OpeningLedgePlanner.SurfaceProbe probe=new OpeningLedgePlanner.SurfaceProbe() {
                    @Override public OpeningLedgePlanner.Surface supportAt(
                            OpeningLedgePlanner.Vec3 point,OpeningLedgePlanner.Surface previous,double maxStep) {
                        try { return openingSupportAt(probeWorld,probePlayer,point,previous,maxStep); }
                        catch(Throwable ignored) { return null; }
                    }
                };
                setupRoom=OpeningLedgePlanner.supportedSetupRoom(
                        new OpeningLedgePlanner.Vec3(x,y,z),
                        new OpeningLedgePlanner.Block(launchFace.x,launchFace.y,launchFace.z),
                        launchFace.sx,launchFace.sz,probe,y);
            }
            long mask=(onBottomLip?1L:0L)|(shortSlab?2L:0L)|(planned?4L:0L)
                    |(stationary?8L:0L)|(collidedHorizontally?16L:0L);
            openingShortSlabSetup=shortSlab;
            return new long[]{mask,Math.round(setupRoom*1000.0),Math.round(edgeDistance*1000.0)};
        } catch(Throwable ignored) {
            return new long[]{0L,0L,0L};
        }
    }

    /**
     * Complete the live RUN_UP_FLIGHT handoff from SprintBridge:
     * wait while the rear footprint is still supported, resolve the actual
     * takeoff face (including side-seam ownership), and validate that face
     * before the next opener stage is allowed to continue.
     *
     * Returns AIRBORNE, WAIT, READY, or INVALID. This is called on Minecraft's
     * main thread so all support and replaceability queries observe one world tick.
     */
    public static synchronized String openingTakeoffHandoff(Object minecraft,Object player,
                                                              float laneYaw,double flatTarget) {
        if(minecraft==null||player==null||!finite(laneYaw)||!finite((float)flatTarget))
            return "INVALID";
        try {
            Object world=worldOf(minecraft);
            if(world==null)return "INVALID";
            Object onGround=readField(player,new String[]{"onGround","field_70122_E"});
            if(!Boolean.TRUE.equals(onGround))return "AIRBORNE";

            double x=component(player,new String[]{"posX","field_70165_t"});
            double y=component(player,new String[]{"posY","field_70163_u"});
            double z=component(player,new String[]{"posZ","field_70161_v"});
            double width=component(player,new String[]{"width","field_70130_N"});
            BridgeAimPlanner.Vec3 velocity=entityVelocity(player);
            Object raw=readField(player,new String[]{"boundingBox","field_70121_D"});
            if(raw==null)raw=invokeNoArgs(player,new String[]{"getEntityBoundingBox","func_174813_aQ"});
            if(raw==null)return "INVALID";
            OpeningLedgePlanner.Aabb bounds=new OpeningLedgePlanner.Aabb(
                    component(raw,new String[]{"minX","field_72340_a"}),
                    component(raw,new String[]{"minY","field_72338_b"}),
                    component(raw,new String[]{"minZ","field_72339_c"}),
                    component(raw,new String[]{"maxX","field_72336_d"}),
                    component(raw,new String[]{"maxY","field_72337_e"}),
                    component(raw,new String[]{"maxZ","field_72334_f"}));
            OpeningLedgePlanner.Block footing=currentFooting(world,player);
            if(footing==null)return "INVALID";
            BridgeAimPlanner.Face footingFace=new BridgeAimPlanner.Face(
                    footing.x,footing.y,footing.z,0,0,1);
            boolean footingPartial=!isFullCube(world,footingFace);
            OpeningLedgePlanner.Surface surface=new OpeningLedgePlanner.Surface(footing,y);
            OpeningLedgePlanner.SurfaceProbe probe=new OpeningLedgePlanner.SurfaceProbe() {
                @Override public OpeningLedgePlanner.Surface supportAt(
                        OpeningLedgePlanner.Vec3 point,OpeningLedgePlanner.Surface previous,double maxStep) {
                    try { return openingSupportAt(world,player,point,previous,maxStep); }
                    catch(Throwable ignored) { return null; }
                }
                @Override public boolean faceOpen(OpeningLedgePlanner.Block block,int outX,int outZ) {
                    try { return isReplaceable(world,player,block.x+outX,block.y,block.z+outZ); }
                    catch(Throwable ignored) { return false; }
                }
            };

            // Match SprintBridge's rear-footprint probe exactly, including the
            // partial-block half-step offsets.
            boolean halfStep=y<footing.y+.99;
            double rearOffset=-width*.49;
            if(footingPartial)rearOffset=halfStep?-.01:.18;
            double yawRadians=Math.toRadians(component(player,new String[]{"rotationYaw","field_70177_z"}));
            OpeningLedgePlanner.Vec3 rear=new OpeningLedgePlanner.Vec3(
                    x-Math.sin(yawRadians)*rearOffset,y,
                    z+Math.cos(yawRadians)*rearOffset);
            boolean setupReady=false;
            if(launchFace!=null&&horizontal(launchFace)
                    &&footing.x==launchFace.x&&footing.y==launchFace.y&&footing.z==launchFace.z) {
                setupReady=OpeningLedgePlanner.readyOnLanding(
                        new OpeningLedgePlanner.Vec3(x,y,z),
                        new OpeningLedgePlanner.Block(launchFace.x,launchFace.y,launchFace.z),
                        launchFace.sx,launchFace.sz,!isFullCube(world,launchFace),y);
            }
            if(!openingShortSlabSetup&&!setupReady
                    &&OpeningLedgePlanner.runwayContinues(surface,rear,laneYaw,probe))
                return "WAIT";

            // A null planned runway is meaningful: SprintBridge passes null
            // when it did not elect to follow the preview lane. Do not promote
            // a crosshair fallback into a fake runway-end constraint.
            OpeningLedgePlanner.Runway runwayEnd=plannedOpeningRunway;
            boolean runwayPartial=runwayEnd!=null&&!isFullCube(world,new BridgeAimPlanner.Face(
                    runwayEnd.ledge.x,runwayEnd.ledge.y,runwayEnd.ledge.z,
                    runwayEnd.outwardX,0,runwayEnd.outwardZ));
            boolean sprinting=Boolean.TRUE.equals(invokeNoArgs(player,new String[]{"isSprinting","func_70051_ag"}));
            OpeningLedgePlanner.PlayerState state=new OpeningLedgePlanner.PlayerState(
                    new OpeningLedgePlanner.Vec3(x,y,z),
                    new OpeningLedgePlanner.Vec3(velocity.x,velocity.y,velocity.z),
                    bounds,(float)component(player,new String[]{"rotationYaw","field_70177_z"}),
                    width,.6,movementSpeed(player),jumpBoost(player),sprinting);
            OpeningLedgePlanner.Runway actual=OpeningLedgePlanner.atTakeoff(
                    footing,state,runwayEnd,footingPartial,runwayPartial,probe);
            if(actual==null)return "INVALID";

            launchFace=new BridgeAimPlanner.Face(actual.ledge.x,actual.ledge.y,actual.ledge.z,
                    actual.outwardX,0,actual.outwardZ);
            plannedOpeningRunway=actual;
            openingShortSlabSetup=false;
            if(!openingCanApproach(minecraft,player,laneYaw))return "INVALID";
            return "READY";
        } catch(Throwable ignored) {
            return "INVALID";
        }
    }

    private static BridgeAimPlanner.Vec3 lookVector(float pitch,float yaw,double reach) {
        double p=Math.toRadians(pitch),y=Math.toRadians(yaw);
        double cp=Math.cos(p);
        return new BridgeAimPlanner.Vec3(-Math.sin(y)*cp*reach,-Math.sin(p)*reach,
                Math.cos(y)*cp*reach);
    }

    private static List<OpeningLedgePlanner.LocalBox> collisionShape(Object world, Object player,
                                                                       BridgeAimPlanner.Face ledge) throws Exception {
        List<OpeningLedgePlanner.LocalBox> result = new ArrayList<OpeningLedgePlanner.LocalBox>();
        Object rawPlayerBox = readField(player, new String[]{"boundingBox", "field_70121_D"});
        if (rawPlayerBox == null) rawPlayerBox = invokeNoArgs(player, new String[]{"getEntityBoundingBox", "func_174813_aQ"});
        if (rawPlayerBox == null) return result;
        Class<?> posType = findBlockPosType(world);
        Object pos = makeBlockPos(posType, ledge.x, ledge.y, ledge.z);
        Object state = invokeOneArg(world, pos, new String[]{"getBlockState", "func_180495_p", "p"});
        if (state == null) return result;
        Object block = invokeNoArgs(state, new String[]{"getBlock", "func_177230_c", "c"});
        if (block == null) return result;
        Class<?> aabbType = rawPlayerBox.getClass();
        Object mask = makeAabb(aabbType, ledge.x - .01, ledge.y - .01, ledge.z - .01,
                ledge.x + 1.01, ledge.y + 1.01, ledge.z + 1.01);
        List<Object> boxes = new ArrayList<Object>();
        boolean queried = false;
        for (Class<?> c = block.getClass(); c != null && !queried; c = c.getSuperclass()) {
            for (Method method : c.getDeclaredMethods()) {
                Class<?>[] p = method.getParameterTypes();
                if (p.length != 6 || !p[0].isInstance(world) || !p[1].isInstance(pos)
                        || !p[2].isInstance(state) || !p[3].isInstance(mask)
                        || !List.class.isAssignableFrom(p[4])
                        || !(p[5].isInstance(player) || p[5] == Object.class)) continue;
                try {
                    method.setAccessible(true);
                    method.invoke(block, world, pos, state, mask, boxes, null);
                    queried = true;
                    break;
                } catch (Throwable ignored) { }
            }
        }
        if (!queried) return result;
        for (Object box : boxes) {
            double minX = component(box, new String[]{"minX", "field_72340_a"}) - ledge.x;
            double minY = component(box, new String[]{"minY", "field_72338_b"}) - ledge.y;
            double minZ = component(box, new String[]{"minZ", "field_72339_c"}) - ledge.z;
            double maxX = component(box, new String[]{"maxX", "field_72336_d"}) - ledge.x;
            double maxY = component(box, new String[]{"maxY", "field_72337_e"}) - ledge.y;
            double maxZ = component(box, new String[]{"maxZ", "field_72334_f"}) - ledge.z;
            result.add(new OpeningLedgePlanner.LocalBox(minX, minY, minZ, maxX, maxY, maxZ));
        }
        return result;
    }

    private static Object worldOf(Object minecraft) {
        try { return readField(minecraft, new String[]{"theWorld", "field_71441_e"}); }
        catch (Throwable ignored) { return null; }
    }

    /**
     * Runtime port of OpeningLedge.upcoming()/supportAt(): finds the current
     * collision footing, follows the real collision surfaces every quarter block,
     * and returns the last supported runway block and exposed face.
     */
    private static OpeningLedgePlanner.Runway upcomingOpening(final Object world,
                                                               final Object player,
                                                               float approachYaw) {
        if (world == null || player == null || !finite(approachYaw)) return null;
        try {
            final OpeningLedgePlanner.Block footing = currentFooting(world, player);
            if (footing == null) return null;
            final double feetY = component(player, new String[]{"posY", "field_70163_u"});
            OpeningLedgePlanner.SurfaceProbe probe = new OpeningLedgePlanner.SurfaceProbe() {
                @Override public OpeningLedgePlanner.Surface supportAt(OpeningLedgePlanner.Vec3 point,
                        OpeningLedgePlanner.Surface previous, double maxStep) {
                    try { return openingSupportAt(world, player, point, previous, maxStep); }
                    catch (Throwable ignored) { return null; }
                }
                @Override public boolean faceOpen(OpeningLedgePlanner.Block block,int outX,int outZ) {
                    try { return isReplaceable(world, player, block.x+outX, block.y, block.z+outZ); }
                    catch (Throwable ignored) { return false; }
                }
            };
            return OpeningLedgePlanner.upcoming(
                    new OpeningLedgePlanner.Vec3(
                            component(player,new String[]{"posX","field_70165_t"}), feetY,
                            component(player,new String[]{"posZ","field_70161_v"})),
                    footing, approachYaw, probe);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static OpeningLedgePlanner.Block currentFooting(Object world,Object player) throws Exception {
        double px=component(player,new String[]{"posX","field_70165_t"});
        double py=component(player,new String[]{"posY","field_70163_u"});
        double pz=component(player,new String[]{"posZ","field_70161_v"});
        Object ground=readField(player,new String[]{"onGround","field_70122_E"});
        if(!(ground instanceof Boolean)||!((Boolean)ground).booleanValue())
            return launchBase(world,player,floor(px),floor(py-.001),floor(pz));
        Object raw=readField(player,new String[]{"boundingBox","field_70121_D"});
        if(raw==null)raw=invokeNoArgs(player,new String[]{"getEntityBoundingBox","func_174813_aQ"});
        if(raw==null)return launchBase(world,player,floor(px),floor(py-.001),floor(pz));
        double minX=component(raw,new String[]{"minX","field_72340_a"});
        double minY=component(raw,new String[]{"minY","field_72338_b"});
        double minZ=component(raw,new String[]{"minZ","field_72339_c"});
        double maxX=component(raw,new String[]{"maxX","field_72336_d"});
        double maxZ=component(raw,new String[]{"maxZ","field_72334_f"});
        OpeningLedgePlanner.Block support=findSupport(world,player,minX,minY,minZ,maxX,maxZ,px,py,pz);
        if(support!=null)return launchBase(world,player,support.x,support.y,support.z);
        double prevX=component(player,new String[]{"prevPosX","field_70169_q"});
        double prevZ=component(player,new String[]{"prevPosZ","field_70166_s"});
        support=findSupport(world,player,minX+prevX-px,minY,minZ+prevZ-pz,
                maxX+prevX-px,maxZ+prevZ-pz,px,py,pz);
        if(support!=null)return launchBase(world,player,support.x,support.y,support.z);
        return launchBase(world,player,floor(px),floor(py-.001),floor(pz));
    }

    private static OpeningLedgePlanner.Block findSupport(Object world,Object player,
            double minX,double minY,double minZ,double maxX,double maxZ,
            double playerX,double playerY,double playerZ) throws Exception {
        int x0=floor(minX),x1=floor(maxX),z0=floor(minZ),z1=floor(maxZ);
        int y=floor(minY-.001);
        double bestDistance=Double.POSITIVE_INFINITY;
        OpeningLedgePlanner.Block best=null;
        for(int x=x0;x<=x1;x++)for(int z=z0;z<=z1;z++) {
            List<OpeningLedgePlanner.LocalBox> shape=collisionShape(world,player,
                    new BridgeAimPlanner.Face(x,y,z,0,0,1));
            for(OpeningLedgePlanner.LocalBox box:shape) {
                if(Math.abs(y+box.maxY-minY)>.001)continue;
                double wx0=x+box.minX,wx1=x+box.maxX,wz0=z+box.minZ,wz1=z+box.maxZ;
                if(maxX<=wx0||minX>=wx1||maxZ<=wz0||minZ>=wz1)continue;
                double dx=x+.5-playerX,dz=z+.5-playerZ,distance=dx*dx+dz*dz;
                if(distance<bestDistance) {
                    bestDistance=distance;
                    best=new OpeningLedgePlanner.Block(x,y,z);
                }
            }
        }
        return best;
    }

    private static OpeningLedgePlanner.Block launchBase(Object world,Object player,int x,int y,int z) throws Exception {
        return isCarpet(world,player,x,y,z)
                ?new OpeningLedgePlanner.Block(x,y-1,z):new OpeningLedgePlanner.Block(x,y,z);
    }

    private static OpeningLedgePlanner.Surface openingSupportAt(Object world,Object player,
            OpeningLedgePlanner.Vec3 sample,OpeningLedgePlanner.Surface from,double maxDrop) throws Exception {
        int cellX=floor(sample.x),cellY=from.block.y,cellZ=floor(sample.z);
        OpeningLedgePlanner.Surface best=null;
        Object rawPlayerBox=readField(player,new String[]{"boundingBox","field_70121_D"});
        if(rawPlayerBox==null)rawPlayerBox=invokeNoArgs(player,new String[]{"getEntityBoundingBox","func_174813_aQ"});
        if(rawPlayerBox==null)return null;
        Class<?> aabbType=rawPlayerBox.getClass();
        double playerHeight=component(player,new String[]{"height","field_70131_O"});
        if(!(playerHeight>0&&playerHeight<5))playerHeight=1.8;
        for(int dy=-1;dy<=1;dy++) {
            int x=cellX,y=cellY+dy,z=cellZ;
            List<OpeningLedgePlanner.LocalBox> shape=collisionShape(world,player,
                    new BridgeAimPlanner.Face(x,y,z,0,0,1));
            for(OpeningLedgePlanner.LocalBox box:shape) {
                double top=y+box.maxY,localX=sample.x-x,localZ=sample.z-z;
                if(localX<box.minX||localX>box.maxX||localZ<box.minZ||localZ>box.maxZ
                        ||top>from.height+.601||top<from.height-maxDrop
                        ||best!=null&&top<=best.height)continue;
                double px=x+clamp(localX,box.minX+.002,box.maxX-.002);
                double pz=z+clamp(localZ,box.minZ+.002,box.maxZ-.002);
                Object headroom=makeAabb(aabbType,px-.001,top+.001,pz-.001,
                        px+.001,top+playerHeight,pz+.001);
                if(!collisionList(world,player,headroom).isEmpty())continue;
                int baseY=isCarpet(world,player,x,y,z)?y-1:y;
                best=new OpeningLedgePlanner.Surface(new OpeningLedgePlanner.Block(x,baseY,z),top);
            }
        }
        return best;
    }

    private static List<?> collisionList(Object world,Object player,Object box) throws Exception {
        for(Class<?> c=world.getClass();c!=null;c=c.getSuperclass()) {
            for(Method method:c.getDeclaredMethods()) {
                Class<?>[] p=method.getParameterTypes();
                if(p.length!=2||!p[0].isInstance(player)||!p[1].isInstance(box)
                        ||!List.class.isAssignableFrom(method.getReturnType()))continue;
                if(!(method.getName().equals("getCollidingBoundingBoxes")
                        ||method.getName().equals("func_72945_a")))continue;
                method.setAccessible(true);
                Object result=method.invoke(world,player,box);
                if(result instanceof List)return (List<?>)result;
            }
        }
        throw new NoSuchMethodException("World.getCollidingBoundingBoxes");
    }

    private static boolean isCarpet(Object world,Object player,int x,int y,int z) throws Exception {
        Class<?> type=findBlockPosType(world);
        Object pos=makeBlockPos(type,x,y,z);
        Object state=invokeOneArg(world,pos,new String[]{"getBlockState","func_180495_p","p"});
        Object block=invokeNoArgs(state,new String[]{"getBlock","func_177230_c","c"});
        return block!=null&&(block.getClass().getSimpleName().contains("Carpet")
                ||block.getClass().getName().contains("BlockCarpet"));
    }

    private static boolean isReplaceable(Object world,Object player,int x,int y,int z) throws Exception {
        Class<?> type=findBlockPosType(world);
        Object pos=makeBlockPos(type,x,y,z);
        Object state=invokeOneArg(world,pos,new String[]{"getBlockState","func_180495_p","p"});
        Object block=invokeNoArgs(state,new String[]{"getBlock","func_177230_c","c"});
        if(block==null)return false;
        for(Class<?> c=block.getClass();c!=null;c=c.getSuperclass()) {
            for(Method method:c.getDeclaredMethods()) {
                Class<?>[] p=method.getParameterTypes();
                if(p.length==2&&p[0].isInstance(world)&&p[1].isInstance(pos)
                        &&method.getReturnType()==boolean.class
                        &&(method.getName().equals("isReplaceable")
                            ||method.getName().equals("func_176200_f")
                            ||method.getName().equals("func_149688_o"))) {
                    method.setAccessible(true);
                    Object value=method.invoke(block,world,pos);
                    return Boolean.TRUE.equals(value);
                }
            }
        }
        return false;
    }

    private static int floor(double value) {
        int i=(int)value;
        return value<i?i-1:i;
    }
    private static double clamp(double value,double low,double high) {
        return Math.max(low,Math.min(high,value));
    }

    private static Class<?> findBlockPosType(Object world) throws Exception {
        for (Class<?> c = world.getClass(); c != null; c = c.getSuperclass()) {
            for (Method method : c.getDeclaredMethods()) {
                Class<?>[] p = method.getParameterTypes();
                if (p.length == 1 && hasIntTripleConstructor(p[0])
                        && !method.getReturnType().isPrimitive()
                        && (method.getName().equals("getBlockState") || method.getName().equals("func_180495_p")
                            || method.getName().equals("p"))) return p[0];
            }
        }
        throw new NoSuchMethodException("BlockPos parameter type");
    }

    private static boolean hasIntTripleConstructor(Class<?> type) {
        for (Constructor<?> ctor : type.getDeclaredConstructors()) {
            Class<?>[] p = ctor.getParameterTypes();
            if (p.length == 3 && p[0] == int.class && p[1] == int.class && p[2] == int.class) return true;
        }
        return false;
    }

    private static Object makeBlockPos(Class<?> type, int x, int y, int z) throws Exception {
        for (Constructor<?> ctor : type.getDeclaredConstructors()) {
            Class<?>[] p = ctor.getParameterTypes();
            if (p.length == 3 && p[0] == int.class && p[1] == int.class && p[2] == int.class) {
                ctor.setAccessible(true);
                return ctor.newInstance(x, y, z);
            }
        }
        throw new NoSuchMethodException("BlockPos(int,int,int)");
    }

    private static Object makeAabb(Class<?> type, double minX, double minY, double minZ,
                                   double maxX, double maxY, double maxZ) throws Exception {
        for (Constructor<?> ctor : type.getDeclaredConstructors()) {
            Class<?>[] p = ctor.getParameterTypes();
            if (p.length == 6 && isNumber(p[0]) && isNumber(p[1]) && isNumber(p[2])
                    && isNumber(p[3]) && isNumber(p[4]) && isNumber(p[5])) {
                ctor.setAccessible(true);
                return ctor.newInstance(minX, minY, minZ, maxX, maxY, maxZ);
            }
        }
        throw new NoSuchMethodException("AxisAlignedBB(double x6)");
    }

    private static Object invokeOneArg(Object owner, Object argument, String[] names) throws Exception {
        if (owner == null || argument == null) return null;
        for (String name : names) {
            for (Class<?> c = owner.getClass(); c != null; c = c.getSuperclass()) {
                for (Method method : c.getDeclaredMethods()) {
                    if (!method.getName().equals(name) || method.getParameterTypes().length != 1
                            || !method.getParameterTypes()[0].isInstance(argument)) continue;
                    method.setAccessible(true);
                    try { return method.invoke(owner, argument); } catch (Throwable ignored) { }
                }
            }
        }
        return null;
    }

    private static boolean canPlaceOpening(Object world, Object player,
                                           OpeningLedgePlanner.Hit hit, Object rawHit,
                                           boolean live, double reach) throws Exception {
        Object stack = invokeNoArgs(player, new String[]{"getHeldItem", "func_70694_bm"});
        Object item = invokeNoArgs(stack, new String[]{"getItem", "func_77973_b"});
        if (item == null || rawHit == null) return false;
        Object clickedPos = invokeNoArgs(rawHit, new String[]{"getBlockPos", "func_178782_a"});
        if (clickedPos == null) clickedPos = readField(rawHit, new String[]{"blockPos", "field_178783_e"});
        Object side = readField(rawHit, new String[]{"sideHit", "field_178784_b"});
        if (clickedPos == null || side == null) return false;
        int bx=(int)component(clickedPos,new String[]{"getX","func_177958_n","x"});
        int by=(int)component(clickedPos,new String[]{"getY","func_177956_o","y"});
        int bz=(int)component(clickedPos,new String[]{"getZ","func_177952_p","z"});
        Object state = invokeOneArg(world, clickedPos, new String[]{"getBlockState","func_180495_p","p"});
        Object block = invokeNoArgs(state, new String[]{"getBlock","func_177230_c","c"});
        boolean replaceable = false;
        if (block != null) {
            for (Class<?> c=block.getClass(); c!=null; c=c.getSuperclass()) {
                for (Method method:c.getDeclaredMethods()) {
                    Class<?>[] p=method.getParameterTypes();
                    if(p.length==2 && p[0].isInstance(world) && p[1].isInstance(clickedPos)
                            && (method.getName().equals("isReplaceable") || method.getName().equals("func_176200_f") || method.getName().equals("func_149688_o")
                                || method.getName().equals("a"))) {
                        try {method.setAccessible(true);Object value=method.invoke(block,world,clickedPos);
                            if(value instanceof Boolean)replaceable=((Boolean)value).booleanValue();}catch(Throwable ignored){}
                    }
                }
            }
        }
        int sideX=sideOffset(side,"X"),sideY=sideOffset(side,"Y"),sideZ=sideOffset(side,"Z");
        int destX=bx+(replaceable?0:sideX),destY=by+(replaceable?0:sideY),destZ=bz+(replaceable?0:sideZ);
        if(destX!=launchFace.destinationX()||destY!=launchFace.destinationY()||destZ!=launchFace.destinationZ())return false;
        if(!live) {
            Object rawBox=readField(player,new String[]{"boundingBox","field_70121_D"});
            if(rawBox!=null) {
                double minX=component(rawBox,new String[]{"minX","field_72340_a"});
                double minY=component(rawBox,new String[]{"minY","field_72338_b"});
                double minZ=component(rawBox,new String[]{"minZ","field_72339_c"});
                double maxX=component(rawBox,new String[]{"maxX","field_72336_d"});
                double maxY=component(rawBox,new String[]{"maxY","field_72337_e"});
                double maxZ=component(rawBox,new String[]{"maxZ","field_72334_f"});
                if(maxX>destX&&minX<destX+1&&maxY>destY&&minY<destY+1&&maxZ>destZ&&minZ<destZ+1)return true;
            }
        }
        for(Class<?> c=item.getClass();c!=null;c=c.getSuperclass()) {
            for(Method method:c.getDeclaredMethods()) {
                Class<?>[] p=method.getParameterTypes();
                if(p.length==5 && p[0].isInstance(world)&&p[1].isInstance(clickedPos)
                        && p[2].isInstance(side)&&p[3].isInstance(player)&&p[4].isInstance(stack)
                        && method.getReturnType()==boolean.class) {
                    try {method.setAccessible(true);Object value=method.invoke(item,world,clickedPos,side,player,stack);
                        if(value instanceof Boolean)return ((Boolean)value).booleanValue();}catch(Throwable ignored){}
                }
            }
        }
        return false;
    }

    /** Apply the original OpeningLedge lateral-drift correction to the in-game camera yaw. */
    /**
     * Connects OpeningLedge.landingSight() to the path's source SpeedPitch arc.
     * It arms once on the first airborne frame, using live 1.8.9 collision shapes.
     */
    private static float openingGroundPitch(Object minecraft,Object player,float currentPitch,
                                             CameraPathPlan pathPlan,long sample) {
        if(pathPlan==null||player==null||!pathPlan.isOpeningMode())return currentPitch;
        if(!pathPlan.openingGroundLookArmed()&&launchFace!=null&&horizontal(launchFace)) {
            try {
                Object grounded=readField(player,new String[]{"onGround","field_70122_E"});
                if(Boolean.FALSE.equals(grounded)) {
                    Object world=worldOf(minecraft);
                    double x=component(player,new String[]{"posX","field_70165_t"});
                    double y=component(player,new String[]{"posY","field_70163_u"});
                    double z=component(player,new String[]{"posZ","field_70161_v"});
                    Object raw=readField(player,new String[]{"boundingBox","field_70121_D"});
                    if(raw==null)raw=invokeNoArgs(player,new String[]{"getEntityBoundingBox","func_174813_aQ"});
                    if(world!=null&&raw!=null) {
                        OpeningLedgePlanner.Aabb bounds=new OpeningLedgePlanner.Aabb(
                                component(raw,new String[]{"minX","field_72340_a"}),
                                component(raw,new String[]{"minY","field_72338_b"}),
                                component(raw,new String[]{"minZ","field_72339_c"}),
                                component(raw,new String[]{"maxX","field_72336_d"}),
                                component(raw,new String[]{"maxY","field_72337_e"}),
                                component(raw,new String[]{"maxZ","field_72334_f"}));
                        BridgeAimPlanner.Vec3 velocity=entityVelocity(player);
                        boolean sprinting=Boolean.TRUE.equals(invokeNoArgs(player,new String[]{"isSprinting","func_70051_ag"}));
                        OpeningLedgePlanner.PlayerState state=new OpeningLedgePlanner.PlayerState(
                                new OpeningLedgePlanner.Vec3(x,y,z),
                                new OpeningLedgePlanner.Vec3(velocity.x,velocity.y,velocity.z),
                                bounds,(float)component(player,new String[]{"rotationYaw","field_70177_z"}),
                                component(player,new String[]{"width","field_70130_N"}),.6,.1,0,sprinting);
                        double runwayY=launchFace.y+(bottomSlab(world,launchFace)?.5:1.0)
                                +(carpetAbove(world,launchFace)?1.0/16.0:0.0);
                        double eyeHeight=1.62;
                        try { eyeHeight=vector(playerEye(player)).y-y; } catch(Throwable ignored) { }
                        final Object collisionWorld=world;
                        final Object collisionPlayer=player;
                        OpeningLedgePlanner.LandingSight sight=OpeningLedgePlanner.landingSight(
                                state,(float)component(player,new String[]{"rotationYaw","field_70177_z"}),
                                pathPlan.openingLookAhead(),runwayY,eyeHeight,
                                new OpeningLedgePlanner.CollisionProbe() {
                                    @Override public OpeningLedgePlanner.Vec3 adjust(
                                            OpeningLedgePlanner.Aabb body,OpeningLedgePlanner.Vec3 requested) {
                                        try { return clipMovement(collisionWorld,collisionPlayer,body,requested); }
                                        catch(Throwable ignored) { return null; }
                                    }
                                },
                                new OpeningLedgePlanner.SurfaceProbe() {
                                    @Override public OpeningLedgePlanner.Surface supportAt(
                                            OpeningLedgePlanner.Vec3 point,OpeningLedgePlanner.Surface previous,
                                            double maxStep) {
                                        try { return openingSupportAt(collisionWorld,collisionPlayer,point,previous,maxStep); }
                                        catch(Throwable ignored) { return null; }
                                    }
                                });
                        if(sight!=null)
                            pathPlan.beginOpeningLookDown(sample,sight.ticks,currentPitch,sight.pitch,
                                    pathPlan.openingLookAhead());
                    }
                }
            } catch(Throwable ignored) { }
        }
        return pathPlan.openingGroundPitchAt(sample,currentPitch);
    }

    /** Live port of OpeningLedge.setupAirInput() for a short bottom-slab setup jump. */
    public static synchronized int openingSetupAirInput(Object player) {
        if (player == null || launchFace == null || !horizontal(launchFace)) return 2;
        try {
            Object grounded=readField(player,new String[]{"onGround","field_70122_E"});
            if(Boolean.TRUE.equals(grounded))return 2;
            double x=component(player,new String[]{"posX","field_70165_t"});
            double y=component(player,new String[]{"posY","field_70163_u"});
            double z=component(player,new String[]{"posZ","field_70161_v"});
            double vy=component(player,new String[]{"motionY","field_70181_x"});
            double width=component(player,new String[]{"width","field_70130_N"});
            BridgeAimPlanner.Vec3 velocity=entityVelocity(player);
            BridgeAimPlanner.Vec3 along=new BridgeAimPlanner.Vec3(launchFace.sx,0,launchFace.sz);
            double distance=new BridgeAimPlanner.Vec3(launchFace.x+.5,0,launchFace.z+.5)
                    .subtract(new BridgeAimPlanner.Vec3(x,0,z)).dot(along)+.5;
            return OpeningLedgePlanner.setupAirInput(distance,y,vy,
                    velocity.dot(along),width,launchFace.y);
        } catch (Throwable ignored) { return 0; }
    }

    /**
     * Return 2 while the opener is still ascending; once descending, select
     * the source OpeningLedge first air-input for the target flat landing.
     */
    public static synchronized int openingDescendingInput(Object player,double flatTarget) {
        if(player==null||launchFace==null||!horizontal(launchFace))return 2;
        try {
            double feetY=component(player,new String[]{"posY","field_70163_u"});
            double motionY=component(player,new String[]{"motionY","field_70181_x"});
            if(motionY>=0)return 2;
            BridgeAimPlanner.Vec3 velocity=entityVelocity(player);
            double height=feetY,rise=motionY;int ticks=0;
            do {height+=rise;rise=(rise-.08)*.98;ticks++;}
            while(ticks<40&&height>launchFace.y+1.0);
            if(ticks<2)return 1;
            double x=component(player,new String[]{"posX","field_70165_t"});
            double z=component(player,new String[]{"posZ","field_70161_v"});
            double width=component(player,new String[]{"width","field_70130_N"});
            BridgeAimPlanner.Vec3 along=new BridgeAimPlanner.Vec3(launchFace.sx,0,launchFace.sz);
            double edge=new BridgeAimPlanner.Vec3(x-(launchFace.x+.5),0,z-(launchFace.z+.5))
                    .dot(along)-.5;
            boolean sprinting=Boolean.TRUE.equals(invokeNoArgs(player,new String[]{"isSprinting","func_70051_ag"}));
            return OpeningLedgePlanner.descendingInput(ticks,edge,velocity.dot(along),
                    flatTarget,width*.5-.005,sprinting);
        } catch(Throwable ignored) { return 2; }
    }

    /** Full world-backed OpeningLedge.shouldJumpNow() query. */
    public static synchronized boolean openingShouldJumpNow(Object minecraft,Object player,
                                                              float approachYaw,double flatTarget) {
        if(minecraft==null||player==null||launchFace==null||!horizontal(launchFace)
                ||!finite(approachYaw)||!finite((float)flatTarget))return true;
        try {
            final Object world=worldOf(minecraft);
            if(world==null)return true;
            double x=component(player,new String[]{"posX","field_70165_t"});
            double y=component(player,new String[]{"posY","field_70163_u"});
            double z=component(player,new String[]{"posZ","field_70161_v"});
            double width=component(player,new String[]{"width","field_70130_N"});
            BridgeAimPlanner.Vec3 velocity=entityVelocity(player);
            Object raw=readField(player,new String[]{"boundingBox","field_70121_D"});
            if(raw==null)raw=invokeNoArgs(player,new String[]{"getEntityBoundingBox","func_174813_aQ"});
            if(raw==null)return true;
            OpeningLedgePlanner.Aabb bounds=new OpeningLedgePlanner.Aabb(
                    component(raw,new String[]{"minX","field_72340_a"}),
                    component(raw,new String[]{"minY","field_72338_b"}),
                    component(raw,new String[]{"minZ","field_72339_c"}),
                    component(raw,new String[]{"maxX","field_72336_d"}),
                    component(raw,new String[]{"maxY","field_72337_e"}),
                    component(raw,new String[]{"maxZ","field_72334_f"}));
            boolean sprinting=Boolean.TRUE.equals(invokeNoArgs(player,new String[]{"isSprinting","func_70051_ag"}));
            float friction=.6f;
            try {
                Object floorPos=makeBlockPos(findBlockPosType(world),floor(x),floor(y-.001),floor(z));
                Object floorState=invokeOneArg(world,floorPos,new String[]{"getBlockState","func_180495_p","p"});
                Object floorBlock=invokeNoArgs(floorState,new String[]{"getBlock","func_177230_c","c"});
                Object f=readField(floorBlock,new String[]{"slipperiness","field_149762_H"});
                if(f instanceof Number)friction=((Number)f).floatValue();
            } catch(Throwable ignored) { }
            double movementSpeed=movementSpeed(player);
            double jumpBoost=jumpBoost(player);
            boolean bottom=bottomSlab(world,launchFace);
            boolean partial=!isFullCube(world,launchFace);
            boolean carpet=carpetAbove(world,launchFace);
            OpeningLedgePlanner.PlayerState state=new OpeningLedgePlanner.PlayerState(
                    new OpeningLedgePlanner.Vec3(x,y,z),
                    new OpeningLedgePlanner.Vec3(velocity.x,velocity.y,velocity.z),bounds,
                    (float)component(player,new String[]{"rotationYaw","field_70177_z"}),
                    width,friction,movementSpeed,jumpBoost,sprinting);
            OpeningLedgePlanner.Runway runway=new OpeningLedgePlanner.Runway(
                    new OpeningLedgePlanner.Block(launchFace.x,launchFace.y,launchFace.z),launchFace.sx,launchFace.sz);
            return OpeningLedgePlanner.shouldJumpNow(state,runway,approachYaw,partial,bottom,carpet,
                    flatTarget,new OpeningLedgePlanner.CollisionProbe() {
                        @Override public OpeningLedgePlanner.Vec3 adjust(OpeningLedgePlanner.Aabb body,
                                                                          OpeningLedgePlanner.Vec3 requested) {
                            try { return clipMovement(world,player,body,requested); }
                            catch(Throwable ignored) { return null; }
                        }
                    });
        } catch(Throwable ignored) { return true; }
    }

    private static double movementSpeed(Object player) {
        try {
            ClassLoader loader=player.getClass().getClassLoader();
            Class<?> attributes=Class.forName("net.minecraft.entity.SharedMonsterAttributes",false,loader);
            Object key=readStaticField(attributes,new String[]{"movementSpeed","field_111263_d"});
            Object attr=null;
            for(Class<?> c=player.getClass();c!=null&&attr==null;c=c.getSuperclass()) {
                for(Method m:c.getDeclaredMethods()) {
                    if(m.getParameterTypes().length==1&&(m.getName().equals("getEntityAttribute") || m.getName().equals("func_110148_a"))) {
                        m.setAccessible(true);attr=m.invoke(player,key);if(attr!=null)break;
                    }
                }
            }
            Object v=invokeNoArgs(attr,new String[]{"getAttributeValue","func_111126_e"});
            if(v instanceof Number)return ((Number)v).doubleValue();
        } catch(Throwable ignored) { }
        return .1;
    }

    private static double jumpBoost(Object player) {
        try {
            ClassLoader loader=player.getClass().getClassLoader();
            Class<?> potionClass=Class.forName("net.minecraft.potion.Potion",false,loader);
            Object potion=readStaticField(potionClass,new String[]{"jump","field_76430_j"});
            Object active=invokeOneArg(player,potion,new String[]{"isPotionActive","func_70644_a"});
            if(!Boolean.TRUE.equals(active))return 0;
            Object effect=invokeOneArg(player,potion,new String[]{"getActivePotionEffect","func_70660_b"});
            Object amp=invokeNoArgs(effect,new String[]{"getAmplifier","func_76458_c"});
            return amp instanceof Number?(((Number)amp).intValue()+1)*.1:0;
        } catch(Throwable ignored) { return 0; }
    }

    private static Object readStaticField(Class<?> type,String[] names) throws Exception {
        for(String name:names)for(Class<?> c=type;c!=null;c=c.getSuperclass()) {
            try {Field f=c.getDeclaredField(name);f.setAccessible(true);return f.get(null);}
            catch(NoSuchFieldException ignored) { }
        }
        return null;
    }

    private static boolean bottomSlab(Object world,BridgeAimPlanner.Face ledge) {
        try {
            Object pos=makeBlockPos(findBlockPosType(world),ledge.x,ledge.y,ledge.z);
            Object state=invokeOneArg(world,pos,new String[]{"getBlockState","func_180495_p","p"});
            Object block=invokeNoArgs(state,new String[]{"getBlock","func_177230_c","c"});
            if(block==null||!block.getClass().getSimpleName().contains("Slab"))return false;
            Object doubled=invokeNoArgs(block,new String[]{"isDouble","func_150003_a"});
            if(Boolean.TRUE.equals(doubled))return false;
            Object meta=invokeOneArg(block,state,new String[]{"getMetaFromState","func_176201_c"});
            return meta instanceof Number&&((((Number)meta).intValue()&8)==0);
        } catch(Throwable ignored) { return false; }
    }

    private static boolean isFullCube(Object world,BridgeAimPlanner.Face ledge) {
        try {
            Object pos=makeBlockPos(findBlockPosType(world),ledge.x,ledge.y,ledge.z);
            Object state=invokeOneArg(world,pos,new String[]{"getBlockState","func_180495_p","p"});
            Object block=invokeNoArgs(state,new String[]{"getBlock","func_177230_c","c"});
            Object full=invokeNoArgs(block,new String[]{"isFullCube","func_149686_d"});
            return !Boolean.FALSE.equals(full);
        } catch(Throwable ignored) { return true; }
    }

    private static boolean carpetAbove(Object world,BridgeAimPlanner.Face ledge) {
        try {
            Object pos=makeBlockPos(findBlockPosType(world),ledge.x,ledge.y+1,ledge.z);
            Object state=invokeOneArg(world,pos,new String[]{"getBlockState","func_180495_p","p"});
            Object block=invokeNoArgs(state,new String[]{"getBlock","func_177230_c","c"});
            return block!=null&&block.getClass().getSimpleName().contains("Carpet");
        } catch(Throwable ignored) { return false; }
    }

    private static OpeningLedgePlanner.Vec3 clipMovement(Object world,Object player,
            OpeningLedgePlanner.Aabb bounds,OpeningLedgePlanner.Vec3 v) throws Exception {
        Object rawPlayerBox=readField(player,new String[]{"boundingBox","field_70121_D"});
        if(rawPlayerBox==null)rawPlayerBox=invokeNoArgs(player,new String[]{"getEntityBoundingBox","func_174813_aQ"});
        if(rawPlayerBox==null)return null;
        Class<?> boxType=rawPlayerBox.getClass();
        Object moving=makeAabb(boxType,bounds.minX,bounds.minY,bounds.minZ,bounds.maxX,bounds.maxY,bounds.maxZ);
        Object swept=makeAabb(boxType,bounds.minX+Math.min(0,v.x),bounds.minY+Math.min(0,v.y),
                bounds.minZ+Math.min(0,v.z),bounds.maxX+Math.max(0,v.x),
                bounds.maxY+Math.max(0,v.y),bounds.maxZ+Math.max(0,v.z));
        List<?> obstacles=collisionList(world,player,swept);
        double dy=v.y;
        for(Object obstacle:obstacles)dy=axisOffset(obstacle,moving,dy,"Y");
        moving=offsetAabb(moving,0,dy,0);
        double dx=v.x;
        for(Object obstacle:obstacles)dx=axisOffset(obstacle,moving,dx,"X");
        moving=offsetAabb(moving,dx,0,0);
        double dz=v.z;
        for(Object obstacle:obstacles)dz=axisOffset(obstacle,moving,dz,"Z");
        return new OpeningLedgePlanner.Vec3(dx,dy,dz);
    }

    private static double axisOffset(Object obstacle,Object moving,double amount,String axis) throws Exception {
        String[] names="X".equals(axis)?new String[]{"calculateXOffset","func_72316_a"}
                :"Y".equals(axis)?new String[]{"calculateYOffset","func_72322_c"}
                :new String[]{"calculateZOffset","func_72318_b"};
        for(String name:names)for(Class<?> c=obstacle.getClass();c!=null;c=c.getSuperclass()) {
            try {
                Method m=c.getDeclaredMethod(name,moving.getClass(),double.class);
                m.setAccessible(true);Object v=m.invoke(obstacle,moving,amount);
                if(v instanceof Number)return ((Number)v).doubleValue();
            } catch(NoSuchMethodException ignored) { }
        }
        throw new NoSuchMethodException("AxisAlignedBB.calculate"+axis+"Offset");
    }

    private static Object offsetAabb(Object box,double x,double y,double z) throws Exception {
        for(Class<?> c=box.getClass();c!=null;c=c.getSuperclass()) {
            for(Method m:c.getDeclaredMethods()) {
                Class<?>[] p=m.getParameterTypes();
                if(p.length==3&&isNumber(p[0])&&isNumber(p[1])&&isNumber(p[2])
                        &&m.getReturnType()==box.getClass()
                        &&(m.getName().equals("offset")||m.getName().equals("func_72317_d"))) {
                    m.setAccessible(true);return m.invoke(box,x,y,z);
                }
            }
        }
        return makeAabb(box.getClass(),
                component(box,new String[]{"minX","field_72340_a"})+x,
                component(box,new String[]{"minY","field_72338_b"})+y,
                component(box,new String[]{"minZ","field_72339_c"})+z,
                component(box,new String[]{"maxX","field_72336_d"})+x,
                component(box,new String[]{"maxY","field_72337_e"})+y,
                component(box,new String[]{"maxZ","field_72334_f"})+z);
    }

    public static synchronized float adjustOpeningYaw(Object player, float laneYaw) {
        if (!finite(laneYaw)) return laneYaw;
        if (openingYawOffsetReady) return laneYaw + openingYawOffset;
        // Compatibility path for callers that did not provide the approach yaw
        // during SEGMENT setup. Cache once; never recalculate every render sample.
        if (player == null || launchFace == null) return laneYaw;
        try {
            double x=component(player,new String[]{"posX","field_70165_t"});
            double y=component(player,new String[]{"posY","field_70163_u"});
            double z=component(player,new String[]{"posZ","field_70161_v"});
            float currentYaw=(float)component(player,new String[]{"rotationYaw","field_70177_z"});
            BridgeAimPlanner.Vec3 velocity=entityVelocity(player);
            float corrected=OpeningLedgePlanner.approachYaw(
                    new OpeningLedgePlanner.Vec3(x,y,z),currentYaw,
                    new OpeningLedgePlanner.Vec3(velocity.x,velocity.y,velocity.z),
                    launchFace.x,launchFace.z,laneYaw,launchFace.sx,launchFace.sz);
            openingYawOffset=corrected-laneYaw;
            openingYawOffsetReady=true;
            return corrected;
        } catch(Throwable ignored) { return laneYaw; }
    }

    /** Current optimized movement schedule for the Python key controller. */
    public static synchronized long[] classicMotionPlan() {
        if (cachedClassicSearch == null) return null;
        return new long[]{cachedClassicSearch.earlyCoast,cachedClassicSearch.coastDelay,
                cachedClassicSearch.lateCoast,cachedClassicSearch.brake,
                cachedClassicSearch.look.capLast?1:0,cachedClassicSearch.landingTicks,
                cachedClassicSearch.strafeSign,cachedPlanFrameSample,cachedClassicSearch.entryWaitTicks};
    }

    private static SpeedFinishPlanner.Trajectory captureTrajectory(Object player, float movementYaw,
                                                                     float incomingPitch, double reach,
                                                                     BridgeAimPlanner.Face ledge,
                                                                     float sightFraction, float preferredDip,
                                                                     int coastTicks, int coastDelay, int lateCoast,
                                                                     int brakeTicks, int strafeSign,
                                                                     CameraPathPlan pathPlan, long pathSample,
                                                                     int waitTicks, boolean recoveringFromFour) {
        if (player == null || ledge == null || !horizontal(ledge)) return null;
        try {
            Object rawBox = invokeNoArgs(player, new String[]{"getEntityBoundingBox", "func_174813_aQ"});
            if (rawBox == null) rawBox = readField(player, new String[]{"boundingBox", "field_70121_D"});
            if (rawBox == null) return null;
            SpeedFinishPlanner.Aabb body = new SpeedFinishPlanner.Aabb(
                    component(rawBox, new String[]{"minX", "field_72340_a"}), component(rawBox, new String[]{"minY", "field_72338_b"}),
                    component(rawBox, new String[]{"minZ", "field_72339_c"}), component(rawBox, new String[]{"maxX", "field_72336_d"}),
                    component(rawBox, new String[]{"maxY", "field_72337_e"}), component(rawBox, new String[]{"maxZ", "field_72334_f"}));
            Object rawEye = playerEye(player);
            if (rawEye == null) return null;
            BridgeAimPlanner.Vec3 eye = vector(rawEye);
            BridgeAimPlanner.Vec3 velocity = entityVelocity(player);
            BridgeAimPlanner.Vec3 heading = new BridgeAimPlanner.Vec3(
                    -Math.sin(Math.toRadians(movementYaw)), 0, Math.cos(Math.toRadians(movementYaw)));
            boolean onGround = false;
            Object ground = readField(player, new String[]{"onGround", "field_70122_E"});
            if (ground instanceof Boolean) onGround = ((Boolean) ground).booleanValue();
            int touchdown = 0;
            double floor = ledge.y + 2.0;
            if (!onGround) {
                // Exact FlatBridge.ticksToFloor(): count only a descending
                // crossing of the ledge floor plane, never an ascending pass.
                double feetY = component(player, new String[]{"posY", "field_70163_u"});
                double vy = velocity.y;
                boolean crossed = false;
                for (int tick = 1; tick <= 20; tick++) {
                    feetY += vy;
                    if (vy < 0 && feetY <= floor) {
                        touchdown = tick;
                        crossed = true;
                        break;
                    }
                    vy = (vy - .08) * .98;
                }
                if (!crossed || touchdown > 12) return null;
            }
            BridgeAimPlanner.Vec3[] eyes = new BridgeAimPlanner.Vec3[touchdown + 4];
            SpeedFinishPlanner.Aabb[] bodies = new SpeedFinishPlanner.Aabb[touchdown + 4];
            eyes[0] = eye; bodies[0] = body;
            BridgeAimPlanner.Vec3[] turningInputs = null;
            if (pathPlan != null) {
                float liveYaw = (float)component(player,new String[]{"rotationYaw","field_70177_z"});
                boolean sprinting = Boolean.TRUE.equals(invokeNoArgs(player,new String[]{"isSprinting","func_70051_ag"}));
                turningInputs = pathPlan.predictEntryInputs(pathSample,waitTicks,liveYaw,
                        pathPlan.sourceReturnSign(),recoveringFromFour,sprinting);
            }
            double diagonalYaw = Math.toRadians(movementYaw + 180.0 - strafeSign * 45.0);
            BridgeAimPlanner.Vec3 diagonal = new BridgeAimPlanner.Vec3(
                    -Math.sin(diagonalYaw),0,Math.cos(diagonalYaw));
            BridgeAimPlanner.Vec3 v = velocity;
            for (int tick = 1; tick < eyes.length; tick++) {
                double acceleration = tick > touchdown ? .098 : .0196;
                BridgeAimPlanner.Vec3 input = heading.multiply(-1);
                if (tick <= brakeTicks) {
                    input = input.add(new BridgeAimPlanner.Vec3(
                            heading.z * strafeSign, 0, -heading.x * strafeSign)).normalize();
                }
                if (tick <= touchdown && (tick > coastDelay && tick <= coastDelay + coastTicks
                        || tick > touchdown - lateCoast)) acceleration = 0;
                BridgeAimPlanner.Vec3 movement = input.multiply(acceleration);
                if (turningInputs != null && tick <= turningInputs.length
                        && acceleration != 0 && tick <= touchdown) {
                    movement = turningInputs[tick - 1];
                }
                if (turningInputs != null && tick >= turningInputs.length) {
                    movement = diagonal.multiply(acceleration);
                }
                if (tick <= touchdown && tick > touchdown - lateCoast)
                    movement = new BridgeAimPlanner.Vec3(0,0,0);
                BridgeAimPlanner.Vec3 step = v.add(movement);
                if (tick >= touchdown) {
                    step = new BridgeAimPlanner.Vec3(step.x, floor - bodies[tick - 1].minY, step.z);
                }
                eyes[tick] = eyes[tick - 1].add(step);
                bodies[tick] = bodies[tick - 1].offset(step.x, step.y, step.z);
                double drag = tick > touchdown ? .546 : .91;
                v = new BridgeAimPlanner.Vec3(step.x * drag, (step.y - .08) * .98, step.z * drag);
            }
            return new SpeedFinishPlanner.Trajectory(ledge, eyes, bodies, heading,
                    touchdown, reach, sightFraction, preferredDip, incomingPitch);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static BridgeAimPlanner.Pattern parsePattern(String name) {
        if (name == null) return BridgeAimPlanner.Pattern.DIRECT;
        try { return BridgeAimPlanner.Pattern.valueOf(name.toUpperCase(java.util.Locale.ROOT)); }
        catch (IllegalArgumentException ignored) { return BridgeAimPlanner.Pattern.DIRECT; }
    }

    private static boolean horizontal(BridgeAimPlanner.Face f) {
        return f != null && Math.abs(f.sx) + Math.abs(f.sz) == 1 && f.sy == 0;
    }

    private static double interactionRange(Object minecraft, Object player) {
        // In 1.8.9 the interaction reach belongs to PlayerControllerMP, not EntityPlayerSP.
        try {
            Object controller = readField(minecraft, new String[]{"playerController", "field_71442_b"});
            Object value = invokeNoArgs(controller, new String[]{"getBlockReachDistance", "func_78757_d"});
            if (value instanceof Number) return Math.max(1.0, ((Number)value).doubleValue());
        } catch (Throwable ignored) { }
        // Keep compatibility with client wrappers that expose the value on the player.
        try {
            Object value = invokeNoArgs(player, new String[]{"getBlockReachDistance"});
            if (value instanceof Number) return Math.max(1.0, ((Number)value).doubleValue());
        } catch (Throwable ignored) { }
        return DEFAULT_REACH;
    }


    private static BridgeAimPlanner.Vec3 entityVelocity(Object player) {
        try {
            return new BridgeAimPlanner.Vec3(
                    component(player,new String[]{"motionX","field_70159_w"}),
                    component(player,new String[]{"motionY","field_70181_x"}),
                    component(player,new String[]{"motionZ","field_70179_y"}));
        } catch (Throwable ignored) {
            return new BridgeAimPlanner.Vec3(0,0,0);
        }
    }

    private static Object playerRayTrace(Object player, double reach) throws Exception {
        for (Class<?> c = player.getClass(); c != null; c = c.getSuperclass()) {
            for (Method m : c.getDeclaredMethods()) {
                Class<?>[] p = m.getParameterTypes();
                if (p.length != 2 || !(p[0] == double.class || p[0] == Double.class)
                        || !(p[1] == float.class || p[1] == Float.class)) continue;
                m.setAccessible(true);
                try {
                    Object hit = m.invoke(player, reach, 1.0f);
                    if (faceFromHit(hit) != null) return hit;
                } catch (Throwable ignored) { }
            }
        }
        return null;
    }

    private static Object playerEye(Object player) throws Exception {
        String[] names = {"getPositionEyes", "func_174824_e", "func_174824_e"};
        for (String name : names) {
            for (Class<?> c = player.getClass(); c != null; c = c.getSuperclass()) {
                try {
                    Method m = c.getDeclaredMethod(name, float.class);
                    m.setAccessible(true);
                    Object result = m.invoke(player, 1.0f);
                    if (result != null && hasVectorCoordinates(result.getClass())) return result;
                } catch (NoSuchMethodException ignored) { }
            }
        }
        return null;
    }

    private static Object worldRayTrace(Object world, BridgeAimPlanner.Vec3 start,
                                        BridgeAimPlanner.Vec3 end) throws Exception {
        for (Class<?> c = world.getClass(); c != null; c = c.getSuperclass()) {
            for (Method m : c.getDeclaredMethods()) {
                Class<?>[] p = m.getParameterTypes();
                if (p.length != 5 || p[0] != p[1]
                        || !(p[2] == boolean.class || p[2] == Boolean.class)
                        || !(p[3] == boolean.class || p[3] == Boolean.class)
                        || !(p[4] == boolean.class || p[4] == Boolean.class)) continue;
                String n = m.getName().toLowerCase(java.util.Locale.ROOT);
                if (!(n.contains("raytraceblocks") || n.equals("func_147447_a") || n.equals("a"))) continue;
                try {
                    Object from = makeVector(p[0], start);
                    Object to = makeVector(p[1], end);
                    m.setAccessible(true);
                    Object hit = m.invoke(world, from, to, false, false, false);
                    if (faceFromHit(hit) != null) return hit;
                } catch (Throwable ignored) { }
            }
        }
        return null;
    }

    private static Object makeVector(Class<?> type, BridgeAimPlanner.Vec3 v) throws Exception {
        for (Constructor<?> ctor : type.getDeclaredConstructors()) {
            Class<?>[] p = ctor.getParameterTypes();
            if (p.length == 3 && isNumber(p[0]) && isNumber(p[1]) && isNumber(p[2])) {
                ctor.setAccessible(true);
                return ctor.newInstance(v.x, v.y, v.z);
            }
        }
        throw new NoSuchMethodException("Vec3(double,double,double)");
    }

    private static BridgeAimPlanner.Face faceFromHit(Object hit) {
        if (hit == null) return null;
        try {
            Object blockPos = invokeNoArgs(hit, new String[]{"getBlockPos", "func_178782_a"});
            if (blockPos == null) blockPos = readField(hit, new String[]{"blockPos", "field_178783_e"});
            // MovingObjectPosition.sideHit is field_178784_b in the 1.8.9 SRG namespace.
            Object side = readField(hit, new String[]{"sideHit", "field_178784_b"});
            if (side == null) side = invokeNoArgs(hit, new String[]{"getSideHit"});
            if (blockPos == null || side == null) return null;
            int x=(int)component(blockPos,new String[]{"getX","func_177958_n","x"});
            int y=(int)component(blockPos,new String[]{"getY","func_177956_o","y"});
            int z=(int)component(blockPos,new String[]{"getZ","func_177952_p","z"});
            int sx=sideOffset(side,"X"), sy=sideOffset(side,"Y"), sz=sideOffset(side,"Z");
            if (Math.abs(sx)+Math.abs(sy)+Math.abs(sz)!=1) return null;
            return new BridgeAimPlanner.Face(x,y,z,sx,sy,sz);
        } catch (Throwable ignored) { return null; }
    }

    private static int sideOffset(Object side,String axis) throws Exception {
        // EnumFacing is an enum in 1.8.9; its constant names survive obfuscation.
        // This avoids relying on version-specific offset field names in SRG/obf runtimes.
        if (side instanceof Enum<?>) {
            String name = ((Enum<?>) side).name();
            if ("EAST".equals(name)) return "X".equals(axis) ? 1 : 0;
            if ("WEST".equals(name)) return "X".equals(axis) ? -1 : 0;
            if ("UP".equals(name)) return "Y".equals(axis) ? 1 : 0;
            if ("DOWN".equals(name)) return "Y".equals(axis) ? -1 : 0;
            if ("SOUTH".equals(name)) return "Z".equals(axis) ? 1 : 0;
            if ("NORTH".equals(name)) return "Z".equals(axis) ? -1 : 0;
        }
        String[] methodNames;
        if ("X".equals(axis)) methodNames = new String[]{"getFrontOffsetX","func_82601_c"};
        else if ("Y".equals(axis)) methodNames = new String[]{"getFrontOffsetY"};
        else methodNames = new String[]{"getFrontOffsetZ","func_82599_e"};
        Object value=invokeNoArgs(side,methodNames);
        if(value instanceof Number)return ((Number)value).intValue();
        String[] fields = "X".equals(axis) ? new String[]{"offsetX","field_82614_i"}
                : "Y".equals(axis) ? new String[]{"offsetY","field_82611_j"}
                : new String[]{"offsetZ","field_82612_k"};
        value=readField(side,fields);
        return value instanceof Number?((Number)value).intValue():0;
    }

    private static BridgeAimPlanner.Vec3 vector(Object value) throws Exception {
        return new BridgeAimPlanner.Vec3(
                component(value,new String[]{"xCoord","field_72450_a","x"}),
                component(value,new String[]{"yCoord","field_72448_b","y"}),
                component(value,new String[]{"zCoord","field_72449_c","z"}));
    }

    private static Object invokeNoArgs(Object owner,String[] names) throws Exception {
        if(owner==null)return null;
        for(String name:names)for(Class<?> c=owner.getClass();c!=null;c=c.getSuperclass()){
            try{Method m=c.getDeclaredMethod(name);m.setAccessible(true);return m.invoke(owner);}
            catch(NoSuchMethodException ignored){}
        }
        return null;
    }

    private static Object readField(Object owner,String[] names) throws Exception {
        if(owner==null)return null;
        for(String name:names)for(Class<?> c=owner.getClass();c!=null;c=c.getSuperclass()){
            try{Field f=c.getDeclaredField(name);f.setAccessible(true);return f.get(owner);}
            catch(NoSuchFieldException ignored){}
        }
        return null;
    }

    private static double component(Object owner,String[] names) throws Exception {
        Object value=invokeNoArgs(owner,names);
        if(!(value instanceof Number))value=readField(owner,names);
        if(!(value instanceof Number))throw new NoSuchFieldException(java.util.Arrays.toString(names));
        return ((Number)value).doubleValue();
    }

    private static boolean hasVectorCoordinates(Class<?> type) {
        for(Class<?> c=type;c!=null;c=c.getSuperclass()){
            for(String n:new String[]{"xCoord","field_72450_a","x"})try{c.getDeclaredField(n);return true;}catch(NoSuchFieldException ignored){}
        }
        return false;
    }
    private static boolean isNumber(Class<?> c){return c==double.class||c==Double.class||c==float.class||c==Float.class||Number.class.isAssignableFrom(c);}
    private static boolean finite(float v){return !Float.isNaN(v)&&!Float.isInfinite(v);}
}