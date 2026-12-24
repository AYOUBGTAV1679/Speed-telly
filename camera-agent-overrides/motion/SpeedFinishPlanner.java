package dev.ayoub.replay.motion;

/**
 * Minecraft-independent port of the SpeedFinish camera sight planner.
 *
 * Input is a predicted eye/body trajectory captured by the runtime adapter.
 * The planner owns no Minecraft classes and never sends OS mouse input.
 */
public final class SpeedFinishPlanner {
    /**
     * Exact source rule from SprintBridge.classicStrideTarget().
     * NaN means the source controller has no active landing target.
     */
    public static double classicStrideTarget(boolean fourBlockSpeed,boolean ordinarySpeed,
            boolean hasLandingTarget,double lastLandingEdge,double edgeTravelOffset) {
        if(fourBlockSpeed||!ordinarySpeed||!hasLandingTarget||!finite(lastLandingEdge))
            return Double.NaN;
        return Math.min(edgeTravelOffset,lastLandingEdge+.200);
    }

    /** Exact smoothstep extension from SprintBridge.reachableLandingExtension(). */
    public static double reachableLandingExtension(double along,double edgeTravelOffset,
            double landingCorrection) {
        double ready=clamp((along-.57)/.17,0,1);
        return Math.max(0,edgeTravelOffset+landingCorrection)*ready*ready*(3-2*ready);
    }

    /** Source's two-sector lateral approach steering window. */
    public static int approachSideSector(boolean ordinarySpeed,double angle,long time,long sideAirEnd) {
        if(!ordinarySpeed||time>sideAirEnd||angle>=67.5||!finite(angle))return 0;
        return angle<32?1:2;
    }

    public static boolean landingCoastAt(long at,long coastBeforeLanding,long coastLandingEnd) {
        return at>=coastBeforeLanding&&at<=coastLandingEnd;
    }

    public static boolean coastAt(long at,long speedCoastStart,long speedCoastUntil,
            long coastBeforeLanding,long coastLandingEnd) {
        return at>=speedCoastStart&&at<=speedCoastUntil
                ||landingCoastAt(at,coastBeforeLanding,coastLandingEnd);
    }

    /** Source placement lead progress for ordinary (non-cap, non-four-block) finish. */
    public static double placementFraction(long time,long start,long end) {
        return clamp((time-start)/(double)Math.max(1L,end-start),0,1);
    }

    public static float lastBlockYaw(float speedYaw,float yawLead,long time,long start,long end,
            double easing,boolean quadraticFinish) {
        if(start<0)return speedYaw;
        double t=placementFraction(time,start,end);
        double progress=quadraticFinish?t*t:placementProgress(t,easing);
        return speedYaw+yawLead*(float)progress;
    }

    public static double lastBlockYawRate(double yawLead,long time,long start,long end,
            double easing,boolean quadraticFinish) {
        if(start<0||time>end||end<=start)return 0;
        double span=end-start,t=placementFraction(time,start,end);
        double rate=quadraticFinish?2*t:placementSlope(t,easing);
        return yawLead*rate/span;
    }

    public static double lastBlockYawAcceleration(double yawLead,long time,long start,long end,
            double easing,boolean quadraticFinish) {
        if(start<0||time>end||end<=start)return 0;
        double span=end-start,t=placementFraction(time,start,end);
        double acceleration=quadraticFinish?2:placementAcceleration(t,easing);
        return yawLead*acceleration/(span*span);
    }

    /** Exact SpeedFinish placement easing copied from the source camera planner. */
    public static double placementProgress(double t,double ease) {
        return t*t*t*(1-(1-ease)*t*(1-t));
    }
    public static double placementSlope(double t,double ease) {
        return t*t*(3+(1-ease)*t*(5*t-4));
    }
    public static double placementAcceleration(double t,double ease) {
        return t*(6+(1-ease)*t*(20*t-12));
    }

    public static final class Aabb {
        public final double minX,minY,minZ,maxX,maxY,maxZ;
        public Aabb(double minX,double minY,double minZ,double maxX,double maxY,double maxZ) {
            this.minX=minX; this.minY=minY; this.minZ=minZ;
            this.maxX=maxX; this.maxY=maxY; this.maxZ=maxZ;
        }
        public Aabb offset(double x,double y,double z) {
            return new Aabb(minX+x,minY+y,minZ+z,maxX+x,maxY+y,maxZ+z);
        }
        public Aabb expand(double x,double y,double z) {
            return new Aabb(minX-x,minY-y,minZ-z,maxX+x,maxY+y,maxZ+z);
        }
        public boolean intersectsBlock(int x,int y,int z) {
            return maxX>x && minX<x+1 && maxY>y && minY<y+1 && maxZ>z && minZ<z+1;
        }
        public boolean supports(int x,int y,int z,int ledgeY) {
            return y==ledgeY+1 && maxX>x && minX<x+1 && maxZ>z && minZ<z+1;
        }
    }

