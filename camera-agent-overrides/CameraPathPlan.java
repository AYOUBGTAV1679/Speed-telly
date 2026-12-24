package dev.ayoub.replay;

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
    private final FlatLine flatLine;
    private final boolean useFlatLine, useSpeedPitch, openingMode;
    private final double openingCornerRadius, openingEntryRate;
    private final long backStart, backEnd, forwardStart, forwardEnd, totalSamples;
    private final float baseYaw, turn, startPitch, middlePitch, endPitch;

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
        this.startPitch=clampPitch(startPitch);this.middlePitch=clampPitch(middlePitch);this.endPitch=clampPitch(endPitch);
        this.useFlatLine=flatLineMode;this.useSpeedPitch=speedPitchMode;
        this.openingMode=openingMode;
        this.openingCornerRadius=Math.max(0,openingCornerRadius);
        this.openingEntryRate=Math.max(0,openingEntryRate);
        int backDuration=(int)Math.max(1L,this.backEnd-this.backStart);
        back.begin(this.backStart,backDuration,baseYaw,this.startPitch,baseYaw+turn,this.middlePitch,0.0,.65,pitchBow);
        if(flatLineMode) back.useSweepSpeed(openingMode ? flatSweepPeak + .23 : flatSweepPeak);
        else back.usePlacementStroke(mix,centered);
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
            forward.useReferenceStroke(false,mix,true);
            if(incomingYawRate!=0)forward.continueReferenceStroke(incomingYawRate,incomingYawAcceleration);
        }
        forward.setRhythm(-rhythm);
        forward.setTimeBias(timeBias);
        if(speedPitchMode){
            backPitch.approach(this.backStart,this.backEnd,this.startPitch,this.middlePitch,pitchBias);
            forwardPitch.approach(this.forwardStart,this.forwardEnd,this.middlePitch,this.endPitch,-pitchBias*.5);
        }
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
    private static long clamp(long v,long lo,long hi){if(hi<lo)return lo;return Math.max(lo,Math.min(hi,v));}
    private static float clampPitch(float p){if(Float.isNaN(p)||Float.isInfinite(p))return 0;return Math.max(-90,Math.min(90,p));}
}