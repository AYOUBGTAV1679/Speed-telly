package dev.sprintbridge.client;

import java.util.concurrent.ThreadLocalRandom;

import static dev.sprintbridge.client.OffsetProfile.Axis.*;

/** Runs once per press. Positions are in a cardinal lane pointing at the finish. */
final class ClutchFinish {
    // A stair always has one uninterrupted half, independent of facing.
    enum Face { NONE, FULL, TOP, BOTTOM }
    interface View {
        default Face anchorFace(int x,int y,int z) { return solid(x,y,z) ? Face.FULL : Face.NONE; }
        boolean solid(int x, int y, int z);
        boolean clear(int x, int y, int z);
        boolean canBuild();
        int available();
        boolean use(int x, int y, int z, int dx, int dz);
        void look(float yaw, float pitch);
    }

    // Keep the first ray inside ordinary survival reach. Following clicks
    // stay within the three-block approach corridor.
    private static final double FIRST_REACH=4.45;
    private static final int MAX_ROOF=3;

    private enum Phase { IDLE, ARMED, LAUNCH, CLUTCH, STEP, OVERHEAD, UNDER, RELEASE }
    private Phase phase = Phase.IDLE;
    private Object player, world;
    private boolean lowerDouble, lowerFloorPair;
    private FinishStroke stepLift;
    private int liftTick, liftLead;
    private double liftVelocity;
    private boolean heldThrough, committed, jumping, aiming, prepared, clicked;
    private int life, face, floor, remaining, searchTicks, lane, fx, fz, overheadCount;
    private int target, targetSide, targetY, step, sideStep;
    private static final double LANE_SLOPE=Math.tan(Math.toRadians(2.0));
    private static final double PILLAR_SLOPE=Math.tan(Math.toRadians(14.0));
    private double eye, along, across, speed, foot, faceSide, faceHeight, roofSide, roofHeight, ease, roofEase;
    private float yaw, pitch;
    private FinishStroke stroke;
    private int strokeTick, contactTick, lastRoof, firstRoof;

    private double lateral, vertical;
    private boolean grounded, sprinting;
    private double progress, intervalStart, intervalEnd = 1;
    private View view;
    // floor(-u) = -floor(u)-1 for points inside a cell. Transform the
    // integer cell instead of truncating player positions on negative axes.
    private int x(int d, int s) { return fx*d - fz*s - (fx<0 || fz>0 ? 1 : 0); }
    private int z(int d, int s) { return fz*d + fx*s - (fz<0 || fx<0 ? 1 : 0); }
    private boolean full(int d, int y, int s) { return view.solid(x(d,s),y,z(d,s)); }
    private Face anchorFace(int d,int y,int s) { return view.anchorFace(x(d,s),y,z(d,s)); }
    private boolean free(int d, int y, int s) { return view.clear(x(d,s),y,z(d,s)); }
    private boolean passage(int d, int y, int s) { return free(d,y,s) && free(d,y+1,s); }

    boolean active() { return phase != Phase.IDLE && phase != Phase.ARMED; }
    boolean pending() { return phase != Phase.IDLE; }
    boolean jump() { return jumping; }
    boolean looking() { return aiming; }
    boolean owns(Object p, Object w) { return player == p && world == w; }
    void reset() {
        phase = Phase.IDLE;
        player = world = null;
        view = null;
        stroke = null;
        stepLift=null;
        liftVelocity=0;
        lowerFloorPair=false;
        lowerDouble = heldThrough = committed = aiming = prepared = clicked = jumping = false;
    }

    void key(Object p, Object w, boolean press, boolean down) {
        if (!owns(p,w)) reset();
        if (!pending() && press) {
            phase = Phase.ARMED;
            player = p;
            world = w;
            life = 18;
            heldThrough = down;
        }
        sampleHold(down);
        // A held request may span many bridge cycles. Short taps keep
        // their original buffer, and an expired hold cannot fire on release.
        if (phase==Phase.ARMED && heldThrough && life==0) return;
        if (pending() && --life < 0) reset();
    }