    public static final class Trajectory {
        public final BridgeAimPlanner.Face ledge;
        public final BridgeAimPlanner.Vec3[] eyes;
        public final Aabb[] bodies;
        public final BridgeAimPlanner.Vec3 heading;
        public final int touchdown;
        public final double reach;
        public final float sightFraction, preferredDip, incomingPitch;
        public Trajectory(BridgeAimPlanner.Face ledge, BridgeAimPlanner.Vec3[] eyes, Aabb[] bodies,
                          BridgeAimPlanner.Vec3 heading, int touchdown, double reach,
                          float sightFraction, float preferredDip, float incomingPitch) {
            if (ledge==null || eyes==null || bodies==null || heading==null ||
                    eyes.length!=bodies.length || touchdown<0 || touchdown>=eyes.length ||
                    !finite(reach) || reach<=0) throw new IllegalArgumentException("Invalid SpeedFinish trajectory");
            this.ledge=ledge; this.eyes=eyes.clone(); this.bodies=bodies.clone();
            this.heading=heading; this.touchdown=touchdown; this.reach=reach;
            this.sightFraction=clamp(sightFraction,0,1);
            this.preferredDip=clamp(preferredDip,0,12);
            this.incomingPitch=incomingPitch;
        }
        public boolean hasLandingFooting() {
            if (touchdown == 0) return true;
            BridgeAimPlanner.Face cap = speedFace(this, 3);
            Aabb body = bodies[touchdown - 1];
            double overlapX = Math.min(body.maxX, cap.destinationX()+1)
                    - Math.max(body.minX, cap.destinationX());
            double overlapZ = Math.min(body.maxZ, cap.destinationZ()+1)
                    - Math.max(body.minZ, cap.destinationZ());
            return overlapX > .018 && overlapZ > .018;
        }
        public double landingAdvance() {
            Aabb body = bodies[touchdown];
            double cx=(body.minX+body.maxX)*.5, cz=(body.minZ+body.maxZ)*.5;
            return (cx-(ledge.x+.5))*heading.x+(cz-(ledge.z+.5))*heading.z;
        }
        public double forwardSpeedAtLanding() {
            if (touchdown == 0) return 0;
            BridgeAimPlanner.Vec3 delta=eyes[touchdown].subtract(eyes[touchdown-1]);
            return (delta.x*heading.x+delta.z*heading.z)*.91;
        }
    }

    public static final class Window {
        public final float low,high;
        public Window(float low,float high) { this.low=low; this.high=high; }
        public boolean valid() { return finite(low)&&finite(high)&&low<high; }
    }

    public static final class RecoveryPlan {
        public final int[] ticks;
        public final float[] pitch;
        public final boolean capLast,skipCap;
        public final int rise;
        public int turnoutTick;
        RecoveryPlan(int[] ticks,float[] pitch,boolean capLast,boolean skipCap,int rise) {
            this.ticks=ticks; this.pitch=pitch; this.capLast=capLast; this.skipCap=skipCap;
            this.rise=rise; this.turnoutTick=ticks[ticks.length-1];
        }
        public float pitchForPlacement(int placement) {
            if (placement<0 || placement>=pitch.length) return Float.NaN;
            return pitch[placement];
        }
        public int contactTick(int placed) {
            int index=skipCap && !capLast && placed>=3 ? placed+1 : placed;
            return ticks[Math.max(0,Math.min(ticks.length-1,index))];
        }
        public double peakDip() {
            double rate=0;
            for(int i=1;i<pitch.length;i++) {
                int span=Math.max(1,ticks[i]-ticks[i-1]);
                rate=Math.max(rate,(pitch[i]-pitch[i-1])/span);
            }
            return rate;
        }
        public float pitchAt(double time) {
            for(int i=1;i<ticks.length;i++) if(time<=ticks[i]) {
                double t=clamp((time-ticks[i-1])/(ticks[i]-ticks[i-1]),0,1);
                double span=ticks[i]-ticks[i-1], step=pitch[i]-pitch[i-1];
                double a=tangent(i-1)*span, b=tangent(i)*span;
                return (float)(pitch[i-1]+t*(a+t*(3*step-2*a-b+t*(a+b-2*step))));
            }
            return pitch[pitch.length-1];
        }
        private double tangent(int i) {
            if(i==0||i==pitch.length-1)return 0;
            double l=(pitch[i]-pitch[i-1])/(ticks[i]-ticks[i-1]);
            double r=(pitch[i+1]-pitch[i])/(ticks[i+1]-ticks[i]);
            return l*r>0?2*l*r/(l+r):0;
        }
    }

    public static final class ClassicPlan {
        public final float pitch,dip;
        public final int turnTick,dipFrom,dipUntil,fourthTick;
        public final boolean capLast;
        ClassicPlan(float pitch,int turnTick,float dip,boolean capLast,int dipFrom,int dipUntil,int fourthTick) {
            this.pitch=pitch; this.turnTick=turnTick; this.dip=dip; this.capLast=capLast;
            this.dipFrom=dipFrom; this.dipUntil=dipUntil; this.fourthTick=fourthTick;
        }
        public float pitchForPlacement(int index) {
            if(index<0)return pitch;
            if(index<3)return pitch;
            double t=clamp((index-2)/2.0,0,1);
            return pitch+(float)(dip*t*t*(3-2*t));
        }
        /** Sample the original Classic dip on the predicted placement timeline. */
        public float pitchAt(double timeTicks) {
            if (timeTicks <= dipFrom || dipUntil <= dipFrom) return pitch;
            double t=clamp((timeTicks-dipFrom)/(double)(dipUntil-dipFrom),0,1);
            return pitch+(float)(dip*t*t*(3-2*t));
        }
    }

    private SpeedFinishPlanner() { }

