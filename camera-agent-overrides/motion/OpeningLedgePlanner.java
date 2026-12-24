package dev.ayoub.replay.motion;

/**
 * Minecraft-independent camera/runway math ported from Speed Telly's OpeningLedge.
 * World collision queries are supplied by the runtime adapter through SurfaceProbe.
 */
public final class OpeningLedgePlanner {
    public static final class Vec3 {
        public final double x,y,z;
        public Vec3(double x,double y,double z){this.x=x;this.y=y;this.z=z;}
        public Vec3 add(Vec3 v){return new Vec3(x+v.x,y+v.y,z+v.z);}
        public Vec3 subtract(Vec3 v){return new Vec3(x-v.x,y-v.y,z-v.z);}
        public Vec3 multiply(double n){return new Vec3(x*n,y*n,z*n);}
        public double dot(Vec3 v){return x*v.x+y*v.y+z*v.z;}
        public double horizontalLength(){return Math.sqrt(x*x+z*z);}
    }
    public static final class Block {
        public final int x,y,z;
        public Block(int x,int y,int z){this.x=x;this.y=y;this.z=z;}
    }
    public static final class Aabb {
        public final double minX,minY,minZ,maxX,maxY,maxZ;
        public Aabb(double minX,double minY,double minZ,double maxX,double maxY,double maxZ) {
            this.minX=minX;this.minY=minY;this.minZ=minZ;this.maxX=maxX;this.maxY=maxY;this.maxZ=maxZ;
        }
        public Aabb offset(Vec3 v){return new Aabb(minX+v.x,minY+v.y,minZ+v.z,maxX+v.x,maxY+v.y,maxZ+v.z);}
        public Aabb expand(double x,double y,double z){return new Aabb(minX-x,minY-y,minZ-z,maxX+x,maxY+y,maxZ+z);}
        public Aabb addCoord(Vec3 v){return new Aabb(minX+Math.min(0,v.x),minY+Math.min(0,v.y),minZ+Math.min(0,v.z),
                maxX+Math.max(0,v.x),maxY+Math.max(0,v.y),maxZ+Math.max(0,v.z));}
        public Vec3 center(){return new Vec3((minX+maxX)*.5,(minY+maxY)*.5,(minZ+maxZ)*.5);}
    }
    public interface CollisionProbe {
        /** Return the collision-clipped movement step for this body and requested velocity. */
        Vec3 adjust(Aabb body,Vec3 requested);
    }
    public static final class PlayerState {
        public final Vec3 position,velocity;
        public final Aabb bounds;
        public final float yaw;
        public final double width,friction,movementSpeed,jumpBoost;
        public final boolean sprinting;
        public PlayerState(Vec3 position,Vec3 velocity,Aabb bounds,float yaw,double width,
                           double friction,double movementSpeed,double jumpBoost,boolean sprinting) {
            this.position=position;this.velocity=velocity;this.bounds=bounds;this.yaw=yaw;
            this.width=width;this.friction=friction;this.movementSpeed=movementSpeed;
            this.jumpBoost=jumpBoost;this.sprinting=sprinting;
        }
    }
    public static final class Surface {
        public final Block block;
        public final double height;
        public Surface(Block block,double height){this.block=block;this.height=height;}
    }
    public interface SurfaceProbe {
        /** Return the collision support under this point, constrained by the prior surface and maxStep. */
        Surface supportAt(Vec3 point,Surface previous,double maxStep);
        /** Is the neighboring block cell replaceable from this outward face? */
        default boolean faceOpen(Block block,int outwardX,int outwardZ) { return true; }
    }
    public static final class LocalBox {
        public final double minX,minY,minZ,maxX,maxY,maxZ;
        public LocalBox(double minX,double minY,double minZ,double maxX,double maxY,double maxZ) {
            this.minX=minX;this.minY=minY;this.minZ=minZ;
            this.maxX=maxX;this.maxY=maxY;this.maxZ=maxZ;
        }
    }
    public static final class Hit {
        public final BridgeAimPlanner.Face face;
        public final Vec3 point;
        public Hit(BridgeAimPlanner.Face face,Vec3 point){this.face=face;this.point=point;}
    }
    public static final class Angles {
        public final float yaw,pitch;
        public Angles(float yaw,float pitch){this.yaw=yaw;this.pitch=pitch;}
    }
    public interface Raycaster {
        Hit raycast(Vec3 start,Vec3 end);
    }
    public interface PlacementValidator {
        boolean canPlace(Hit hit,boolean live);
    }
    public static final class Runway {
        public final Block ledge;
        public final int outwardX,outwardZ;
        public Runway(Block ledge,int outwardX,int outwardZ) {
            if(Math.abs(outwardX)+Math.abs(outwardZ)!=1)throw new IllegalArgumentException("Outward must be cardinal");
            this.ledge=ledge;this.outwardX=outwardX;this.outwardZ=outwardZ;
        }
    }
    public static final class LandingSight {
        public final int ticks;
        public final float pitch;
        public LandingSight(int ticks,float pitch){this.ticks=ticks;this.pitch=pitch;}
    }