    // Check release at render and input time too. A tap still gets its
    // floor and launch. A confirmed roof never latches future jump taps.
    void sampleHold(boolean down) {
        if (down || !heldThrough) return;
        heldThrough=false;
        if (phase==Phase.STEP || phase==Phase.OVERHEAD && !committed) reset();
        else if (phase==Phase.OVERHEAD || phase==Phase.UNDER) jumping=false;
    }

    // Called after movement. The next tick uses the look and Space pulse prepared here.
    boolean update(View v, OffsetProfile profile, boolean forward, boolean ground, boolean sprint,
                   double px, double py, double pz, double eyeY, double vx, double vy, double vz,
                   float heading, float currentYaw, float currentPitch) {
        if (!pending()) return false;
        // Contacts are time-specific. A missed or rejected click cannot be
        // retried at the next angle, which belongs to a different block.
        if (prepared) {
            if (!committed) { reset(); return false; }
            enterUnder();
        }
        boolean lastJump = jumping;
        progress=0;
        jumping = aiming = prepared = clicked = false;
        intervalStart=0;
        if (stroke!=null) {
            if (intervalEnd<1) intervalStart=intervalEnd;
            else ++strokeTick;
        }
        intervalEnd=1;
        if (!forward || phase == Phase.RELEASE) {
            if (active()) reset();
            return false;
        }
        view = v;
        yaw = currentYaw;
        pitch = currentPitch;
        eye = eyeY;
        foot = py;
        if (phase == Phase.ARMED) {
            if (!v.canBuild() || !ground && vy < -1.2) return false;
            int dir = Math.round(heading/90f) & 3;
            fx = dir == 1 ? -1 : dir == 3 ? 1 : 0;
            fz = dir == 0 ? 1 : dir == 2 ? -1 : 0;
        }
        along = fx*px + fz*pz;
        across = fx*pz - fz*px;
        speed = fx*vx + fz*vz;
        lateral = fx*vz - fz*vx;
        vertical = vy;
        grounded = ground;
        sprinting = sprint;

        if (phase == Phase.ARMED) {
            if (speed < -.01 || Math.abs(wrap(heading - axisYaw())) > 25) return false;
            // Press Sprint through the game's normal bindings while W remains physical.
            // Use the actual measured launch velocity for the contact path below.
            boolean walkingIn = ground && heldThrough && walkInRoof();
            if (!walkingIn && !plan(ground,ground || sprint,vy,lateral)) return false;
            configure(profile);
            life = 42;
            overheadCount = searchTicks = 0;
            stroke = null;
            if (ground && !walkingIn) {
                jumping = true;
                phase = Phase.LAUNCH;
                turnAhead(pitch);
                return true;
            }
            phase = remaining==0 ? Phase.OVERHEAD : Phase.CLUTCH;
        } else if (phase == Phase.LAUNCH) {
            if (ground) { reset(); return false; }
            // Different clients can acquire sprint a tick apart. Resolve the
            // real flight once, before drawing any part of the contact stroke.
            stroke=null;
            if (!plan(false,sprint,vy,lateral)) { reset(); return false; }
            phase=remaining==0 ? Phase.OVERHEAD : Phase.CLUTCH;
        }

        if (phase == Phase.CLUTCH) {
            // The initial rising ticks can be below a reachable +1 platform.
            // The plan already checked the apex. Abort only if we missed it.
            if (ground || !v.canBuild() || (foot < floor-.01 && vy<=0) || anchorFace(face,floor-1,lane)==Face.NONE
                    || !free(face-1,floor-1,lane) || along >= face-.02) {
                reset();
                return false;
            }
            if (stroke==null && !floorStroke()) { reset(); return false; }
            aimContact(face,lane,floor-1,-1,0);
            return true;
        }
        if (phase==Phase.STEP) {
            // Two lower blocks end at a one-block step. Leave a tapped
            // clutch alone. While held, rebound up to the real finish level.
            if (!heldThrough || foot<floor-.05 || along>=face+2) { reset(); return false; }
            // Begin as soon as the lower double is confirmed. The landing
            // and rebound ticks belong to this sweep too.
            if (stepLift==null) prepareStepLift();
            if (stepLift!=null) {
                aiming=true;
                ++liftTick;
            }
            if (!ground) return true;
            if (Math.abs(foot-floor)>.01 || !full(face,floor-1,lane) || !free(face,floor+2,lane)) {
                reset(); return false;
            }
            jumping=true;
            ++floor;
            phase=Phase.OVERHEAD;
            return true;
        }
        if (phase == Phase.OVERHEAD) {
            if (stepLift!=null) {
                liftVelocity=stepLift.pitchRate(liftTick);
                stepLift=null;
            }
            if (!heldThrough && !committed) { reset(); return false; }
            if (committed && (underRoof() || !v.canBuild() || overheadCount>=MAX_ROOF
                    || !full(face,floor+2,lane) || !free(face-1,floor+2,lane)
                    || !passage(face-1,floor,lane) || face<=along+.02
                    || !clearsRoof(face-1,along,foot,speed,vertical))) {
                enterUnder();
            } else if (!committed && stroke==null && (!v.canBuild() || !roofStroke())) {
                if (!v.canBuild() || (foot<floor-.05 && vy<=0) || ground && ++searchTicks>5) {
                    reset();
                    return false;
                }
                // Wait for a reachable face without chasing the pillar with the camera.
                return true;
            } else {
                if (!committed && firstRoof!=lane) aimContact(face,firstRoof,floor+2,0,lane-firstRoof);
                else aimContact(face,lane,floor+2,-1,0);
                return true;
            }
        }
        if (phase == Phase.UNDER) {
            if (along-.299>=lastRoof+1 || foot<floor-.05 || Math.abs(across-lane-.5)>.79) {
                reset();
                return false;
            }
            // Jump again on every real touchdown. Never hold Space, and never
            // jump past the end of the ceiling or under a missing block.
            if (heldThrough && !lastJump && ground && Math.abs(foot-floor)<.01 && underRoof()) {
                jumping=true;
            }
            if (stroke==null) {
                // Look back along the lane once. This never follows the roof.
                strokeTick=0;
                stroke=new FinishStroke(yaw,pitch,.5+noise(.04),noise(.22));
                stroke.add(3,axisYaw(),(float)(-3+noise(1.1)));
                stroke.returnFromRoof();
            }
            aiming=strokeTick<3;
            if (ground && along+.299>=face && !underRoof()) {
                reset();
                return false;
            }
            return true;
        }
        return false;
    }

