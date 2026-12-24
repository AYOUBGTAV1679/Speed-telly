import dev.ayoub.replay.CameraPathPlan;
import dev.ayoub.replay.BridgeAimRuntimeAdapter;
import dev.ayoub.replay.ReplayAgent;
import dev.ayoub.replay.motion.BridgeAimPlanner;
import dev.ayoub.replay.motion.SpeedPitch;
import dev.ayoub.replay.motion.TurnPath;
import dev.ayoub.replay.motion.SpeedFinishPlanner;
import dev.ayoub.replay.motion.OpeningLedgePlanner;
import dev.ayoub.replay.motion.FlatBridgePlanner;
import java.lang.reflect.Method;

/** JVM-level tests of the source-port camera primitives and camera write equation. */
public final class CameraControlConformanceTest {
    public static final class MockMinecraft { public final MockPlayer thePlayer = new MockPlayer(); }
    public static final class MockPlayer {
        public float rotationYaw = 32.0f;
        public float rotationPitch = 18.0f;
        public float rotationYawHead = 20.0f;
        public float prevRotationYawHead = 15.0f;
        public void setAngles(float yawDelta, float pitchDelta) {
            rotationYaw += yawDelta * 0.15f;
            rotationPitch -= pitchDelta * 0.15f;
            rotationPitch = Math.max(-90.0f, Math.min(90.0f, rotationPitch));
        }
    }

    public static void main(String[] args) throws Exception {
        testLookEquationAndHeadSynchronization();
        testTurnPathAndComposedSegment();
        testPredictEntryInputs();
        testFlatLineAndSpeedPitchModes();
        testOpeningCornerPitchCurve();
        testBridgeAimCandidateRay();
        testBridgeAimRuntimeAdapter();
        testBridgeAimSrgHitMapping();
        testBridgeAimLaunchFaceLifecycle();
        testBridgeAimCaptureFailureDoesNotRelearn();
        testBridgeAimFacePatternsAndPhysics();
        testSpeedFinishWindowAndTrajectory();
        testSprintBridgeMovementTimingPrimitives();
        testClassicReboundSearch();
        testFlatBridgePlanner();
        testOpeningLedgeApproachYaw();
        testOpeningLedgeRunwayAndSetupPlanning();
        testOpeningLedgeDescendingInput();
        testOpeningLandingSightAndLookDown();
        testOpeningRunwayHandoffAndApproach();
        testOpeningLedgeExposedFaceAim();
        testRuntimeCapturesPlayerTrajectory();
        testRuntimeOpeningAimUsesCollisionGeometry();
        testRuntimeOpeningRunwayDecisionAndSetupInput();
        System.out.println("CameraControlConformanceTest: PASS");
    }

    private static void testFlatBridgePlanner() {
        if (FlatBridgePlanner.ticksToFloor(5.0,0.0,4.0) < 1
                || FlatBridgePlanner.ticksToFloor(5.0,-.1,4.0) > 20)
            throw new AssertionError("FlatBridge floor prediction returned an invalid tick count.");
        if (!FlatBridgePlanner.canReachFive(4.950,4.5)
                || FlatBridgePlanner.canReachFive(4.949,4.5))
            throw new AssertionError("FlatBridge five-block reach threshold must remain inclusive at .450.");
        FlatBridgePlanner.Vec outward=new FlatBridgePlanner.Vec(0,0,1);
        FlatBridgePlanner.Vec position=new FlatBridgePlanner.Vec(.5,0,-.2);
        FlatBridgePlanner.Vec velocity=new FlatBridgePlanner.Vec(0,0,.22);
        int correction=FlatBridgePlanner.sprintStrafe(position,velocity,outward,
                new FlatBridgePlanner.Vec(0,0,1),.465,9,.3,true);
        if(correction < -1 || correction > 1)
            throw new AssertionError("FlatBridge sprint correction must be -1, 0 or +1.");
        if(FlatBridgePlanner.sprintStrafe(position,velocity,outward,
                new FlatBridgePlanner.Vec(0,0,1),.465,9,.3,false)!=0)
            throw new AssertionError("FlatBridge must not request a sprint correction when sprint is inactive.");
        boolean safe=FlatBridgePlanner.wouldOvershoot(
                new FlatBridgePlanner.Vec(.5,0,0),
                new FlatBridgePlanner.Vec(0,0,.12),outward,
                new FlatBridgePlanner.Vec(0,0,-1),
                new FlatBridgePlanner.Vec(.5,0,4.5),4,.50,.6,true);
        if(safe)
            throw new AssertionError("FlatBridge consecutive landing must preserve a safe in-window touchdown.");
        boolean invalid=FlatBridgePlanner.wouldOvershoot(position,velocity,outward,
                new FlatBridgePlanner.Vec(0,0,-1),new FlatBridgePlanner.Vec(.5,0,4.5),
                0,.5,.6,false);
        if(!invalid)throw new AssertionError("FlatBridge must reject an invalid prediction horizon.");
    }

    private static void testLookEquationAndHeadSynchronization() throws Exception {
        Method apply = ReplayAgent.class.getDeclaredMethod("applyLook", Object.class, Float.TYPE, Float.TYPE);
        apply.setAccessible(true);
        MockMinecraft mc = new MockMinecraft();
        apply.invoke(null, mc, 92.0f, -27.0f);
        assertNear("yaw", mc.thePlayer.rotationYaw, 92.0f, 0.001f);
        assertNear("pitch", mc.thePlayer.rotationPitch, -27.0f, 0.001f);
        assertNear("head yaw", mc.thePlayer.rotationYawHead, 92.0f, 0.001f);
        assertNear("previous head yaw", mc.thePlayer.prevRotationYawHead, 87.0f, 0.001f);
        apply.invoke(null, mc, 101.0f, 12.0f);
        assertNear("second yaw", mc.thePlayer.rotationYaw, 101.0f, 0.001f);
        assertNear("second pitch", mc.thePlayer.rotationPitch, 12.0f, 0.001f);
    }

    private static void testTurnPathAndComposedSegment() {
        TurnPath path = new TurnPath();
        path.begin(0, 8000, 0, 20, 90, 80);
        path.usePlacementStroke(1.0, false);
        assertNear("TurnPath start yaw", path.yawAt(0), 0, .001);
        assertNear("TurnPath end yaw", path.yawAt(8000), 90, .001);
        assertNear("TurnPath end pitch", path.pitchAt(8000), 80, .001);

        CameraPathPlan plan = new CameraPathPlan(80000,
                8000, 24000, 60000, 77600,
                25, 170, 20, 78, 30,
                1.0, false, 0.0, 0.0, 0.0,
                false, 3.0, false, 0.0);
        float[] first = plan.poseAt(0);
        float[] apex = plan.poseAt(24000);
        float[] last = plan.poseAt(80000);
        assertNear("segment initial yaw", first[0], 25, .001);
        assertNear("segment initial pitch", first[1], 20, .001);
        assertNear("segment apex yaw", apex[0], 195, .01);
        assertNear("segment apex pitch", apex[1], 78, .01);
        assertNear("segment final yaw", last[0], 25, .001);
        assertNear("segment final pitch", last[1], 30, .001);
        float[] middle = plan.poseAt(16000);
        if (!(middle[0] > first[0] && middle[0] < apex[0]))
            throw new AssertionError("TurnPath composed yaw was not monotonic on the outward stroke.");
    }

