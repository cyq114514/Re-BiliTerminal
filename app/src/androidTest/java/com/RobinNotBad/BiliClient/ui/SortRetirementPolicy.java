package com.RobinNotBad.BiliClient.ui;

/** Pure, test-only policy for the exact Android 10 standard-phone observer case.
 * A stale registry entry is never a passing retirement witness. */
final class SortRetirementPolicy {
    private SortRetirementPolicy() {}
    static boolean defined(int id) { return id >= 0 && id < Integer.MAX_VALUE; }
    static boolean standard29(int sdk,int width,int height,int density) {
        return sdk==29 && width==1080 && height==1920 && density==420;
    }

    static final class Navigation {
        final int sdk,width,height,density,id,type,layer,left,top,right,bottom,rootId;
        final boolean active,focused,accessibilityFocused,rootSystemUi,rootFreshVisible,rootInside;
        Navigation(int sdk,int width,int height,int density,int id,int type,int layer,int left,int top,int right,int bottom,
                   boolean active,boolean focused,boolean accessibilityFocused,
                   int rootId,boolean rootSystemUi,boolean rootFreshVisible,boolean rootInside) {
            this.sdk=sdk;this.width=width;this.height=height;this.density=density;this.id=id;this.type=type;this.layer=layer;
            this.left=left;this.top=top;this.right=right;this.bottom=bottom;this.active=active;this.focused=focused;
            this.accessibilityFocused=accessibilityFocused;this.rootId=rootId;this.rootSystemUi=rootSystemUi;
            this.rootFreshVisible=rootFreshVisible;this.rootInside=rootInside;
        }
        boolean known() {
            // The actual AVD uses a 48dp passive system navigation strip at its physical density.
            return standard29(sdk,width,height,density) && defined(id) && defined(layer) && rootId==id && type==3
                    && !active && !focused && !accessibilityFocused && rootSystemUi && rootFreshVisible && rootInside
                    && left==0 && right==width && bottom==height && top==height-Math.round(48*density/160f);
        }
        boolean same(Navigation other) {
            // Its absolute layer can increase by one when the known old app entry is stale.
            return other!=null&&known()&&other.known()&&id==other.id&&type==other.type&&width==other.width
                    &&height==other.height&&density==other.density&&left==other.left&&top==other.top
                    &&right==other.right&&bottom==other.bottom;
        }
        String receipt() {
            return "navId="+id+" navType="+type+" navLayer="+layer+" navBounds="+left+","+top+","+right+","+bottom
                    +" navPassive="+(!active&&!focused&&!accessibilityFocused)+" navExactSystemRoot="+(rootId==id&&rootSystemUi&&rootFreshVisible&&rootInside);
        }
    }

    static boolean knownBefore(Navigation nav,int ownerId,int ownerLayer,int count,boolean exactOwner) {
        return nav!=null&&nav.known()&&defined(ownerId)&&defined(ownerLayer)&&ownerId!=nav.id&&nav.layer>ownerLayer
                &&count==2&&exactOwner;
    }

    static boolean stale29(Navigation before,Navigation now,int oldId,int hostId,int oldLayer,int hostLayer,int count,
                           boolean exactLocalOwner,boolean exactVisibleRoot,boolean oldInactiveUnfocused,
                           boolean oldRootAbsent,boolean matchingFullBounds) {
        return before!=null&&before.same(now)&&defined(oldId)&&defined(hostId)&&oldId!=hostId
                &&now.id!=hostId&&now.id!=oldId&&count==3&&exactLocalOwner&&exactVisibleRoot
                &&oldInactiveUnfocused&&oldRootAbsent&&matchingFullBounds&&defined(oldLayer)&&defined(hostLayer)
                &&oldLayer>hostLayer&&now.layer>oldLayer;
    }

    static boolean sameAuthorizedHost(Object activity,Object decor,Object token,int windowId,
                                      Object currentActivity,Object currentDecor,Object currentToken,int currentWindowId) {
        return activity!=null&&decor!=null&&token!=null&&defined(windowId)&&windowId==currentWindowId
                &&activity==currentActivity&&decor==currentDecor&&token==currentToken;
    }

    /** A positive replacement is terminal; unknown/null observations may only keep waiting. */
    static boolean observedReplacement(Object activity,Object decor,Object token,int windowId,
                                       Object seenActivity,Object seenDecor,Object seenToken,int seenWindowId) {
        if(activity==null||decor==null||token==null||!defined(windowId))return true;
        return seenActivity!=null&&seenActivity!=activity || seenDecor!=null&&seenDecor!=decor
                || seenToken!=null&&seenToken!=token || defined(seenWindowId)&&seenWindowId!=windowId;
    }

    static boolean recovered29(Navigation before,Navigation now,int oldId,int hostId,int hostLayer,int count,
                               boolean exactLocalOwner,boolean exactVisibleRoot,boolean oldPresent,boolean matchingFullBounds) {
        return before!=null&&before.same(now)&&defined(oldId)&&defined(hostId)&&oldId!=hostId
                &&now.id!=oldId&&now.id!=hostId&&defined(hostLayer)&&now.layer>hostLayer&&count==2&&exactLocalOwner
                &&exactVisibleRoot&&!oldPresent&&matchingFullBounds;
    }

    static boolean canRefresh(String previous,String now,boolean alreadyRefreshed,long time,long deadline) {
        return !alreadyRefreshed&&now!=null&&now.equals(previous)&&time<deadline;
    }
}
