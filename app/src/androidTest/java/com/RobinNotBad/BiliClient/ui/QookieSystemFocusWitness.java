package com.RobinNotBad.BiliClient.ui;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.UiAutomation;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.List;

/** Fixed-category observation within the existing bounded API19 failure sample.
 * The framework package UID is registry metadata, NOT the active window's owner
 * UID. API19 accessibility does not expose the latter: it remains UNKNOWN.
 * No text, foreign identifier, node, or screenshot is ever returned or logged. */
final class QookieSystemFocusWitness {
    private static final String UNKNOWN = "UNKNOWN";
    private static final String PROCESS = "android.process.acore";
    final String dialog, frameworkPackageUid;
    private QookieSystemFocusWitness(String dialog, String uid) {
        this.dialog=dialog;frameworkPackageUid=uid;
    }
    static QookieSystemFocusWitness unknown(){return new QookieSystemFocusWitness(UNKNOWN,UNKNOWN);}
    String receipt(){return " frameworkDialog="+dialog+" frameworkPackageUid="+frameworkPackageUid
            +" actualWindowOwnerUid=UNKNOWN";}

    interface Budget {boolean allowed();}
    private static boolean root(AccessibilityNodeInfo n,int id,Rect box,Budget budget){
        if(n==null||id<0||id==Integer.MAX_VALUE||!budget.allowed()||!n.refresh()||!budget.allowed()||n.getWindowId()!=id
                ||!n.isVisibleToUser()||!"android".contentEquals(String.valueOf(n.getPackageName()))
                ||!"android.widget.FrameLayout".contentEquals(String.valueOf(n.getClassName())))return false;
        Rect now=new Rect();n.getBoundsInScreen(now);
        return !now.isEmpty()&&box.equals(now);
    }
    private static String expected(String key,boolean process){
        Resources r=Resources.getSystem();
        int id=r.getIdentifier(key,"string","android");
        if(id<=0||!"android".equals(r.getResourcePackageName(id))
                ||!"string".equals(r.getResourceTypeName(id))||!key.equals(r.getResourceEntryName(id)))return null;
        String value=process?r.getString(id,PROCESS):r.getString(id);
        return value.isEmpty()||(process&&(!value.contains(PROCESS)||value.equals(PROCESS)))?null:value;
    }
    // The lookup is only called on a verified framework root and with an exact
    // current-locale framework string. Never emit the matched or rejected text.
    private static boolean unique(AccessibilityNodeInfo root,String expected,String resource,boolean button,Rect rootBox,Budget budget){
        if(!budget.allowed())return false;
        List<AccessibilityNodeInfo> found=root.findAccessibilityNodeInfosByText(expected);
        if(found==null)return false;
        try{
            if(!budget.allowed()||found.size()!=1)return false;
            AccessibilityNodeInfo n=found.get(0);
            if(n==null||!budget.allowed()||!n.refresh()||!budget.allowed()||n.getWindowId()!=root.getWindowId()||!n.isVisibleToUser()
                    ||!"android".equals(String.valueOf(n.getPackageName()))
                    ||!resource.equals(n.getViewIdResourceName())
                    ||!expected.equals(String.valueOf(n.getText()))
                    ||!(button?"android.widget.Button":"android.widget.TextView").equals(String.valueOf(n.getClassName()))
                    ||(button&&(!n.isEnabled()||!n.isClickable())))return false;
            Rect box=new Rect();n.getBoundsInScreen(box);
            return !box.isEmpty()&&rootBox.contains(box);
        }finally{for(AccessibilityNodeInfo n:found)if(n!=null)n.recycle();}
    }
    private static boolean absent(AccessibilityNodeInfo root,String value,Budget budget){
        if(!budget.allowed())return false;
        List<AccessibilityNodeInfo> found=root.findAccessibilityNodeInfosByText(value);
        if(found==null)return false;
        try{return budget.allowed()&&found.isEmpty();}
        finally{for(AccessibilityNodeInfo n:found)if(n!=null)n.recycle();}
    }
    private static boolean match(AccessibilityNodeInfo n,String crash,String close,String anr,String wait,String report,Rect box,Budget budget){
        return unique(n,crash,"android:id/message",false,box,budget)
                &&unique(n,close,"android:id/button1",true,box,budget)
                &&absent(n,anr,budget)&&absent(n,wait,budget)&&absent(n,report,budget);
    }
    static QookieSystemFocusWitness observe(UiAutomation ui,Context context,AccessibilityNodeInfo first,Budget budget){
        // Runs inside QookieFocusDiagnostics' existing 750ms worker, only after
        // the original focus failure. No other deadline or service flag change.
        try{
            if(first==null||!budget.allowed())return unknown();
            int id=first.getWindowId();Rect box=new Rect();first.getBoundsInScreen(box);
            if(!root(first,id,box,budget)||!budget.allowed())return unknown();
            AccessibilityServiceInfo info=ui.getServiceInfo();
            if(!budget.allowed()||info==null||(info.flags&AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS)==0)return unknown();
            String crash=expected("aerr_process",true),close=expected("force_close",false),
                    anr=expected("anr_process",true),wait=expected("wait",false),report=expected("report",false);
            if(crash==null||close==null||anr==null||wait==null||report==null
                    ||crash.equals(anr)||close.equals(wait)||close.equals(report)
                    ||!match(first,crash,close,anr,wait,report,box,budget)||!budget.allowed())return unknown();
            AccessibilityNodeInfo again=ui.getRootInActiveWindow();
            if(again==null)return unknown();
            try{
                if(!budget.allowed()||!first.equals(again)||!root(again,id,box,budget)
                        ||!match(again,crash,close,anr,wait,report,box,budget))return unknown();
            }finally{again.recycle();}
            String uid=UNKNOWN;
            try{
                if(!budget.allowed())return unknown();
                PackageManager pm=context.getPackageManager();
                if(!budget.allowed()||pm==null)return unknown();
                ApplicationInfo app=pm.getApplicationInfo("android",0);
                if(!budget.allowed())return unknown();
                if(app!=null&&"android".equals(app.packageName)&&app.uid==1000
                        &&(app.flags&ApplicationInfo.FLAG_SYSTEM)!=0
                        &&(app.flags&ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)==0)uid="SYSTEM_1000";
            }catch(Exception unavailable){/* Metadata unavailable, not a window-owner proof. */}
            return budget.allowed()?new QookieSystemFocusWitness("ACORE_CRASH_NODES",uid):unknown();
        }catch(RuntimeException unavailable){return unknown();}
    }
}