    public static RecoveryPlan recovery(Trajectory t,int first,boolean quickRebound,boolean fiveRecovery) {
        if(t.touchdown<first+3||t.touchdown>12)return null;
        RecoveryPlan best=null; double bestCost=Double.POSITIVE_INFINITY;
        for(boolean capLast:new boolean[]{false,true}) {
            int[] order=capLast?new int[]{0,1,2,3,4}:new int[]{0,1,2,4,3};
            int end=t.touchdown-1;
            BridgeAimPlanner.Face supportFace=speedFace(t,capLast?3:2);
            if(supports(t.bodies[end],supportFace,t.ledge.y))end++;
            int start=first-1, span=end-start+1;
            if(span<order.length||end>=t.eyes.length)continue;
            Window[][] ranges=new Window[order.length][span];
            for(int i=0;i<order.length;i++) {
                BridgeAimPlanner.Face face=speedFace(t,order[i]);
                for(int j=i;j<=span-order.length+i;j++) {
                    int tick=start+j;
                    if(tick>=0&&tick<t.bodies.length&&!t.bodies[tick].expand(.015,0,.015)
                            .intersectsBlock(face.destinationX(),face.destinationY(),face.destinationZ()))
                        ranges[i][j]=window(t,face,t.eyes[tick],.07,.07);
                }
            }
            int limit=1<<Math.min(span,20);
            for(int mask=1;mask<limit;mask+=2) {
                if(Integer.bitCount(mask)!=order.length)continue;
                int[] ticks=new int[order.length]; float[] pitches=new float[order.length];
                double cost=0; int index=0;
                for(int j=0;j<span;j++)if((mask&(1<<j))!=0) {
                    Window w=ranges[index][j];
                    if(w==null||!w.valid())break;
                    float margin=Math.min(.8f,(w.high-w.low)*.2f);
                    pitches[index]=index==0?.5f*(w.low+w.high)
                            :Math.max(w.low+margin,Math.min(w.high-margin,pitches[index-1]));
                    ticks[index]=start+j+1;
                    if(index>0)cost+=Math.abs(pitches[index]-pitches[index-1])/(ticks[index]-ticks[index-1]);
                    index++;
                }
                if(index==order.length) {
                    cost+=.8*(ticks[index-1]-first);
                    if(cost<bestCost) {
                        boolean lift=false;
                        for(int k=1;k<pitches.length;k++)lift|=pitches[k]<pitches[k-1];
                        if(lift&&!fitSupports(ranges,start,ticks,pitches,capLast,t.incomingPitch))continue;
                        bestCost=cost; best=new RecoveryPlan(ticks,pitches,capLast,lift,1);
                    }
                }
            }
        }
        if(quickRebound&&fiveRecovery) {
            if(best!=null&&best.skipCap)best.turnoutTick=best.contactTick(3);
            return smoothOpenerRecovery(t,first,best);
        }
        if(quickRebound&&(best==null||best.skipCap)) {
            if(best!=null)best.turnoutTick=best.contactTick(3);
            double bestLanding=best==null?Double.POSITIVE_INFINITY:recoveryCost(best,t.touchdown,t.incomingPitch);
            for(int choice=1;choice<=4;choice++) {
                RecoveryPlan option=supportsOnly(t,first,choice%4,true);
                if(option==null)continue;
                double cost=recoveryCost(option,t.touchdown,t.incomingPitch);
                if(cost<bestLanding){best=option;bestLanding=cost;}
            }
            return best;
        }
        if(best!=null&&best.skipCap) {
            int turnout=best.turnoutTick; double travel=sightTravel(best,t.incomingPitch);
            for(int rise=1;rise<=3&&travel>.01;rise++) {
                RecoveryPlan option=supportsOnly(t,first,rise,false);
                if(option==null||option.turnoutTick>turnout)continue;
                double candidate=sightTravel(option,t.incomingPitch);
                if(candidate+.25<travel){option.turnoutTick=turnout;best=option;travel=candidate;}
            }
        }
        return best;
    }

    /**
     * Source-equivalent recoveryClassic() search: test entry windows 5, 4 and 3,
     * decide whether the touchdown is a quick rebound, then rank the actual
     * recovery strokes by the original landing/turnout cost.
     */
    public static RecoveryPlan planRecovery(Trajectory t,boolean recoveringFromFour,
                                             boolean fiveRecovery,double lastLandingEdge) {
        if (t == null) return null;
        Trajectory[] byEntry=new Trajectory[6];
        byEntry[3]=t; byEntry[4]=t; byEntry[5]=t;
        return planRecovery(byEntry,recoveringFromFour,fiveRecovery,lastLandingEdge);
    }

    /** Each candidate entry uses its own predictEntryInputs(waitTicks) trajectory. */
    public static RecoveryPlan planRecovery(Trajectory[] byEntry,boolean recoveringFromFour,
                                             boolean fiveRecovery,double lastLandingEdge) {
        if (byEntry == null) return null;
        RecoveryPlan best = null;
        double lowestCost = Double.POSITIVE_INFINITY;
        for (int entry = 5; entry >= 3; entry--) {
            Trajectory t = entry < byEntry.length ? byEntry[entry] : null;
            if (t == null) continue;
            double nextEdge = t.landingAdvance() - 3.5;
            double minimumEdge = Math.max(-.59,
                    finite(lastLandingEdge) ? lastLandingEdge + (fiveRecovery ? -.045 : .02) : -.59);
            boolean quick = recoveringFromFour && t.hasLandingFooting() && nextEdge > minimumEdge;
            RecoveryPlan stroke = recovery(t, entry, quick, fiveRecovery);
            if (stroke == null || quick && stroke.turnoutTick > t.touchdown) continue;
            double cost;
            if (quick && fiveRecovery) {
                cost = openerCost(stroke,t.touchdown,t.incomingPitch) + .35*Math.abs(entry-4)
                        - 12*t.landingAdvance() - 16*t.forwardSpeedAtLanding();
            } else if (quick) {
                cost = recoveryCost(stroke,t.touchdown,t.incomingPitch) + .85*(5-entry)
                        - 2*t.landingAdvance() - 8*t.forwardSpeedAtLanding();
            } else {
                cost = stroke.peakDip() + .12*Math.abs(stroke.pitch[0]-t.incomingPitch)
                        + .3*(5-entry) + (recoveringFromFour ? 14 : 0);
            }
            if (cost < lowestCost) {
                lowestCost = cost;
                best = stroke;
            }
        }
        return best;
    }

    public interface TrajectoryFactory {
        Trajectory create(int waitTicks,int coastTicks,int coastDelay,int lateCoast,
                          int brakeTicks,int strafeSign);
    }

