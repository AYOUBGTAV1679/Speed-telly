package dev.ayoub.replay;

import dev.ayoub.replay.motion.BridgeAimPlanner;
import dev.ayoub.replay.motion.FlatLine;
import dev.ayoub.replay.motion.SpeedPitch;
import dev.ayoub.replay.motion.TurnPath;

/** Composes the original Speed Telly camera trajectories on its 8,000-sample/sec clock. */
public final class CameraPathPlan {
    public static final int SAMPLES_PER_SECOND = TurnPath.SAMPLES_PER_TICK * 20;
    private final TurnPath back = new TurnPath();
    private final TurnPath forward = new TurnPath();
    private final SpeedPitch backPitch = new SpeedPitch();
    private final SpeedPitch forwardPitch = new SpeedPitch();
    private final SpeedPitch openingGroundPitch = new SpeedPitch();
    private boolean openingGroundLookArmed;
    private final FlatLine flatLine;
    private final boolean useFlatLine, useSpeedPitch, openingMode;
    private final double openingCornerRadius, openingEntryRate;
    private final long backStart, backEnd, forwardStart, forwardEnd, totalSamples;
    private final float baseYaw, turn, startPitch, middlePitch, endPitch;
    private final double placementMix, placementRhythm, placementTimeBias;
    private final boolean centeredPlacement;

    public CameraPathPlan(long totalSamples,long backStart,long backEnd,long forwardStart,long forwardEnd,
            float baseYaw,float turn,float startPitch,float middlePitch,float endPitch,
            double mix,boolean centered,double rhythm,double timeBias,double pitchBow,
            boolean flatLineMode,double flatBend,boolean speedPitchMode,double pitchBias) {
        this(totalSamples,backStart,backEnd,forwardStart,forwardEnd,baseYaw,turn,startPitch,middlePitch,endPitch,
                mix,centered,rhythm,timeBias,pitchBow,flatLineMode,flatBend,speedPitchMode,pitchBias,
                false,.65,0,0);
    }

    public CameraPathPlan(long totalSamples,long backStart,long backEnd,long forwardStart,long forwardEnd,
            float baseYaw,float turn,float startPitch,float middlePitch,float endPitch,
            double mix,boolean centered,double rhythm,double timeBias,double pitchBow,
            boolean flatLineMode,double flatBend,boolean speedPitchMode,double pitchBias,
            boolean openingMode,double flatSweepPeak,double openingCornerRadius,double openingEntryRate) {
        this.totalSamples=Math.max(1L,totalSamples);
        this.backStart=clamp(backStart,0,this.totalSamples);
        this.backEnd=clamp(backEnd,this.backStart+1,this.totalSamples);
        this.forwardStart=clamp(forwardStart,this.backEnd,this.totalSamples-1);
        this.forwardEnd=clamp(forwardEnd,this.forwardStart+1,this.totalSamples);
        this.baseYaw=baseYaw;this.turn=turn;
        this.placementMix=Math.max(0.0,Math.min(2.0,mix));
        this.centeredPlacement=centered;
        this.placementRhythm=Math.max(-.10,Math.min(.10,rhythm));
        this.placementTimeBias=timeBias;
        this.startPitch=clampPitch(startPitch);this.middlePitch=clampPitch(middlePitch);this.endPitch=clampPitch(endPitch);
        this.useFlatLine=flatLineMode;this.useSpeedPitch=speedPitchMode;
        this.openingMode=openingMode;
        this.openingCornerRadius=Math.max(0,openingCornerRadius);
        this.openingEntryRate=Math.max(0,openingEntryRate);
        int backDuration=(int)Math.max(1L,this.backEnd-this.backStart);
        back.begin(this.backStart,backDuration,baseYaw,this.startPitch,baseYaw+turn,this.middlePitch,0.0,.65,pitchBow);
        if(flatLineMode) back.useSweepSpeed(openingMode ? flatSweepPeak + .23 : flatSweepPeak);
        else back.usePlacementStroke(this.placementMix,this.centeredPlacement);
        back.setRhythm(rhythm);back.setTimeBias(timeBias);
        int forwardDuration=(int)Math.max(1L,this.forwardEnd-this.forwardStart);
        if(flatLineMode){
            FlatLine.Arc arc=new FlatLine.Arc(baseYaw,this.startPitch,baseYaw+turn,flatBend,false);
            flatLine=new FlatLine(this.backStart,backDuration,arc,this.startPitch,this.middlePitch,0.0f);
            // Match SprintBridge's flat return: carry the FlatLine's terminal
            // angular velocity into the rounded opening-return stroke.
            forward.beginOpeningReturn(this.forwardStart,forwardDuration,baseYaw+turn,this.middlePitch,
                    baseYaw,this.endPitch,flatLine,this.backEnd,.65);
            forward.setOpeningPitchArc(pitchBow);
        }else{
            flatLine=null;
            double incomingYawRate=this.forwardStart==this.backEnd && this.backEnd>0
                    ? back.yawAt(this.backEnd)-back.yawAt(this.backEnd-1) : 0.0;
            double incomingYawAcceleration=this.backEnd>1
                    ? incomingYawRate-(back.yawAt(this.backEnd-1)-back.yawAt(this.backEnd-2)) : 0.0;
            forward.begin(this.forwardStart,forwardDuration,baseYaw+turn,this.middlePitch,
                    baseYaw,this.endPitch,incomingYawRate,.65,pitchBow);
            forward.useReferenceStroke(false,this.placementMix,true);
            if(incomingYawRate!=0)forward.continueReferenceStroke(incomingYawRate,incomingYawAcceleration);
        }
        forward.setRhythm(-rhythm);
        forward.setTimeBias(timeBias);
        if(speedPitchMode){
            backPitch.approach(this.backStart,this.backEnd,this.startPitch,this.middlePitch,pitchBias);
            forwardPitch.approach(this.forwardStart,this.forwardEnd,this.middlePitch,this.endPitch,-pitchBias*.5);
        }
    }
    public boolean isCenteredPlacement() { return centeredPlacement; }
    public boolean isOpeningMode() { return openingMode; }
    public double placementMix() { return placementMix; }