    private void enterUnder() {
        phase=Phase.UNDER;
        stroke=null;
    }

    private boolean underRoof() {
        for (int d=Math.max(face,(int)Math.floor(along-.299)); d<=lastRoof && d<along+.299; ++d)
            if (full(d,floor+2,lane) && passage(d,floor,lane)) return true;
        return false;
    }

    private boolean hasRoofAhead(double d, int level, int row) {
        for (int n=(int)Math.floor(d)+1; n<=d+4.5; ++n) {
            if (anchorFace(n,level+2,row)!=Face.NONE && free(n-1,level+2,row) && passage(n-1,level,row)) return true;
            if (free(n,level+2,row) && passage(n,level,row)
                    && (anchorFace(n,level+2,row-1)!=Face.NONE || anchorFace(n,level+2,row+1)!=Face.NONE)) return true;
        }
        return false;
    }

    private boolean walkInRoof() {
        int level=(int)Math.round(foot), row=(int)Math.floor(across);
        if (Math.abs(foot-level)>.01 || !hasRoofAhead(along,level,row)) return false;
        // Never mistake a pillar on the far side of a gap for a walk-in.
        for (int i=(int)Math.floor(along); i<=along+3; ++i)
            if (!full(i,level-1,row) || !passage(i,level,row)) return false;
        floor=level; lane=row; remaining=0;
        return true;
    }

    private boolean floorAnchor(int d,int level,int row) {
        if (anchorFace(d,level-1,row)==Face.NONE) return false;
        // The top of a finish pillar can be reached before the platform.
        // A clear two-block corridor above a floor makes this the roof.
        return !full(d,level-4,row) || !passage(d,level-3,row);
    }

