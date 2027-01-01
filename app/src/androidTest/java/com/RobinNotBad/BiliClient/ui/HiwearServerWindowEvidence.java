package com.RobinNotBad.BiliClient.ui;

import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Narrow API30 dump-format observations; never a device verdict or pixel proof.
 * Pinned public AOSP android-11.0.0_r1:
 * AccessibilityManagerService.dump, AccessibilityWindowManager.dumpLocked,
 * AccessibilityWindowInfo.toString; WindowManagerService.dumpWindowsLocked,
 * RootWindowContainer.dumpWindowsNoHeader, WindowState.dump/toString;
 * android-11.0.0_r1 external/skia SkRegion::toString and graphics Rect.toString.
 * A different or incomplete format is unknown, not evidence of absence.
 */
final class HiwearServerWindowEvidence {
    static final int MAX_BYTES=131072;
    private static final String UNKNOWN="unknown";
    private static final String PKG="com.RobinNotBad.BiliClient.re.test";
    private static final String NOTICE=PKG+"/com.RobinNotBad.BiliClient.activity.announcement.HiwearAnnouncementActivity";
    private static final String ACCOUNT=PKG+"/com.RobinNotBad.BiliClient.hiwear.HiwearAccountActivity";
    private static final String ACCOUNT_CLASS="com.RobinNotBad.BiliClient.hiwear.HiwearAccountActivity";
    private static final String A11Y_HEADER="ACCESSIBILITY MANAGER (dumpsys accessibility)";
    private static final String WM_HEADER="WINDOW MANAGER WINDOWS (dumpsys window windows)";
    private static final Pattern WINDOW=Pattern.compile("  Window #([0-9]{1,3}) Window\\{([0-9a-f]{1,8}) u([0-9]{1,3}) ([^}]{1,512})\\}:");

    private static String[] complete(String raw,String header){
        if(raw==null||raw.length()>MAX_BYTES||!raw.endsWith("\n")||raw.indexOf('\r')>=0||raw.indexOf('\0')>=0
                ||raw.contains("DUMP TIMEOUT")||raw.contains("Permission Denial")||raw.contains("*** SERVICE")
                ||raw.contains("Error dumping service"))return null;
        String[] lines=raw.split("\n",-1);
        if(lines.length>8192||!header.equals(lines[0]))return null;
        for(int i=1;i<lines.length;i++)if(lines[i].length()>4096||header.equals(lines[i]))return null;
        return lines;
    }

    // The AMS window list is the final part of its dump. Require its exact
    // single-display grammar, order, IDs, layers, focus and full-screen bounds.
    // Opaque titles and regions are never echoed or used as window identities.
    static String accessibility(String raw,int current,int old,int width,int height){
        if(current<0||old<0||current==old||width<=0||width>2048||height<=0||height>2048)return UNKNOWN;
        String[] lines=complete(raw,A11Y_HEADER);
        if(lines==null)return UNKNOWN;
        int display=-1,users=0;
        for(int i=1;i<lines.length;i++){
            if(lines[i].startsWith("currentUserId=")){
                if(!"currentUserId=0".equals(lines[i]))return UNKNOWN;
                users++;
            }
            if(lines[i].startsWith("Display[")){
                if(display!=-1||!"Display[0] : ".equals(lines[i]))return UNKNOWN;
                display=i;
            }
            if(display<0&&lines[i].startsWith("Window["))return UNKNOWN;
        }
        if(users!=1||display<0)return UNKNOWN;
        int end=lines.length;
        while(end>display+1&&lines[end-1].isEmpty())end--;
        int count=end-display-1;
        if(count!=1&&count!=2)return UNKNOWN;
        String bounds=Pattern.quote("Rect(0, 0 - "+width+", "+height+")");
        String fields="Window\\[AccessibilityWindowInfo\\[title=([^,]{0,512}), displayId=0, id=([0-9]{1,10}), "+
                "type=TYPE_APPLICATION, layer=([01]), region=(.{1,3072}?), bounds="+bounds+
                ", focused=(true|false), active=(true|false), pictureInPicture=false, hasParent=false, "+
                "isAnchored=false, hasChildren=(?:true|false)\\]\\]";
        Pattern pattern=Pattern.compile(fields);
        for(int i=display+1;i<end;i++){
            String line=lines[i];
            boolean upper=count==2&&i==display+1;
            if(upper){
                if(!line.endsWith(","))return UNKNOWN;
                line=line.substring(0,line.length()-1);
            }
            Matcher m=pattern.matcher(line);
            if(!m.matches()||!region(m.group(4),width,height)
                    ||!Integer.toString(upper?old:current).equals(m.group(2))
                    ||!(upper?"1":"0").equals(m.group(3))
                    ||!Boolean.toString(!upper).equals(m.group(5))||!Boolean.toString(!upper).equals(m.group(6)))return UNKNOWN;
        }
        return count==1?"old-not-listed":"old-listed";
    }