    /** Stable opener look-ahead value in the source's [.32,.54] block range. */
    public double openingLookAhead() { return .32 + .22 * (placementMix / 2.0); }

    /**
     * Arm SprintBridge.beginOpeningLookDown() once the opener actually leaves
     * the runway. The random quarter-tick lead is represented by its midpoint;
     * all pitch timing and easing remain in the source SpeedPitch implementation.
     */
    public synchronized boolean beginOpeningLookDown(long sample,int landingTicks,
            float from,float sightPitch,double ahead) {
        if(!openingMode||openingGroundLookArmed||landingTicks<1
                ||!finite(from)||!finite(sightPitch)||!finite(ahead)||ahead<=0)return false;
        double variation=Math.max(0.0,Math.min(1.0,(ahead-.32)/.22));
        long landing=sample+(long)landingTicks*TurnPath.SAMPLES_PER_TICK;
        long nearLanding=landing-TurnPath.SAMPLES_PER_TICK/8;
        float ground=Math.max(from,sightPitch);
        double degreesPerTick=3.6+.6*variation;
        long gradual=sample+(long)Math.ceil(1.5*(ground-from)*TurnPath.SAMPLES_PER_TICK/degreesPerTick);
        openingGroundPitch.lookTowardGround(sample,Math.max(nearLanding,gradual),from,ground,
                1.8+1.2*variation,TurnPath.SAMPLES_PER_TICK*(5+3*variation));
        openingGroundLookArmed=true;
        return true;
    }

    public synchronized boolean openingGroundLookArmed() { return openingGroundLookArmed; }

    public synchronized float openingGroundPitchAt(long sample,float fallback) {
        return openingGroundLookArmed?clampPitch(openingGroundPitch.at(sample)):fallback;
    }

    public float[] poseAt(long rawSample){
        long sample=clamp(rawSample,0,totalSamples);
        if(sample<backStart)return new float[]{baseYaw,startPitch};
        if(sample<=backEnd){
            // The initial flat/opening turn is the original TurnPath sweep.
            // FlatLine is created for the later placement/return stroke, not to
            // replace the first back-turn yaw/pitch trajectory.
            float p=useSpeedPitch?backPitch.at(sample):back.pitchAt(sample);
            if(openingMode) p=back.openingCornerPitch(sample,p,openingCornerRadius,openingEntryRate);
            float y=back.yawAt(sample);
            return new float[]{y,clampPitch(p)};
        }
        if(sample<forwardStart)return new float[]{baseYaw+turn,middlePitch};
        if(sample<=forwardEnd){
            float p=useSpeedPitch?forwardPitch.at(sample):forward.pitchAt(sample);
            return new float[]{forward.yawAt(sample),clampPitch(p)};
        }
        return new float[]{baseYaw,endPitch};
    }
    /**
     * Per-physics-tick movement-input prediction from SprintBridge.predictEntryInputs().
     * Uses the exact 400-sample tick clock and the active placement TurnPath,
     * then applies the original 45-degree direction sectors and sprint cutoff.
     *
     * The bridge app does not expose approachSideTick/approachBackTick,
     * approachSideSector(), postFlatLeadIn() or tightRebound handoff state;
     * those game-controller-specific adjustments are intentionally not guessed.
     */
    public BridgeAimPlanner.Vec3[] predictEntryInputs(long frameSample,int waitTicks,
            float liveYaw,int returnSign,boolean recoveringFromFour,boolean sprinting) {
        return predictEntryInputs(frameSample,waitTicks,liveYaw,returnSign,recoveringFromFour,
                sprinting,-1L,-1L,-1L);
    }