    private OpeningLedgePlanner(){}

    /**
     * Collision-projected port of OpeningLedge.landingSight(). The runtime
     * supplies vanilla's clipped AABB movement and collision-shape support.
     */
    public static LandingSight landingSight(PlayerState p,float heading,double ahead,double runwayY,
                                            double eyeHeight,CollisionProbe collision,SurfaceProbe surfaces) {
        if(p==null||p.position==null||p.velocity==null||p.bounds==null
                ||collision==null||surfaces==null||!finite(heading)||!finite(ahead)||ahead<=0
                ||!finite(runwayY)||!finite(eyeHeight))return null;
        Vec3 boundsPosition=p.position;
        Aabb bounds=p.bounds;
        Vec3 velocity=p.velocity;
        Vec3 forward=rotation(0,heading);
        Vec3 input=forward.multiply(p.sprinting?.02548:.0196);
        int levelCrossing=0;
        Vec3 crossing=p.position;
        for(int ticks=1;ticks<=40;ticks++) {
            Vec3 travel=velocity.add(input);
            Vec3 step=collision.adjust(bounds,travel);
            if(step==null)return null;
            bounds=bounds.offset(step);
            Vec3 center=bounds.center();
            Vec3 feet=new Vec3(center.x,bounds.minY,center.z);
            if(travel.y<0&&step.y>travel.y+1.0e-7)
                return landingSightAt(feet,forward,ahead,ticks,eyeHeight,surfaces);
            if(levelCrossing==0&&travel.y<0&&feet.y<=runwayY) {
                levelCrossing=ticks;
                crossing=new Vec3(feet.x,runwayY,feet.z);
            }
            velocity=new Vec3(step.x*.91,
                    ((step.y==travel.y?step.y:0)-.08)*.98,step.z*.91);
        }
        return landingSightAt(crossing,forward,ahead,levelCrossing>0?levelCrossing:40,
                eyeHeight,surfaces);
    }

    private static LandingSight landingSightAt(Vec3 feet,Vec3 forward,double ahead,int ticks,
                                                double eyeHeight,SurfaceProbe surfaces) {
        Block block=new Block(floor(feet.x),floor(feet.y-.001),floor(feet.z));
        Surface footing=new Surface(block,feet.y);
        Surface nearby=surfaces.supportAt(feet.add(forward.multiply(ahead)),footing,.601);
        double height=nearby==null?footing.height:nearby.height;
        float pitch=(float)Math.toDegrees(Math.atan2(feet.y+eyeHeight-height,ahead));
        return new LandingSight(ticks,pitch);
    }


    /** Exact OpeningLedge.approachYaw() drift correction. */
    public static float approachYaw(Vec3 player,float currentYaw,Vec3 velocity,
                                    double ledgeX,double ledgeZ,float laneYaw,
                                    int outwardX,int outwardZ) {
        Vec3 side=rotation(0,laneYaw+90);
        Vec3 center=new Vec3(ledgeX+.5,0,ledgeZ+.5);
        Vec3 pos=new Vec3(player.x,0,player.z);
        double offset=pos.subtract(center).dot(side);
        double initialStrafe=rotation(0,currentYaw).dot(side);
        double drift=offset+1.75*initialStrafe+4*velocity.dot(side);
        double inward=clamp(drift,-.18,.18)-drift;
        double runway=(center.subtract(pos).dot(unit(new Vec3(outwardX,0,outwardZ))))+.5;
        float correction=(float)Math.toDegrees(Math.atan2(inward,Math.max(2,runway)));
        return laneYaw+(float)clamp(correction,-5,5);
    }