    /** Inputs which SprintBridge.planClassic() receives from its active bridge state. */
    public static final class ClassicSearchConfig {
        public final int entryTicks,oldBrake,lastInput,delayedCoasts,strafeSign;
        public final boolean ordinarySpeed,centeredClassic,recoveringFromFour,
                buildingLandingMomentum,classicAfterFlat,fourthBlock;
        public final double landingInset,landingReach,speedClickOffset,edgeTravelOffset;
        public ClassicSearchConfig(int entryTicks,int oldBrake,int lastInput,int delayedCoasts,
                int strafeSign,boolean ordinarySpeed,boolean centeredClassic,
                boolean recoveringFromFour,boolean buildingLandingMomentum,
                boolean classicAfterFlat,boolean fourthBlock,double landingInset,
                double landingReach,double speedClickOffset,double edgeTravelOffset) {
            this.entryTicks=Math.max(0,Math.min(8,entryTicks));
            this.oldBrake=Math.max(0,Math.min(8,oldBrake));
            this.lastInput=Math.max(0,Math.min(12,lastInput));
            this.delayedCoasts=Math.max(0,Math.min(8,delayedCoasts));
            this.strafeSign=Math.max(-1,Math.min(1,strafeSign));
            this.ordinarySpeed=ordinarySpeed;this.centeredClassic=centeredClassic;
            this.recoveringFromFour=recoveringFromFour;
            this.buildingLandingMomentum=buildingLandingMomentum;
            this.classicAfterFlat=classicAfterFlat;this.fourthBlock=fourthBlock;
            this.landingInset=finite(landingInset)?landingInset:0;
            this.landingReach=finite(landingReach)?Math.max(0,landingReach):0;
            this.speedClickOffset=finite(speedClickOffset)?speedClickOffset:0;
            this.edgeTravelOffset=finite(edgeTravelOffset)?edgeTravelOffset:0;
        }
    }

    public static final class ClassicSearchResult {
        public final Trajectory trajectory;
        public final ClassicPlan look;
        public final int earlyCoast,coastDelay,lateCoast,brake,landingTicks;
        public final double launchReserve,sideCost,landingAdvance,landingSpeed,cost;
        public final int strafeSign,entryWaitTicks;
        ClassicSearchResult(Trajectory trajectory,ClassicPlan look,int earlyCoast,int coastDelay,
                int lateCoast,int brake,int landingTicks,double launchReserve,double sideCost,
                double landingAdvance,double landingSpeed,double cost,int strafeSign,int entryWaitTicks) {
            this.trajectory=trajectory;this.look=look;this.earlyCoast=earlyCoast;
            this.coastDelay=coastDelay;this.lateCoast=lateCoast;this.brake=brake;
            this.landingTicks=landingTicks;this.launchReserve=launchReserve;this.sideCost=sideCost;
            this.landingAdvance=landingAdvance;this.landingSpeed=landingSpeed;this.cost=cost;
            this.strafeSign=strafeSign;this.entryWaitTicks=entryWaitTicks;
        }
    }

    /**
     * Port of SprintBridge.planClassic(): enumerate brake/coast windows, fit the
     * source five-contact sight, fall back to the delayed entry forecast, and
     * rank each candidate by landing reach, retained speed and side exit.
     */
    public static ClassicSearchResult planClassic(ClassicSearchConfig config,TrajectoryFactory factory) {
        if(config==null||factory==null)return null;
        final int entryTicks=config.ordinarySpeed?config.entryTicks:0;
        final int lastInput=config.ordinarySpeed&&!config.buildingLandingMomentum?config.lastInput:Math.min(4,config.lastInput);
        final int delayedCoasts=config.classicAfterFlat&&config.landingReach>0
                ?Math.max(config.delayedCoasts,entryTicks-2):config.delayedCoasts;
        ClassicSearchResult best=null;double bestError=Double.POSITIVE_INFINITY;
        for(int input=-config.oldBrake;input<=lastInput+delayedCoasts;input++) {
            int coastDelay=Math.max(0,input-lastInput);
            int brake=Math.max(0,-input);
            int earlyCoast=coastDelay>0?1:input<=4?Math.max(0,input):(input-5)/2;
            int lateCoast=coastDelay>0||input<=4?0:1+(input-5)%2;
            int selectedWaitTicks=Math.max(0,entryTicks-3);
            Trajectory model=factory.create(selectedWaitTicks,earlyCoast,coastDelay,
                    lateCoast,brake,config.strafeSign);
            if(model==null)continue;
            ClassicPlan look=classicLook(model,entryTicks,config.fourthBlock);
            double timingCost=0;
            if(look==null&&config.ordinarySpeed&&entryTicks>0) {
                Trajectory delayed=factory.create(2,earlyCoast,coastDelay,lateCoast,brake,config.strafeSign);
                if(delayed!=null) {
                    look=classicLook(delayed,5,config.fourthBlock);
                    if(look!=null){model=delayed;selectedWaitTicks=2;timingCost=5-config.speedClickOffset;}
                }
            }
            if(look==null)continue;
            if(config.centeredClassic&&lateCoast>0
                    &&look.dipUntil>model.touchdown-lateCoast)continue;
            double advance=model.landingAdvance(),speed=model.forwardSpeedAtLanding();
            double launchMargin=advance-3.5-config.landingInset+4*(speed-.255);
            double sideCost=config.ordinarySpeed?sideExitCost(model,config.strafeSign,config.centeredClassic):0;
            double error=timingCost;
            if(config.landingReach>0&&!model.hasLandingFooting())error+=40;
            if(config.ordinarySpeed) {
                error+=classicLandingError(model,advance,launchMargin,speed,config)
                        +sideCost+.002*(earlyCoast+lateCoast);
                error+=10*Math.max(0,.245-speed);
                if(config.recoveringFromFour) {
                    double target=.27;
                    error+=12*Math.max(0,3.5+Math.min(target,.5)-advance)
                            +15*Math.max(0,.27-speed);
                }
                if(config.buildingLandingMomentum)
                    error+=4*Math.max(0,.14-launchMargin)
                            +(config.classicAfterFlat&&config.landingReach==0?8:.012)*earlyCoast;
                error+=.75*Math.max(0,look.dipUntil-(model.touchdown-1));
            } else error+=Math.abs(advance-3.58)+.012*earlyCoast;
            if(error<bestError) {
                bestError=error;
                best=new ClassicSearchResult(model,look,earlyCoast,coastDelay,lateCoast,brake,
                        model.touchdown,launchMargin,sideCost,advance,speed,error,config.strafeSign,selectedWaitTicks);
            }
        }
        return best;
    }