    /** Predict the footprint before the vertical collision, never write motion to the player. */
    private boolean plan(boolean ground, boolean sprint, double vertical, double lateral) {
        lowerDouble=lowerFloorPair=false;
        double initialVertical = vertical;
        double d = along, s = across, y = foot, velocity = speed;
        int startY = (int)Math.floor(foot+.01);
        if (ground) {
            vertical = .42;
            if (sprint) velocity += .2;
        }
        int from = (int)Math.floor(along);
        if (ground) {
            // Vertical motion is resolved before forward movement. A trailing
            // corner still under a low ceiling will cancel a normal launch.
            for (int d0=(int)Math.floor(along-.30); d0<=Math.floor(along+.30); ++d0)
                for (int s0=(int)Math.floor(across-.30); s0<=Math.floor(across+.30); ++s0)
                    if (!free(d0,startY+2,s0)) return false;
        }
        for (int tick=1; tick<=22; ++tick) {
            boolean takeoff = ground && tick==1;
            velocity += (takeoff ? .098 : .0196) * (sprint ? 1.3 : 1);
            double nextY = y+vertical;
            if (vertical<0) {
                int level = (int)Math.floor(y+.00001);
                if (nextY <= level && level >= startY-6 && level <= startY+1) {
                    int row = (int)Math.floor(s);
                    // The leading edge of a standing player extends .30 beyond the center.
                    // Leave .10 of overlap and avoid an unnecessary extra block.
                    int contact = (int)Math.floor(d+.20);
                    // A short press still gets the approach jump and floor.
                    if (full(contact,level-1,row) && floorAnchor(contact,level,row) && passage(contact,level,row)
                            && hasRoofAhead(d,level,row)) {
                        boolean gap=!ground || level<startY;
                        for (int i=from+1; !gap && i<contact; ++i) gap=!full(i,level-1,row);
                        if (gap) {
                            remaining=0; floor=level; lane=row;
                            return true;
                        }
                    }
                    if (tick>=2 && contact>from && Math.abs(s-row-.5)<.49
                            && free(contact,level-1,row) && passage(contact,level,row)) {
                        int available=view.available();
                        for (int n=1; n<=3 && n<tick; ++n) {
                            int lip = contact+n;
                            if (floorAnchor(lip,level,row) && passage(lip,level,row)
                                    && lip-d>.30 && lip-along<9) {
                                if (n==3 && available>=2 && canLandLower(tick,d,s,y,velocity,lateral,vertical,
                                        lip,level,row,ground,sprint,initialVertical)) {
                                    face=lip; lane=row; floor=level-1; remaining=2; lowerDouble=lowerFloorPair=true;
                                    return true;
                                }
                                if (n>available || !reachable(tick,ground,sprint,lip,level,row,n,initialVertical)) break;
                                face = lip;
                                floor = level;
                                lane = row;
                                remaining = n;
                                // A lower shelf can also stick out one block from the wall.
                                lowerDouble=n==2 && full(lip+1,level,row) && passage(lip+1,level+1,row)
                                        && !hasRoofAhead(d,level,row);
                                lowerFloorPair=lowerDouble || (n==2 && level<startY);
                                return true;
                            }
                            if (!free(lip,level-1,row) || !passage(lip,level,row)) break;
                        }
                    }
                    if (full((int)Math.floor(d),level-1,row)) return false;
                }
            }
            // Allow the launch block behind the trailing edge of the player's feet.
            int front = (int)Math.floor(d+.28);
            int feet = (int)Math.floor(y+.00001);
            int laneIndex = (int)Math.floor(s);
            if (!passage(front,feet,laneIndex)) return false;
            if (y-feet>.20 && !free(front,feet+2,laneIndex)) return false;
            d += velocity;
            s += lateral;
            double drag = takeoff ? .546 : .91;
            velocity *= drag;
            lateral *= drag;
            y = nextY;
            vertical = (vertical-.08)*.98;
        }
        return false;
    }

    // Continue the same flight another block down. The two new cells
    // must support the player before vertical collision is resolved.
    private boolean canLandLower(int tick,double d,double s,double y,double v,double side,double vy,
                                 int lip,int level,int row,boolean ground,boolean sprint,double initialVy) {
        if (anchorFace(lip,level-2,row)==Face.NONE) return false;
        for (int i=lip-2;i<lip;++i) {
            if (!free(i,level-2,row) || !passage(i,level-1,row) || !free(i,level+1,row)) return false;
        }
        while (tick<=22 && d+.30<lip) {
            if (y+vy<=level-1) {
                return d+.285>=lip-2 && Math.abs(s-row-.5)<.46
                        && reachable(tick,ground,sprint,lip,level-1,row,2,initialVy);
            }
            y+=vy;
            vy=(vy-.08)*.98;
            d+=v;
            v=v*.91+(sprint ? .02548 : .0196);
            s+=side;
            side*=.91;
            ++tick;
        }
        return false;
    }