    private static void testFlatLineAndSpeedPitchModes() {
        CameraPathPlan flat = new CameraPathPlan(80000,
                8000, 24000, 60000, 77600,
                -40, -160, 24, 82, 34,
                1.25, true, .02, 0.0, 0.0,
                true, 4.0, false, 0.0);
        float[] flatMid = flat.poseAt(16000);
        assertFinite("FlatLine yaw", flatMid[0]);
        assertFinite("FlatLine pitch", flatMid[1]);
        assertNear("flat return apex yaw", flat.poseAt(60000)[0], -200, .02);
        assertNear("flat return final yaw", flat.poseAt(77600)[0], -40, .02);
        assertNear("flat return final pitch", flat.poseAt(77600)[1], 34, .02);

        CameraPathPlan pitchArc = new CameraPathPlan(80000,
                8000, 24000, 60000, 77600,
                10, 165, 18, 76, 27,
                .75, false, 0.0, 0.0, 0.0,
                false, 3.0, true, .12);
        float[] pitchMid = pitchArc.poseAt(16000);
        assertFinite("SpeedPitch yaw", pitchMid[0]);
        assertFinite("SpeedPitch pitch", pitchMid[1]);
        assertNear("SpeedPitch placement endpoint", pitchArc.poseAt(24000)[1], 76, .001);
        assertNear("SpeedPitch return endpoint", pitchArc.poseAt(77600)[1], 27, .001);

        SpeedPitch speedPitch = new SpeedPitch();
        speedPitch.approach(0, 1000, 10, 70, .1);
        assertNear("SpeedPitch direct endpoint", speedPitch.at(1000), 70, .001);
    }

    private static void testOpeningCornerPitchCurve() {
        TurnPath turn = new TurnPath();
        turn.begin(0,4000,0,20,90,42);
        float base = 25.0f;
        assertNear("Opening corner remains unchanged before blend window",
                turn.openingCornerPitch(3000,base,3.0,.016),base,.001);
        float rounded = turn.openingCornerPitch(3600,base,3.0,.016);
        if (!(rounded < base))
            throw new AssertionError("OpeningCornerPitch must bend downward before the end of the opener turn.");
        assertNear("Opening corner returns to base at handoff",
                turn.openingCornerPitch(4000,base,3.0,.016),base,.001);
        assertNear("Opening corner disabled for narrow yaw sweep",
                turn.openingCornerPitch(3900,base,30.0,.016),base,.001);

        CameraPathPlan noCorner = new CameraPathPlan(10000,0,4000,7000,9500,
                0,90,20,25,30,1.0,false,0,0,0,true,3.0,false,0,
                true,.65,0,0);
        CameraPathPlan withCorner = new CameraPathPlan(10000,0,4000,7000,9500,
                0,90,20,25,30,1.0,false,0,0,0,true,3.0,false,0,
                true,.65,3.0,.016);
        float p0=noCorner.poseAt(3600)[1],p1=withCorner.poseAt(3600)[1];
        if (!(p1 < p0))
            throw new AssertionError("CameraPathPlan must apply the OpeningLedge corner curve on the back-turn apex.");

        TurnPath expectedSweep = new TurnPath();
        expectedSweep.begin(0,4000,0,20,90,25,0,.65,0);
        expectedSweep.useSweepSpeed(.88);
        float[] apex = withCorner.poseAt(2000);
        assertNear("Opening flat turn uses source sweep yaw",apex[0],expectedSweep.yawAt(2000),.001);
        assertNear("Opening flat turn uses source sweep pitch",apex[1],expectedSweep.pitchAt(2000),.001);
    }

    private static void testBridgeAimCandidateRay() {
        final BridgeAimPlanner.Face target = new BridgeAimPlanner.Face(0, 0, 4, 0, 0, -1);
        BridgeAimPlanner.Vec3 eye = new BridgeAimPlanner.Vec3(0.5, 1.62, 0.5);
        BridgeAimPlanner.Vec3 heading = new BridgeAimPlanner.Vec3(0, 0, 1);
        float pitch = BridgeAimPlanner.pitch(eye, target, heading, .5, Float.NaN, 4.5,
                new BridgeAimPlanner.Raycaster() {
                    @Override public BridgeAimPlanner.Face raycast(BridgeAimPlanner.Vec3 from, BridgeAimPlanner.Vec3 to) {
                        return target;
                    }
                });
        assertFinite("BridgeAim pitch", pitch);
    }


    public static final class MockVec3 {
        public final double xCoord, yCoord, zCoord;
        public MockVec3(double x, double y, double z) { xCoord=x; yCoord=y; zCoord=z; }
    }
    public static final class MockPos {
        public final int x,y,z;
        public MockPos() { this(0,4,4); }
        public MockPos(int x,int y,int z) { this.x=x;this.y=y;this.z=z; }
        public int getX() { return x; }
        public int getY() { return y; }
        public int getZ() { return z; }
    }
    public static final class MockSide {
        public int getFrontOffsetX() { return 0; }
        public int getFrontOffsetY() { return 0; }
        public int getFrontOffsetZ() { return -1; }
    }
    public static final class MockHit {
        public final MockPos blockPos = new MockPos();
        public final MockSide sideHit = new MockSide();
        public final MockVec3 hitVec = new MockVec3(.5,4.5,4.0);
    }
    public static final class MockAabb {
        public final double minX,minY,minZ,maxX,maxY,maxZ;
        public MockAabb() { this(.2,4.0,.2,.8,5.8,.8); }
        public MockAabb(double minX,double minY,double minZ,double maxX,double maxY,double maxZ) {
            this.minX=minX;this.minY=minY;this.minZ=minZ;
            this.maxX=maxX;this.maxY=maxY;this.maxZ=maxZ;
        }
    }
    public static final class MockBlock {
        public boolean isReplaceable(MockWorld world,MockPos pos) { return false; }
        public void addCollisionBoxesToList(MockWorld world,MockPos pos,MockBlockState state,
                                            MockAabb mask,java.util.List<Object> boxes,MockAimPlayer player) {
            boxes.add(new MockAabb(pos.x,pos.y,pos.z,pos.x+1,pos.y+1,pos.z+1));
        }
    }
    public static final class MockBlockState {
        private final MockBlock block = new MockBlock();
        public MockBlock getBlock() { return block; }
    }
    public static final class MockWorld {
        public MockHit rayTraceBlocks(MockVec3 start, MockVec3 end, boolean a, boolean b, boolean c) { return new MockHit(); }
        public MockBlockState getBlockState(MockPos pos) { return new MockBlockState(); }
    }
    public static final class MockItemBlock {
        public boolean canPlaceBlockOnSide(MockWorld world,MockPos pos,MockSide side,
                                            MockAimPlayer player,MockStack stack) { return true; }
    }
    public static final class MockStack {
        private final MockItemBlock item = new MockItemBlock();
        public MockItemBlock getItem() { return item; }
    }
    public static final class MockAimPlayer {
        public double lastRayTraceReach;
        public double motionX=0, motionY=-.10, motionZ=0;
        public double posX=.5, posY=4.0, posZ=.5;
        public float rotationYaw=0;
        public boolean onGround=false;
        public MockHit hit = new MockHit();
        public MockAabb getEntityBoundingBox() { return new MockAabb(); }
        public MockStack getHeldItem() { return new MockStack(); }
        public MockHit rayTrace(double reach, float partialTicks) { lastRayTraceReach = reach; return hit; }
        public MockVec3 getPositionEyes(float partialTicks) { return new MockVec3(.5, 5.62, .5); }
    }
    public static final class MockController {
        public double getBlockReachDistance() { return 3.8; }
    }
    public static final class MockAimMinecraft {
        public final MockWorld theWorld = new MockWorld();
        public final MockController playerController = new MockController();
    }

