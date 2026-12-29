package com.RobinNotBad.BiliClient.ui;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Diagnostic-only, Android 11 exact dump grammar. Never returns raw names, lines,
 * tokens, IDs, PIDs, coordinates or input events in a receipt. */
final class HiwearReturnWindowFacts {
    static final String ACCOUNT="com.RobinNotBad.BiliClient.re.test/com.RobinNotBad.BiliClient.hiwear.HiwearAccountActivity";
    static final String NOTICE="com.RobinNotBad.BiliClient.re.test/com.RobinNotBad.BiliClient.activity.announcement.HiwearAnnouncementActivity";
    static final int U=-1, ABSENT=0, SAME=1, DIFFERENT=2, AMBIGUOUS=3;
    private static final String BOOL="(true|false)";
    private static final Pattern HEADER=Pattern.compile("  Window #[0-9]{1,5} (Window\\{[^}]{1,300}\\}):");
    private static final Pattern WINDOW=Pattern.compile("Window\\{([0-9a-f]{1,8}) u0 ("+Pattern.quote(ACCOUNT)+"|"+Pattern.quote(NOTICE)+")(?: EXITING)?\\}");
    private static final Pattern VIEW=Pattern.compile("    mViewVisibility=0x([0-9a-f]{1,2}) mHaveFrame="+BOOL+" mObscured="+BOOL);
    private static final Pattern SURFACE=Pattern.compile("    mHasSurface="+BOOL+" isReadyForDisplay\\(\\)="+BOOL+" mWindowRemovalAllowed="+BOOL);
    private static final Pattern EXIT=Pattern.compile("    mAnimatingExit="+BOOL+" mRemoveOnExit="+BOOL+" mDestroying="+BOOL+" mRemoved="+BOOL);
    private static final Pattern TYPE=Pattern.compile("    mAttrs=\\{[^\\r\\n]{0,1800}?\\bty=([A-Z_]{1,40})(?: |\\}|$).*");
    private static final Pattern FLAGS=Pattern.compile("      fl=([A-Z0-9_]*(?: [A-Z0-9_]+)*)\\}?");
    // WindowManager.LayoutParams.flags @FlagToString names on android-11.0.0_r1.
    private static final java.util.Set<String> FLAG_NAMES=new java.util.HashSet<>(java.util.Arrays.asList(
            "ALLOW_LOCK_WHILE_SCREEN_ON","DIM_BEHIND","BLUR_BEHIND","NOT_FOCUSABLE","NOT_TOUCHABLE",
            "NOT_TOUCH_MODAL","TOUCHABLE_WHEN_WAKING","KEEP_SCREEN_ON","LAYOUT_IN_SCREEN","LAYOUT_NO_LIMITS",
            "FULLSCREEN","FORCE_NOT_FULLSCREEN","DITHER","SECURE","SCALED","IGNORE_CHEEK_PRESSES",
            "LAYOUT_INSET_DECOR","ALT_FOCUSABLE_IM","WATCH_OUTSIDE_TOUCH","SHOW_WHEN_LOCKED","SHOW_WALLPAPER",
            "TURN_SCREEN_ON","DISMISS_KEYGUARD","SPLIT_TOUCH","HARDWARE_ACCELERATED","LOCAL_FOCUS_MODE",
            "TRANSLUCENT_STATUS","TRANSLUCENT_NAVIGATION","FLAG_SLIPPERY","FLAG_LAYOUT_ATTACHED_IN_DECOR",
            "DRAWS_SYSTEM_BAR_BACKGROUNDS"));
    private static final Pattern DRAW=Pattern.compile("      (?: mAnimationIsEntrance=true +)?mDrawState=(NO_SURFACE|DRAW_PENDING|COMMIT_DRAW_PENDING|READY_TO_SHOW|HAS_DRAWN) +mLastHidden="+BOOL);
    private static final Pattern TAIL=Pattern.compile("    mForceSeamlesslyRotate="+BOOL+" seamlesslyRotate: pending=.*");
    private static final Pattern INPUT_HEADER=Pattern.compile("      (0|[1-9][0-9]{0,5}): name='([^']{1,300})', (.*)");
    private static final String INT="-?[0-9]{1,9}", FLT="-?[0-9]{1,9}(?:\\.[0-9]{1,9})?";
    private static final String RECT="\\["+INT+","+INT+"\\]\\["+INT+","+INT+"\\]";
    private static final Pattern INPUT=Pattern.compile("displayId=("+INT+"), portalToDisplayId="+INT+", paused="+BOOL+
            ", hasFocus="+BOOL+", hasWallpaper="+BOOL+", visible="+BOOL+", canReceiveKeys="+BOOL+
            ", flags=0x([0-9a-f]{8}), type=0x([0-9a-f]{8}), frame="+RECT+
            ", globalScale="+FLT+", windowScale=\\("+FLT+","+FLT+"\\), touchableRegion=(<empty>|"+RECT+"(?:\\|"+RECT+"){0,63})"+
            ", inputFeatures=0x[0-9a-f]{8}, ownerPid="+INT+", ownerUid="+INT+", dispatchingTimeout="+INT+"ms");
    private static final Pattern RECT_VALUE=Pattern.compile("\\[("+INT+"),("+INT+")\\]\\[("+INT+"),("+INT+")\\]");
    private static int bit(String s){return "true".equals(s)?1:0;}
    private static int visibility(String s){return "0".equals(s)?1:("4".equals(s)||"8".equals(s)?0:U);}
    private static int type(String s){return "BASE_APPLICATION".equals(s)?1:"APPLICATION".equals(s)?2:3;}
    private static int draw(String s){
        switch(s){case "NO_SURFACE":return 1;case "DRAW_PENDING":return 2;case "COMMIT_DRAW_PENDING":return 3;
            case "READY_TO_SHOW":return 4;case "HAS_DRAWN":return 5;default:return U;}
    }
    private static String csv(int... values){
        StringBuilder b=new StringBuilder();
        for(int i=0;i<values.length;i++){if(i>0)b.append(',');b.append(values[i]==U?"u":Integer.toString(values[i]));}
        return b.toString();
    }
    static final class Wm {
        int membership=U,visible=U,surface=U,ready=U,anim=U,remove=U,destroy=U,removed=U,draw=U,type=U,notTouchable=U;
        private String id;
        private boolean identityKnown(){return membership==SAME&&id!=null;}
        int relation(Wm baseline){return membership==SAME&&baseline!=null&&baseline.identityKnown()
                ?(id.equals(baseline.id)?SAME:DIFFERENT):membership==SAME?U:membership;}
        boolean complete(){return visible>=0&&surface>=0&&ready>=0&&anim>=0&&remove>=0&&destroy>=0&&
                removed>=0&&draw>=0&&type>=0&&notTouchable>=0;}
        String receipt(Wm baseline){return csv(relation(baseline),visible,surface,ready,anim,remove,destroy,removed,draw,type,notTouchable);}
    }
    static final class Input {
        int membership=U,visible=U,focused=U,paused=U,notTouchable=U,empty=U,overlap=U,type=U;
        String receipt(){return csv(membership,visible,focused,paused,notTouchable,empty,overlap,type);}
        boolean complete(){return visible>=0&&focused>=0&&paused>=0&&notTouchable>=0&&empty>=0&&overlap>=0&&type>=0;}
    }
    // Only fixed selected windows. The stable system-server WindowState identity is
    // compared in memory, not confused with app BinderProxy hash or A11y ID.
    static final class WmParser implements Lines<Wm> {
        final String title; final Wm value=new Wm();
        int headers,seen;boolean banner,block,tail,absent,help,bad,exits,closed,extraForAbsent;
        WmParser(String title){this.title=title;}
        boolean once(int flag){if((seen&flag)!=0){bad=true;return false;}seen|=flag;return true;}
        public void line(String l){
            if(l.equals("WINDOW MANAGER WINDOWS (dumpsys window windows)")){if(banner)bad=true;banner=true;return;}
            if(l.equals("Bad window command, or no windows match: "+title)){if(absent)bad=true;absent=true;return;}
            if(l.equals("Use -h for help.")){if(help)bad=true;help=true;return;}
            if(!l.isEmpty())extraForAbsent=true;
            Matcher h=HEADER.matcher(l);
            if(h.matches()){
                headers++;block=true;Matcher w=WINDOW.matcher(h.group(1));
                if(w.matches()&&title.equals(w.group(2)))value.id=w.group(1);else bad=true;
                return;
            }
            if(block&&!l.startsWith("    ")){block=false;closed=true;return;}
            if(!block)return;
            Matcher m=VIEW.matcher(l);
            if(m.matches()&&once(1)){value.visible=visibility(m.group(1));return;}
            m=SURFACE.matcher(l);
            if(m.matches()&&once(2)){value.surface=bit(m.group(1));value.ready=bit(m.group(2));return;}
            m=EXIT.matcher(l);
            if(m.matches()&&once(4)){exits=true;value.anim=bit(m.group(1));value.remove=bit(m.group(2));
                value.destroy=bit(m.group(3));value.removed=bit(m.group(4));return;}
            m=TYPE.matcher(l);
            if(m.matches()&&once(8)){value.type=type(m.group(1));return;}
            m=FLAGS.matcher(l);
            if(m.matches()&&once(16)){value.notTouchable=0;for(String f:m.group(1).split(" ")){
                if(!f.isEmpty()&&!FLAG_NAMES.contains(f)){bad=true;return;}
                if("NOT_TOUCHABLE".equals(f))value.notTouchable=1;
            }return;}
            m=DRAW.matcher(l);
            if(m.matches()&&once(32)){value.draw=draw(m.group(1));return;}
            if(TAIL.matcher(l).matches()&&once(64)){tail=true;return;}
            // A malformed known field is not an absent conditional exit report.
            if(l.startsWith("    mAnimatingExit=")||l.startsWith("    mHasSurface=")||l.startsWith("    mViewVisibility=")||
                    l.startsWith("    mAttrs=")||l.startsWith("      fl=")||l.contains(" mDrawState=")||l.startsWith("    mForceSeamlesslyRotate="))bad=true;
        }
        public Wm finish(){
            if(headers>1){Wm v=new Wm();v.membership=AMBIGUOUS;return v;}
            if(!bad&&absent&&help&&!banner&&headers==0&&!extraForAbsent){Wm v=new Wm();v.membership=ABSENT;return v;}
            if(bad||!banner||headers!=1||value.id==null||absent||help||!closed)return new Wm();
            value.membership=SAME;
            // Android 11 prints all four exit flags only when one is true.
            if(!exits&&tail&&(seen&(1|2|8|16|32|64))==(1|2|8|16|32|64)){
                value.anim=value.remove=value.destroy=value.removed=0;
            }
            return value;
        }
    }
    static final class InputParser implements Lines<Input[]> {
        // Exact android-11.0.0_r1 transitions following the display Windows
        // section. A blank/nonindented/partially read line is NOT an end witness.
        private static final Pattern DISPLAY=Pattern.compile("  Display: (0|-?[1-9][0-9]{0,8})");
        private static final Pattern MONITORS=Pattern.compile("  (?:Global|Gesture) monitors in display (?:0|-?[1-9][0-9]{0,8}):");
        final Wm account,notice;final int left,top,right,bottom;
        final Input[] result={new Input(),new Input()};
        final int[] counts=new int[2];final java.util.Set<Integer> displays=new java.util.HashSet<>();
        boolean dispatcher,listing,windowHeader,emptyLane,closed,monitors,bad;
        int display,rows;
        InputParser(Wm account,Wm notice,int l,int t,int r,int b){this.account=account;this.notice=notice;left=l;top=t;right=r;bottom=b;}
        private void endDisplay(){
            if(!listing||!windowHeader||(!emptyLane&&rows==0)||(emptyLane&&rows!=0)){bad=true;return;}
            if(display==0)closed=true;
        }
        public void line(String l){
            if(l.equals("Input Dispatcher State:")){if(dispatcher)bad=true;dispatcher=true;return;}
            if(!dispatcher)return;
            Matcher next=DISPLAY.matcher(l);
            if(next.matches()){
                if(monitors){bad=true;return;}
                if(listing)endDisplay();
                display=Integer.parseInt(next.group(1));if(!displays.add(display)||displays.size()>16){bad=true;return;}
                listing=true;windowHeader=false;emptyLane=false;rows=0;return;
            }
            if(!listing||monitors)return;
            if(l.equals("  Monitors: <none>")||MONITORS.matcher(l).matches()){
                endDisplay();monitors=true;return;
            }
            if(!windowHeader){
                if(l.equals("    Windows:")||l.equals("    Windows: <none>")){
                    windowHeader=true;emptyLane=l.endsWith("<none>");return;
                }
                bad=true;return;
            }
            if(emptyLane){bad=true;return;}
            Matcher h=INPUT_HEADER.matcher(l);
            if(!h.matches()||Integer.parseInt(h.group(1))!=rows++){bad=true;return;}
            // Validate every row's fixed framing/index/display so a malformed or
            // truncated row cannot be silently skipped as an absent old window.
            // Inspect window facts/region only for our two exact names.
            Matcher m=INPUT.matcher(h.group(3));
            if(!m.matches()||Integer.parseInt(m.group(1))!=display){bad=true;return;}
            if(display!=0)return;
            Matcher w=WINDOW.matcher(h.group(2));
            if(!w.matches()){if(h.group(2).contains(ACCOUNT)||h.group(2).contains(NOTICE))bad=true;return;}
            int index=ACCOUNT.equals(w.group(2))?0:1;counts[index]++;
            Wm expected=index==0?account:notice;Input v=result[index];
            if(expected==null||!expected.identityKnown())return;
            if(!expected.id.equals(w.group(1))){v.membership=DIFFERENT;return;}
            v.membership=SAME;v.paused=bit(m.group(2));v.focused=bit(m.group(3));v.visible=bit(m.group(5));
            v.notTouchable=(Long.parseLong(m.group(7),16)&16)==0?0:1;
            long ty=Long.parseLong(m.group(8),16);v.type=ty==1?1:ty==2?2:3;
            String region=m.group(9);v.empty="<empty>".equals(region)?1:0;v.overlap=0;
            if(v.empty==0){
                Matcher rect=RECT_VALUE.matcher(region);int n=0;
                while(rect.find()){
                    int lft=Integer.parseInt(rect.group(1)),tp=Integer.parseInt(rect.group(2)),
                            rt=Integer.parseInt(rect.group(3)),bt=Integer.parseInt(rect.group(4));
                    if(rt<=lft||bt<=tp){bad=true;return;}
                    n++;
                    if(lft<right&&rt>left&&tp<bottom&&bt>top)v.overlap=1;
                }
                if(n==0)bad=true;
            }
        }
        public Input[] finish(){
            if(bad||!dispatcher||!monitors||!closed)return new Input[]{new Input(),new Input()};
            for(int i=0;i<2;i++){
                Wm expected=i==0?account:notice;
                if(counts[i]>1){result[i]=new Input();result[i].membership=AMBIGUOUS;}
                else if(counts[i]==0&&expected!=null&&expected.identityKnown())result[i].membership=ABSENT;
            }
            return result;
        }
    }
    interface Lines<T>{void line(String line);T finish();}
    static String classify(boolean stable,boolean samePackage,int upperOverlap,Wm baselineA,Wm baselineN,Wm a,Wm n,Input ia,Input in){
        if(!stable||!samePackage||baselineA==null||baselineN==null||!baselineA.identityKnown()||!baselineN.identityKnown()||!baselineA.complete()||!baselineN.complete()||
                n.relation(baselineN)!=SAME||!n.complete()||in.membership!=SAME||!in.complete()||n.type>2||in.type>2||
                n.type!=in.type||n.notTouchable!=in.notTouchable||in.focused!=1||in.visible!=1)return "unknown";
        int rel=a.relation(baselineA);
        if(rel==ABSENT&&ia.membership==ABSENT)return "stale-registry-suspected";
        if(rel!=SAME||!a.complete())return "unknown";
        if(ia.membership==ABSENT&&a.surface==0)return "retiring-or-registry";
        if(ia.membership!=SAME||!ia.complete()||a.type>2||ia.type>2||a.type!=ia.type||a.notTouchable!=ia.notTouchable||ia.focused!=0)return "unknown";
        if(a.surface==1&&ia.visible==1&&ia.paused==0&&ia.notTouchable==0&&ia.empty==0&&ia.overlap==1&&upperOverlap==1)
            return "old-interactive-window";
        if(a.surface==0||ia.visible==0||ia.notTouchable==1||ia.empty==1)return "retiring-or-registry";
        return "unknown";
    }
}