    // Reject lines that enter reach too late for one ordinary Use per tick.
    private boolean reachable(int ticks, boolean ground, boolean sprint, int lip, int level, int row, int count, double initialVertical) {
        double d=along, y=foot, vel=speed+(ground && sprint ? .2 : 0);
        double vertical=ground ? .42 : initialVertical;
        for (int i=0; i<ticks; ++i) {
            if (i>=ticks-count) {
                double inset=i==ticks-count && anchorFace(lip,level-1,row)==Face.BOTTOM ? .55 : .43;
                double a=lip-(i-(ticks-count))-d, b=y+eye-foot-(level-inset);
                if (a<.02 || a*a+b*b>4.45*4.45) return false;
            }
            boolean launch=ground && i==0;
            vel+=(launch ? .098 : .0196)*(sprint ? 1.3 : 1);
            d+=vel;
            vel*=launch ? .546 : .91;
            y+=vertical;
            vertical=(vertical-.08)*.98;
        }
        return true;
    }

    private final class Projection {
        double d=along, s=across, y=foot, forward=speed, sideways=lateral, vy=vertical;
        boolean onGround=grounded;
        void advance() {
            forward+=(onGround ? .098 : .0196)*(sprinting ? 1.3 : 1);
            d+=forward;
            s+=sideways;
            double drag=onGround ? .546 : .91;
            forward*=drag;
            sideways*=drag;
            y+=vy;
            vy=(vy-.08)*.98;
            if (y<=floor && vy<=0) { y=floor; vy=0; onGround=true; }
        }
    }

    /** Select the first in-reach click, then plan all remaining contacts
     * from predicted eye positions. Actual rays may veto clicks, never steer. */
    private boolean floorStroke() {
        Projection at=new Projection();
        for (int t=0;t<=21 && !at.onGround;++t,at.advance()) {
            double forward=face-at.d;
            double inset=anchorFace(face,floor-1,lane)==Face.BOTTOM ? .55 : .10;
            double height=at.y+eye-foot-(floor-inset);
            if (forward<=.02) return false;
            if (forward*forward+height*height>4.45*4.45) continue;
            beginStroke(t,ease);
            for (int i=0;i<remaining;++i,at.advance()) {
                if (at.onGround || face-i-at.d<=.02) return false;
                addContact(t+i+1,at,face-i,lane,floor-1,-1,0,faceSide,faceHeight);
            }
            return true;
        }
        return false;
    }

    // A valid face can still put a wall in the sprint path for one tick
    // during a steep descent. Check the swept head until it clears the roof.
    private boolean clearsRoof(int cell,double d,double y,double v,double dy) {
        for (int i=0; i<16 && y>floor+.1999; ++i) {
            if (d+.3001>cell) return false;
            y+=dy;
            dy=(dy-.08)*.98;
            v+=sprinting ? .02548 : .0196;
            d+=v;
            v*=.91;
        }
        return y<=floor+.1999;
    }

    private void prepareStepLift() {
        if (pitch<=0 || !view.canBuild()) return;
        Projection landing=new Projection();
        int ticks=1; // include the immediate rebound
        while (!landing.onGround && ticks<12) { landing.advance(); ++ticks; }
        if (!landing.onGround || !hasRoofAhead(landing.d, floor+1, lane)) return;
        liftLead=riseLead();
        liftTick=0;
        // Approach the horizon without steering sideways. Once airborne,
        // the live takeoff velocity determines the actual roof contact.
        stepLift=new FinishStroke(yaw,pitch,.55,0);
        stepLift.add(ticks+liftLead,yaw,(float)(-12+noise(1.5)));
    }