    // SRG-shaped stand-ins for Minecraft 1.8.9's obfuscated MovingObjectPosition.
    public enum MockSrgFacing { NORTH }
    public static final class MockSrgPos {
        public int func_177958_n() { return 2; }
        public int func_177956_o() { return 3; }
        public int func_177952_p() { return 4; }
    }
    public static final class MockSrgHit {
        public final MockSrgPos field_178783_e = new MockSrgPos();
        public final MockSrgFacing field_178784_b = MockSrgFacing.NORTH;
    }

    private static void testRuntimeOpeningAimUsesCollisionGeometry() {
        BridgeAimRuntimeAdapter.reset();
        MockAimMinecraft mc = new MockAimMinecraft();
        MockAimPlayer player = new MockAimPlayer();
        BridgeAimRuntimeAdapter.begin(mc, player, "SPEED");
        float[] aim = BridgeAimRuntimeAdapter.openingAim(mc, player, 0.0f, .5, false);
        if (aim == null)
            throw new AssertionError("OpeningLedge runtime must query collision boxes and validate its exact ray hit.");
        assertNear("OpeningLedge runtime yaw", aim[0], 0, .001);
        assertFinite("OpeningLedge runtime pitch", aim[1]);
        if (!(aim[1] < 0.0f))
            throw new AssertionError("OpeningLedge must raise the camera above the collision hit point before the opener stroke.");
        if (aim.length < 4 || !Float.isFinite(aim[2]) || !Float.isFinite(aim[3])
                || aim[2] < 0 || aim[3] <= 0)
            throw new AssertionError("OpeningLedge aim must also return its corner radius and per-sample entry pitch rate.");
        float[] predicted = BridgeAimRuntimeAdapter.openingAim(mc,player,0.0f,.5,1.5,4,.5,false);
        if (predicted == null)
            throw new AssertionError("OpeningLedge must also plan from the predicted eye at the end of the approach turn.");
        assertFinite("OpeningLedge predicted-eye pitch",predicted[1]);
        assertFinite("OpeningLedge predicted corner radius",predicted[2]);
        assertFinite("OpeningLedge predicted entry rate",predicted[3]);
        BridgeAimRuntimeAdapter.reset();
    }

    private static void testRuntimeOpeningRunwayDecisionAndSetupInput() {
        BridgeAimRuntimeAdapter.reset();
        MockAimMinecraft mc = new MockAimMinecraft();
        MockAimPlayer player = new MockAimPlayer();
        player.posY = 4.0;
        player.posZ = .5;
        BridgeAimRuntimeAdapter.begin(mc,player,"OPENING",0.0f);
        boolean shouldJump = BridgeAimRuntimeAdapter.openingShouldJumpNow(mc,player,0.0f,.465);
        if (!shouldJump)
            throw new AssertionError("OpeningLedge runtime should select the immediate jump inside its one-block edge window.");
        int setupInput = BridgeAimRuntimeAdapter.openingSetupAirInput(player);
        if (setupInput < -1 || setupInput > 1)
            throw new AssertionError("OpeningLedge runtime setup input must be -1, 0 or 1.");
        BridgeAimRuntimeAdapter.reset();
    }

    private static void testRuntimeCapturesPlayerTrajectory() throws Exception {
        BridgeAimRuntimeAdapter.reset();
        MockAimMinecraft mc = new MockAimMinecraft();
        MockAimPlayer player = new MockAimPlayer();
        BridgeAimRuntimeAdapter.begin(mc, player, "SPEED");
        BridgeAimRuntimeAdapter.adjustPitch(mc, player, 0.0f, 12.0f, "SPEED", 0, 1);
        java.lang.reflect.Field trajectory = BridgeAimRuntimeAdapter.class.getDeclaredField("cachedTrajectory");
        trajectory.setAccessible(true);
        if (trajectory.get(null) == null)
            throw new AssertionError("The runtime adapter must capture the player AABB, eye, velocity and predicted touchdown.");
        BridgeAimRuntimeAdapter.reset();
    }

    private static void testBridgeAimSrgHitMapping() throws Exception {
        Method faceFromHit = BridgeAimRuntimeAdapter.class.getDeclaredMethod("faceFromHit", Object.class);
        faceFromHit.setAccessible(true);
        Object value = faceFromHit.invoke(null, new MockSrgHit());
        if (!(value instanceof BridgeAimPlanner.Face))
            throw new AssertionError("BridgeAim must decode obfuscated 1.8.9 block hit fields.");
        BridgeAimPlanner.Face face = (BridgeAimPlanner.Face)value;
        assertNear("SRG hit x", face.x, 2, .001);
        assertNear("SRG hit y", face.y, 3, .001);
        assertNear("SRG hit z", face.z, 4, .001);
        assertNear("SRG hit sideX", face.sx, 0, .001);
        assertNear("SRG hit sideY", face.sy, 0, .001);
        assertNear("SRG hit sideZ", face.sz, -1, .001);
    }

    private static void testBridgeAimRuntimeAdapter() {
        MockAimMinecraft mc = new MockAimMinecraft();
        MockAimPlayer player = new MockAimPlayer();
        float adjusted = BridgeAimRuntimeAdapter.adjustPitch(mc, player, 0.0f, 12.0f, "SPEED", 0, 2);
        assertFinite("runtime BridgeAim pitch", adjusted);
        float movementHeading = BridgeAimRuntimeAdapter.adjustPitch(mc, player, 0.0f, 12.0f, "SPEED", 1, 2, 90.0f);
        assertFinite("movement-heading prediction", movementHeading);
        assertNear("BridgeAim fail-safe", BridgeAimRuntimeAdapter.adjustPitch(null, null, 0.0f, 12.0f, "SPEED", 0, 0), 12.0f, .001);
    }

    private static void testBridgeAimLaunchFaceLifecycle() throws Exception {
        BridgeAimRuntimeAdapter.reset();
        MockAimMinecraft mc = new MockAimMinecraft();
        MockAimPlayer player = new MockAimPlayer();
        BridgeAimRuntimeAdapter.begin(mc, player, "SPEED");
        assertNear("Minecraft controller block reach", (float)player.lastRayTraceReach, 3.8f, .001);
        java.lang.reflect.Field launch = BridgeAimRuntimeAdapter.class.getDeclaredField("launchFace");
        launch.setAccessible(true);
        Object captured = launch.get(null);
        if (captured == null) throw new AssertionError("BridgeAim must capture the takeoff face before the first camera frame.");
        java.lang.reflect.Field previous = BridgeAimRuntimeAdapter.class.getDeclaredField("previousIndex");
        previous.setAccessible(true);
        previous.setInt(null, 3);
        BridgeAimRuntimeAdapter.adjustPitch(mc, player, 0.0f, 12.0f, "SPEED", 0, 1);
        Object afterIndexReset = launch.get(null);
        if (captured != afterIndexReset)
            throw new AssertionError("A placement index wrap must not replace the captured takeoff face.");
        BridgeAimRuntimeAdapter.adjustPitch(mc, player, 0.0f, 12.0f, "FLAT", 0, 1);
        if (captured != launch.get(null))
            throw new AssertionError("Changing the face pattern must retain the original BridgeAim anchor.");
        BridgeAimRuntimeAdapter.reset();
    }