    /**
     * Trace a prospective runway using the original 0.25-block sampling cadence.
     * The caller supplies Minecraft's actual collision-shape support query.
     */
    public static Runway upcoming(Vec3 player,Block footing,float approachYaw,SurfaceProbe probe) {
        if(player==null||footing==null||probe==null)return null;
        Vec3 direction=rotation(0,approachYaw);
        Vec3 origin=player;
        if(Math.abs(direction.x)<1e-5)
            origin=new Vec3(clamp(origin.x,footing.x+.001,footing.x+.999),origin.y,origin.z);
        else if(Math.abs(direction.z)<1e-5)
            origin=new Vec3(origin.x,origin.y,clamp(origin.z,footing.z+.001,footing.z+.999));
        Surface last=new Surface(footing,player.y);
        for(double distance=.25;distance<=10.0001;distance+=.25) {
            Surface next=probe.supportAt(origin.add(direction.multiply(distance)),last,1.001);
            if(next==null)return along(last.block, origin, direction, probe);
            last=next;
        }
        return null;
    }

    /**
     * Source-equivalent OpeningLedge.find(): scan real local collision boxes,
     * test candidate points on each exposed surface, and accept only a ray that
     * hits the exact point on the requested ledge face.
     */
    public static Angles findAngles(Block ledge,int outwardX,int outwardZ,
                                    LocalBox[] shape,Vec3 eye,float backYaw,
                                    double reach,double preferredHeight,boolean live,
                                    Raycaster raycaster,PlacementValidator validator) {
        if(ledge==null||shape==null||shape.length==0||eye==null||raycaster==null||validator==null)return null;
        if(Math.abs(outwardX)+Math.abs(outwardZ)!=1||reach<=0||!finite(reach))return null;
        final boolean xNormal=outwardX!=0;
        Vec3 outward=new Vec3(outwardX,0,outwardZ);
        Vec3 back=rotation(0,backYaw);
        double[] widths={.5,.25,.75,.125,.875,.02,.98};
        double[] heights={.5,.25,.75,.05,.95,.01,.99};
        BridgeAimPlanner.Face required=new BridgeAimPlanner.Face(ledge.x,ledge.y,ledge.z,outwardX,0,outwardZ);
        Angles best=null;double bestScore=Double.POSITIVE_INFINITY;
        for(LocalBox box:shape) {
            double plane=outwardX>0?box.maxX:outwardX<0?box.minX:outwardZ>0?box.maxZ:box.minZ;
            double run=xNormal?(ledge.x+plane-eye.x)/back.x:(ledge.z+plane-eye.z)/back.z;
            if(!(run>0)||!finite(run))continue;
            double lo=xNormal?box.minZ:box.minX,hi=xNormal?box.maxZ:box.maxX;
            double aligned=xNormal?eye.z+back.z*run-ledge.z:eye.x+back.x*run-ledge.x;
            for(int wi=-1;wi<widths.length;wi++) {
                double width=wi<0?clamp(aligned,lo+.001,hi-.001):lo+(hi-lo)*widths[wi];
                for(int hiIndex=-1;hiIndex<heights.length;hiIndex++) {
                    double fraction=hiIndex<0?preferredHeight:heights[hiIndex];
                    double height=box.minY+(box.maxY-box.minY)*fraction;
                    Vec3 target=new Vec3(ledge.x+(xNormal?plane:width),ledge.y+height,
                            ledge.z+(xNormal?width:plane));
                    Vec3 delta=target.subtract(eye);double distanceSquared=delta.dot(delta);
                    if(distanceSquared>reach*reach||distanceSquared<=1e-12)continue;
                    float yaw=(float)Math.toDegrees(Math.atan2(-delta.x,delta.z));
                    double score=Math.abs(wrap(yaw-backYaw))+Math.abs(fraction-preferredHeight)*.01;
                    if(score>=bestScore)continue;
                    Hit hit=raycaster.raycast(eye,eye.add(delta.multiply(reach/Math.sqrt(distanceSquared))));
                    if(hit==null||hit.face==null||!required.same(hit.face)||hit.point==null)continue;
                    if(hit.point.subtract(target).dot(hit.point.subtract(target))>1.0e-6)continue;
                    if(!validator.canPlace(hit,live))continue;
                    bestScore=score;
                    best=new Angles(yaw,(float)Math.toDegrees(Math.atan2(-delta.y,delta.horizontalLength())));
                }
            }
        }
        return best;
    }

