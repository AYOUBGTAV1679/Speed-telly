package dev.sprintbridge.client;

/** Timed camera path, sampled at render frequency. The endpoints are fixed
 * when the stroke starts. No player or world state is read by the sampler. */
final class FinishStroke {
    private final double[] time = new double[5];
    private final float[] yaw = new float[5], pitch = new float[5];
    private final double easing, bend;
    private int count = 1;
    private double incomingPitch;
    private boolean lowerLift;
    private boolean smoothPitch;

    void returnFromRoof() {
        smoothPitch = count == 2 && Math.abs(pitch[1] - pitch[0]) >= 20;
    }

    void continueLift(double rate) {
        lowerLift=true;
        incomingPitch=rate;
    }

    // The lead-in uses a single unwarped cubic. Sample its tangent at
    // handoff instead of starting another ease from rest.
    double pitchRate(int tick) {
        double u=tick/time[1];
        return u<=0 || u>=1 ? 0 : (pitch[1]-pitch[0])*6*u*(1-u)/time[1];
    }

    FinishStroke(float initialYaw, float initialPitch, double easing, double bend) {
        yaw[0]=initialYaw;
        pitch[0]=initialPitch;
        this.easing=easing;
        this.bend=bend;
    }

    // Use runs before movement. Feed one point on the same arc into the
    // preceding movement tick so the head has already lifted at first Use.
    // Interpolation carries the velocity through that point without a stop.
    void approachRoof(int tick,float endYaw,float endPitch) {
        if (count!=1 || tick<2 || pitch[0]<=endPitch || endPitch>=0) return;
        float prior=(float)Math.min(-.5,endPitch*(lowerLift && incomingPitch==0 ? .20 : .47));
        // A steep lift has only a few frames between the floor and the
        // ceiling. Leave more of the climb for the last interval so the
        // camera does not nearly stop at the pre-contact sample.
        if (!lowerLift && pitch[0] - prior >= 10 * (tick - 1)) {
            smoothPitch = true;
            prior = (float)Math.min(-.5, endPitch * .30);
        }
        prior=Math.max(endPitch,Math.min(prior,pitch[0]));
        double u=(pitch[0]-prior)/(pitch[0]-endPitch);
        float delta=endYaw-yaw[0];
        delta-=360f*(float)Math.floor((delta+180)/360);
        add(tick-1,(float)(yaw[0]+u*delta),prior);
    }

    void add(int tick, float endYaw, float endPitch) {
        if (tick<=time[count-1] || count==time.length) throw new IllegalArgumentException("Invalid finish contact");
        time[count]=tick;
        double delta=endYaw-yaw[count-1];
        yaw[count]=(float)(endYaw-360*Math.floor((delta+180)/360));
        pitch[count]=endPitch;
        ++count;
    }

    private double slope(float[] value,int i) {
        if (i==0 && value==pitch && incomingPitch<0) {
            double secant=(pitch[1]-pitch[0])/time[1];
            return secant<0 ? Math.max(incomingPitch,2*secant) : 0;
        }
        if (i==0 || i==count-1) return 0;
        double left=(value[i]-value[i-1])/(time[i]-time[i-1]);
        double right=(value[i+1]-value[i])/(time[i+1]-time[i]);
        return left*right<=0 ? 0 : 2*left*right/(left+right);
    }

    // Spread a steep pitch change over the whole interval. Integrating
    // the acceleration ramps preserves the next contact slope in either
    // direction, including a return to level with zero exit velocity.
    private float rampedPitch(double u) {
        double rise=.16, fall=.30;
        double out=slope(pitch,1)*time[1];
        double cruise=(pitch[1]-pitch[0]-.5*fall*out)/(1-.5*(rise+fall));
        if (u<rise) {
            double t=u/rise;
            return (float)(pitch[0]+cruise*rise*t*t*t*(1-.5*t));
        }
        if (u>1-fall) {
            double t=(1-u)/fall;
            return (float)(pitch[1]-fall*(out*t+(cruise-out)*t*t*t*(1-.5*t)));
        }
        return (float)(pitch[0]+cruise*(u-.5*rise));
    }

    // A monotone cubic keeps velocity continuous through intermediate clicks
    // without pushing the ray beyond the next contact.
    private float sample(float[] value,int i,double u) {
        if (lowerLift && incomingPitch==0 && i==0 && value==pitch) return rampedPitch(u);
        double h=time[i+1]-time[i];
        double s=u*u*(3-2*u);
        double offset=u*(1-u)*h*((1-u)*slope(value,i)-u*slope(value,i+1));
        return (float)(value[i]+(value[i+1]-value[i])*s+offset);
    }

    // Remap only the outside edges of a stroke. The sampler already
    // starts and ends at rest, so this also brings acceleration to zero.
    // At the join, position, velocity and acceleration match unwarped time.
    private static double easeEdge(double u,double width) {
        if (u>=width) return u;
        double left=1-u/width;
        return u*(1-left*left*left);
    }

    void render(ClutchFinish.View view,double tick) {
        if (count==1) return;
        int i=0;
        while(i+2<count && time[i+1]<tick) ++i;
        double duration=time[i+1]-time[i];
        double u=Math.max(0,Math.min(1,(tick-time[i])/duration));
        double linear = u;
        // A long approach should not spend several ticks winding up.
        // Interior placements share a tangent and never restart the ease.
        double width=Math.min(.38,1.25/duration);
        if (i==0 && !lowerLift && u<width) u=easeEdge(u,width);
        if (i==count-2 && u>1-width) u=1-easeEdge(1-u,width);
        // Move the acceleration peak without displacing the planned contact or tangent.
        double envelope=16*u*u*(1-u)*(1-u);
        double t=u+(easing-.55)*(lowerLift ? .12 : .27)*envelope;
        // Bow the first sweep only. A shallow arc through eased progress
        // joins the contact with zero extra speed and exact endpoints.
        double arc=0;
        if (i==0) {
            double travel=t*t*(3-2*t);
            double scale=Math.min(1,Math.abs(pitch[1]-pitch[0])/28.0);
            arc=4*travel*(1-travel)*bend*scale;
        }
        float vertical;
        if (smoothPitch && i == 0) {
            // The ramps already ease both ends. Applying easeEdge as well
            // would compress the turn into the middle of the interval.
            double window = 16 * linear * linear * (1 - linear) * (1 - linear);
            vertical = rampedPitch(linear + (easing - .55) * .12 * window);
        } else {
            vertical = sample(pitch,i,t);
        }
        view.look((float)(sample(yaw,i,t)+arc),vertical);
    }
}