    private static void testBridgeAimCaptureFailureDoesNotRelearn() throws Exception {
        BridgeAimRuntimeAdapter.reset();
        MockAimMinecraft mc = new MockAimMinecraft();
        MockAimPlayer player = new MockAimPlayer();
        player.hit = null;
        BridgeAimRuntimeAdapter.begin(mc, player, "SPEED");
        java.lang.reflect.Field launch = BridgeAimRuntimeAdapter.class.getDeclaredField("launchFace");
        launch.setAccessible(true);
        if (launch.get(null) != null) throw new AssertionError("An absent takeoff hit must not create a launch face.");
        player.hit = new MockHit();
        BridgeAimRuntimeAdapter.adjustPitch(mc, player, 0.0f, 12.0f, "SPEED", 0, 1);
        if (launch.get(null) != null)
            throw new AssertionError("BridgeAim must not capture a new hit after the camera has already started moving.");
        BridgeAimRuntimeAdapter.reset();
    }

    private static void testPredictEntryInputs() {
        CameraPathPlan plan = new CameraPathPlan(80000,
                0, 16000, 60000, 77600,
                25, 170, 20, 78, 30,
                1.0, false, .015, .01, 0.0,
                false, 3.0, false, 0.0);
        if (plan.sourceReturnSign() != -1)
            throw new AssertionError("Positive placement yaw must use the opposite source return sign.");
        CameraPathPlan reversePlan = new CameraPathPlan(80000,
                0, 16000, 60000, 77600,
                25, -170, 20, 78, 30,
                1.0, false, .015, .01, 0.0,
                false, 3.0, false, 0.0);
        if (reversePlan.sourceReturnSign() != 1)
            throw new AssertionError("Negative placement yaw must use the opposite source return sign.");
        BridgeAimPlanner.Vec3[] inputs = plan.predictEntryInputs(0L,2,25.0f,1,false,true);
        if (inputs.length != 5)
            throw new AssertionError("SpeedFinish turning inputs must include three entry ticks plus wait ticks.");
        for (int i=0;i<inputs.length;i++) {
            assertFinite("turning input X "+i,(float)inputs[i].x);
            assertFinite("turning input Z "+i,(float)inputs[i].z);
        }
        double firstMagnitude=Math.sqrt(inputs[0].x*inputs[0].x+inputs[0].z*inputs[0].z);
        assertNear("source sprint-entry movement magnitude",(float)firstMagnitude,.02548f,.0005f);
        BridgeAimPlanner.Vec3[] noSprint = plan.predictEntryInputs(0L,0,25.0f,1,false,false);
        double noSprintMagnitude=Math.sqrt(noSprint[0].x*noSprint[0].x+noSprint[0].z*noSprint[0].z);
        assertNear("source non-sprint entry movement magnitude",(float)noSprintMagnitude,.0196f,.0005f);

        BridgeAimPlanner.Vec3[] timedApproach=plan.predictEntryInputs(
                0L,0,25.0f,1,false,true,1200L,400L,800L);
        // predictEntryInputs builds its own three-tick placement TurnPath from
        // the live yaw. Compare against that exact source path, not the camera
        // placement path used by poseAt(), which has a different stroke window.
        TurnPath entryPath=new TurnPath();
        entryPath.begin(0L,3*TurnPath.SAMPLES_PER_TICK,25.0f,0.0f,-165.0f,0.0f);
        entryPath.usePlacementStroke(1.0,false);
        entryPath.setRhythm(.015);
        entryPath.setTimeBias(.01);
        double expectedSide=Math.toRadians(entryPath.yawAt(400L)+90.0);
        assertNear("approachSideTick forces sector two",(float)timedApproach[0].x,
                (float)(-Math.sin(expectedSide)*.0196),.001f);
        double expectedBack=Math.toRadians(entryPath.yawAt(800L)+180.0);
        assertNear("approachBackTick forces sector four",(float)timedApproach[1].x,
                (float)(-Math.sin(expectedBack)*.0196),.001f);
        CameraPathPlan shallowPlan=new CameraPathPlan(80000,
                0,16000,60000,77600,25,20,20,78,30,
                1.0,false,.015,.01,0.0,false,3.0,false,0.0);
        BridgeAimPlanner.Vec3[] expiredApproach=shallowPlan.predictEntryInputs(
                0L,0,25.0f,1,false,true,399L,-1L,-1L);
        TurnPath expiredEntryPath=new TurnPath();
        expiredEntryPath.begin(0L,3*TurnPath.SAMPLES_PER_TICK,25.0f,0.0f,45.0f,0.0f);
        expiredEntryPath.usePlacementStroke(1.0,false);
        expiredEntryPath.setRhythm(.015);
        expiredEntryPath.setTimeBias(.01);
        float expiredYaw=expiredEntryPath.yawAt(400L);
        double naturalAngle=Math.abs(expiredYaw-25.0f);
        int naturalSector=Math.max(0,(int)Math.round(naturalAngle/45.0));
        double expectedMagnitude=naturalSector<2?.02548:.0196;
        double naturalInputAngle=Math.toRadians(expiredYaw+naturalSector*45.0);
        assertNear("side-air sector expires after sideAirEnd",(float)expiredApproach[0].x,
                (float)(-Math.sin(naturalInputAngle)*expectedMagnitude),.001f);
    }