    private static double wrap(double degrees) {
        double value=degrees%360.0;
        if(value>=180)value-=360;
        if(value< -180)value+=360;
        return value;
    }

    /** OpeningLedge.distanceToEdge(), relative to the runway's outward normal. */
    public static double distanceToEdge(Vec3 player,Block ledge,int outwardX,int outwardZ) {
        Vec3 normal=unit(new Vec3(outwardX,0,outwardZ));
        return new Vec3(ledge.x+.5,ledge.y+.5,ledge.z+.5).subtract(player).dot(normal)+.5;
    }

    /** OpeningLedge.supportedSetupRoom(), with real collision support supplied by SurfaceProbe. */
    public static double supportedSetupRoom(Vec3 player,Block ledge,int outwardX,int outwardZ,
                                            SurfaceProbe probe,double playerFeetY) {
        double initial=distanceToEdge(player,ledge,outwardX,outwardZ);
        Vec3 back=unit(new Vec3(outwardX,0,outwardZ)).multiply(-1);
        Surface surface=new Surface(ledge,playerFeetY);
        double available=initial;
        for(double offset=.125;offset<=5.0001;offset+=.125) {
            Surface next=probe.supportAt(player.add(back.multiply(offset)),surface,.601);
            if(next==null)break;
            surface=next;
            available=initial+offset;
        }
        return Math.min(4.5,available-.27);
    }

    /** Exact OpeningLedge.readyOnLanding() overhang test. */
    public static boolean readyOnLanding(Vec3 player,Block ledge,int outwardX,int outwardZ,
                                         boolean partial,double feetY) {
        if(player==null||ledge==null)return false;
        double overhang=player.subtract(new Vec3(ledge.x+.5,ledge.y+.5,ledge.z+.5))
                .dot(unit(new Vec3(outwardX,0,outwardZ)))-.5;
        double target=partial&&feetY<ledge.y+.99?.435:-.08;
        return overhang>=target;
    }