    /** Source-clock variant for sideAirEnd/approachSideTick/approachBackTick. */
    public BridgeAimPlanner.Vec3[] predictEntryInputs(long frameSample,int waitTicks,
            float liveYaw,int returnSign,boolean recoveringFromFour,boolean sprinting,
            long sideAirEnd,long approachSideTick,long approachBackTick) {
        final int entryTicks=3;
        final int wait=Math.max(0,Math.min(8,waitTicks));
        final long start=(long)wait*TurnPath.SAMPLES_PER_TICK;
        final float initialYaw=wait>0?poseAt(frameSample+start)[0]:liveYaw;
        final float targetYaw=baseYaw+turn;
        final float endYaw=directedYaw(initialYaw,targetYaw,-returnSign);
        TurnPath path=new TurnPath();
        path.begin(start,entryTicks*TurnPath.SAMPLES_PER_TICK,initialYaw,0,endYaw,0);
        path.usePlacementStroke(placementMix,centeredPlacement && !openingMode);
        path.setRhythm(placementRhythm);
        path.setTimeBias(placementTimeBias);
        BridgeAimPlanner.Vec3[] inputs=new BridgeAimPlanner.Vec3[entryTicks+wait];
        boolean sprint=sprinting;
        for(int i=0;i<inputs.length;i++) {
            long time=(long)(i+1)*TurnPath.SAMPLES_PER_TICK;
            float yaw=time<=start && wait>0?poseAt(frameSample+time)[0]:path.yawAt(time);
            double relativeAngle=Math.abs(wrapYaw(yaw-baseYaw));
            int sector=Math.max(0,(int)Math.round(relativeAngle/45.0));
            long absoluteTime=frameSample+time;
            // SprintBridge.approachSideSector(): 32/67.5-degree side-air bands.
            if(sideAirEnd>=0L&&absoluteTime<=sideAirEnd) {
                int approachSector=relativeAngle<32.0?1:relativeAngle<67.5?2:0;
                sector=Math.max(sector,approachSector);
            }
            if(absoluteTime==approachSideTick)sector=2;
            if(absoluteTime==approachBackTick)sector=4;
            double angle=Math.toRadians(yaw+returnSign*sector*45.0);
            boolean sprintStep=sprint && (recoveringFromFour || sector<2);
            double magnitude=sprintStep?.02548:.0196;
            inputs[i]=new BridgeAimPlanner.Vec3(-Math.sin(angle)*magnitude,0,Math.cos(angle)*magnitude);
            if(sector>=2)sprint=false;
        }
        return inputs;
    }

    /** Return-turn sign from the chosen placement sweep (positive yaw is right). */
    public int sourceReturnSign() {
        if(turn>0.001f)return -1;
        if(turn< -0.001f)return 1;
        return 1;
    }

    private static float directedYaw(float current,float target,int direction) {
        float end=current+wrapYaw(target-current);
        if(direction*(end-current)<-90.0f)end+=direction*360.0f;
        return end;
    }

    private static float wrapYaw(float value) {
        value%=360.0f;
        if(value>=180.0f)value-=360.0f;
        if(value< -180.0f)value+=360.0f;
        return value;
    }

    private static long clamp(long v,long lo,long hi){if(hi<lo)return lo;return Math.max(lo,Math.min(hi,v));}
    private static boolean finite(double v){return !Double.isNaN(v)&&!Double.isInfinite(v);}
    private static float clampPitch(float p){if(Float.isNaN(p)||Float.isInfinite(p))return 0;return Math.max(-90,Math.min(90,p));}
}