    private static void testSpeedFinishWindowAndTrajectory() {
        BridgeAimPlanner.Face ledge = new BridgeAimPlanner.Face(0, 0, 4, 0, 0, -1);
        BridgeAimPlanner.Face first = BridgeAimPlanner.faceFor(ledge, BridgeAimPlanner.Pattern.SPEED, 0, 1);
        BridgeAimPlanner.Vec3 heading = new BridgeAimPlanner.Vec3(0, 0, 1);
        BridgeAimPlanner.Vec3[] eyes = new BridgeAimPlanner.Vec3[11];
        SpeedFinishPlanner.Aabb[] bodies = new SpeedFinishPlanner.Aabb[11];
        for (int i = 0; i < eyes.length; i++) {
            eyes[i] = new BridgeAimPlanner.Vec3(.5, 3.0, .5 + i * .01);
            bodies[i] = new SpeedFinishPlanner.Aabb(.2, 2.5, .2, .8, 4.0, .8);
        }
        SpeedFinishPlanner.Trajectory trajectory = new SpeedFinishPlanner.Trajectory(
                ledge, eyes, bodies, heading, 7, 4.5, .5f, 4.0f, 20.0f);
        assertNear("SpeedFinish sight fraction input", trajectory.sightFraction, .5f, .001f);
        assertNear("SpeedFinish preferred dip input", trajectory.preferredDip, 4.0f, .001f);
        SpeedFinishPlanner.Trajectory tunedTrajectory = new SpeedFinishPlanner.Trajectory(
                ledge, eyes, bodies, heading, 7, 4.5, .8f, 2.5f, 20.0f);
        assertNear("SpeedFinish custom sight fraction", tunedTrajectory.sightFraction, .8f, .001f);
        assertNear("SpeedFinish custom preferred dip", tunedTrajectory.preferredDip, 2.5f, .001f);
        SpeedFinishPlanner.Window window = SpeedFinishPlanner.window(trajectory, first, eyes[0], .07, .07);
        if (window == null || !window.valid())
            throw new AssertionError("SpeedFinish must produce a non-empty geometric pitch window for a reachable face.");
        SpeedFinishPlanner.ClassicPlan classic = SpeedFinishPlanner.classicLook(trajectory, 0, false);
        if (classic == null || !Float.isFinite(classic.pitch) || classic.dip < 0)
            throw new AssertionError("SpeedFinish must select a usable classic sight plan from valid predicted windows.");
        SpeedFinishPlanner.ClassicSearchConfig searchConfig =
                new SpeedFinishPlanner.ClassicSearchConfig(0,0,4,0,1,false,false,
                        false,false,false,false,0,0,0,0);
        SpeedFinishPlanner.ClassicSearchResult searched = SpeedFinishPlanner.planClassic(
                searchConfig,new SpeedFinishPlanner.TrajectoryFactory() {
                    @Override public SpeedFinishPlanner.Trajectory create(int waitTicks,
                            int coastTicks,int coastDelay,int lateCoast,int brakeTicks,int strafeSign) {
                        if (waitTicks != 0 || coastTicks < 0 || coastDelay < 0
                                || lateCoast < 0 || brakeTicks < 0 || strafeSign < -1 || strafeSign > 1)
                            throw new AssertionError("Classic search supplied an invalid movement candidate.");
                        return trajectory;
                    }
                });
        if (searched == null || searched.look == null || !Float.isFinite(searched.look.pitch))
            throw new AssertionError("SpeedFinish must rank the complete coast/brake candidate set.");
        if (searched.earlyCoast < 0 || searched.coastDelay < 0
                || searched.lateCoast < 0 || searched.brake < 0)
            throw new AssertionError("Classic search must return the selected original movement schedule.");
        SpeedFinishPlanner.RecoveryPlan recovery = SpeedFinishPlanner.planRecovery(
                trajectory, false, false, Double.NaN);
        if (recovery == null || recovery.ticks.length != 5 || recovery.pitch.length != 5)
            throw new AssertionError("SpeedFinish recovery search must test the original 5/4/3 entry windows.");
        SpeedFinishPlanner.Trajectory[] byEntry = new SpeedFinishPlanner.Trajectory[6];
        byEntry[3] = trajectory;
        byEntry[4] = tunedTrajectory;
        byEntry[5] = trajectory;
        SpeedFinishPlanner.RecoveryPlan entrySpecific = SpeedFinishPlanner.planRecovery(
                byEntry, false, false, Double.NaN);
        if (entrySpecific == null || entrySpecific.ticks.length != 5)
            throw new AssertionError("Recovery must accept distinct predictions for entry 5, 4 and 3.");
        if (recovery.ticks[0] < 3 || recovery.ticks[0] > 5)
            throw new AssertionError("Recovery first contact must match the source entry search range.");
        if (!Double.isFinite(trajectory.landingAdvance())
                || !Double.isFinite(trajectory.forwardSpeedAtLanding()))
            throw new AssertionError("SpeedFinish landing metrics must be computed from the predicted body/eye trajectory.");
    }

    private static void testOpeningLedgeRunwayAndSetupPlanning() {
        OpeningLedgePlanner.Block ledge = new OpeningLedgePlanner.Block(0,0,0);
        OpeningLedgePlanner.Vec3 player = new OpeningLedgePlanner.Vec3(.5,1,.5);
        double edge = OpeningLedgePlanner.distanceToEdge(player,ledge,0,1);
        assertNear("OpeningLedge distance to edge",(float)edge,.5f,.001);
        double room = OpeningLedgePlanner.supportedSetupRoom(player,ledge,0,1,
                new OpeningLedgePlanner.SurfaceProbe() {
                    @Override public OpeningLedgePlanner.Surface supportAt(OpeningLedgePlanner.Vec3 point,
                            OpeningLedgePlanner.Surface previous,double maxStep) {
                        return point.z >= 0 ? new OpeningLedgePlanner.Surface(previous.block,previous.height) : null;
                    }
                },1.0);
        assertNear("OpeningLedge supported setup room",(float)room,.73f,.002);
        if (!OpeningLedgePlanner.readyOnLanding(new OpeningLedgePlanner.Vec3(.5,1,1.6),
                ledge,0,1,false,1.0))
            throw new AssertionError("OpeningLedge must accept a supported landing with sufficient forward overhang.");
        int setupInput = OpeningLedgePlanner.setupAirInput(.8,1.2,-.08,.05,.6,0);
        if (setupInput < -1 || setupInput > 1)
            throw new AssertionError("OpeningLedge setup input must be a vanilla forward/neutral/back value.");
        OpeningLedgePlanner.PlayerState state = new OpeningLedgePlanner.PlayerState(
                new OpeningLedgePlanner.Vec3(.5,1,.7),new OpeningLedgePlanner.Vec3(0,0,0),
                new OpeningLedgePlanner.Aabb(.2,0,.4,.8,1.8,1.0),0,.6,.6,.1,0,false);
        boolean jump = OpeningLedgePlanner.shouldJumpNow(state,
                new OpeningLedgePlanner.Runway(ledge,0,1),0,false,false,false,.465,
                new OpeningLedgePlanner.CollisionProbe() {
                    @Override public OpeningLedgePlanner.Vec3 adjust(OpeningLedgePlanner.Aabb body,
                                                                      OpeningLedgePlanner.Vec3 requested) {
                        return requested;
                    }
                });
        if (!jump) throw new AssertionError("OpeningLedge should trigger the setup jump inside the final one-block edge window.");
    }

    private static void testOpeningLandingSightAndLookDown() {
        OpeningLedgePlanner.PlayerState player=new OpeningLedgePlanner.PlayerState(
                new OpeningLedgePlanner.Vec3(.5,2.0,.5),
                new OpeningLedgePlanner.Vec3(0,-.20,0),
                new OpeningLedgePlanner.Aabb(.2,2.0,.2,.8,3.8,.8),
                0.0f,.6,.6,.1,0,false);
        OpeningLedgePlanner.LandingSight sight=OpeningLedgePlanner.landingSight(
                player,0.0f,.43,1.0,1.62,
                new OpeningLedgePlanner.CollisionProbe() {
                    @Override public OpeningLedgePlanner.Vec3 adjust(
                            OpeningLedgePlanner.Aabb body,OpeningLedgePlanner.Vec3 requested) {
                        return requested;
                    }
                },
                new OpeningLedgePlanner.SurfaceProbe() {
                    @Override public OpeningLedgePlanner.Surface supportAt(
                            OpeningLedgePlanner.Vec3 point,OpeningLedgePlanner.Surface previous,double maxStep) {
                        return new OpeningLedgePlanner.Surface(new OpeningLedgePlanner.Block(0,1,1),1.0);
                    }
                });
        if(sight==null||sight.ticks<1||sight.ticks>40)
            throw new AssertionError("OpeningLedge landingSight must predict a bounded landing tick.");
        assertNear("OpeningLedge landingSight pitch",
                sight.pitch,(float)Math.toDegrees(Math.atan2(1.62,.43)),.01f);

        CameraPathPlan plan=new CameraPathPlan(80000,0,24000,60000,77600,
                0,90,20,25,30,1.0,false,0,0,0,true,3.0,false,0,
                true,.65,3.0,.016);
        if(!plan.beginOpeningLookDown(100,sight.ticks,20.0f,sight.pitch,.43))
            throw new AssertionError("Opening look-down must arm for an active opener path.");
        if(plan.beginOpeningLookDown(200,sight.ticks,20.0f,sight.pitch,.43))
            throw new AssertionError("Opening look-down must arm only once per segment.");
        assertNear("Opening look-down starts at current pitch",
                plan.openingGroundPitchAt(100,5.0f),20.0f,.001f);
        float descending=plan.openingGroundPitchAt(4000,20.0f);
        if(!(descending>20.0f&&descending<=sight.pitch+.01f))
            throw new AssertionError("Opening look-down must ease toward the predicted landing sight.");
    }

