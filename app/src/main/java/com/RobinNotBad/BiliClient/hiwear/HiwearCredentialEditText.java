package com.RobinNotBad.BiliClient.hiwear;

import android.content.Context;
import android.os.Bundle;
import android.util.AttributeSet;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.view.accessibility.AccessibilityNodeInfo;
import androidx.appcompat.widget.AppCompatEditText;

/** The three HiWear credential fields use ordinary EditText behavior. An optional
 * one-shot page-local initial callback is released by actual edit activation, not
 * by a framework focus assignment when the anonymous page is laid out or enabled. */
public final class HiwearCredentialEditText extends AppCompatEditText {
    private Runnable initialEditRequest;
    private final InitialTap initialTap=new InitialTap();

    public HiwearCredentialEditText(Context context){super(context);}
    public HiwearCredentialEditText(Context context,AttributeSet attrs){super(context,attrs);}
    public HiwearCredentialEditText(Context context,AttributeSet attrs,int style){super(context,attrs,style);}

    void setInitialEditRequest(Runnable request){initialEditRequest=request;initialTap.cancel();}
    void activateFromActualKeyFocus(){explicitEdit();}
    private void explicitEdit(){
        Runnable request=initialEditRequest;
        if(request!=null&&isEnabled()&&isShown()&&isAttachedToWindow()){initialEditRequest=null;request.run();}
    }

    // BEGIN HIWEAR EDIT ACTIVATION (host-tested exact state + distance)
    static final class InitialTap {
        private boolean down,candidate;
        private float x,y;
        void begin(float startX,float startY,int pointers){down=pointers==1;candidate=down;x=startX;y=startY;}
        void observe(float nowX,float nowY,int pointers,int slop){
            if(!down||pointers!=1||!stayedWithinTap(nowX,nowY,x,y,slop))candidate=false;
        }
        boolean finish(float nowX,float nowY,int pointers,int slop,int width,int height){
            observe(nowX,nowY,pointers,slop);
            boolean valid=down&&candidate&&nowX>=0&&nowX<width&&nowY>=0&&nowY<height;
            cancel();return valid;
        }
        boolean mayLongPress(){return down&&candidate;}
        void cancel(){down=false;candidate=false;}
    }
    static boolean stayedWithinTap(float x,float y,float startX,float startY,int slop){
        if(slop<0||Float.isNaN(x)||Float.isNaN(y)||Float.isNaN(startX)||Float.isNaN(startY))return false;
        float dx=x-startX,dy=y-startY;return (double)dx*dx+(double)dy*dy<=(double)slop*slop;
    }
    // END HIWEAR EDIT ACTIVATION

    @Override public boolean onTouchEvent(MotionEvent event){
        if(initialEditRequest!=null){
            int action=event.getActionMasked(),slop=ViewConfiguration.get(getContext()).getScaledTouchSlop();
            if(action==MotionEvent.ACTION_DOWN)
                initialTap.begin(event.getX(),event.getY(),event.getPointerCount());
            else if(action==MotionEvent.ACTION_MOVE||action==MotionEvent.ACTION_UP){
                for(int i=0;i<event.getHistorySize();i++)
                    initialTap.observe(event.getHistoricalX(i),event.getHistoricalY(i),event.getPointerCount(),slop);
                if(action==MotionEvent.ACTION_UP){
                    if(initialTap.finish(event.getX(),event.getY(),event.getPointerCount(),slop,getWidth(),getHeight()))explicitEdit();
                }else initialTap.observe(event.getX(),event.getY(),event.getPointerCount(),slop);
            }else initialTap.cancel();
        }
        // Ordinary framework handling: do not intercept/capture scroll, and do not
        // let a programmatically invoked performClick release the initial policy.
        return super.onTouchEvent(event);
    }

    @Override public boolean performLongClick(){
        if(initialEditRequest!=null&&initialTap.mayLongPress())explicitEdit();
        return super.performLongClick();
    }
    @Override public boolean performAccessibilityAction(int action,Bundle arguments){
        // Input focus and activation are deliberate edit requests; TalkBack's
        // accessibility-focus exploration alone must not change the initial policy.
        if(action==AccessibilityNodeInfo.ACTION_FOCUS||action==AccessibilityNodeInfo.ACTION_CLICK||
                action==AccessibilityNodeInfo.ACTION_LONG_CLICK||action==AccessibilityNodeInfo.ACTION_SET_SELECTION||
                (android.os.Build.VERSION.SDK_INT>=21&&action==AccessibilityNodeInfo.ACTION_SET_TEXT))explicitEdit();
        return super.performAccessibilityAction(action,arguments);
    }
    @Override public boolean onKeyDown(int code,KeyEvent event){
        if(event.isPrintingKey()||code==KeyEvent.KEYCODE_ENTER||code==KeyEvent.KEYCODE_DPAD_CENTER||
                code==KeyEvent.KEYCODE_DEL||code==KeyEvent.KEYCODE_FORWARD_DEL)explicitEdit();
        return super.onKeyDown(code,event);
    }
}