    private static double classicLandingError(Trajectory t,double advance,double launchReserve,
                                                double landingSpeed,ClassicSearchConfig config) {
        double target=3.5-config.landingInset-.003;
        Aabb body=t.bodies[t.touchdown];
        double width=Math.min(body.maxX-body.minX,body.maxZ-body.minZ);
        double limit=3.5+.5*width-.018+config.landingReach;
        double carryPenalty=config.classicAfterFlat&&config.edgeTravelOffset>0
                ?11.2*Math.max(0,.264-landingSpeed):0;
        return carryPenalty+Math.abs(advance-target)+6*Math.max(0,advance-limit)
                +4*Math.max(0,-.10-launchReserve);
    }

    private static double sideExitCost(Trajectory t,int sign,boolean centered) {
        BridgeAimPlanner.Vec3 row=new BridgeAimPlanner.Vec3(t.ledge.sx,0,t.ledge.sz);
        BridgeAimPlanner.Vec3 side=new BridgeAimPlanner.Vec3(-row.z*sign,0,row.x*sign);
        Aabb body=t.bodies[t.touchdown];
        BridgeAimPlanner.Vec3 relative=new BridgeAimPlanner.Vec3(
                (body.minX+body.maxX)*.5-(t.ledge.x+.5),0,
                (body.minZ+body.maxZ)*.5-(t.ledge.z+.5));
        double velocity=t.touchdown==0?0:
                t.eyes[t.touchdown].subtract(t.eyes[t.touchdown-1]).dot(side)*.91;
        double exit=relative.dot(side)+3*velocity;
        if(centered)return .12*Math.abs(exit)+2*Math.max(0,Math.abs(exit)-.25);
        return 3*Math.max(0,-.20-exit)+3*Math.max(0,exit-.62);
    }

    public static ClassicPlan classicLook(Trajectory t,int entryTicks,boolean fourthBlock) {
        ClassicPlan look=classicLook(t,entryTicks,false,false,fourthBlock);
        if(entryTicks==0||look!=null&&look.dipUntil==entryTicks+4)return look;
        ClassicPlan other=classicLook(t,entryTicks,true,false,fourthBlock);
        if(other!=null&&(look==null||other.dipUntil<look.dipUntil))look=other;
        if(look==null)look=classicLook(t,entryTicks,false,true,fourthBlock);
        if(look==null)look=classicLook(t,entryTicks,true,true,fourthBlock);
        return look;
    }

    private static ClassicPlan classicLook(Trajectory t,int entryTicks,boolean capLast,boolean allowLanding,boolean fourthBlock) {
        int[] order=capLast?new int[]{0,1,2,3,4}:new int[]{0,1,2,4,3};
        boolean supported=t.touchdown>0&&(supports(t.bodies[t.touchdown-1],speedFace(t,2),t.ledge.y)
                ||capLast&&supports(t.bodies[t.touchdown-1],speedFace(t,3),t.ledge.y));
        int limit=t.touchdown+(allowLanding&&supported?1:0);
        int firstTick=entryTicks==0?2:entryTicks-1, earliest=entryTicks==0?0:firstTick;
        if(limit-earliest<order.length||limit>t.eyes.length)return null;
        Window[][] windows=new Window[order.length][limit];
        for(int index=0;index<order.length;index++) {
            BridgeAimPlanner.Face face=speedFace(t,order[index]); boolean reachable=false;
            int last=limit-(order.length-index);
            for(int tick=earliest+index;tick<=last;tick++) {
                if(tick>=t.bodies.length)continue;
                if(tick==t.touchdown&&index!=order.length-1)continue;
                Aabb body=entryTicks>0?t.bodies[tick].expand(.035,0,.035):t.bodies[tick];
                if(body.intersectsBlock(face.destinationX(),face.destinationY(),face.destinationZ()))continue;
                Window fit=entryTicks>0?window(t,face,t.eyes[tick],.045,.06):window(t,face,t.eyes[tick],.035,.02);
                windows[index][tick]=fit; reachable|=fit!=null;
            }
            if(!reachable)return null;
        }
        for(int first=firstTick;first>=earliest;first--)
            for(int end=first+4;end<limit;end++) {
                if(fourthBlock&&(end+1>t.touchdown||window(t,fourthExtension(t),t.eyes[end+1],.035,.02)==null))continue;
                if(windows[4][end]==null)continue;
                for(int fourth=end-1;fourth>=first+3;fourth--) {
                    if(windows[3][fourth]==null)continue;
                    ClassicPlan plan=fitFirstThree(t,windows,first,fourth,end,capLast,entryTicks==0,entryTicks>0);
                    if(plan!=null)return plan;
                }
            }
        return null;
    }