    private static void testOpeningRunwayHandoffAndApproach() {
        final OpeningLedgePlanner.Block ledge=new OpeningLedgePlanner.Block(0,4,0);
        final OpeningLedgePlanner.Runway runway=new OpeningLedgePlanner.Runway(ledge,0,1);
        final OpeningLedgePlanner.Surface footing=new OpeningLedgePlanner.Surface(ledge,5.0);
        OpeningLedgePlanner.SurfaceProbe probe=new OpeningLedgePlanner.SurfaceProbe() {
            @Override public OpeningLedgePlanner.Surface supportAt(
                    OpeningLedgePlanner.Vec3 point,OpeningLedgePlanner.Surface previous,double maxStep) {
                if(point.x<.0||point.x>1.0||point.z<.0||point.z>1.0)return null;
                return new OpeningLedgePlanner.Surface(new OpeningLedgePlanner.Block(0,4,0),5.0);
            }
            @Override public boolean faceOpen(OpeningLedgePlanner.Block block,int outX,int outZ) { return true; }
        };
        if(!OpeningLedgePlanner.runwayContinues(footing,
                new OpeningLedgePlanner.Vec3(.5,5.0,.25),0.0f,probe))
            throw new AssertionError("Opening runway should continue on directly supported rear sample.");
        if(!OpeningLedgePlanner.runwayContinues(footing,
                new OpeningLedgePlanner.Vec3(1.1,5.0,.25),0.0f,probe))
            throw new AssertionError("Opening cardinal lane should tolerate a side-overhang when inner strip remains supported.");
        if(OpeningLedgePlanner.runwayContinues(footing,
                new OpeningLedgePlanner.Vec3(1.1,5.0,.25),12.0f,probe))
            throw new AssertionError("Diagonal lane must not use cardinal-only side-overhang fallback.");

        OpeningLedgePlanner.PlayerState player=new OpeningLedgePlanner.PlayerState(
                new OpeningLedgePlanner.Vec3(.5,5.0,.5),
                new OpeningLedgePlanner.Vec3(.0,0,.1),
                new OpeningLedgePlanner.Aabb(.2,5,.2,.8,6.8,.8),
                0.0f,.6,.6,.1,0,true);
        OpeningLedgePlanner.Runway resolved=OpeningLedgePlanner.atTakeoff(
                ledge,player,runway,false,false,probe);
        if(resolved.outwardZ!=1||resolved.outwardX!=0)
            throw new AssertionError("At-takeoff must retain the planned runway face when still supported.");

        // At a two-row seam, preserve the planned row only while the player's
        // bounding box overlaps the seam and its lateral velocity enters it.
        OpeningLedgePlanner.Runway adjacent=new OpeningLedgePlanner.Runway(
                new OpeningLedgePlanner.Block(1,4,0),0,1);
        OpeningLedgePlanner.PlayerState enteringSeam=new OpeningLedgePlanner.PlayerState(
                new OpeningLedgePlanner.Vec3(.95,5.0,.5),
                new OpeningLedgePlanner.Vec3(.12,0,.1),
                new OpeningLedgePlanner.Aabb(.7,5,.2,1.3,6.8,.8),
                0.0f,.6,.6,.1,0,true);
        OpeningLedgePlanner.Runway kept=OpeningLedgePlanner.atTakeoff(
                ledge,enteringSeam,adjacent,false,false,probe);
        if(kept.ledge.x!=1)
            throw new AssertionError("At-takeoff must keep the planned adjacent row during a supported seam crossing.");

        OpeningLedgePlanner.PlayerState leavingSeam=new OpeningLedgePlanner.PlayerState(
                new OpeningLedgePlanner.Vec3(.95,5.0,.5),
                new OpeningLedgePlanner.Vec3(-.12,0,.1),
                new OpeningLedgePlanner.Aabb(.7,5,.2,1.3,6.8,.8),
                0.0f,.6,.6,.1,0,true);
        OpeningLedgePlanner.Runway rejected=OpeningLedgePlanner.atTakeoff(
                ledge,leavingSeam,adjacent,false,false,probe);
        if(rejected.ledge.x!=0)
            throw new AssertionError("At-takeoff must reject the adjacent row when lateral momentum leaves the seam.");

        OpeningLedgePlanner.Runway partialRejected=OpeningLedgePlanner.atTakeoff(
                ledge,enteringSeam,adjacent,true,false,probe);
        if(partialRejected.ledge.x!=0)
            throw new AssertionError("Partial blocks must disable the full-block seam handoff.");

        final BridgeAimPlanner.Face face=new BridgeAimPlanner.Face(0,4,0,0,0,1);
        boolean can=OpeningLedgePlanner.canApproach(runway,
                new OpeningLedgePlanner.Vec3(.5,6.62,-3.0),0.0f,
                new OpeningLedgePlanner.LocalBox[]{new OpeningLedgePlanner.LocalBox(0,0,0,1,1,1)},
                5.0,new OpeningLedgePlanner.Raycaster() {
                    @Override public OpeningLedgePlanner.Hit raycast(
                            OpeningLedgePlanner.Vec3 start,OpeningLedgePlanner.Vec3 end) {
                        return new OpeningLedgePlanner.Hit(face,new OpeningLedgePlanner.Vec3(.5,4.5,1.0));
                    }
                },new OpeningLedgePlanner.PlacementValidator() {
                    @Override public boolean canPlace(OpeningLedgePlanner.Hit hit,boolean live) { return true; }
                });
        if(!can)throw new AssertionError("Opening canApproach must accept a valid preview face.");
        if(OpeningLedgePlanner.canApproach(runway,new OpeningLedgePlanner.Vec3(.5,6.62,-3),
                180.0f,new OpeningLedgePlanner.LocalBox[]{new OpeningLedgePlanner.LocalBox(0,0,0,1,1,1)},
                5.0,null,null))
            throw new AssertionError("Opening canApproach must reject approach from behind the ledge.");
    }

