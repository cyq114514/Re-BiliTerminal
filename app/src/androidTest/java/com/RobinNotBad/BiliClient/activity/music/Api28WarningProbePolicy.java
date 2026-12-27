package com.RobinNotBad.BiliClient.activity.music;

/** Pure test-only gate. A native-linker dialog, title alone, unknown or foreign window never permits a click. */
final class Api28WarningProbePolicy {
    static final String TARGET="com.RobinNotBad.BiliClient.re.test";
    static final String MESSAGE="Detected problems with API compatibility\n(visit g.co/dev/appcompat for more info)";
    static boolean defined(int id){return id>=0&&id<Integer.MAX_VALUE;}
    static boolean scope(int sdk,String pkg,boolean debug,String hardware,boolean round){
        return sdk==28&&round&&debug&&TARGET.equals(pkg)&&("goldfish".equals(hardware)||"ranchu".equals(hardware));
    }
    static boolean geometry(int w,int h,int physical,int metrics,int config,int expected){
        return w==240&&h==240&&physical==160&&(expected==160||expected==288)&&metrics==expected&&config==expected;
    }
    static boolean exactMessage(CharSequence text){return MESSAGE.contentEquals(text==null?"":text);}
    static boolean exactLabel(CharSequence text,CharSequence expected){
        return text!=null&&expected!=null&&expected.length()>0&&expected.toString().contentEquals(text);
    }
    static boolean exactOk(CharSequence text,String expected){
        return text!=null&&expected!=null&&!expected.isEmpty()&&expected.equalsIgnoreCase(text.toString());
    }
    static boolean registry(int owner,int root,int actual,int type,int active,int focused,int matches,
                            int ownerMatches,int windowCount,boolean ownerExact,boolean knownWindows,
                            boolean freshOwnRoot,boolean visibleBounds){
        return defined(owner)&&defined(root)&&root==actual&&type==1&&active==1&&focused==1&&matches==1
                &&ownerMatches==1&&windowCount==(owner==root?1:2)&&ownerExact
                &&knownWindows&&freshOwnRoot&&visibleBounds;
    }
    static boolean sameObservedModal(int previous,int actual,boolean foreign){
        return !foreign&&defined(actual)&&(previous==-1||previous==actual);
    }
    static boolean modalResolved(int observed,int clicked,boolean attempted){
        return observed==-1?clicked==-1&&!attempted:defined(observed)&&attempted&&clicked==observed;
    }
    static boolean warning(int owner,int root,boolean probeFocus,boolean registry,
                           boolean title,boolean message,boolean button,boolean sameOwner,boolean attempted,long time,long until){
        return defined(owner)&&defined(root)&&owner!=root&&!probeFocus&&registry&&title&&message&&button&&sameOwner
                &&!attempted&&time<until;
    }
    static boolean settled(int owner,int root,boolean ownFocus,boolean registry,boolean marker,boolean oldDialogAbsent){
        return defined(owner)&&owner==root&&ownFocus&&registry&&marker&&oldDialogAbsent;
    }
    static boolean retired(int owner,int dialog,boolean destroyed,boolean detached,boolean idsKnown,boolean oldAbsent){
        return defined(owner)&&(dialog==-1||defined(dialog)&&dialog!=owner)&&destroyed&&detached&&idsKnown&&oldAbsent;
    }
    static boolean target(int beforePid,int nowPid,Object probe,Object subject,boolean retired,boolean profile,boolean priorPrefsSame){
        return beforePid>0&&beforePid==nowPid&&probe!=null&&subject!=null&&probe!=subject&&retired&&profile&&priorPrefsSame;
    }
}