    private boolean roofStroke() {
        // Rank approaches by the first jump they can support. Avoid turning
        // toward a closer side pillar when the straight path is just as fast.
        Projection landing=new Projection();
        int ticks=0;
        while (!landing.onGround && ticks<18) { landing.advance(); ++ticks; }
        if (ticks>0 && planApproach(true,ticks,landing.d,false)) return true;
        if (planApproach(false,18,landing.d,false)) return true;
        return planApproach(false,18,landing.d,true);
    }

    private boolean planApproach(boolean straightByLanding,int deadline,double landing,boolean sideOnly) {
        Projection at=new Projection();
        // Plan now, even if the first click still lies beyond this part
        // of the jump. Never wait at the floor angle for the pillar.
        int lead=liftVelocity<0 ? liftLead : riseLead();
        for (int t=0;t<=deadline;++t,at.advance()) {
            // Leave one movement sample looking up before Use. At the
            // apex even the top of the face may be below eye level.
            if (t<lead || at.y+eye-foot>floor+2.76) continue;
            int y=floor+2;
            for (int d=(int)Math.floor(at.d)+1; !sideOnly && d<=at.d+FIRST_REACH; ++d) {
                if (anchorFace(d,y,lane)==Face.NONE || !passage(d-1,floor,lane) || !free(d-1,y,lane)) continue;
                if (straightByLanding) {
                    int clicks=Math.max(1,d-(int)Math.floor(landing+.299));
                    if (d<=landing-.299 || clicks>Math.min(MAX_ROOF,view.available()) || t+clicks-1>deadline) continue;
                }
                if (!firstContactFits(at,d,lane) || !clearsRoof(d-1,at.d,at.y,at.forward,at.vy)) continue;
                return planRoof(at,t,d,lane);
            }
            if (!sideOnly) continue;
            for (int d=(int)Math.floor(at.d)+1; d<=at.d+FIRST_REACH; ++d) {
                if (!free(d,y,lane) || !passage(d,floor,lane)) continue;
                for (int s=lane-1;s<=lane+1;s+=2) {
                    if (anchorFace(d,y,s)==Face.NONE || !firstContactFits(at,d,s)) continue;
                    if (!clearsRoof(d,at.d,at.y,at.forward,at.vy)) continue;
                    return planRoof(at,t,d,s);
                }
            }
        }
        return false;
    }

    // Delay counts full movement updates before the contact interval.
    // A steep clutch gets four intervals, a typical one gets three.
    private int riseLead() {
        if (pitch>68) return 3;
        if (pitch>21) return 2;
        return pitch > -1 ? 1 : 0;
    }

    private double roofContactHeight(double projectedEye, double h,Face shape) {
        // At the apex the lower half of the roof face can be below eye
        // level. Use its upper area, then taper down on the nearer faces.
        double preferred=h<2.5 ? .085+(roofHeight-.085)*(h/2.5) : roofHeight;
        double lift=projectedEye-(floor+2)+.16*h;
        double hit=Math.max(preferred,Math.min(.90+.08*(roofHeight-.4),lift));
        if (shape==Face.BOTTOM) return Math.min(.445,hit);
        if (shape==Face.TOP) return Math.max(.56,hit);
        return hit;
    }

    private boolean firstContactFits(Projection at,int d,int row) {
        boolean side=row!=lane;
        double forward=d-at.d+(side ? sideDepth() : 0);
        double lateral=side ? (row+lane+1)*.5-at.s : laneContact(at.s,lane,forward,roofSide);
        // An adjacent face gets more sideways with every step. Never
        // steer across the lane just to keep aiming at a late pillar.
        if (side && Math.abs(lateral)>forward*PILLAR_SLOPE) return false;
        double dy=floor+2+roofContactHeight(at.y+eye-foot,Math.hypot(forward,lateral),anchorFace(d,floor+2,row))-(at.y+eye-foot);
        if (dy<.035) return false;
        if (forward*forward+lateral*lateral+dy*dy>FIRST_REACH*FIRST_REACH) return false;
        // Leave room for the next contact one tick later without exceeding
        // three blocks on the extension. A side pillar needs an extra click.
        double stride=at.forward+(at.onGround ? .098 : .0196)*(sprinting ? 1.3 : 1);
        return d-(side ? 0 : 1)-at.d-stride<=3.0;
    }

