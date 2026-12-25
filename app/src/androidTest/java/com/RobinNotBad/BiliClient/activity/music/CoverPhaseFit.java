package com.RobinNotBad.BiliClient.activity.music;

/** Pure test-side measurement of the two-colored offline cover's physical phase.
 * Fit its shared dividing diameter, not independent marker centroids: the fixed
 * play key, round frame and overlapping controls clip each color differently.
 * Equal weight for both colors ensures a mostly single-colored image cannot pass. */
final class CoverPhaseFit {
    static final class Fit {
        final int angle, redCount, greenCount, width;
        final double redHit, greenHit, score;
        Fit(int angle, int redCount, int greenCount, int width, double redHit, double greenHit) {
            this.angle=angle; this.redCount=redCount; this.greenCount=greenCount;
            this.width=width; this.redHit=redHit; this.greenHit=greenHit;
            score=(redHit+greenHit)/2d;
        }
        boolean accepted() {
            return redCount>=30 && greenCount>=30 && redHit>=.93 && greenHit>=.93
                    && score>=.96 && width<=20;
        }
        @Override public String toString() {
            return "phase="+angle+" redN="+redCount+" greenN="+greenCount+" redHit="+redHit
                    +" greenHit="+greenHit+" score="+score+" phaseArc="+width;
        }
    }

    static double forward(double from,double to) {
        return ((to-from)%360d+360d)%360d;
    }

    static double angularError(double a,double b) {
        double delta=forward(a,b);
        return Math.min(delta,360d-delta);
    }

    static Fit fit(int[] pixels,int width,int height,double cx,double cy,double inner,double outer) {
        // The bounded polar histogram is insensitive to unequal visible arc areas.
        // Only genuine thresholded red/green pixels in the old visible annulus count.
        int[][] bins=new int[2][360];int[] count={0,0};
        double inner2=inner*inner,outer2=outer*outer;
        for(int y=0;y<height;y++)for(int x=0;x<width;x++){
            double dx=x-cx,dy=y-cy,r2=dx*dx+dy*dy;
            if(r2<inner2||r2>outer2)continue;
            int c=pixels[y*width+x],r=(c>>>16)&255,g=(c>>>8)&255,b=c&255;
            int color=r>=210&&g<40&&b<40?0:g>=210&&r<40&&b<40?1:-1;
            if(color<0)continue;
            int bin=((int)Math.round(Math.toDegrees(Math.atan2(dy,dx))+360d))%360;
            bins[color][bin]++;count[color]++;
        }
        if(count[0]<30||count[1]<30)return new Fit(0,count[0],count[1],360,0d,0d);
        double[] red=new double[360],green=new double[360],score=new double[360];
        int best=0;
        for(int angle=0;angle<360;angle++){
            int redGreenHalf=0,greenGreenHalf=0;
            for(int i=-90;i<=90;i++){
                int bin=(angle+i+360)%360;
                redGreenHalf+=bins[0][bin];greenGreenHalf+=bins[1][bin];
            }
            red[angle]=(count[0]-redGreenHalf)/(double)count[0];
            green[angle]=greenGreenHalf/(double)count[1];
            score[angle]=(red[angle]+green[angle])/2d;
            if(score[angle]>score[best])best=angle;
        }
        // Reject ambiguous phase estimates instead of selecting a favorable angle
        // after looking at the property rotation. All near-optimal qualifying fits
        // must fall on a short arc even when the phase crosses 359/0 degrees.
        int lower=0,upper=0;
        for(int angle=0;angle<360;angle++){
            if(score[angle]<Math.max(.96,score[best]-.01)||red[angle]<.93||green[angle]<.93)continue;
            int relative=(angle-best+540)%360-180;
            lower=Math.min(lower,relative);upper=Math.max(upper,relative);
        }
        return new Fit(best,count[0],count[1],upper-lower,red[best],green[best]);
    }

    static boolean matches(Fit first, Fit second, double viewTurn) {
        return first.accepted()&&second.accepted()&&viewTurn>=25d&&viewTurn<120d
                &&angularError(forward(first.angle,second.angle),viewTurn)<=20d;
    }

    /** Deterministic measurement negative controls, not substitute images for
     * compositor evidence. Also exercises a 359/0 phase boundary and asymmetric
     * occlusion. Called before every actual cover fixture. */
    static void assertControls() {
        Fit first=synthetic(350,0),turned=synthetic(23,0),reversed=synthetic(317,0);
        Fit uniform=synthetic(0,1),ambiguous=synthetic(0,2);
        if(!matches(first,turned,33d)||matches(first,first,33d)
                ||matches(first,reversed,33d)||matches(first,turned,0d)
                ||uniform.accepted()||ambiguous.accepted())
            throw new AssertionError("cover phase measurement controls failed: "+first+" / "+turned
                    +" / "+reversed+" / "+uniform+" / "+ambiguous);
    }

    private static Fit synthetic(int phase,int mode) {
        final int side=120;final double cx=60.25,cy=57.5;
        int[] pixels=new int[side*side];
        for(int y=0;y<side;y++)for(int x=0;x<side;x++){
            double dx=x-cx,dy=y-cy,r2=dx*dx+dy*dy;
            // Different-sized visible halves despite correct physical diameter.
            if(r2<24*24||r2>53*53||x<24||y>91||x>90&&y<40)continue;
            double angle=Math.toDegrees(Math.atan2(dy,dx));
            boolean green=mode==1|| (mode==2 ? Math.cos(Math.toRadians(angle*2d))>0
                    : Math.cos(Math.toRadians(angle-phase))>0);
            pixels[y*side+x]=green?0xff00ff00:0xffff0000;
        }
        return fit(pixels,side,side,cx,cy,24d,53d);
    }
}