    private static void testOpeningLedgeDescendingInput() {
        int input = OpeningLedgePlanner.descendingInput(8,-.22,.265,.465,.295,true);
        if (input < -1 || input > 1)
            throw new AssertionError("OpeningLedge descending input must be a vanilla forward/neutral/back key.");
        int shortFlight = OpeningLedgePlanner.descendingInput(1,-.22,.265,.465,.295,true);
        if (shortFlight != 1)
            throw new AssertionError("OpeningLedge must keep forward input when fewer than two descent ticks remain.");
    }

    private static void testOpeningLedgeExposedFaceAim() {
        final OpeningLedgePlanner.Block ledge = new OpeningLedgePlanner.Block(0, 0, 4);
        final BridgeAimPlanner.Face required = new BridgeAimPlanner.Face(0, 0, 4, 0, 0, -1);
        OpeningLedgePlanner.LocalBox[] shape = {
                new OpeningLedgePlanner.LocalBox(0, 0, 0, 1, 1, 1)
        };
        OpeningLedgePlanner.Angles aim = OpeningLedgePlanner.findAngles(
                ledge, 0, -1, shape, new OpeningLedgePlanner.Vec3(.5, 1.62, .5),
                0, 4.5, .5, false,
                new OpeningLedgePlanner.Raycaster() {
                    @Override public OpeningLedgePlanner.Hit raycast(OpeningLedgePlanner.Vec3 start,
                                                                       OpeningLedgePlanner.Vec3 end) {
                        return new OpeningLedgePlanner.Hit(required,
                                new OpeningLedgePlanner.Vec3(.5, .5, 4));
                    }
                },
                new OpeningLedgePlanner.PlacementValidator() {
                    @Override public boolean canPlace(OpeningLedgePlanner.Hit hit, boolean live) {
                        return !live && required.same(hit.face);
                    }
                });
        if (aim == null) throw new AssertionError("OpeningLedge must find a reachable exact collision-face target.");
        assertNear("OpeningLedge exposed-face yaw", aim.yaw, 0, .001);
        assertFinite("OpeningLedge exposed-face pitch", aim.pitch);
    }

    private static void testOpeningLedgeApproachYaw() {
        OpeningLedgePlanner.Vec3 centered = new OpeningLedgePlanner.Vec3(.5, 0, 0);
        OpeningLedgePlanner.Vec3 still = new OpeningLedgePlanner.Vec3(0, 0, 0);
        float noCorrection = OpeningLedgePlanner.approachYaw(centered, 0, still, 0, 0, 0, 0, -1);
        assertNear("OpeningLedge centered approach", noCorrection, 0, .001);
        OpeningLedgePlanner.Vec3 offLane = new OpeningLedgePlanner.Vec3(1.5, 0, 0);
        float correction = OpeningLedgePlanner.approachYaw(offLane, 0, still, 0, 0, 0, 0, -1);
        assertNear("OpeningLedge clamped lateral correction", correction, 5, .001);

        BridgeAimRuntimeAdapter.reset();
        MockAimMinecraft mc = new MockAimMinecraft();
        MockAimPlayer player = new MockAimPlayer();
        player.posX = 1.5;
        BridgeAimRuntimeAdapter.begin(mc, player, "OPENING", 0.0f);
        float correctedStart = BridgeAimRuntimeAdapter.adjustOpeningYaw(player, 0.0f);
        float correctedMid = BridgeAimRuntimeAdapter.adjustOpeningYaw(player, 20.0f);
        assertNear("OpeningLedge correction is fixed for the entire camera stroke",
                correctedMid - correctedStart, 20.0f, .001);
        BridgeAimRuntimeAdapter.reset();
    }

    private static void testBridgeAimFacePatternsAndPhysics() {
        BridgeAimPlanner.Face root = new BridgeAimPlanner.Face(0,0,4,0,0,-1);
        assertNear("speed placement contact 0", BridgeAimRuntimeAdapter.speedPlacementFaceIndex(0), 0, .001);
        assertNear("speed placement contact 1", BridgeAimRuntimeAdapter.speedPlacementFaceIndex(1), 1, .001);
        assertNear("speed placement contact 2", BridgeAimRuntimeAdapter.speedPlacementFaceIndex(2), 2, .001);
        assertNear("speed placement contact 3 uses cap face", BridgeAimRuntimeAdapter.speedPlacementFaceIndex(3), 4, .001);
        assertNear("speed placement contact 4 uses side face", BridgeAimRuntimeAdapter.speedPlacementFaceIndex(4), 3, .001);
        assertNear("speed placement overflow", BridgeAimRuntimeAdapter.speedPlacementFaceIndex(5), -1, .001);
        assertNear("capLast contact 3 stays face 3", BridgeAimRuntimeAdapter.speedPlacementFaceIndex(3, true), 3, .001);
        assertNear("capLast contact 4 stays face 4", BridgeAimRuntimeAdapter.speedPlacementFaceIndex(4, true), 4, .001);
        assertNear("default contact 3 swaps to face 4", BridgeAimRuntimeAdapter.speedPlacementFaceIndex(3, false), 4, .001);
        BridgeAimPlanner.Face recoveryRise0 = BridgeAimPlanner.faceFor(root, BridgeAimPlanner.Pattern.RECOVERY, 0, 0);
        assertNear("recovery rise0 first face is top", recoveryRise0.sy, 1, .001);
        BridgeAimPlanner.Face recoveryRise2 = BridgeAimPlanner.faceFor(root, BridgeAimPlanner.Pattern.RECOVERY, 2, 2);
        assertNear("recovery rise2 second horizontal face y", recoveryRise2.y, 0, .001);
        assertNear("recovery rise2 second horizontal face z", recoveryRise2.z, 2, .001);
        BridgeAimPlanner.Face recoveryRise3 = BridgeAimPlanner.faceFor(root, BridgeAimPlanner.Pattern.RECOVERY, 3, 3);
        assertNear("recovery rise3 top face y", recoveryRise3.y, 0, .001);
        assertNear("recovery rise3 top face z", recoveryRise3.z, 1, .001);
        BridgeAimPlanner.Face speed3 = BridgeAimPlanner.faceFor(root, BridgeAimPlanner.Pattern.SPEED, 3, 1);
        assertNear("speedFace[3].x", speed3.x, 0, .001);
        assertNear("speedFace[3].y", speed3.y, 1, .001);
        assertNear("speedFace[3].z", speed3.z, 2, .001);
        assertNear("speedFace[3].sideX", speed3.sx, 0, .001);
        assertNear("speedFace[3].sideY", speed3.sy, 0, .001);
        assertNear("speedFace[3].sideZ", speed3.sz, -1, .001);

        BridgeAimPlanner.Face flatSpeed3 = BridgeAimPlanner.faceFor(root, BridgeAimPlanner.Pattern.FLAT_SPEED, 3, 1);
        assertNear("flatSpeedFace[3].y", flatSpeed3.y, 0, .001);
        assertNear("flatSpeedFace[3].z", flatSpeed3.z, 2, .001);
        assertNear("flatSpeedFace[3].sideY", flatSpeed3.sy, 1, .001);

        BridgeAimPlanner.Face recovery2 = BridgeAimPlanner.faceFor(root, BridgeAimPlanner.Pattern.RECOVERY, 2, 1);
        assertNear("recoveryFace[2].y", recovery2.y, 1, .001);
        assertNear("recoveryFace[2].z", recovery2.z, 3, .001);

        java.util.Set<String> placed = new java.util.HashSet<String>();
        for (int i=0;i<4;i++) {
            BridgeAimPlanner.Face f=BridgeAimPlanner.faceFor(root,BridgeAimPlanner.Pattern.SPEED,i,1);
            placed.add(f.destinationX()+":"+f.destinationY()+":"+f.destinationZ());
        }
        if (!BridgeAimPlanner.needsCenterBlock(root, placed))
            throw new AssertionError("needsCenterBlock must recognize the four original speed supports.");

        BridgeAimPlanner.Vec3 predicted = BridgeAimPlanner.predictedAirEye(
                new BridgeAimPlanner.Vec3(0,2,0), new BridgeAimPlanner.Vec3(0,0,0),
                new BridgeAimPlanner.Vec3(0,0,0.1), 2, true, null);
        assertNear("predicted eye z", (float)predicted.z, 0.291f, .002);

        boolean leaves = BridgeAimPlanner.wouldLeaveFooting(
                new BridgeAimPlanner.Vec3(.5,1,-3.9), new BridgeAimPlanner.Vec3(0,0,-.2),
                .6, new BridgeAimPlanner.Vec3(.5,.5,.5), 2, new BridgeAimPlanner.Vec3(0,0,-1));
        if (!leaves) throw new AssertionError("wouldLeaveFooting should detect the original overhang case.");

        final BridgeAimPlanner.Face top = BridgeAimPlanner.faceFor(root, BridgeAimPlanner.Pattern.SPEED, 1, 1);
        float topPitch = BridgeAimPlanner.pitch(
                new BridgeAimPlanner.Vec3(.5,1.62,.5), top,
                new BridgeAimPlanner.Vec3(0,0,-1), new BridgeAimPlanner.Vec3(0,0,1),
                .5, Float.NaN, 4.5,
                new BridgeAimPlanner.Raycaster() {
                    @Override public BridgeAimPlanner.Face raycast(BridgeAimPlanner.Vec3 from, BridgeAimPlanner.Vec3 to) {
                        return top;
                    }
                });
        assertFinite("top-face pitch with horizontal outward", topPitch);
        if (!(topPitch > 0)) throw new AssertionError("top-face solver should produce positive downward pitch for a player above the block, while measuring horizontal run along the ledge outward axis.");
    }