    private static ClassicPlan fitFirstThree(Trajectory t,Window[][] w,int first,int fourth,int end,
                                             boolean capLast,boolean allowEarlyDip,boolean exactFirstContact) {
        Window pen=w[3][fourth],last=w[4][end]; ClassicPlan best=null,gradual=null; float marginBest=0;
        int lastFirst=exactFirstContact?first:fourth-3;
        for(int a=first;a<=lastFirst;a++) {
            Window one=w[0][a]; if(one==null)continue;
            for(int b=a+1;b<fourth-1;b++) {
                Window two=w[1][b]; if(two==null)continue;
                for(int c=b+1;c<fourth;c++) {
                    Window three=w[2][c]; if(three==null)continue;
                    float baseLow=Math.max(one.low,Math.max(two.low,three.low));
                    float baseHigh=Math.min(one.high,Math.min(two.high,three.high));
                    if(baseLow>=baseHigh)continue;
                    float low=Math.max(baseLow,pen.low),high=Math.min(baseHigh,pen.high);
                    if(allowEarlyDip&&gradual==null&&baseLow<=pen.high&&baseLow<=last.high&&baseHigh+12>=last.low)
                        gradual=fitGradualDip(t,baseLow,baseHigh,pen,last,a,c,fourth,end,capLast);
                    if(low>high||low>last.high)continue;
                    float dip=Math.min(12,Math.max(0,Math.min(last.high-low,Math.max(t.preferredDip,last.low-high+.8f))));
                    low=Math.max(low,last.low-dip); high=Math.min(high,last.high-dip);
                    if(high-low<=marginBest)continue;
                    marginBest=high-low;
                    best=new ClassicPlan(low+t.sightFraction*(high-low),a+1,dip,capLast,fourth+1,end+1,fourth+1);
                }
            }
        }
        return best!=null?best:gradual;
    }

    private static ClassicPlan fitGradualDip(Trajectory t,float low,float high,Window fourth,Window last,
                                              int firstTick,int thirdTick,int fourthTick,int endTick,boolean capLast) {
        double u=(fourthTick-thirdTick)/(double)(endTick-thirdTick),progress=u*u*(3-2*u);
        double minDip=Math.max(0,Math.max(last.low-high,Math.max((fourth.low-high)/progress,(last.low-fourth.high)/(1-progress))));
        double maxDip=Math.min(12,Math.min(last.high-low,Math.min((fourth.high-low)/progress,(last.high-fourth.low)/(1-progress))));
        if(minDip>=maxDip)return null;
        double m=.2*(maxDip-minDip); float dip=(float)clamp(t.preferredDip,minDip+m,maxDip-m);
        float lo=(float)Math.max(low,Math.max(fourth.low-progress*dip,last.low-dip));
        float hi=(float)Math.min(high,Math.min(fourth.high-progress*dip,last.high-dip));
        if(hi<=lo)return null;
        return new ClassicPlan(lo+t.sightFraction*(hi-lo),firstTick+1,dip,capLast,thirdTick+1,endTick+1,fourthTick+1);
    }

    private static RecoveryPlan smoothOpenerRecovery(Trajectory t,int first,RecoveryPlan current) {
        double best=current==null?Double.POSITIVE_INFINITY:openerCost(current,t.touchdown,t.incomingPitch);
        for(int rise=0;rise<=3;rise++) {
            RecoveryPlan option=supportsOnly(t,first,rise,true);
            if(option==null||option.turnoutTick>t.touchdown)continue;
            double cost=openerCost(option,t.touchdown,t.incomingPitch);
            if(cost<best){current=option;best=cost;}
        }
        return current;
    }

    private static RecoveryPlan supportsOnly(Trajectory t,int first,int rise,boolean quick) {
        int start=first-1;
        if(t.touchdown<start+3||t.touchdown>12)return null;
        int end=t.touchdown-1;
        BridgeAimPlanner.Face support=BridgeAimPlanner.faceFor(t.ledge,BridgeAimPlanner.Pattern.RECOVERY,2,rise);
        if(supports(t.bodies[end].expand(-.08,0,-.08),support,t.ledge.y))end++;
        if(end>=t.eyes.length)return null;
        Window[][] faces=new Window[4][end+1];
        for(int i=0;i<4;i++) {
            BridgeAimPlanner.Face face=BridgeAimPlanner.faceFor(t.ledge,BridgeAimPlanner.Pattern.RECOVERY,i,rise);
            for(int tick=start+i;tick<=end-(3-i);tick++) {
                if(tick<0||tick>=t.eyes.length)continue;
                if(!t.bodies[tick].expand(.015,0,.015).intersectsBlock(face.destinationX(),face.destinationY(),face.destinationZ()))
                    faces[i][tick]=window(t,face,t.eyes[tick],.07,.07);
            }
        }
        Window firstFace=faces[0][start]; if(firstFace==null)return null;
        RecoveryPlan best=null; double bestCost=Double.POSITIVE_INFINITY;
        for(int second=start+1;second<=end-2;second++) {
            Window two=faces[1][second]; if(two==null)continue;
            for(int third=second+1;third<end;third++) {
                Window three=faces[2][third]; if(three==null)continue;
                float low=Math.max(firstFace.low,Math.max(two.low,three.low));
                float high=Math.min(firstFace.high,Math.min(two.high,three.high));
                if(low>=high)continue;
                for(int last=third+1;last<=end;last++) {
                    Window landing=faces[3][last]; if(landing==null)continue;
                    float lo=Math.max(low,landing.low-t.preferredDip),hi=Math.min(high,landing.high);
                    if(lo>=hi)continue;
                    float startPitch=lo+t.sightFraction*(hi-lo);
                    if(landing.low<hi)startPitch=Math.max(lo,landing.low)+t.sightFraction*(hi-Math.max(lo,landing.low));
                    float m=Math.min(.4f,.15f*(landing.high-landing.low));
                    float endPitch=Math.max(startPitch,Math.min(startPitch+t.preferredDip,landing.low+m));
                    if(endPitch<landing.low||endPitch>landing.high)continue;
                    double cost=endPitch-startPitch+.35*(last-start)+(quick?12*Math.max(0,last+1-t.touchdown):0);
                    if(cost<bestCost) {
                        bestCost=cost;
                        best=new RecoveryPlan(new int[]{first,second+1,third+1,last+1},
                                new float[]{startPitch,startPitch,startPitch,endPitch},true,true,rise);
                    }
                }
            }
        }
        return best;
    }