    // Hit the far part of a side face to keep W aligned with the lane.
    private double sideDepth() { return .81+(roofSide-.5)*.40; }

    private boolean planRoof(Projection at,int t,int d,int row) {
        face=d;
        firstRoof=row;
        beginStroke(t,roofEase);
        for (int i=0; i<MAX_ROOF; ++i,at.advance()) {
            int ds=row==lane ? -1 : 0;
            if (i>0 && d<=at.d+.299) break;
            addContact(t+i+1,at,d,row,floor+2,ds,lane-row,ds==0 ? sideDepth() : roofSide,roofHeight);
            d+=ds;
            row=lane;
        }
        return true;
    }

    private void beginStroke(int delay,double ease) {
        strokeTick=0;
        intervalStart=0;
        intervalEnd=1;
        contactTick=delay;
        boolean overhead=phase==Phase.OVERHEAD;
        double acceleration=ease+noise(overhead ? .14 : .04);
        double curve=overhead ? Math.copySign(1.05+noise(.48),noise(1)) : noise(.32);
        stroke=new FinishStroke(yaw,pitch,Math.max(.02,Math.min(.98,acceleration)),curve);
        if (overhead && lowerFloorPair) stroke.continueLift(liftVelocity);
    }

    private void turnAhead(float endPitch) {
        strokeTick=0;
        stroke=new FinishStroke(yaw,pitch,.45,0);
        stroke.add(1,axisYaw(),endPitch);
        aiming=true;
    }

    private void aimContact(int d,int s,int y,int ds,int ss) {
        aiming=true;
        prepared=strokeTick>=contactTick;
        target=d; targetSide=s; targetY=y; step=ds; sideStep=ss;
        // Ground friction can shorten the landing stride. Slow just the
        // unfinished part of this stroke, keeping all contact angles fixed.
        if (prepared && phase==Phase.OVERHEAD && !committed && !inRoofRange()
                && d>along && d-along<FIRST_REACH+.5 && speed>.01 && intervalStart<.75) {
            intervalEnd=(intervalStart+1)*.5;
            prepared=false;
        }
    }

    private boolean inRoofRange() {
        double side=sideStep==0 ? 0 : targetSide+.5+sideStep*.5-across;
        return target>along && Math.hypot(target-along,side)<=(committed ? 3.000001 : FIRST_REACH);
    }

    private void configure(OffsetProfile p) {
        double spread=.035+p.delta(OffsetProfile.Group.CLUTCH,CLUTCH_SPREAD);
        double roofSpread=.035+p.delta(OffsetProfile.Group.HH,HH_SPREAD);
        faceSide=.50+p.delta(OffsetProfile.Group.CLUTCH,CLUTCH_SIDE)+noise(spread);
        faceHeight=.57+p.delta(OffsetProfile.Group.CLUTCH,CLUTCH_HEIGHT)+noise(spread);
        roofSide=.50+p.delta(OffsetProfile.Group.HH,HH_SIDE)+noise(roofSpread);
        roofHeight=.40+p.delta(OffsetProfile.Group.HH,HH_HEIGHT)+noise(roofSpread);
        ease=.55+p.delta(OffsetProfile.Group.CLUTCH,CLUTCH_EASE);
        roofEase=.55+p.delta(OffsetProfile.Group.HH,HH_EASE);
    }

    private static double noise(double spread) { return (ThreadLocalRandom.current().nextDouble()*2-1)*spread; }

    private static double laneContact(double lateral,int row,double forward,double offset) {
        double limit=Math.max(0,forward)*LANE_SLOPE;
        double bias=Math.max(-limit,Math.min(limit,offset-.5));
        double local=Math.max(.045,Math.min(.955,lateral-row+bias));
        return row+local-lateral;
    }