    private static boolean region(String value,int width,int height){
        if(!value.startsWith("SkRegion(")||!value.endsWith(")"))return false;
        String body=value.substring(9,value.length()-1);
        String number="(0|[1-9][0-9]{0,3})";
        Matcher part=Pattern.compile("\\("+number+","+number+","+number+","+number+"\\)").matcher(body);
        int end=0,count=0,minX=width,minY=height,maxX=0,maxY=0;
        Set<String> rects=new HashSet<>();
        while(part.find()){
            if(part.start()!=end||++count>512||!rects.add(part.group()))return false;
            int x1=Integer.parseInt(part.group(1)),y1=Integer.parseInt(part.group(2));
            int x2=Integer.parseInt(part.group(3)),y2=Integer.parseInt(part.group(4));
            if(x1>=x2||y1>=y2||x2>width||y2>height)return false;
            minX=Math.min(minX,x1);minY=Math.min(minY,y1);maxX=Math.max(maxX,x2);maxY=Math.max(maxY,y2);
            end=part.end();
        }
        return count>0&&end==body.length()&&minX==0&&minY==0&&maxX==width&&maxY==height;
    }

    private static int unique(String[] lines,int start,int end,String prefix){
        int result=-1;
        for(int i=start;i<end;i++)if(lines[i].startsWith(prefix)){
            if(result!=-1)return -2;
            result=i;
        }
        return result;
    }
    private static boolean validTarget(String[] lines,int start,int end,String title,String component){
        int display=unique(lines,start,end,"    mDisplayId=");
        int owner=unique(lines,start,end,"    mOwnerUid=");
        int activity=unique(lines,start,end,"    mActivityRecord=");
        return display>=0&&owner>=0&&activity>=0
                &&lines[display].matches("    mDisplayId=0(?: rootTaskId=[0-9]+)? mSession=.+ mClient=.+")
                &&lines[owner].matches("    mOwnerUid=[0-9]+ showForAllUsers=(?:true|false) package="+
                    Pattern.quote(PKG)+" appop=.{1,128}")
                &&lines[activity].startsWith("    mActivityRecord=ActivityRecord{")
                &&lines[activity].contains(" u0 "+component+" ")
                &&(title.equals(component)||title.equals(component+" EXITING"));
    }
    private static String visibility(String[] lines,int start,int end){
        int surface=unique(lines,start,end,"    mHasSurface=");
        int screen=unique(lines,start,end,"    isOnScreen=");
        int visible=unique(lines,start,end,"    isVisible=");
        if(surface<0||screen<0||visible<0)return UNKNOWN;
        Matcher m=Pattern.compile("    mHasSurface=(true|false) isReadyForDisplay\\(\\)=(?:true|false) "+
                "mWindowRemovalAllowed=(?:true|false)").matcher(lines[surface]);
        if(!m.matches()||!lines[screen].matches("    isOnScreen=(?:true|false)")
                ||!lines[visible].matches("    isVisible=(?:true|false)"))return UNKNOWN;
        boolean a="true".equals(m.group(1)),b=lines[screen].endsWith("=true"),c=lines[visible].endsWith("=true");
        if(a&&b&&c)return "visible";
        if(!a&&!b&&!c)return "nonvisible";
        return "mixed";
    }

