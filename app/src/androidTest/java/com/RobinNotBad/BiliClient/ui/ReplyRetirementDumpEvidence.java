package com.RobinNotBad.BiliClient.ui;

import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Read-only, positive observations of the API29 fixture's named system/input rows.
 * Pinned grammar: android-10.0.0_r1 InputDispatcher::dumpDispatchStateLocked /
 * dumpRegion, and the API29 WindowState dump. Neither dump supplies an atomic
 * accessibility-to-input handle mapping: the caller must always report UNKNOWN
 * for that mapping, even if both sources report coincident geometry.
 * Raw dumps, titles, owner names and event contents never leave this class.
 */
final class ReplyRetirementDumpEvidence {
    static final int MAX_BYTES=131072;
    static final String UNKNOWN="UNKNOWN";
    static final String PKG="com.RobinNotBad.BiliClient.re.test";
    static final String HOST=PKG+"/com.RobinNotBad.BiliClient.activity.settings.SettingRepliesActivity";
    private static final String WM_HEADER="WINDOW MANAGER WINDOWS (dumpsys window windows)";
    private static final String INPUT_HEADER="INPUT MANAGER (dumpsys input)";
    private static final String END="RB_REPLY_DUMP_RC=0";
    private static final String BOOL="(?:true|false)";
    private static final String NUMBER="(?:-?[0-9]{1,5})";
    private static final String BOX="\\[("+NUMBER+"),("+NUMBER+")\\]\\[("+NUMBER+"),("+NUMBER+")\\]";
    private static final Pattern RECT=Pattern.compile(BOX);
    private static final Pattern WINDOW=Pattern.compile("  Window #([0-9]{1,3}) Window\\{([0-9a-f]{1,8}) u0 ([^}]{1,512})\\}:");
    private static final Pattern INPUT=Pattern.compile("      ([0-9]{1,3}): name='([^']{1,512})', displayId=0, portalToDisplayId=-1, "+
            "paused=(true|false), hasFocus=(true|false), hasWallpaper="+BOOL+", visible=(true|false), canReceiveKeys="+BOOL+
            ", flags=0x[0-9a-f]{8}, type=0x([0-9a-f]{8}), layer="+NUMBER+", frame="+BOX+
            ", globalScale=[0-9.]+, windowScale=\\([0-9.]+,[0-9.]+\\), touchableRegion=(.{1,4096}?), "+
            "inputFeatures=0x[0-9a-f]{8}, ownerPid=[0-9]{1,10}, ownerUid=([0-9]{1,10}), dispatchingTimeout=[0-9.]+ms");

    private static String[] complete(String raw,String header){
        if(raw==null||raw.length()>MAX_BYTES||!raw.endsWith("\n")||raw.indexOf('\r')>=0||raw.indexOf('\0')>=0
                ||raw.contains("DUMP TIMEOUT")||raw.contains("Permission Denial")||raw.contains("*** SERVICE")
                ||raw.contains("Error dumping service"))return null;
        String[] lines=raw.split("\n",-1);
        if(lines.length<4||lines.length>8192||!header.equals(lines[0])||!END.equals(lines[lines.length-2]))return null;
        for(int i=1;i<lines.length-2;i++)if(lines[i].length()>8192||header.equals(lines[i])||lines[i].contains("RB_REPLY_DUMP_RC="))return null;
        return lines;
    }
    private static int unique(String[] lines,int start,int end,String prefix){
        int result=-1;
        for(int i=start;i<end;i++)if(lines[i].startsWith(prefix)){
            if(result!=-1)return -2;
            result=i;
        }
        return result;
    }
    static int navigationWindowUid(String raw,int hostUid){
        String[] lines=complete(raw,WM_HEADER);
        if(lines==null||hostUid<10000)return -1;
        int footer=unique(lines,1,lines.length-2,"  mGlobalConfiguration=");
        if(footer<2||unique(lines,footer+1,lines.length-2,"  mHasPermanentDpad=")<=footer)return -1;
        int count=0,nav=-1,host=0;
        Set<String> handles=new HashSet<>();
        for(int i=1;i<footer;){
            if(lines[i].isEmpty()){i++;continue;}
            Matcher row=WINDOW.matcher(lines[i]);
            if(!row.matches()||!Integer.toString(count++).equals(row.group(1))||count>128||!handles.add(row.group(2)))return -1;
            String name=row.group(3);
            int start=++i;
            while(i<footer&&(lines[i].startsWith("    ")||lines[i].isEmpty()))i++;
            int d=unique(lines,start,i,"    mDisplayId=");
            int owner=unique(lines,start,i,"    mOwnerUid=");
            if(d<0||owner<0||!lines[d].matches("    mDisplayId=0(?: stackId=-?[0-9]+)? mSession=.+ mClient=.+"))return -1;
            boolean navRow="NavigationBar0".equals(name),hostRow=HOST.equals(name);
            if(!navRow&&!hostRow)continue; // positive named-row evidence only; never proof of absence
            int attrs=unique(lines,start,i,"    mAttrs=");
            int surface=unique(lines,start,i,"    mHasSurface=");
            int screen=unique(lines,start,i,"    isOnScreen=");
            int visible=unique(lines,start,i,"    isVisible=");
            if(attrs<0||surface<0||screen<0||visible<0||!lines[surface].startsWith("    mHasSurface=true isReadyForDisplay()=true ")
                    ||!"    isOnScreen=true".equals(lines[screen])||!"    isVisible=true".equals(lines[visible]))return -1;
            String pkg=navRow?"com.android.systemui":PKG;
            Matcher uid=Pattern.compile("    mOwnerUid=([0-9]{1,9}) mShowToOwnerOnly="+BOOL+
                    " package="+Pattern.quote(pkg)+" appop=.{1,128}").matcher(lines[owner]);
            if(!uid.matches())return -1;
            int value=Integer.parseInt(uid.group(1));
            if(navRow){
                if(nav!=-1||value<10000||value==hostUid||!lines[attrs].contains(" ty=NAVIGATION_BAR "))return -1;
                nav=value;
            }else if(++host!=1||value!=hostUid||!lines[attrs].contains(" ty=BASE_APPLICATION "))return -1;
        }
        for(int i=footer+1;i<lines.length-2;i++)if(lines[i].trim().startsWith("Window #"))return -1;
        return host==1?nav:-1;
    }