    /**
     * Source port of OpeningLedge.shouldJumpNow(). The collision probe delegates
     * vanilla's axis-clipped movement to the Minecraft adapter.
     */
    public static boolean shouldJumpNow(PlayerState p,Runway runway,float approachYaw,
                                        boolean partial,boolean lowerSlab,boolean carpetAbove,
                                        double flatLandingTarget,CollisionProbe collision) {
        if(p==null||runway==null||p.position==null||p.velocity==null||p.bounds==null||collision==null)return true;
        Vec3 normal=unit(new Vec3(runway.outwardX,0,runway.outwardZ));
        double edge=new Vec3(runway.ledge.x+.5,0,runway.ledge.z+.5).dot(normal)+.5;
        if(edge-new Vec3(p.position.x,0,p.position.z).dot(normal)<1)return true;
        Vec3 forward=rotation(0,approachYaw),launch=rotation(0,p.yaw);
        double groundInput=.98*p.movementSpeed*.21600002/Math.pow(p.friction,3);
        double rise=.42+p.jumpBoost;
        double ledgeTop=runway.ledge.y+(lowerSlab?.5:1)+(carpetAbove?1.0/16.0:0);
        boolean levelRunway=!partial&&Math.abs(p.position.y-ledgeTop)<=1.0/16.0+.001;
        Vec3 cross=new Vec3(normal.z,0,-normal.x);
        double lane=new Vec3(p.position.x-(runway.ledge.x+.5),0,p.position.z-(runway.ledge.z+.5)).dot(cross);
        if(levelRunway&&edge-new Vec3(p.position.x,0,p.position.z).dot(normal)>2
                &&Math.abs(lane)>.26&&lane*launch.dot(cross)>.025)return false;
        boolean lowerFullBlock=!partial&&p.position.y>ledgeTop+1.0/16.0+.001;
        if((lowerSlab||levelRunway||lowerFullBlock)&&p.sprinting) {
            if(edge-new Vec3(p.position.x,0,p.position.z).dot(normal)>5)return false;
            int steps=poweredStepsToJump(p,runway,forward,normal,cross,rise,groundInput,
                    p.friction,lowerSlab,ledgeTop,flatLandingTarget);
            if(steps>=0)return steps==0;
        }
        Vec3 velocity=new Vec3(p.velocity.x,0,p.velocity.z)
                .add(launch.multiply((p.sprinting?.2:0)+groundInput)).add(new Vec3(0,rise,0));
        double airInput=p.sprinting?.02548:.0196;
        Aabb bounds=p.bounds;
        for(int tick=0;tick<40;tick++) {
            Vec3 step=collision.adjust(bounds,velocity);
            if(step==null)return true;
            bounds=bounds.offset(step);
            double overhang=bounds.center().dot(normal)-edge;
            if(velocity.y<0&&step.y>velocity.y+1e-7) {
                double target=partial&&bounds.minY<runway.ledge.y+.99?.435:-.08;
                return overhang>=target;
            }
            if(overhang>p.width||bounds.minY<runway.ledge.y-1)return true;
            double drag=tick==0?p.friction*.91:.91;
            velocity=new Vec3(step.x*drag,((Math.abs(step.y-velocity.y)<1e-12?velocity.y:0)-.08)*.98,
                    step.z*drag).add(forward.multiply(airInput));
        }
        return true;
    }

    private static int poweredStepsToJump(PlayerState p,Runway runway,Vec3 forward,Vec3 along,
                                           Vec3 cross,double initialRise,double acceleration,
                                           double friction,boolean lowerSlab,double floor,double flatTarget) {
        Vec3 poweredStep=forward.multiply(acceleration);
        double drag=friction*.91,rise=initialRise,y=p.position.y,gravity=.08;
        int flight=0;
        do { y+=rise;rise=(rise-gravity)*.98;flight++; } while(flight<40&&y>floor);
        double retention=Math.pow(.91,flight-1),carry=(1-retention)/.09;
        double airTravel=.02548*((flight-1)-.91*carry)/.09;
        Vec3 jumpInput=rotation(0,p.yaw).multiply(.2+acceleration);
        Vec3 position=new Vec3(p.position.x-(runway.ledge.x+.5),0,p.position.z-(runway.ledge.z+.5));
        boolean edgeStart=!lowerSlab&&flatTarget>.465;
        boolean descending=p.position.y>floor+1.0/16.0+.001;
        double best=Double.POSITIVE_INFINITY;int bestSteps=-1;
        Vec3 velocity=p.velocity;double halfWidth=p.width*.5;
        for(int steps=0;steps<=8;steps++) {
            Vec3 launch=velocity.add(jumpInput);
            Vec3 landing=position.add(launch.multiply(1+drag*carry)).add(forward.multiply(airTravel));
            double touchdown=landing.dot(along)-.5;
            double touchdownSpeed=launch.dot(along)*drag*retention
                    +.02548*.91*carry*forward.dot(along);
            double beforeTouchdown=touchdown-touchdownSpeed/.91;
            double side=Math.abs(landing.dot(cross));
            if(edgeStart&&descending&&side<=.55&&touchdown>=-.08&&beforeTouchdown<halfWidth+1.1) {
                double firstEdge=position.add(launch).dot(along)-.5;
                double firstSpeed=launch.dot(along)*drag;
                double cost=setupInputCost(flight-1,firstEdge,firstSpeed,flatTarget,halfWidth-.005,true)
                        +.12*side+.002*steps;
                if(cost<best){best=cost;bestSteps=steps;}
            } else if(!(edgeStart&&descending)&&touchdown>=(lowerSlab?.435:-.08)
                    &&beforeTouchdown<halfWidth-.006&&side<=.60) {
                double goal=edgeStart?flatTarget-6.4*(touchdownSpeed-.258):(lowerSlab?.55:.465);
                double cost=Math.abs(touchdown-goal)+.12*side+.002*steps;
                if(cost<best){best=cost;bestSteps=steps;}
            }
            Vec3 step=velocity.add(poweredStep);
            position=position.add(step);
            velocity=step.multiply(drag);
        }
        return bestSteps;
    }

