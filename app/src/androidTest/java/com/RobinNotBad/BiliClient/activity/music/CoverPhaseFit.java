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

    /** The unrotated sibling's real themed oval and foreground glyph localize
     * the center in the same actual compositor frame as the moving cover ink.
     * This deliberately rejects a screen frame lagging behind View geometry. */
    static final class PlayDisk {
        final int left,top,right,bottom,count,inkLeft,inkRight,expectedWidth,expectedHeight;
        final double centerX,centerY,pivotX,pivotY;
        PlayDisk(int left,int top,int right,int bottom,int count,int inkLeft,int inkRight,
                 double pivotX,double pivotY,int expectedWidth,int expectedHeight) {
            this.left=left;this.top=top;this.right=right;this.bottom=bottom;
            this.count=count;this.inkLeft=inkLeft;this.inkRight=inkRight;
            this.pivotX=pivotX;this.pivotY=pivotY;
            this.expectedWidth=expectedWidth;this.expectedHeight=expectedHeight;
            centerX=(left+right+1)/2d;centerY=(top+bottom+1)/2d;
        }
        boolean accepted() {
            double area=(double)expectedWidth*expectedHeight;
            int width=right-left+1,height=bottom-top+1;
            return expectedWidth>0&&expectedHeight>0&&width>=expectedWidth-3&&width<=expectedWidth+2
                    &&height>=expectedHeight-3&&height<=expectedHeight+2
                    &&count>=.55d*area&&count<=.83d*area
                    &&Math.abs(centerX-pivotX)<=2d&&Math.abs(centerY-pivotY)<=2d
                    &&inkLeft>=6&&inkRight>=6;
        }
        @Override public String toString() {
            return "diskCenter="+centerX+","+centerY+" diskBounds="+left+","+top+","+right+","+bottom
                    +" button="+expectedWidth+"x"+expectedHeight+" diskN="+count
                    +" glyphL="+inkLeft+" glyphR="+inkRight;
        }
    }

    private static boolean nearColor(int pixel,int color) {
        return Math.abs(((pixel>>>16)&255)-((color>>>16)&255))<=4
                &&Math.abs(((pixel>>>8)&255)-((color>>>8)&255))<=4
                &&Math.abs((pixel&255)-(color&255))<=4;
    }

    static PlayDisk playDisk(int[] pixels,int width,int height,double cx,double cy,
                             int playWidth,int playHeight,int primary,int foreground) {
        // Search a bounded margin so a stale screenshot is measured rather than
        // silently cropped to the newer position. The largest primary-colour
        // 4-connected component must be the complete oval, not isolated text.
        int l=Math.max(0,(int)Math.floor(cx-playWidth/2d-16d));
        int t=Math.max(0,(int)Math.floor(cy-playHeight/2d-16d));
        int r=Math.min(width,(int)Math.ceil(cx+playWidth/2d+16d));
        int b=Math.min(height,(int)Math.ceil(cy+playHeight/2d+16d));
        int rw=r-l,rh=b-t;
        if(rw<=0||rh<=0||playWidth<=0||playHeight<=0||nearColor(primary,foreground))
            return new PlayDisk(0,0,-1,-1,0,0,0,cx,cy,playWidth,playHeight);
        boolean[] remaining=new boolean[rw*rh];int[] queue=new int[remaining.length];
        for(int y=0;y<rh;y++)for(int x=0;x<rw;x++)
            remaining[y*rw+x]=nearColor(pixels[(y+t)*width+x+l],primary);
        int best=0,bl=0,bt=0,br=-1,bb=-1;
        for(int start=0;start<remaining.length;start++){
            if(!remaining[start])continue;
            int read=0,tail=1;
            remaining[start]=false;queue[0]=start;
            int ml=rw,mt=rh,mr=-1,mb=-1;
            while(read<tail){
                int index=queue[read++],x=index%rw,y=index/rw;
                ml=Math.min(ml,x);mr=Math.max(mr,x);mt=Math.min(mt,y);mb=Math.max(mb,y);
                if(x>0)tail=add(remaining,queue,tail,index-1);
                if(x+1<rw)tail=add(remaining,queue,tail,index+1);
                if(y>0)tail=add(remaining,queue,tail,index-rw);
                if(y+1<rh)tail=add(remaining,queue,tail,index+rw);
            }
            if(tail>best){best=tail;bl=ml+l;br=mr+l;bt=mt+t;bb=mb+t;}
        }
        double diskX=(bl+br+1)/2d,diskY=(bt+bb+1)/2d;
        int leftInk=0,rightInk=0;
        // The actual pause glyph is tinted by the same theme foreground as the
        // real button. Count visible foreground ink on both halves, strictly
        // inside the central oval and away from the cover's moving pixels.
        if(best>0)for(int y=bt;y<=bb;y++)for(int x=bl;x<=br;x++){
            if(Math.abs(x+.5d-diskX)>.32d*playWidth||Math.abs(y+.5d-diskY)>.32d*playHeight
                    ||!nearColor(pixels[y*width+x],foreground))continue;
            if(x+.5d<diskX)leftInk++;else rightInk++;
        }
        return new PlayDisk(bl,bt,br,bb,best,leftInk,rightInk,cx,cy,playWidth,playHeight);
    }

    private static int add(boolean[] remaining,int[] queue,int tail,int index) {
        if(remaining[index]){remaining[index]=false;queue[tail++]=index;}
        return tail;
    }

    /** Pixel geometry controls independent of the expected rotating phase. */
    private static void assertPlayDiskControls() {
        final int side=240,primary=0xfffe679a,foreground=0xff252525;
        int[] pixels=new int[side*side];
        for(int y=65;y<137;y++)for(int x=88;x<152;x++){
            double dx=(x+.5d-120d)/32d,dy=(y+.5d-101d)/36d;
            if(dx*dx+dy*dy<=1d)pixels[y*side+x]=primary;
        }
        // Complete oval but missing foreground glyph may not pass.
        if(playDisk(pixels,side,side,120,101,64,72,primary,foreground).accepted())
            throw new AssertionError("play disc accepted missing glyph");
        for(int y=92;y<110;y++)for(int x=110;x<130;x++)
            if(x<115||x>=125)pixels[y*side+x]=foreground;
        PlayDisk aligned=playDisk(pixels,side,side,120,101,64,72,primary,foreground);
        PlayDisk stale=playDisk(pixels,side,side,120,89,64,72,primary,foreground);
        PlayDisk shifted=playDisk(pixels,side,side,120,121,64,72,primary,foreground);
        if(!aligned.accepted()||stale.accepted()||shifted.accepted())
            throw new AssertionError("play disc geometry controls failed: "+aligned+" / "+stale+" / "+shifted);
    }

    /** Deterministic measurement negative controls, not substitute images for
     * compositor evidence. Also exercises a 359/0 phase boundary and asymmetric
     * occlusion. Called before every actual cover fixture. */
    static void assertControls() {
        assertPlayDiskControls();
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