    private static boolean fitSupports(Window[][] windows,int start,int[] ticks,float[] pitch,boolean capLast,float incomingPitch) {
        int cap=capLast?4:3,last=capLast?ticks.length-2:ticks.length-1;
        float[] low=new float[ticks.length],high=new float[ticks.length]; double[] progress=new double[ticks.length];
        double minDrop=0,maxDrop=180;
        for(int i=0;i<ticks.length;i++)if(i!=cap) {
            Window w=windows[i][ticks[i]-start-1]; if(w==null)return false;
            float margin=Math.min(.8f,.2f*(w.high-w.low));
            low[i]=w.low+margin; high[i]=w.high-margin;
            double u=(ticks[i]-ticks[0])/(double)(ticks[last]-ticks[0]); progress[i]=u*u*(3-2*u);
            for(int j=0;j<i;j++)if(j!=cap) {
                double span=progress[i]-progress[j];
                if(span<=0)return false;
                minDrop=Math.max(minDrop,(low[i]-high[j])/span);
                maxDrop=Math.min(maxDrop,(high[i]-low[j])/span);
            }
        }
        if(minDrop<=maxDrop) {
            double floor=-90,roof=90;
            for(int i=0;i<ticks.length;i++)if(i!=cap){floor=Math.max(floor,low[i]-minDrop*progress[i]);roof=Math.min(roof,high[i]-minDrop*progress[i]);}
            double from=Math.max(floor,Math.min(roof,incomingPitch));
            for(int i=0;i<ticks.length;i++){double u=Math.min(1,(ticks[i]-ticks[0])/(double)(ticks[last]-ticks[0]));pitch[i]=(float)(from+minDrop*u*u*(3-2*u));}
            return true;
        }
        float upper=Float.POSITIVE_INFINITY; float[] ceiling=new float[ticks.length];
        for(int i=ticks.length-1;i>=0;i--)if(i!=cap) {
            Window w=windows[i][ticks[i]-start-1];float m=Math.min(.8f,.2f*(w.high-w.low));
            upper=Math.min(upper,w.high-m);if(upper<w.low+m)return false;ceiling[i]=upper;
        }
        float previous=-90;
        for(int i=0;i<ticks.length;i++) {
            if(i==cap)pitch[i]=previous;
            else {Window w=windows[i][ticks[i]-start-1];float m=Math.min(.8f,.2f*(w.high-w.low));float desired=i==0?incomingPitch:previous;previous=Math.min(ceiling[i],Math.max(desired,w.low+m));pitch[i]=previous;}
        }
        return true;
    }

    private static double recoveryCost(RecoveryPlan r,int touchdown,float incoming) {
        return 16*Math.max(0,r.turnoutTick-touchdown)
                +1.1*Math.max(0,r.turnoutTick-touchdown+1)
                +.48*r.peakDip()+.12*Math.abs(r.pitch[0]-incoming);
    }
    private static double openerCost(RecoveryPlan r,int touchdown,float incoming) {
        double travel=0;for(int i=1;i<r.pitch.length;i++)travel+=Math.abs(r.pitch[i]-r.pitch[i-1]);
        return recoveryCost(r,touchdown,incoming)+.65*travel+.20*Math.abs(r.pitch[0]-incoming)+.15*(r.turnoutTick-r.ticks[0]);
    }
    private static double sightTravel(RecoveryPlan r,float incoming) {
        return r.pitch[r.pitch.length-1]-r.pitch[0]+.2*Math.abs(r.pitch[0]-incoming);
    }
    private static boolean supports(Aabb box,BridgeAimPlanner.Face face,int ledgeY) {
        return box.supports(face.destinationX(),face.destinationY(),face.destinationZ(),ledgeY);
    }
    private static BridgeAimPlanner.Face speedFace(Trajectory t,int index) {
        return BridgeAimPlanner.faceFor(t.ledge,BridgeAimPlanner.Pattern.SPEED,index,1);
    }
    private static BridgeAimPlanner.Face fourthExtension(Trajectory t) {
        BridgeAimPlanner.Face f=speedFace(t,3);
        return new BridgeAimPlanner.Face(f.destinationX(),f.destinationY(),f.destinationZ(),f.sx,f.sy,f.sz);
    }