    private void addContact(int tick,Projection at,int d,int s,int y,int ds,int ss,double offset,double height) {
        double a=d+(ds==0 ? offset : .5+.5*ds)-at.d;
        double b=s+(ss==0 ? offset : .5+.5*ss)-at.s;
        double projectedEye=at.y+eye-foot;
        // Keep the camera nearly straight when the final face comes very close.
        // Shift within its bounds, never off the visible side of the block.
        if (ss==0 && (phase==Phase.OVERHEAD || heldThrough)) {
            b=laneContact(at.s,s,a,offset);
        } else if (ss==0) {
            double limit = Math.max(0,a)*.14;
            double local = Math.max(.12, Math.min(.88, at.s-s+Math.max(-limit, Math.min(limit,b))));
            b = s+local-at.s;
        }
        double h=Math.hypot(a,b);
        // A low offset on the outermost face may be out of reach when the
        // top of that same face is still usable. Stay inside the actual face.
        if (phase==Phase.CLUTCH && h<4.45) {
            // Favor the top of a close final face to reduce the angle that
            // has to be covered between the floor and the overhead stroke.
            if (heldThrough && d==face-remaining+1 && h<2.25)
                height+=(.89-height)*Math.min(1,(2.25-h)*.8);
            double lowest=projectedEye-y-Math.sqrt(4.45*4.45-h*h);
            height=Math.max(height,Math.min(.90,lowest));
            if (tick==contactTick+1) {
                Face shape=anchorFace(d,y,s);
                if (shape==Face.BOTTOM) height=Math.min(.45,height);
                if (shape==Face.TOP) height=Math.max(.55,height);
            }
        }
        // A close overhead face can otherwise send the view far past
        // the lane and back. Use the low part of that same visible face.
        if (phase==Phase.OVERHEAD) {
            // Later contacts are on the full blocks we are about to place.
            Face shape=tick==contactTick+1 ? anchorFace(d,y,s) : Face.FULL;
            height=roofContactHeight(projectedEye,h,shape);
        }
        double dy=y+height-projectedEye;
        float endYaw=(float)(axisYaw()+Math.toDegrees(Math.atan2(b,a)));
        float endPitch=(float)-Math.toDegrees(Math.atan2(dy,h));
        if (phase==Phase.OVERHEAD && tick==contactTick+1) stroke.approachRoof(tick,endYaw,endPitch);
        stroke.add(tick,endYaw,endPitch);
    }

    private float axisYaw() { return (float)Math.toDegrees(Math.atan2(-fx,fz)); }
    private static float wrap(float angle) { return angle-360f*(float)Math.floor((angle+180f)/360f); }
    void render(float fraction) {
        if (!aiming) return;
        progress=Math.max(progress,Math.min(1,fraction));
        if (stepLift!=null) {
            stepLift.render(view,liftTick-1+progress);
            return;
        }
        if (stroke==null) return;
        stroke.render(view,strokeTick+intervalStart+progress*(intervalEnd-intervalStart));
    }

    void click(boolean down) {
        sampleHold(down);
        if (!prepared || clicked || phase!=Phase.CLUTCH && phase!=Phase.OVERHEAD) return;
        if (phase==Phase.OVERHEAD) {
            if (!committed && !heldThrough) { reset(); return; }
            // The live game ray still has to hit the intended face before Use.
            if (!inRoofRange() || !clearsRoof(target+step,along,foot,speed,vertical)) return;
            if (!passage(target+step,floor,lane)) return;
        }
        if (!view.canBuild() || !free(target+step,targetY,targetSide+sideStep)) return;
        if (phase==Phase.CLUTCH || !committed) {
            if (anchorFace(target,targetY,targetSide)==Face.NONE) return;
        } else if (!full(target,targetY,targetSide)) return;
        int dx=step*fx-sideStep*fz, dz=step*fz+sideStep*fx;
        clicked=view.use(x(target,targetSide),targetY,z(target,targetSide),dx,dz);
    }

    void observe() {
        if (!clicked || !full(target+step,targetY,targetSide+sideStep)) return;
        clicked=prepared=false;
        face=target+step;
        if (phase==Phase.CLUTCH) {
            if (--remaining==0) {
                phase=!heldThrough ? Phase.RELEASE : lowerDouble ? Phase.STEP : Phase.OVERHEAD;
                stroke=null;
            }
        } else {
            if (!committed) lastRoof=face;
            committed=true;
            ++overheadCount;
            // Use is processed before movement. The ceiling can become
            // available on the landing tick itself, after update() ran.
            if (heldThrough && grounded && Math.abs(foot-floor)<.01 && underRoof()) jumping=true;
        }
    }
}
