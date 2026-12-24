package dev.ayoub.replay.motion;

/**
 * Minecraft-independent port of ClassicRebound's launch search.
 * Inputs are row-relative player position/velocity and the source lane targets.
 */
public final class ClassicReboundPlanner {
    public static final class Launch {
        public final double yaw;
        public final boolean diagonal;
        public final boolean firstAirDiagonal;
        public final boolean thirdAirBack;
        public final boolean secondAirSide;
        public final double cost;
        Launch(double yaw,boolean diagonal,boolean firstAirDiagonal,boolean thirdAirBack,
               boolean secondAirSide,double cost) {
            this.yaw=yaw;this.diagonal=diagonal;this.firstAirDiagonal=firstAirDiagonal;
            this.thirdAirBack=thirdAirBack;this.secondAirSide=secondAirSide;this.cost=cost;
        }
    }
    private ClassicReboundPlanner(){}
    public static boolean needsStraightInput(double projectedSide){return projectedSide<-.06;}
    public static double centerAngle(double side){return clamp(Math.toDegrees(Math.atan2(side,2.1)),-10,10);}

    public static Launch choose(double along,double side,double alongSpeed,double sideSpeed,
            double maxYaw,double tail,double sideTarget,double lead,double preferredYaw,
            double inset,boolean centered) {
        double bestCost=Double.POSITIVE_INFINITY;
        Launch best=new Launch(0,false,false,false,false,bestCost);
        double angleWeight=centered?.001:.004+.037*clamp((side-.23)/.18,0,1);
        for(int keys=0;keys<16;keys++){
            boolean diagonal=(keys&1)!=0,airDiagonal=(keys&2)!=0;
            boolean thirdBack=(keys&4)!=0,secondSide=(keys&8)!=0;
            for(double yaw=maxYaw;yaw>=Math.min(-34,maxYaw-6);yaw-=1.5){
                double cost=score(along,side,alongSpeed,sideSpeed,yaw,tail,diagonal,
                        airDiagonal,thirdBack,secondSide,sideTarget,lead,inset,centered)
                        +angleWeight*Math.abs(yaw-preferredYaw);
                if(cost<bestCost){
                    bestCost=cost;
                    best=new Launch(yaw,diagonal,airDiagonal,thirdBack,secondSide,cost);
                }
            }
        }
        return best;
    }

    public static double score(double z,double x,double vz,double vx,double yaw,double tail,
            boolean diagonal,boolean airDiagonal,boolean thirdBack,boolean secondSide,
            double sideTarget,double lead,double inset,boolean centered) {
        double takeoffSide=x+4*vx;
        double view=Math.toRadians(yaw),keys=Math.toRadians(yaw+(diagonal?45:0));
        vz+=.2*Math.cos(view)+.1274*Math.cos(keys);
        vx+=.2*Math.sin(view)+.1274*Math.sin(keys);
        z+=vz;x+=vx;vz*=.546;vx*=.546;
        double oblique=centered?centerAngle(takeoffSide):
                clamp(Math.toDegrees(Math.atan2(.425+takeoffSide,1.8))-1.5,1,34);
        oblique=Math.max(oblique,yaw+tail+2);
        double back=-180+oblique,rayPenalty=0,capClearancePenalty=0;
        boolean sprint=true;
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
            double movement=Math.toRadians(heading+sector*45);
            double acceleration=sprint?.02548:.0196;
            vz+=acceleration*Math.cos(movement);vx+=acceleration*Math.sin(movement);
            z+=vz;x+=vx;vz*=.91;vx*=.91;
            if(tick==3){
                double raySide=x-(z-.5)*Math.tan(Math.toRadians(oblique));
                rayPenalty=7*Math.max(0,Math.abs(raySide)-.40);
            }
            if(tick==6){
                double clearance=Math.max(z-2.5,Math.abs(x)-.5);
                capClearancePenalty=12*Math.max(0,.355-clearance);
            }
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
    private static double clamp(double v,double lo,double hi){return Math.max(lo,Math.min(hi,v));}
}