    static String input(String raw,int hostUid,int navUid,int width,int height,
                        int x,int top,int bottom,int[] registryBounds){
        if(navUid<10000||hostUid<10000||hostUid==navUid||width<=0||height<=0||width>4096||height>4096
                ||x<0||x>=width||top<0||top>bottom||bottom>=height||registryBounds==null||registryBounds.length!=4)return UNKNOWN;
        String[] lines=complete(raw,INPUT_HEADER);
        if(lines==null)return UNKNOWN;
        int dispatcher=unique(lines,1,lines.length-2,"Input Dispatcher State:");
        if(dispatcher<1)return UNKNOWN;
        int display=unique(lines,dispatcher+1,lines.length-2,"  Display:");
        int focus=unique(lines,dispatcher+1,lines.length-2,"  FocusedWindows:");
        int enabled=unique(lines,dispatcher+1,lines.length-2,"  DispatchEnabled:");
        int frozen=unique(lines,dispatcher+1,lines.length-2,"  DispatchFrozen:");
        int active=unique(lines,dispatcher+1,lines.length-2,"  FocusedDisplayId:");
        if(focus<0||display<=focus||enabled<0||frozen<0||active<0||!"  Display: 0".equals(lines[display])
                ||!"  DispatchEnabled: true".equals(lines[enabled])||!"  DispatchFrozen: false".equals(lines[frozen])
                ||!"  FocusedDisplayId: 0".equals(lines[active])||!"  FocusedWindows:".equals(lines[focus])
                ||!("    displayId=0, name='"+HOST+"'").equals(lines[focus+1])||lines[focus+2].startsWith("    ")
                ||!"    Windows:".equals(lines[display+1]))return UNKNOWN;
        int count=0,host=0,nav=0;
        String observation=UNKNOWN;
        int i=display+2;
        for(;i<lines.length-2&&lines[i].startsWith("      ");i++){
            Matcher m=INPUT.matcher(lines[i]);
            if(!m.matches()||!Integer.toString(count++).equals(m.group(1))||count>128)return UNKNOWN;
            String name=m.group(2);
            if(!HOST.equals(name)&&!"NavigationBar0".equals(name))continue;
            boolean isHost=HOST.equals(name);
            if(!"false".equals(m.group(3))||!"true".equals(m.group(5))||
                    !Boolean.toString(isHost).equals(m.group(4))
                    ||!(isHost?"00000001":"000007e3").equals(m.group(6))
                    ||!Integer.toString(isHost?hostUid:navUid).equals(m.group(12)))return UNKNOWN;
            int left=Integer.parseInt(m.group(7)),y1=Integer.parseInt(m.group(8));
            int x2=Integer.parseInt(m.group(9)),y2=Integer.parseInt(m.group(10));
            if(left>=x2||y1>=y2||left<0||y1<0||x2>width||y2>height)return UNKNOWN;
            if(isHost){if(++host!=1)return UNKNOWN;continue;}
            if(++nav!=1)return UNKNOWN;
            boolean equal=left==registryBounds[0]&&y1==registryBounds[1]&&x2==registryBounds[2]&&y2==registryBounds[3];
            String region=m.group(11);
            Matcher r=RECT.matcher(region);
            boolean intersects=false;
            int end=0,rects=0;
            for(;r.find();end=r.end()){
                if(++rects>128||r.start()!=end+(end==0?0:1)||(end!=0&&region.charAt(end)!='|'))return UNKNOWN;
                int l=Integer.parseInt(r.group(1)),t=Integer.parseInt(r.group(2));
                int right=Integer.parseInt(r.group(3)),b=Integer.parseInt(r.group(4));
                if(l>=right||t>=b||l<0||t<0||right>width||b>height)return UNKNOWN;
                intersects |= l<=x&&x<right&&t<=bottom&&top<b;
            }
            if(rects==0||end!=region.length())return UNKNOWN;
            observation="inputNavFrameEqualsRegistry="+equal+" inputNavSwipeIntersection="+(intersects?"YES":"NO");
        }
        if(count==0||i>=lines.length-2||!lines[i].matches("  (?:Monitors: <none>|Global monitors in display [0-9]+:|Gesture monitors in display [0-9]+:)"))return UNKNOWN;
        // Not an input-channel token or registry ID: the caller cannot bind these rows to
        // the observed external accessibility window, even in an unchanged bracket.
        return host==1&&nav==1?observation:UNKNOWN;
    }
}