    // WMS's primary Window # list, not its pending-remove references or
    // compositor state. Require the known final fields before claiming absence.
    static String windows(String raw){
        String[] lines=complete(raw,WM_HEADER);
        if(lines==null)return UNKNOWN;
        int global=unique(lines,1,lines.length,"  mGlobalConfiguration=");
        int dpad=unique(lines,1,lines.length,"  mHasPermanentDpad=");
        int boot=unique(lines,1,lines.length,"  mSystemBooted=");
        int animations=unique(lines,1,lines.length,"  Animation settings:");
        if(global<2||dpad<=global||boot<=dpad||animations<=boot||
                !lines[global].matches("  mGlobalConfiguration=\\{.+\\}")||
                !lines[dpad].matches("  mHasPermanentDpad=(?:true|false)")||
                !"  mSystemBooted=true mDisplayEnabled=true".equals(lines[boot])||
                !lines[animations].matches("  Animation settings: disabled=(?:true|false) window=[0-9]+(?:\\.[0-9]+)? transition=[0-9]+(?:\\.[0-9]+)? animator=[0-9]+(?:\\.[0-9]+)?"))return UNKNOWN;
        // The primary Window # list precedes mGlobalConfiguration in the
        // pinned WMS dump. A row after that boundary is contradictory framing,
        // including a complete appended account window: never attest absence.
        for(int j=global+1;j<lines.length;j++)
            if(lines[j].trim().startsWith("Window #"))return UNKNOWN;
        int i=1,count=0,notice=0,old=0;
        String oldState=UNKNOWN;
        Set<String> handles=new HashSet<>();
        while(i<global&&lines[i].startsWith("  Window #")){
            Matcher header=WINDOW.matcher(lines[i]);
            if(!header.matches()||!Integer.toString(count++).equals(header.group(1))||count>128
                    ||!"0".equals(header.group(3))||!handles.add(header.group(2)))return UNKNOWN;
            String title=header.group(4);
            int start=++i;
            while(i<global&&(lines[i].startsWith("    ")||lines[i].isEmpty()))i++;
            if(i==start)return UNKNOWN;
            int display=unique(lines,start,i,"    mDisplayId=");
            int owner=unique(lines,start,i,"    mOwnerUid=");
            if(display<0||owner<0||
                    !lines[display].matches("    mDisplayId=[0-9]+(?: rootTaskId=[0-9]+)? mSession=.+ mClient=.+")||
                    !lines[owner].matches("    mOwnerUid=[0-9]+ showForAllUsers=(?:true|false) package=[^ ]{1,160} appop=.{1,128}")||
                    UNKNOWN.equals(visibility(lines,start,i)))return UNKNOWN;
            boolean isNotice=title.equals(NOTICE)||title.equals(NOTICE+" EXITING");
            boolean isOld=title.equals(ACCOUNT)||title.equals(ACCOUNT+" EXITING");
            if(isNotice||isOld){
                if(!validTarget(lines,start,i,title,isNotice?NOTICE:ACCOUNT))return UNKNOWN;
                String state=visibility(lines,start,i);
                if(isNotice){
                    if(++notice!=1||!"visible".equals(state)||!NOTICE.equals(title))return UNKNOWN;
                }else{
                    if(++old!=1||UNKNOWN.equals(state))return UNKNOWN;
                    oldState=state;
                }
            }else{
                // An alias/title or incomplete ownership proof is not absence.
                if(title.contains(ACCOUNT_CLASS)||title.contains(NOTICE)||
                        lines[owner].contains(" package="+PKG+" "))return UNKNOWN;
                for(int j=start;j<i;j++)if(lines[j].contains(ACCOUNT_CLASS)||lines[j].contains(NOTICE))return UNKNOWN;
            }
        }
        if(count==0||notice!=1)return UNKNOWN;
        // Auxiliary WMS lists may contain pending removals; the source's
        // enumerated section headers are not primary window rows. Unknown
        // framing or any notice/account reference here prevents attribution.
        boolean auxiliary=false;
        for(;i<global;i++){
            String line=lines[i];
            if(line.contains(ACCOUNT_CLASS)||line.contains(NOTICE)||line.startsWith("  Window #"))return UNKNOWN;
            if(line.isEmpty())continue;
            if(line.equals("  Hiding System Alert Windows:")||line.equals("  Remove pending for:")||
                    line.equals("  Windows force removing:")||line.equals("  Windows waiting to destroy their surface:")||
                    line.equals("  Windows waiting to resize:")||line.equals("  Clients waiting for these windows to be drawn:")){
                auxiliary=true;continue;
            }
            if(!auxiliary||!line.startsWith("    ")&&!line.matches("  (?:#|Remove #|Removing #|Destroy #|Resizing #|Waiting #|WindowContainer ).+"))return UNKNOWN;
        }
        return old==0?"primary-old-not-listed":"primary-old-"+oldState;
    }
}