    private static double setupInputCost(int ticks,double edge,double speed,double target,
                                         double support,boolean sprinting) {
        double best=Double.POSITIVE_INFINITY;
        for(int back=0;back<=Math.min(6,ticks-2);back++) {
            best=Math.min(best,considerSetupInputs(ticks,edge,speed,target,support,sprinting,back,-1,0,-1,0));
            for(int first=back;first<ticks-1;first++) {
                for(int firstKey=-1;firstKey<=0;firstKey++) {
                    best=Math.min(best,considerSetupInputs(ticks,edge,speed,target,support,sprinting,back,first,firstKey,-1,0));
                    for(int second=first+1;second<ticks-1;second++) {
                        best=Math.min(best,considerSetupInputs(ticks,edge,speed,target,support,sprinting,back,first,firstKey,second,-1));
                        best=Math.min(best,considerSetupInputs(ticks,edge,speed,target,support,sprinting,back,first,firstKey,second,0));
                    }
                }
            }
        }
        return best;
    }
    private static double considerSetupInputs(int ticks,double edge,double speed,double target,double support,
                                              boolean sprinting,int brake,int first,int firstKey,int second,int secondKey) {
        double position=edge,velocity=speed;boolean sprint=sprinting;
        for(int tick=0;tick<ticks;tick++) {
            int key=1;
            if(tick<brake)key=-1;
            else if(tick==first)key=firstKey;
            else if(tick==second)key=secondKey;
            double accel=sprint?.02548:.0196;
            sprint=key>0;velocity+=key*accel;position+=velocity;velocity*=.91;
        }
        double previous=position-velocity/.91;
        double flatEdge=position+4.92*(velocity-.259);
        return Math.abs(flatEdge-target)+36*Math.max(0,previous-support)+1.8*Math.max(0,.259-velocity);
    }

    /** Select the first input used by OpeningLedge.setupAirInput(). */
    public static int setupAirInput(double distanceToEdge,double feetY,double motionY,
                                    double velocityAlong,double playerWidth,int ledgeY) {
        double y=feetY,vy=motionY;int ticks=0;
        do {
            if(Math.abs(vy)<.005)vy=0;
            y+=vy;vy=(vy-.08)*.98;ticks++;
        }while(y>ledgeY+.50001&&ticks<40);
        double target=distanceToEdge+playerWidth*.5-.025;
        int best=0;double bestError=Double.POSITIVE_INFINITY;
        for(int initial:new int[]{0,-1})for(int wait=0;wait<=ticks;wait++) {
            double v=velocityAlong,beforeLanding=0;
            for(int i=0;i<ticks-1;i++) {
                int input=i<wait?initial:1;
                v+=input*(input>0?.02548:.0196);
                beforeLanding+=v;v*=.91;
            }
            double error=Math.abs(beforeLanding-target);
            if(beforeLanding>target+.022)error+=2;
            if(error<bestError){bestError=error;best=wait==0?1:initial;}
        }
        return best;
    }