    private static void testSprintBridgeMovementTimingPrimitives() {
        assertNear("classic stride target cap", (float)SpeedFinishPlanner.classicStrideTarget(
                false,true,true,3.4,.5), .5f, .0001);
        assertNear("classic stride target edge", (float)SpeedFinishPlanner.classicStrideTarget(
                false,true,true,.2,.5), .4f, .0001);
        if(!Double.isNaN(SpeedFinishPlanner.classicStrideTarget(true,true,true,.2,.5)))
            throw new AssertionError("Four-block speed must not use the classic stride target.");
        assertNear("reachable extension before readiness", (float)SpeedFinishPlanner.reachableLandingExtension(
                .57,.2,.1), 0f, .0001);
        assertNear("reachable extension at full readiness", (float)SpeedFinishPlanner.reachableLandingExtension(
                .74,.2,.1), .3f, .0001);
        assertNear("approach side sector one", SpeedFinishPlanner.approachSideSector(
                true,20,100,200), 1f, .001);
        assertNear("approach side sector two", SpeedFinishPlanner.approachSideSector(
                true,45,100,200), 2f, .001);
        assertNear("approach side sector ended", SpeedFinishPlanner.approachSideSector(
                true,45,201,200), 0f, .001);
        if(!SpeedFinishPlanner.coastAt(105,100,110,200,210))
            throw new AssertionError("Speed coast window should be active.");
        if(!SpeedFinishPlanner.coastAt(205,100,110,200,210))
            throw new AssertionError("Landing coast window should be active.");
        if(SpeedFinishPlanner.coastAt(150,100,110,200,210))
            throw new AssertionError("Coast must be inactive outside both source windows.");
        assertNear("placement fraction midpoint", (float)SpeedFinishPlanner.placementFraction(
                50,0,100), .5f, .0001);
        assertNear("placement fraction clamps", (float)SpeedFinishPlanner.placementFraction(
                150,0,100), 1f, .0001);
        assertNear("finish yaw start", SpeedFinishPlanner.lastBlockYaw(
                10,8,0,0,100,0,false), 10f, .0001);
        assertNear("quadratic finish yaw end", SpeedFinishPlanner.lastBlockYaw(
                10,8,100,0,100,0,true), 18f, .0001);
        assertNear("finish yaw rate after end", (float)SpeedFinishPlanner.lastBlockYawRate(
                8,101,0,100,0,true), 0f, .0001);
        assertNear("finish yaw acceleration after end", (float)SpeedFinishPlanner.lastBlockYawAcceleration(
                8,101,0,100,0,true), 0, .0001);
    }

    private static void assertFinite(String label, float actual) {
        if (Float.isNaN(actual) || Float.isInfinite(actual))
            throw new AssertionError(label + " must be finite, got " + actual);
    }
    private static void testClassicReboundSearch() {
        if(!SpeedFinishPlanner.ClassicReboundPlanner.needsStraightInput(-.061)
                || SpeedFinishPlanner.ClassicReboundPlanner.needsStraightInput(-.059))
            throw new AssertionError("ClassicRebound straight-input threshold drifted.");
        assertNear("center rebound angle lower clamp",
                (float)SpeedFinishPlanner.ClassicReboundPlanner.centerAngle(-20),-10,.001);
        assertNear("center rebound angle upper clamp",
                (float)SpeedFinishPlanner.ClassicReboundPlanner.centerAngle(20),10,.001);
        double a=SpeedFinishPlanner.ClassicReboundPlanner.score(2.1,.12,.18,.01,-24,0,
                true,false,false,false,.10,0,Double.NaN,false);
        double b=SpeedFinishPlanner.ClassicReboundPlanner.score(2.1,.12,.18,.01,-24,0,
                true,false,false,false,.10,0,Double.NaN,false);
        if(!Double.isFinite(a)||Math.abs(a-b)>1e-12)
            throw new AssertionError("ClassicRebound score must be finite and deterministic.");
        SpeedFinishPlanner.ClassicReboundPlanner.Launch launch=SpeedFinishPlanner.ClassicReboundPlanner.choose(
                2.1,.12,.18,.01,-18,0,.10,0,-22,Double.NaN,false);
        if(launch==null||!Double.isFinite(launch.yaw)||!Double.isFinite(launch.cost)
                ||launch.yaw> -17.999||launch.yaw< -34.01)
            throw new AssertionError("ClassicRebound search returned invalid candidate: yaw="+launch.yaw+", cost="+launch.cost);
        SpeedFinishPlanner.ClassicReboundPlanner.Launch centered=SpeedFinishPlanner.ClassicReboundPlanner.choose(
                2.1,.12,.18,.01,-18,0,0,0,-22,Double.NaN,true);
        if(centered==null||!Double.isFinite(centered.cost))
            throw new AssertionError("Centered ClassicRebound search failed.");
    }

    private static void assertNear(String label, float actual, float expected, double tolerance) {
        if (Float.isNaN(actual) || Math.abs(actual - expected) > tolerance)
            throw new AssertionError(label + ": expected " + expected + ", got " + actual);
    }
}