    public static Window window(Trajectory t,BridgeAimPlanner.Face face,BridgeAimPlanner.Vec3 eye,double inset,double sideInset) {
        BridgeAimPlanner.Vec3 outward=new BridgeAimPlanner.Vec3(t.ledge.sx,0,t.ledge.sz);
        BridgeAimPlanner.Vec3 front=new BridgeAimPlanner.Vec3(face.x+.5,face.y+.5,face.z+.5).add(outward.multiply(.5));
        double toward=-t.heading.dot(outward);
        if(toward<=0)return null;
        double run=eye.subtract(front).dot(outward)/toward;
        boolean top=face.sy>0;
        if(toward<=0||run<=0&&!top)return null;
        double drop=eye.y-face.y-1;
        double near=top?Math.max(.001,run+inset/toward):run;
        double far=top?run+(1-inset)/toward:run;
        if((far<=near&&top)||far<=0||drop<=0)return null;
        boolean alongX=t.ledge.sx==0;
        double start=(alongX?eye.x-face.x:eye.z-face.z);
        double drift=alongX?t.heading.x:t.heading.z;
        if(Math.abs(drift)>.0001) {
            double lo=(sideInset-start)/drift,hi=(1-sideInset-start)/drift;
            near=Math.max(near,Math.min(lo,hi));far=Math.min(far,Math.max(lo,hi));
        } else if(start<sideInset||start>1-sideInset)return null;
        if(far<near||near*near+drop*drop>t.reach*t.reach)return null;
        double lo=Math.toDegrees(Math.atan2(drop+(top?0:inset),far));
        double hi=Math.toDegrees(Math.atan2(drop+(top?0:1-inset),near));
        Window w=new Window((float)lo+.08f,(float)hi-.08f);
        return w.valid()?w:null;
    }
    private static boolean finite(double v){return !Double.isNaN(v)&&!Double.isInfinite(v);}
    private static float clamp(float v,float a,float b){return Math.max(a,Math.min(b,v));}
    private static double clamp(double v,double a,double b){return Math.max(a,Math.min(b,v));}
    /** Port of ClassicRebound's row-relative launch search. */
    public static final class ClassicReboundPlanner {
        public static final class Launch {
            public final double yaw,cost;
            public final boolean diagonal,firstAirDiagonal,thirdAirBack,secondAirSide;
            Launch(double yaw,boolean diagonal,boolean firstAirDiagonal,boolean thirdAirBack,boolean secondAirSide,double cost){
                this.yaw=yaw;this.diagonal=diagonal;this.firstAirDiagonal=firstAirDiagonal;
                this.thirdAirBack=thirdAirBack;this.secondAirSide=secondAirSide;this.cost=cost;
            }
        }
        private ClassicReboundPlanner(){}
        public static boolean needsStraightInput(double side){return side<-.06;}
        public static double centerAngle(double side){return clamp(Math.toDegrees(Math.atan2(side,2.1)),-10,10);}
        public static Launch choose(double along,double side,double alongSpeed,double sideSpeed,double maxYaw,
                double tail,double sideTarget,double lead,double preferredYaw,double inset,boolean centered){
            double bestCost=Double.POSITIVE_INFINITY;
            Launch best=new Launch(0,false,false,false,false,bestCost);
            double angleWeight=centered?.001:.004+.037*clamp((side-.23)/.18,0,1);
            for(int keys=0;keys<16;keys++){
                boolean diagonal=(keys&1)!=0,airDiagonal=(keys&2)!=0;
                boolean thirdBack=(keys&4)!=0,secondSide=(keys&8)!=0;
                for(double yaw=maxYaw;yaw>=Math.min(-34,maxYaw-6);yaw-=1.5){
                    double cost=score(along,side,alongSpeed,sideSpeed,yaw,tail,diagonal,airDiagonal,
                            thirdBack,secondSide,sideTarget,lead,inset,centered)
                            +angleWeight*Math.abs(yaw-preferredYaw);
                    if(cost<bestCost){bestCost=cost;best=new Launch(yaw,diagonal,airDiagonal,thirdBack,secondSide,cost);}
                }
            }
            return best;
        }
        public static double score(double z,double x,double vz,double vx,double yaw,double tail,
                boolean diagonal,boolean airDiagonal,boolean thirdBack,boolean secondSide,
                double sideTarget,double lead,double inset,boolean centered){
            double takeoffSide=x+4*vx,view=Math.toRadians(yaw),keys=Math.toRadians(yaw+(diagonal?45:0));
            vz+=.2*Math.cos(view)+.1274*Math.cos(keys);vx+=.2*Math.sin(view)+.1274*Math.sin(keys);
            z+=vz;x+=vx;vz*=.546;vx*=.546;
            double oblique=centered?centerAngle(takeoffSide):
                    clamp(Math.toDegrees(Math.atan2(.425+takeoffSide,1.8))-1.5,1,34);
            oblique=Math.max(oblique,yaw+tail+2);
            double back=-180+oblique,rayPenalty=0,capClearancePenalty=0;boolean sprint=true;
            for(int tick=1;tick<=8;tick++){
                double fraction=tick==1?0:tick==2?.29:tick==3?.70:1;
                double heading=yaw+tail+fraction*(back-yaw-tail);
                int sector=(int)Math.round(Math.abs(heading)/45);
                if(tick==1&&airDiagonal)sector=Math.max(sector,1);
                if(tick==2&&secondSide)sector=2;
                if(tick==3&&thirdBack)sector=4;
                if(tick>=4)sector=centered||Double.isFinite(inset)&&needsStraightInput(takeoffSide)?4:3;
                if(tick==8){heading+=lead;sector=4;}
                if(sector>=2)sprint=false;
                double movement=Math.toRadians(heading+sector*45),acceleration=sprint?.02548:.0196;
                vz+=acceleration*Math.cos(movement);vx+=acceleration*Math.sin(movement);
                z+=vz;x+=vx;vz*=.91;vx*=.91;
                if(tick==3){double raySide=x-(z-.5)*Math.tan(Math.toRadians(oblique));rayPenalty=7*Math.max(0,Math.abs(raySide)-.40);}
                if(tick==6){double clearance=Math.max(z-2.5,Math.abs(x)-.5);capClearancePenalty=12*Math.max(0,.355-clearance);}
            }
            double forwardCost=2*Math.abs(z+4*(vz-.25)-3.60);
            if(Double.isFinite(inset)&&(centered||takeoffSide>=.14||inset<-.36)){
                double shortfall=3.5-inset-z;
                forwardCost=20*Math.max(0,shortfall-.012)+20*Math.max(0,-shortfall-.032)+2*Math.abs(shortfall);
            }
            double lateralError=x+1.4*vx-sideTarget;
            if(Double.isFinite(inset)&&inset<-.30&&!centered)
                forwardCost+=Math.min(1,(-inset-.30)*5)*6*Math.abs(lateralError);
            return forwardCost+12*Math.max(0,.26-vz)+(centered?7:2.3)*Math.abs(lateralError)
                    +rayPenalty+capClearancePenalty+6*Math.max(0,3.45-z)
                    +5*Math.max(0,z-3.76-(Double.isFinite(inset)?Math.max(0,-.30-inset):0))
                    +3*Math.max(0,Math.abs(x)-.58)+.0015*(yaw+24);
        }
    }

}