    /**
     * Port of OpeningLedge.descendingInput(): choose the first horizontal air
     * input for a descending setup jump, retaining the landing footprint.
     */
    public static int descendingInput(int ticks,double edge,double speed,double target,
                                      double support,boolean sprinting) {
        if(ticks<2)return 1;
        double requested=finite(target)?Math.max(.465,target):.465;
        double best=Double.POSITIVE_INFINITY;
        int bestFirst=1;
        for(int back=0;back<=Math.min(6,ticks-2);back++) {
            double cost=considerSetupInputs(ticks,edge,speed,requested,support,sprinting,back,-1,0,-1,0);
            if(cost<best){best=cost;bestFirst=back>0?-1:1;}
            for(int first=back;first<ticks-1;first++) {
                for(int firstKey=-1;firstKey<=0;firstKey++) {
                    cost=considerSetupInputs(ticks,edge,speed,requested,support,sprinting,back,first,firstKey,-1,0);
                    if(cost<best){best=cost;bestFirst=back>0?-1:first==0?firstKey:1;}
                    for(int second=first+1;second<ticks-1;second++) {
                        cost=considerSetupInputs(ticks,edge,speed,requested,support,sprinting,back,first,firstKey,second,-1);
                        if(cost<best){best=cost;bestFirst=back>0?-1:first==0?firstKey:1;}
                        cost=considerSetupInputs(ticks,edge,speed,requested,support,sprinting,back,first,firstKey,second,0);
                        if(cost<best){best=cost;bestFirst=back>0?-1:first==0?firstKey:1;}
                    }
                }
            }
        }
        return bestFirst;
    }

    /** Predict whether the opening approach has reached the jump boundary. */
    public static boolean shouldJumpByDistance(double distanceToEdge) {
        return distanceToEdge<1.0;
    }

    private static Runway along(Block start,Vec3 player,Vec3 direction,SurfaceProbe probe) {
        // Match OpeningLedge.along(): choose the first block edge crossed by
        // the approach ray, not merely the dominant direction component.
        double tx=Math.abs(direction.x)<1e-6?Double.POSITIVE_INFINITY
                :(start.x+(direction.x>0?1:0)-player.x)/direction.x;
        double tz=Math.abs(direction.z)<1e-6?Double.POSITIVE_INFINITY
                :(start.z+(direction.z>0?1:0)-player.z)/direction.z;
        int sx=direction.x>0?1:-1, sz=direction.z>0?1:-1;
        int dx=tx<tz?sx:0, dz=tx<tz?0:sz;
        int otherX=tx<tz?0:sx, otherZ=tx<tz?sz:0;
        double otherDot=direction.x*otherX+direction.z*otherZ;
        if(!probe.faceOpen(start,dx,dz)&&otherDot>.7&&probe.faceOpen(start,otherX,otherZ)) {
            dx=otherX;dz=otherZ;
        }
        return new Runway(start,dx,dz);
    }
    private static Vec3 rotation(float pitch,float yaw) {
        double p=Math.toRadians(pitch),y=Math.toRadians(yaw);
        return new Vec3(-Math.sin(y)*Math.cos(p),-Math.sin(p),Math.cos(y)*Math.cos(p));
    }
    private static Vec3 unit(Vec3 v) {
        double n=Math.sqrt(v.x*v.x+v.y*v.y+v.z*v.z);
        return n==0?new Vec3(0,0,0):v.multiply(1/n);
    }
    private static boolean finite(double v){return !Double.isNaN(v)&&!Double.isInfinite(v);}
    /** Port of OpeningLedge.runwayContinues(), including its cardinal side-overhang check. */
    public static boolean runwayContinues(Surface footing,Vec3 rear,float laneYaw,SurfaceProbe probe) {
        if(footing==null||footing.block==null||rear==null||probe==null||!finite(laneYaw))return false;
        if(probe.supportAt(rear,footing,.601)!=null)return true;
        double cardinal=Math.rint(laneYaw/90.0)*90.0;
        if(Math.abs(wrap(laneYaw-cardinal))>.01)return false;
        double normalized=((cardinal%360.0)+360.0)%360.0;
        boolean alongX=Math.abs(normalized-90.0)<.01||Math.abs(normalized-270.0)<.01;
        double cross=alongX?rear.z:rear.x;
        int cell=alongX?footing.block.z:footing.block.x;
        if(cross>=cell&&cross<cell+1)return false;
        double inside=clamp(cross,cell+.001,cell+.999);
        Vec3 supportedRear=alongX?new Vec3(rear.x,rear.y,inside):new Vec3(inside,rear.y,rear.z);
        return probe.supportAt(supportedRear,footing,.601)!=null;
    }

    /**
     * Port of OpeningLedge.atTakeoff(). The runtime supplies true block-shape
     * flags because partial blocks alter seam handoff eligibility.
     */
    public static Runway atTakeoff(Block footing,PlayerState player,Runway runwayEnd,
                                   boolean footingPartial,boolean runwayPartial,SurfaceProbe probe) {
        if(footing==null||player==null||player.position==null||player.velocity==null
                ||player.bounds==null||probe==null)return runwayEnd;
        Vec3 heading=rotation(0,player.yaw);
        if(runwayEnd!=null&&sameBlock(footing,runwayEnd.ledge)
                &&probe.faceOpen(footing,runwayEnd.outwardX,runwayEnd.outwardZ))return runwayEnd;
        Runway actual=along(footing,player.position,heading,probe);
        if(runwayEnd==null||actual.outwardX!=runwayEnd.outwardX
                ||actual.outwardZ!=runwayEnd.outwardZ)return actual;
        boolean crossX=actual.outwardZ!=0;
        int offset=crossX?runwayEnd.ledge.x-footing.x:runwayEnd.ledge.z-footing.z;
        boolean sameOther=crossX
                ? runwayEnd.ledge.z==footing.z&&runwayEnd.ledge.y==footing.y
                : runwayEnd.ledge.x==footing.x&&runwayEnd.ledge.y==footing.y;
        if(Math.abs(offset)!=1||!sameOther||footingPartial||runwayPartial
                ||!probe.faceOpen(runwayEnd.ledge,runwayEnd.outwardX,runwayEnd.outwardZ))return actual;
        double edge=crossX?Math.max(footing.x,runwayEnd.ledge.x):Math.max(footing.z,runwayEnd.ledge.z);
        double min=crossX?player.bounds.minX:player.bounds.minZ;
        double max=crossX?player.bounds.maxX:player.bounds.maxZ;
        if(min>=edge||max<=edge)return actual;
        double lateral=crossX?player.velocity.x:player.velocity.z;
        double headingCross=crossX?heading.x:heading.z;
        return lateral*offset>0&&headingCross*offset>=0?runwayEnd:actual;
    }

    private static boolean sameBlock(Block a,Block b) {
        return a.x==b.x&&a.y==b.y&&a.z==b.z;
    }

    /**
     * Port of OpeningLedge.canApproach(): preview the three source run-up
     * eye positions and accept only a collision-shape/raycast-valid exposed face.
     */
    public static boolean canApproach(Runway runway,Vec3 eye,float approachYaw,LocalBox[] shape,
                                      double reach,Raycaster raycaster,PlacementValidator validator) {
        if(runway==null||runway.ledge==null||eye==null||shape==null||shape.length==0
                ||!finite(approachYaw)||!finite(reach)||reach<=0||raycaster==null||validator==null)return false;
        Vec3 forward=rotation(0,approachYaw);
        Vec3 normal=unit(new Vec3(runway.outwardX,0,runway.outwardZ));
        double along=forward.dot(normal);
        if(along<=0)return false;
        Vec3 center=new Vec3(runway.ledge.x+.5,runway.ledge.y+.5,runway.ledge.z+.5);
        double toFace=center.subtract(eye).dot(normal)+.5;
        double[] distances={2.25,2.75,1.75};
        for(double run:distances) {
            Vec3 point=eye.add(forward.multiply((toFace+run)/along));
            Vec3 previewEye=new Vec3(point.x,runway.ledge.y+3.35,point.z);
            if(findAngles(runway.ledge,runway.outwardX,runway.outwardZ,shape,previewEye,
                    approachYaw-180.0f,reach,.5,false,raycaster,validator)!=null)return true;
        }
        return false;
    }

    private static int floor(double value){int i=(int)value;return value<i?i-1:i;}
    private static double clamp(double v,double min,double max){return Math.max(min,Math.min(max,v));}
}
