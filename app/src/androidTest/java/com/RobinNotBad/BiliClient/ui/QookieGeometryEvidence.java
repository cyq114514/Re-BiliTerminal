package com.RobinNotBad.BiliClient.ui;

import android.app.Activity;
import android.app.Instrumentation;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.text.Layout;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.content.Context;
import android.content.ComponentName;
import android.util.TypedValue;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.ContextThemeWrapper;
import android.view.MotionEvent;
import android.view.View;
import android.widget.ImageButton;
import android.widget.TextView;
import android.widget.SeekBar;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.player.QookieHudView;
import com.RobinNotBad.BiliClient.activity.player.PlayerActivity;
import com.RobinNotBad.BiliClient.ui.widget.WheelMenuView;
import com.RobinNotBad.BiliClient.util.StringUtil;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Actual Android rendering and coordinate dispatch; no authenticated media or network. */
final class QookieGeometryEvidence {
    private QookieGeometryEvidence() {}

    static void render(Instrumentation inst, Activity host) throws Exception {
        // Recreate the real production style against each configuration's own Resources.
        // setTo() on a theme from another Resources/AssetManager can leave unresolved
        // native textColorPrimary on Dalvik/ART. Do not substitute an arbitrary platform style.
        int hudTheme = host.getPackageManager().getActivityInfo(new ComponentName(host, PlayerActivity.class), 0)
                .getThemeResource();
        require(hudTheme != 0, "PlayerActivity manifest theme missing");
        for (int dpi : new int[]{160, 288}) {
            Configuration config = new Configuration(host.getResources().getConfiguration());
            config.densityDpi = dpi;
            Context configured = host.createConfigurationContext(config);
            ContextThemeWrapper hudContext = new ContextThemeWrapper(configured, hudTheme);
            // MenuActivity.onCreate explicitly applies this style when useWheel is true.
            ContextThemeWrapper menuContext = new ContextThemeWrapper(configured, R.style.Theme_BiliClient_Fullscreen);
            for (Context context : new Context[]{hudContext, menuContext}) {
                require(context.getResources().getDisplayMetrics().densityDpi == dpi, "density not applied");
                TypedValue color = new TypedValue();
                require(context.getTheme().resolveAttribute(android.R.attr.textColorPrimary, color, true)
                        && color.type != TypedValue.TYPE_ATTRIBUTE && color.type != TypedValue.TYPE_NULL,
                        "production textColorPrimary did not resolve at density " + dpi);
            }
            for (int width : new int[]{240, 320}) {
                String id = "qookie-" + width + "x240-" + dpi;
                // Every radius is attached to a real Activity window before capture.
                // On 240-wide APIs the 320-wide case is still a real measured View Canvas,
                // not claimed as an entirely visible physical screen.
                for (float orbit : new float[]{135f, 148f, 150f}) {
                    renderAttachedHud(inst, host, hudContext, id, width, dpi, orbit);
                }
                final Throwable[] failure = {null};
                inst.runOnMainSync(() -> {
                    try { renderWheels(inst, host, menuContext, id, width, dpi); }
                    catch (Throwable t) { failure[0] = t; }
                });
                if (failure[0] != null) throw new AssertionError(failure[0]);
            }
        }
    }

    private static void renderAttachedHud(Instrumentation inst, Activity host, Context context,
                                          String id, int width, int dpi, float orbit) throws Exception {
        final QookieHudView[] view = {null};
        CountDownLatch rendered = new CountDownLatch(1);
        final int[] preDrawCalls={0};
        inst.runOnMainSync(() -> {
            FrameLayout root = new FrameLayout(host);
            root.setBackgroundColor(0xff101010);
            QookieHudView hud = new QookieHudView(context);
            view[0] = hud;
            hud.setOrbitUnits(orbit);
            hud.setOnlineShown(true);
            hud.setProgressText("01:24:35/12:34:56");
            hud.setOnline("123456\n正在观看");
            hud.setProgress(30000, 60000);
            // No forced text scroll or manual child layout: the framework must run its
            // normal traversal and TextView.OnPreDrawListener on this actual host.
            root.addView(hud, new FrameLayout.LayoutParams(width, 240, Gravity.CENTER));
            host.setContentView(root);
            hud.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
                @Override public boolean onPreDraw() {
                    preDrawCalls[0]++;
                    if (hud.isAttachedToWindow() && hud.getWidth() == width && hud.getHeight() == 240
                            && host.hasWindowFocus()) {
                        hud.getViewTreeObserver().removeOnPreDrawListener(this);
                        rendered.countDown();
                    }
                    return true;
                }
            });
            hud.invalidate();
        });
        long end = SystemClock.uptimeMillis() + 9000;
        QookieFocusDiagnostics.Marker focusMarker=android.os.Build.VERSION.SDK_INT==19
                ?new QookieFocusDiagnostics.Marker(host,id,orbit):null;
        boolean warningAcknowledged = false;
        while (!rendered.await(100, TimeUnit.MILLISECONDS) && SystemClock.uptimeMillis() < end) {
            if (!warningAcknowledged && android.os.Build.VERSION.SDK_INT == 28 && Api28DebugWarning.acknowledge(inst))
                warningAcknowledged = true;
            inst.runOnMainSync(() -> view[0].invalidate());
        }
        if (rendered.getCount()!=0) {
            if(focusMarker!=null)focusMarker.failure(); // exact end of failed original wait, before diagnostics.
            String[] detail={""};
            inst.runOnMainSync(() -> {
                QookieHudView hud=view[0];
                View decor=host.getWindow().getDecorView();
                String lifecycle=host instanceof androidx.lifecycle.LifecycleOwner
                        ? ((androidx.lifecycle.LifecycleOwner)host).getLifecycle().getCurrentState().name() : "unavailable";
                detail[0]="preDrawCalls="+preDrawCalls[0]+" actual="+hud.getWidth()+"x"+hud.getHeight()
                        +" measured="+hud.getMeasuredWidth()+"x"+hud.getMeasuredHeight()+" attached="+hud.isAttachedToWindow()
                        +" shown="+hud.isShown()+" visibility="+hud.getVisibility()+" token="+(hud.getWindowToken()!=null)
                        +" parent="+(hud.getParent()==null?"none":hud.getParent().getClass().getSimpleName())
                        +" rootOwned="+(hud.getRootView()==decor.getRootView())+" decor="+decor.getWidth()+"x"+decor.getHeight()
                        +" hudFocus="+hud.hasWindowFocus()+" hostFocus="+host.hasWindowFocus()+" finishing="+host.isFinishing()
                        +" destroyed="+host.isDestroyed()+" lifecycle="+lifecycle;
            });
            QookieFocusDiagnostics.Snapshot exact=null;
            boolean ours=false; int ownedWindow=-1;
            if(focusMarker!=null){
                exact=QookieFocusDiagnostics.observe(inst,host,view[0]);
                detail[0]+=focusMarker.receipt()+exact.receipt();
            }else{
                android.view.accessibility.AccessibilityNodeInfo root=inst.getUiAutomation().getRootInActiveWindow();
                if(root!=null) try {
                    ours=root.getPackageName()!=null && host.getPackageName().contentEquals(root.getPackageName());
                    if(ours) ownedWindow=root.getWindowId();
                    detail[0]+=" activeOwnPackage="+ours+" rootClass="+root.getClassName()+" ownWindow="+ownedWindow;
                } finally {root.recycle();}
            }
            String msg="actual focused HUD pre-draw not delivered " + id + " orbit=" + orbit + " " + detail[0];
            Bundle failed=new Bundle();failed.putString("stream", "QOOKIE_HUD_ATTACH_FAILED "+msg);inst.sendStatus(2,failed);
            if(focusMarker!=null){
                try{
                    Bitmap screen=QookieFocusDiagnostics.capture(inst,host,view[0],exact);
                    if(screen!=null)try{saveBitmap(host.getFilesDir(),"qookie-attach-failure",screen);}finally{screen.recycle();}
                }catch(Exception|AssertionError diagnostic){
                    Bundle supplement=new Bundle();supplement.putString("stream","QOOKIE_HUD_ATTACH_DIAGNOSTIC_UNAVAILABLE");
                    inst.sendStatus(2,supplement);
                }
            }else if(ours && ownedWindow>=0) try {
                Bitmap screen=inst.getUiAutomation().takeScreenshot();
                if(screen!=null)try {
                    android.view.accessibility.AccessibilityNodeInfo after=inst.getUiAutomation().getRootInActiveWindow();
                    boolean same=false;
                    if(after!=null)try{same=after.getWindowId()==ownedWindow && after.getPackageName()!=null
                            && host.getPackageName().contentEquals(after.getPackageName());}finally{after.recycle();}
                    if(same)saveBitmap(host.getFilesDir(),"qookie-attach-failure",screen);
                }finally{screen.recycle();}
            } catch(Exception | AssertionError diagnostic) {
                Bundle supplement=new Bundle();supplement.putString("stream", "QOOKIE_HUD_ATTACH_DIAGNOSTIC_UNAVAILABLE "
                        +diagnostic.getClass().getSimpleName());inst.sendStatus(2,supplement);
            }
            throw new AssertionError(msg);
        }
        inst.waitForIdleSync();
        // Waiting for the real frame, not setting TextView.scrollX programmatically.
        SystemClock.sleep(100);
        final Throwable[] failure = {null};
        final HudInk[] ink = {null};
        inst.runOnMainSync(() -> {
            try {
                QookieHudView hud = view[0];
                require(host.hasWindowFocus() && hud.isAttachedToWindow(), "HUD lost its actual window");
                Bitmap frame = save(host.getFilesDir(), id + "-hud-" + (int) orbit, hud);
                try {
                    assertHud(hud);
                    ink[0] = HudInk.read(hud);
                    ink[0].verify(frame, 0, 0);
                    assertActualIconBounds(hud);
                } finally { frame.recycle(); }
            } catch (Throwable t) { failure[0] = t; }
        });
        if (failure[0] != null) {
            if (width == 240 && dpi == 288)
                captureOwnedDiagnostic(inst,host,"qookie-window-240x240-288-hud-"+(int)orbit);
            throw new AssertionError(failure[0]);
        }
        String seekEvidence = " seekCallbacks=0 seekWidth=0 seekValues=none seekPixels=none seekInputs=none";
        if (width == 240 && dpi == 288) {
            // Also inspect and store original full physical screenshots of the actual
            // compositor. The viewport can sit inside a larger API21/28 emulator.
            int[] origin = new int[2];
            inst.runOnMainSync(() -> {
                QookieHudView hud = view[0];
                Rect visible = new Rect();
                require(host.hasWindowFocus() && hud.getGlobalVisibleRect(visible)
                        && visible.width() >= width && visible.height() >= 240,
                        "native high-density HUD is not fully visible");
                hud.getLocationOnScreen(origin);
            });
            for (int repeat=0; repeat<2; repeat++) {
                Bitmap screen = inst.getUiAutomation().takeScreenshot();
                require(screen != null, "original physical HUD screenshot unavailable");
                try {
                    // Save both the first diagnostic and final stable real frame at
                    // the same fixed path; a failing frame never yields a PASS.
                    saveBitmap(host.getFilesDir(), "qookie-window-240x240-288-hud-" + (int) orbit, screen, repeat == 0);
                    ink[0].verify(screen, origin[0], origin[1]);
                } finally { screen.recycle(); }
                if (repeat == 0) SystemClock.sleep(70);
            }
            seekEvidence = exerciseNativeSeek(inst, host, view[0], orbit, origin, ink[0]);
        }
        inst.runOnMainSync(() -> {
            try {
                QookieHudView hud = view[0];
                hud.setPlaying(true);
                renderBitmap(hud).recycle();
                assertActualIconBounds(hud);
                hud.setPlaying(false);
            } catch (Throwable t) { failure[0] = t; }
        });
        if (failure[0] != null) throw new AssertionError(failure[0]);
        Bundle status = new Bundle();
        status.putString("stream", "QOOKIE_HUD_PRE_DRAW " + id + " orbit=" + orbit + " calls="+preDrawCalls[0]+" " + ink[0].describe() + seekEvidence);
        inst.sendStatus(2, status);
    }

    /**
     * Exercise the actual attached SeekBar through the input dispatcher. The
     * original 50% frame is retained above; four additional positions are real
     * tap/drag results and are captured from the compositor without re-rendering.
     */
    private static String exerciseNativeSeek(Instrumentation inst, Activity host, QookieHudView hud,
                                             float orbit, int[] origin, HudInk original) throws Exception {
        final SeekBar[] bars = {null};
        final Throwable[] failure = {null};
        final List<Integer> callbacks = new ArrayList<>();
        final List<Integer> pixels = new ArrayList<>();
        final List<String> inputs = new ArrayList<>();
        final DeliveredSeek delivered = new DeliveredSeek();
        inst.runOnMainSync(() -> {
            try {
                bars[0] = field(hud, "seekBar", SeekBar.class);
                // Observe the actual local/raw MotionEvent seen by the widget.
                // Returning false leaves all pointer handling/seek logic native.
                bars[0].setOnTouchListener((v,event)->{
                    delivered.observe(event);
                    return false;
                });
                hud.setSeekListener(callbacks::add);
            } catch (Throwable t) { failure[0] = t; }
        });
        if (failure[0] != null) throw new AssertionError(failure[0]);

        int previous = 50, commonWidth = 0;
        try {
            for (int percent : new int[]{0, 25, 75, 100}) {
                final int from = previous;
                final int[] coordinates = new int[7];
                inst.runOnMainSync(() -> {
                    SeekBar bar = bars[0];
                    require(host.hasWindowFocus() && hud.isAttachedToWindow()
                            && bar.isShown() && bar.isEnabled(), "native seek lost actual HUD");
                    delivered.reset();
                    int[] onScreen = new int[2];
                    bar.getLocationOnScreen(onScreen);
                    int usable = bar.getWidth() - bar.getPaddingLeft() - bar.getPaddingRight();
                    require(usable > 0, "native seek track width");
                    coordinates[0] = onScreen[0] + bar.getPaddingLeft() + Math.round(usable * from / 100f);
                    coordinates[1] = onScreen[0] + bar.getPaddingLeft() + Math.round(usable * percent / 100f);
                    coordinates[2] = onScreen[1] + bar.getPaddingTop()
                            + Math.round((bar.getHeight() - bar.getPaddingTop() - bar.getPaddingBottom()) / 2f);
                    coordinates[3] = usable;
                    coordinates[4] = onScreen[0];
                    coordinates[5] = onScreen[1];
                    coordinates[6] = bar.getPaddingLeft();
                });
                if (commonWidth == 0) commonWidth = coordinates[3];
                require(coordinates[3] == commonWidth, "seek range changed during actual gesture");
                if (percent == 0) {
                    screenSeek(inst, coordinates[1], coordinates[1], coordinates[2], false);
                } else {
                    screenSeek(inst, coordinates[0], coordinates[1], coordinates[2], true);
                }
                inst.waitForIdleSync();
                SystemClock.sleep(100);
                final HudInk[] evidence = {null};
                final int expectedCount = percent == 0 ? 1 : percent == 25 ? 2 : percent == 75 ? 3 : 4;
                inst.runOnMainSync(() -> {
                    try {
                        SeekBar bar = bars[0];
                        int actual = bar.getProgress();
                        int max = bar.getMax();
                        // AOSP 19/21 use truncation of local x and of the
                        // computed progress; 28 rounds both. Verify the real
                        // delivered coordinate, not a widened percent tolerance.
                        String touchDetail=delivered.describe(coordinates);
                        require(delivered.downs==1 && delivered.ups==1 && delivered.cancels==0
                                        && (percent==0?delivered.moves==0:delivered.moves>=2),
                                "native gesture was not delivered "+touchDetail);
                        require(Math.abs(delivered.rawX-coordinates[1])<=1f
                                        && Math.abs(delivered.rawY-coordinates[2])<=1f
                                        && Math.abs(delivered.rawX-(coordinates[4]+delivered.localX))<=1f
                                        && Math.abs(delivered.rawY-(coordinates[5]+delivered.localY))<=1f,
                                "native touch did not reach the intended screen/widget coordinate "+touchDetail);
                        boolean rounded=android.os.Build.VERSION.SDK_INT>=26;
                        int localPixel=rounded?Math.round(delivered.localX):(int)delivered.localX;
                        int pixel=Math.max(0,Math.min(coordinates[3],localPixel-coordinates[6]));
                        int wantedPixel=Math.round(coordinates[3]*percent/100f);
                        float progress=pixel/(float)coordinates[3]*max;
                        int expected=rounded?Math.round(progress):(int)progress;
                        int ideal=Math.round(max*percent/100f);
                        int onePixel=(int)Math.ceil(max/(float)coordinates[3])+2;
                        require(max==60000 && (android.os.Build.VERSION.SDK_INT<26 || bar.getMin()==0)
                                        && Math.abs(pixel-wantedPixel)<=(percent==0||percent==100?0:1)
                                        && Math.abs(actual-ideal)<=(percent==0||percent==100?0:onePixel)
                                        && callbacks.size()==expectedCount
                                        && callbacks.get(expectedCount-1)==actual && actual==expected,
                                "native seek value/callback mismatch percent="+percent+" actual="+actual
                                        +" expected="+expected+" pixel="+pixel+"/"+coordinates[3]+" wanted="+wantedPixel
                                        +" callbacks="+callbacks+" "+touchDetail);
                        pixels.add(pixel);
                        TextView time = field(hud, "textProgress", TextView.class);
                        require(time.getText().toString().equals(StringUtil.toTime(actual / 1000) + "/12:34:56"),
                                "native seek did not update actual timecode");
                        assertHud(hud);
                        assertActualIconBounds(hud);
                        evidence[0] = HudInk.read(hud);
                        float thumbX=evidence[0].thumbBounds.exactCenterX()+origin[0];
                        float thumbY=evidence[0].thumbBounds.exactCenterY()+origin[1];
                        require(Math.abs(thumbX-delivered.rawX)<=2f && Math.abs(thumbY-delivered.rawY)<=2f,
                                "native thumb did not land at real touch thumb="+thumbX+","+thumbY+" "+touchDetail);
                        inputs.add(percent+":"+delivered.receipt(coordinates,thumbX,thumbY));
                    } catch (Throwable t) { failure[0] = t; }
                });
                if (failure[0] != null) {
                    captureOwnedDiagnostic(inst,host,"qookie-window-240x240-288-hud-"+(int)orbit+"-seek-"+percent);
                    throw new AssertionError(failure[0]);
                }
                for (int repeat=0; repeat<2; repeat++) {
                    Bitmap screen = inst.getUiAutomation().takeScreenshot();
                    require(screen != null, "native seek original screenshot unavailable");
                    try {
                        saveBitmap(host.getFilesDir(), "qookie-window-240x240-288-hud-" + (int) orbit + "-seek-" + percent, screen, repeat == 0);
                        evidence[0].verify(screen, origin[0], origin[1]);
                    } finally { screen.recycle(); }
                    if (repeat == 0) SystemClock.sleep(70);
                }
                original.include(evidence[0]);
                previous = percent;
            }
        } finally {
            inst.runOnMainSync(() -> {
                hud.setSeekListener(null);
                bars[0].setOnTouchListener(null);
            });
        }
        return " seekCallbacks="+callbacks.size()+" seekWidth="+commonWidth+" seekValues="
                +callbacks.get(0)+","+callbacks.get(1)+","+callbacks.get(2)+","+callbacks.get(3)
                +" seekPixels="+pixels.get(0)+","+pixels.get(1)+","+pixels.get(2)+","+pixels.get(3)
                +" seekInputs="+inputs.get(0)+";"+inputs.get(1)+";"+inputs.get(2)+";"+inputs.get(3);
    }

    private static final class DeliveredSeek {
        int downs,moves,ups,cancels;
        float localX,localY,rawX,rawY;
        void reset(){downs=moves=ups=cancels=0;localX=localY=rawX=rawY=Float.NaN;}
        void observe(MotionEvent event) {
            switch(event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: downs++;break;
                case MotionEvent.ACTION_MOVE: moves+=event.getHistorySize()+1;break;
                case MotionEvent.ACTION_CANCEL: cancels++;break;
                case MotionEvent.ACTION_UP:
                    ups++;localX=event.getX();localY=event.getY();
                    rawX=event.getRawX();rawY=event.getRawY();break;
                default:break;
            }
        }
        String describe(int[] c) {
            return "target="+c[1]+","+c[2]+" raw="+rawX+","+rawY+" local="+localX+","+localY
                    +" view="+c[4]+","+c[5]+" pad="+c[6]+" down/move/up/cancel="+downs+"/"+moves+"/"+ups+"/"+cancels;
        }
        String receipt(int[] c,float thumbX,float thumbY) {
            return c[1]+":"+rawX+":"+localX+":"+c[2]+":"+rawY+":"+localY
                    +":"+c[4]+":"+c[5]+":"+c[6]+":"+thumbX+":"+thumbY
                    +":"+downs+":"+moves+":"+ups+":"+cancels;
        }
    }

    // Keep an actual failure frame only while the same known synthetic app
    // window owns the active root. Failure diagnostics must never hide the
    // original geometry or callback assertion.
    private static void captureOwnedDiagnostic(Instrumentation inst,Activity host,String name) {
        Bitmap screen=null;
        try {
            int before=ownedWindow(inst,host);
            if(before<0)return;
            screen=inst.getUiAutomation().takeScreenshot();
            if(screen!=null && ownedWindow(inst,host)==before) saveBitmap(host.getFilesDir(),name,screen);
        } catch(Exception | AssertionError diagnostic) {
            Bundle note=new Bundle();
            note.putString("stream","QOOKIE_HUD_GEOMETRY_DIAGNOSTIC_UNAVAILABLE "+diagnostic.getClass().getSimpleName());
            inst.sendStatus(2,note);
        } finally {if(screen!=null)screen.recycle();}
    }

    private static int ownedWindow(Instrumentation inst,Activity host) {
        android.view.accessibility.AccessibilityNodeInfo root=inst.getUiAutomation().getRootInActiveWindow();
        if(root==null)return -1;
        try {
            return root.getPackageName()!=null && host.getPackageName().contentEquals(root.getPackageName())
                    ?root.getWindowId():-1;
        } finally {root.recycle();}
    }

    private static void screenSeek(Instrumentation inst, int fromX, int toX, int y, boolean drag) {
        long down = SystemClock.uptimeMillis();
        sendPointer(inst, down, MotionEvent.ACTION_DOWN, fromX, y);
        if (drag) {
            SystemClock.sleep(24);
            sendPointer(inst, down, MotionEvent.ACTION_MOVE, (fromX + toX) / 2f, y);
            SystemClock.sleep(24);
            // Slow to one pixel before the endpoint and supply actual
            // stationary samples. Old InputConsumer can reuse a resampled
            // MOVE on ACTION_UP; a hold alone is insufficient if the final
            // samples still describe a fast-moving pointer.
            float approach=toX-Math.signum(toX-fromX);
            sendPointer(inst, down, MotionEvent.ACTION_MOVE, approach, y);
            SystemClock.sleep(40);
            sendPointer(inst, down, MotionEvent.ACTION_MOVE, toX, y);
            SystemClock.sleep(40);
            sendPointer(inst, down, MotionEvent.ACTION_MOVE, toX, y);
            SystemClock.sleep(40);
            sendPointer(inst, down, MotionEvent.ACTION_MOVE, toX, y);
            SystemClock.sleep(64);
        }
        SystemClock.sleep(24);
        sendPointer(inst, down, MotionEvent.ACTION_UP, toX, y);
    }

    private static void sendPointer(Instrumentation inst, long down, int action, float x, float y) {
        MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0);
        try {
            event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            inst.sendPointerSync(event);
        } finally { event.recycle(); }
    }

    /** Compare actual timecode glyphs and their blank gaps against the Layout's
     * own rendered-contrast reference, and separately prove the native thumb
     * cannot cover them. This reference is never saved as a screenshot; all
     * evidence remains real frames. */
    private static final class HudInk {
        final List<Rect> glyphs = new ArrayList<>();
        final List<String> names = new ArrayList<>();
        final List<Integer> colors = new ArrayList<>();
        final List<int[]> glyphMasks = new ArrayList<>();
        final Rect timeInk = new Rect();
        Rect thumbBounds;
        int progressScroll, onlineScroll, timeGlyphs, thumbGap;
        int trackL, trackR;
        float trackY, thumbTrackDelta;
        double minGlyphCorrelation = 1.0;

        static HudInk read(QookieHudView hud) throws Exception {
            HudInk out = new HudInk();
            TextView progress = field(hud, "textProgress", TextView.class);
            TextView online = field(hud, "textOnline", TextView.class);
            SeekBar bar = field(hud, "seekBar", SeekBar.class);
            out.progressScroll = progress.getScrollX(); out.onlineScroll = online.getScrollX();
            out.addText(progress, "timecode");
            out.addText(online, "online");
            Drawable eye = online.getCompoundDrawables()[0];
            require(eye != null && eye.getBounds().width() > 0, "missing eye drawable");
            Rect eyeBounds = eye.getBounds();
            int x = online.getLeft() + online.getPaddingLeft();
            int y = online.getTop() + (online.getHeight() - eyeBounds.height()) / 2;
            out.glyphs.add(new Rect(x, y, x + eyeBounds.width(), y + eyeBounds.height()));
            out.names.add("eye"); out.colors.add(online.getCurrentTextColor()); out.glyphMasks.add(null);

            // The old and new AbsSeekBar (and HighEnergyProgressBar's final
            // redraw) translate these actual drawable bounds by the padding.
            Drawable thumb = bar.getThumb();
            require(thumb != null && thumb.getBounds().width()>0 && thumb.getBounds().height()>0,
                    "missing actual seek thumb");
            Rect b = new Rect(thumb.getBounds());
            b.offset(bar.getLeft() + bar.getPaddingLeft() - bar.getThumbOffset(), bar.getTop() + bar.getPaddingTop());
            out.thumbBounds = b;
            out.trackL = bar.getLeft()+bar.getPaddingLeft();
            out.trackR = bar.getRight()-bar.getPaddingRight();
            out.trackY = bar.getTop() + bar.getPaddingTop()
                    +(bar.getHeight()-bar.getPaddingTop()-bar.getPaddingBottom())/2f;
            out.thumbTrackDelta = Math.abs(b.exactCenterY()-out.trackY);
            require(out.trackR>out.trackL && out.thumbTrackDelta<=1f,
                    "actual thumb off track: thumb="+b+" trackY="+out.trackY);
            require(bar.getMax()>0 && Math.abs(b.exactCenterX()-(out.trackL+(out.trackR-out.trackL)
                            *bar.getProgress()/(float)bar.getMax()))<=2f, "actual thumb position disagrees with seek value");
            out.thumbGap = out.timeInk.top-b.bottom;
            require(!out.timeInk.isEmpty() && out.thumbGap>=0,
                    "actual thumb overlaps timecode ink thumb="+b+" text="+out.timeInk);
            float cx=hud.getWidth()/2f, cy=hud.getHeight()/2f, radius=Math.min(hud.getWidth(),hud.getHeight())/2f;
            for (int px:new int[]{b.left,b.right}) for (int py:new int[]{b.top,b.bottom})
                require(Math.hypot(px-cx,py-cy)<=radius, "actual thumb outside circular safe area");
            ImageButton[] buttons = field(hud,"orbitButtons",ImageButton[].class);
            for (ImageButton button:buttons) if (button.getVisibility()==View.VISIBLE)
                require(!Rect.intersects(b,new Rect(button.getLeft(),button.getTop(),button.getRight(),button.getBottom())),
                        "actual thumb covers a button");
            return out;
        }

        void addText(TextView text, String label) {
            require(text.isShown() && text.getAlpha() > .99f && text.getWidth() > 0 && text.getHeight() > 0,
                    "missing actual visible " + label);
            Layout layout = text.getLayout();
            int x0 = text.getLeft() + text.getTotalPaddingLeft() - text.getScrollX();
            int y0 = text.getTop() + text.getTotalPaddingTop() - text.getScrollY();
            final boolean time = "timecode".equals(label);
            Bitmap mask = time ? Bitmap.createBitmap(text.getWidth(),text.getHeight(),Bitmap.Config.ARGB_8888) : null;
            try {
                if (mask != null) {
                    // The production text has a dark shadow. Transparent
                    // alpha includes that shadow, which is not white glyph ink.
                    // Match its real rendered contrast on the actual fixture
                    // background instead of treating every stroke alpha as text.
                    mask.eraseColor(0xff101010);
                    Canvas c=new Canvas(mask);
                    c.translate(x0-text.getLeft(),y0-text.getTop());
                    layout.draw(c);
                }
                for (int line=0; line<layout.getLineCount(); line++) {
                    float l = x0 + layout.getLineLeft(line), r = x0 + layout.getLineRight(line);
                    int top = y0 + layout.getLineTop(line), bottom = y0 + layout.getLineBottom(line);
                    require(l>=text.getLeft()-.75f && r<=text.getRight()+.75f && top>=text.getTop() && bottom<=text.getBottom(),
                            "actual " + label + " line clipped: " + l + "," + top + "," + r + "," + bottom + " scroll=" + text.getScrollX());
                    for(int i=layout.getLineStart(line);i<layout.getLineEnd(line);i++) {
                        if (Character.isWhitespace(text.getText().charAt(i))) continue;
                        float a = x0 + layout.getPrimaryHorizontal(i), b = x0 + layout.getPrimaryHorizontal(i+1);
                        int gl = Math.max(text.getLeft(),(int)Math.floor(Math.max(l, Math.min(a,b))));
                        int gr = Math.min(text.getRight(),(int)Math.ceil(Math.min(r, Math.max(a,b))));
                        require(gr-gl>=2 && bottom>top,"empty actual " + label + " glyph " + i);
                        Rect cell=new Rect(gl,top,gr,bottom);
                        glyphs.add(cell); names.add(label+"-"+i); colors.add(text.getCurrentTextColor());
                        int[] alpha=null;
                        if (mask!=null) {
                            timeGlyphs++;
                            alpha=new int[cell.width()*cell.height()];
                            for (int py=top;py<bottom;py++) for (int px=gl;px<gr;px++) {
                                int v=Math.round(255f*normalizedInk(
                                        luminance(mask.getPixel(px-text.getLeft(),py-text.getTop())),luminance(text.getCurrentTextColor())));
                                alpha[(py-top)*cell.width()+px-gl]=v;
                                if (v>=32) timeInk.union(px,py,px+1,py+1);
                            }
                        }
                        glyphMasks.add(alpha);
                    }
                }
            } finally { if(mask!=null)mask.recycle(); }
        }

        void verify(Bitmap actual, int ox, int oy) {
            Rect thumb=thumbBounds;
            require(thumb.left+ox>=0 && thumb.top+oy>=0 && thumb.right+ox<=actual.getWidth()
                            && thumb.bottom+oy<=actual.getHeight(),"actual thumb outside real frame");
            require(Math.abs(luminance(actual.getPixel(thumb.centerX()+ox,thumb.centerY()+oy))-16)>=35,
                    "missing actual thumb ink at its native center");
            int visibleTrack=0, potentialTrack=0;
            for (int x=trackL+1;x<trackR-1;x++) {
                if (x>=thumb.left-1 && x<=thumb.right+1) continue;
                potentialTrack++;
                boolean ink=false;
                for (int y=Math.round(trackY)-1;y<=Math.round(trackY)+1;y++)
                    if (Math.abs(luminance(actual.getPixel(x+ox,y+oy))-16)>=15) ink=true;
                if(ink) visibleTrack++;
            }
            require(potentialTrack>0 && visibleTrack*2>=potentialTrack,"actual track not visible at thumb centerline");
            for (int i=0;i<glyphs.size();i++) {
                Rect r = glyphs.get(i); int target = luminance(colors.get(i)); int count=0;
                require(r.left+ox>=0 && r.top+oy>=0 && r.right+ox<=actual.getWidth() && r.bottom+oy<=actual.getHeight(),
                        "HUD ink outside real capture " + names.get(i));
                require(Math.abs(target-16)>=35, "HUD theme text lacks contrast " + names.get(i));
                int[] mask=glyphMasks.get(i);
                double sx=0,sy=0,sxx=0,syy=0,sxy=0;
                int expectedInk=0,matchingInk=0,expectedBlank=0,matchingBlank=0,templatePixels=0;
                for (int y=r.top;y<r.bottom;y++) for(int x=r.left;x<r.right;x++) {
                    int p=luminance(actual.getPixel(x+ox,y+oy));
                    if (Math.abs(p-16)>=30 && Math.abs(p-target)<Math.abs(p-16)) count++;
                    if(mask!=null) {
                        double a=mask[(y-r.top)*r.width()+x-r.left]/255d;
                        // Rows in the line's font padding are outside the
                        // actual timecode ink band. Their non-text pixels may
                        // contain the thumb above the text, but every real
                        // visible glyph pixel is still mandatory.
                        if(y<timeInk.top || y>=timeInk.bottom) {
                            require(a<32/255d,"visible glyph omitted from actual ink band");
                            continue;
                        }
                        double real=normalizedInk(p,target);
                        templatePixels++;
                        sx+=a;sy+=real;sxx+=a*a;syy+=real*real;sxy+=a*real;
                        if(a>=.38){expectedInk++;if(real>=.3)matchingInk++;}
                        if(a<=.06){expectedBlank++;if(real<=.25)matchingBlank++;}
                    }
                }
                require(count>=("eye".equals(names.get(i))?5:2), "missing visible HUD ink " + names.get(i) + " in " + r + " count=" + count);
                if(mask!=null) {
                    require(templatePixels>0,"empty actual timecode ink band");
                    double n=templatePixels;
                    double denom=Math.sqrt(Math.max(0d,(sxx-sx*sx/n)*(syy-sy*sy/n)));
                    double correlation=denom>0?(sxy-sx*sy/n)/denom:0;
                    require(expectedInk>=2 && matchingInk*5>=expectedInk*3
                                    && matchingBlank*5>=expectedBlank*3 && correlation>=.45,
                            "actual timecode glyph/blank mismatch "+names.get(i)+" correlation="+correlation
                                    +" ink="+matchingInk+"/"+expectedInk+" blank="+matchingBlank+"/"+expectedBlank);
                    minGlyphCorrelation=Math.min(minGlyphCorrelation,correlation);
                }
            }
        }
        void include(HudInk other) {
            thumbGap=Math.min(thumbGap,other.thumbGap);
            thumbTrackDelta=Math.max(thumbTrackDelta,other.thumbTrackDelta);
            minGlyphCorrelation=Math.min(minGlyphCorrelation,other.minGlyphCorrelation);
        }
        String describe() {
            return "progressScrollX=" + progressScroll + " onlineScrollX=" + onlineScroll
                    +" visibleGlyphRegions=" + glyphs.size()+" thumbGap="+thumbGap
                    +" thumbTrackDelta="+thumbTrackDelta+" timeGlyphs="+timeGlyphs+" minGlyphCorrelation="+minGlyphCorrelation;
        }
        private static float normalizedInk(int pixel,int target) {
            require(Math.abs(target-16)>=35,"actual timecode contrast missing");
            return Math.max(0f,Math.min(1f,(pixel-16)/(float)(target-16)));
        }
        private static int luminance(int c) { return (Color.red(c)+2*Color.green(c)+Color.blue(c))/4; }
    }

    private static void renderWheels(Instrumentation inst, Activity host, Context menuContext, String id, int width, int dpi) throws Exception {
                for (int style : new int[]{WheelMenuView.STYLE_WHEEL, WheelMenuView.STYLE_FAN}) {
                    String styleName = style == WheelMenuView.STYLE_FAN ? "fan" : "wheel";
                    for (float ring : new float[]{102f, 113f}) {
                      for(float labelSp : width==240 && dpi==288 && ring==113f
                              ? new float[]{18f,WheelMenuView.LABEL_SP_DEFAULT} : new float[]{18f}) {
                        boolean defaultSize=labelSp==WheelMenuView.LABEL_SP_DEFAULT;
                        WheelMenuView wheel = new WheelMenuView(menuContext);
                        List<WheelMenuView.WheelItem> items = new ArrayList<>();
                        String[] keys = {"short_video", "message", "dynamic", "follow_videos", "movie", "settings", "history", "favorite"};
                        String[] names = {"短片", "消息", "动态", "追更", "电影", "设置", "历史", "收藏"};
                        int[] icons = {R.drawable.icon_menu_media_short, R.drawable.icon_play_16, R.drawable.icon_play_16,
                                R.drawable.icon_menu_media_follow, R.drawable.icon_menu_media_film, R.drawable.icon_play_16,
                                R.drawable.icon_play_16, R.drawable.icon_play_16};
                        for (int i = 0; i < keys.length; i++) items.add(new WheelMenuView.WheelItem(keys[i], names[i], icons[i]));
                        wheel.setItems(items);
                        wheel.setStyle(style);
                        wheel.setLabelRadius(8); // historically valid, remains a real setting.
                        wheel.setLabelSp(labelSp);
                        final List<String> clicked = new ArrayList<>();
                        wheel.setListener(new WheelMenuView.Listener() {
                            @Override public void onItemClick(String key) { clicked.add(key); }
                            @Override public void onCancel() { }
                        });
                        wheel.setButtonRing(ring);
                        layout(wheel, width, 240);
                        // Verify the real rotated orbit too at the tightest configured ring.
                        // The legacy runner disables animator duration; this must settle to the
                        // actual new angle, not assert against a guessed intermediate frame.
                        for (int rotation = 0; rotation <= (ring == 113f && !defaultSize ? 1 : 0); rotation++) {
                            if (rotation == 1) {
                                require(wheel.crownRoll(1), "crown rotation not accepted");
                                require(Math.abs(wheel.getWheelRotation() - WheelMenuView.STEP_ANGLE) < .01f,
                                        "crown did not reach the next real slot");
                            }
                            wheel.setBadge("message", 0);
                            wheel.setBadge("dynamic", 0);
                            wheel.setShowLabels(false);
                            Bitmap plain = renderBitmap(wheel);
                            wheel.setShowLabels(true);
                            Bitmap namesOnly = renderBitmap(wheel);
                            android.graphics.RectF[] nameBoxes = field(wheel, "nameRects", android.graphics.RectF[].class);
                            android.graphics.RectF[] expectedNames = new android.graphics.RectF[names.length];
                            for(int i=0;i<names.length;i++) expectedNames[i]=new android.graphics.RectF(nameBoxes[i]);
                            wheel.setBadge("message", 9);
                            wheel.setBadge("dynamic", 103); // preserve 99+ semantics at a neighbouring angle.
                            wheel.setShowLabels(false);
                            if (rotation == 0 && !defaultSize)
                                save(host.getFilesDir(), id + "-" + styleName + "-" + (int) ring + "-off", wheel).recycle();
                            wheel.setShowLabels(true);
                            Bitmap badges = save(host.getFilesDir(), id + "-" + styleName + "-" + (int) ring
                                    + (defaultSize ? "-default-10-on" : (rotation == 1 ? "-rotated-on" : "-on")), wheel);
                            // Verify each actual upright CJK glyph rather than merely a nonempty
                            // joint rectangle. At the explicitly chosen 18sp setting a 6-8px
                            // horizontal name is not a successful legibility result.
                            boolean[] vertical = field(wheel,"nameVertical",boolean[].class);
                            float[] glyphH = field(wheel,"nameGlyphHeight",float[].class);
                            float[] glyphW = field(wheel,"nameGlyphWidth",float[].class);
                            float[] fit = field(wheel,"nameFit",float[].class), base = field(wheel,"nameBaselineOffset",float[].class),
                                    stack0=field(wheel,"verticalFirstBaseline",float[].class),stack1=field(wheel,"verticalSecondBaseline",float[].class);
                            android.graphics.Paint paint=field(wheel,"namePaint",android.graphics.Paint.class);
                            Rect glyphBounds=new Rect();
                            float minH=Float.POSITIVE_INFINITY,minW=Float.POSITIVE_INFINITY;
                            int stackedNames=0;
                            float actualRing = style == WheelMenuView.STYLE_FAN ? ring + 1 : ring;
                            float pixelRadius = 240f / WheelMenuView.DESIGN * WheelMenuView.MENU_SCALE_BOOST * actualRing;
                            float buttonR=Math.round(240f / WheelMenuView.DESIGN * WheelMenuView.MENU_SCALE_BOOST * WheelMenuView.BUTTON_R);
                            for (int i=0;i<names.length;i++) {
                                android.graphics.RectF rect=nameBoxes[i];
                                require(expectedNames[i].equals(rect), "badge toggle moved the label " + names[i]);
                                minH=Math.min(minH,glyphH[i]);minW=Math.min(minW,glyphW[i]);if(vertical[i])stackedNames++;
                                require(glyphH[i]>=10.99f && glyphW[i]>=8.99f, "actual name glyph too small: " + names[i]+" h="+glyphH[i]+" w="+glyphW[i]);
                                require(rect.height() >= 6f && rect.width() >= 8f, "name fitted too small: "+names[i]+" "+rect);
                                // Real glyph corners must stay in their own slot's sector, inside
                                // the physical circle, and off all original button discs.
                                double angle=Math.toRadians(WheelMenuView.START_ANGLE+(i+rotation)*WheelMenuView.STEP_ANGLE);
                                float ux=(float)Math.cos(angle),uy=(float)Math.sin(angle);
                                for(float x:new float[]{rect.left,rect.right})for(float y:new float[]{rect.top,rect.bottom}) {
                                    float vx=x-width/2f,vy=y-120f;
                                    require(Math.hypot(vx,vy)<=119.05f,"name leaves the physical circle "+names[i]);
                                    require(ux*vx+uy*vy>0 && Math.abs(ux*vy-uy*vx)<=(ux*vx+uy*vy)*Math.tan(Math.PI/8)+.05,
                                            "name crossed another menu slot "+names[i]);
                                }
                                for(int other=0;other<names.length;other++) {
                                    double otherAngle=Math.toRadians(WheelMenuView.START_ANGLE+(other+rotation)*WheelMenuView.STEP_ANGLE);
                                    float x=width/2f+(float)Math.cos(otherAngle)*pixelRadius,y=120f+(float)Math.sin(otherAngle)*pixelRadius;
                                    float dx=Math.max(0f,Math.max(rect.left-x,x-rect.right)),dy=Math.max(0f,Math.max(rect.top-y,y-rect.bottom));
                                    require(Math.hypot(dx,dy)>=buttonR-.05,"label covers a button "+names[i]+" -> "+names[other]);
                                    if(other!=i)require(!android.graphics.RectF.intersects(rect,nameBoxes[other]),"two label rectangles overlap");
                                }
                                // Derive each actual glyph's own box from real font bounds,
                                // measured advances and the drawn baseline; do not assume two
                                // possibly different character heights divide the union equally.
                                for(int k=0;k<2;k++) {
                                    paint.getTextBounds(names[i],k,k+1,glyphBounds);
                                    float xStart=vertical[i]?rect.centerX()-paint.measureText(names[i],k,k+1)*fit[i]/2:
                                            rect.centerX()-paint.measureText(names[i])*fit[i]/2+paint.measureText(names[i],0,k)*fit[i];
                                    float baseline=rect.centerY()+fit[i]*(vertical[i]?(k==0?stack0[i]:stack1[i]):base[i]);
                                    int gl=(int)Math.floor(xStart+glyphBounds.left*fit[i]), gr=(int)Math.ceil(xStart+glyphBounds.right*fit[i]);
                                    int gt=(int)Math.floor(baseline+glyphBounds.top*fit[i]),gb=(int)Math.ceil(baseline+glyphBounds.bottom*fit[i]);
                                    require(gl>=0 && gt>=0 && gr<=width && gb<=240,"actual individual name glyph outside viewport");
                                    int pixels=0,minX=Integer.MAX_VALUE,minY=Integer.MAX_VALUE,maxX=-1,maxY=-1;
                                    for(int x=gl;x<gr;x++)for(int y=gt;y<gb;y++) {
                                        int color=namesOnly.getPixel(x,y);
                                        if(plain.getPixel(x,y)!=color && Color.red(color)>140 && Color.green(color)>140 && Color.blue(color)>140) {
                                            pixels++;minX=Math.min(minX,x);maxX=Math.max(maxX,x);minY=Math.min(minY,y);maxY=Math.max(maxY,y);
                                        }
                                    }
                                    require(pixels>=8 && maxX-minX+1>=8 && maxY-minY+1>=10,
                                            "individual name glyph missing/tiny " + names[i]+" char="+k+" pixels="+pixels
                                                    +" ink="+(maxX-minX+1)+"x"+(maxY-minY+1));
                                }
                            }
                            // Badges must not change a single glyph pixel in the actual text rectangles.
                            for (int i=0;i<names.length;i++) {
                                android.graphics.RectF rect=nameBoxes[i];
                                for (int x=(int)Math.floor(rect.left);x<(int)Math.ceil(rect.right);x++)
                                    for (int y=(int)Math.floor(rect.top);y<(int)Math.ceil(rect.bottom);y++)
                                        require(namesOnly.getPixel(x,y)==badges.getPixel(x,y), "badge obscures name: "+names[i]);
                            }
                            float[] rs=field(wheel,"badgeR",float[].class), xs=field(wheel,"badgeX",float[].class),
                                    ys=field(wheel,"badgeY",float[].class);
                            for (int i : new int[]{1,2}) {
                                require(rs[i]>=8f && Math.hypot(xs[i]-width/2f,ys[i]-120f)+rs[i]<=119.01f,
                                        "badge unreadable or outside circle: "+i+" r="+rs[i]);
                                int changed=0, ink=0;
                                for (int x=Math.max(0,(int)(xs[i]-rs[i]));x<Math.min(width,Math.ceil(xs[i]+rs[i]));x++)
                                    for (int y=Math.max(0,(int)(ys[i]-rs[i]));y<Math.min(240,Math.ceil(ys[i]+rs[i]));y++) {
                                        if (Math.hypot(x+.5-xs[i],y+.5-ys[i])>rs[i]-1f) continue;
                                        if (namesOnly.getPixel(x,y)!=badges.getPixel(x,y)) changed++;
                                        int c=badges.getPixel(x,y);
                                        if (android.graphics.Color.red(c)>220&&android.graphics.Color.green(c)>220&&android.graphics.Color.blue(c)>220) ink++;
                                    }
                                require(changed>=20 && ink>=3,"badge not rendered with visible digit ink: "+i);
                            }
                            require(Math.hypot(xs[1]-xs[2],ys[1]-ys[2])>=rs[1]+rs[2],"badge overlap");
                            Bundle status=new Bundle();
                            status.putString("stream", "QOOKIE_NAMES " + id + " style=" + styleName + " ring=" + ring + " rotation=" + rotation
                                    + " labelSp=" + labelSp + " minGlyph=" + minW + "x" + minH + " stacked=" + stackedNames
                                    + " badges=" + rs[1] + "," + rs[2] + " glyphs=16");
                            inst.sendStatus(2,status);
                            plain.recycle();namesOnly.recycle();badges.recycle();
                            // Every actual center is touch dispatched to its original key (badges never become hit targets).
                            for(int i=0;i<keys.length;i++) {
                                clicked.clear();
                                double angle=Math.toRadians(WheelMenuView.START_ANGLE+(i+rotation)*WheelMenuView.STEP_ANGLE);
                                tap(wheel,width/2f+(float)Math.cos(angle)*pixelRadius,120f+(float)Math.sin(angle)*pixelRadius);
                                require(clicked.size()==1&&keys[i].equals(clicked.get(0)),"wheel/fan hit differs from drawn orbit: "+keys[i]);
                            }
                        }
                      }
                    }
                }
    }

    private static void assertActualIconBounds(QookieHudView hud) throws Exception {
        ImageButton[] buttons = field(hud,"orbitButtons",ImageButton[].class);
        for (ImageButton button:buttons) {
            if (button.getVisibility()!=View.VISIBLE || button.getDrawable()==null) continue;
            Rect b=button.getDrawable().getBounds();
            require(b.width()>0 && b.height()>0 && Math.abs(b.exactCenterX()-button.getWidth()/2f)<=1f
                    && Math.abs(b.exactCenterY()-button.getHeight()/2f)<=1f,"actual icon not centred: "+b);
        }
    }

    static void assertHud(QookieHudView hud) throws Exception {
        View bar = field(hud, "seekBar", View.class);
        TextView progress = field(hud, "textProgress", TextView.class);
        TextView online = field(hud, "textOnline", TextView.class);
        ImageButton[] buttons = field(hud, "orbitButtons", ImageButton[].class);
        require(online.isShown() || online.getVisibility() == View.VISIBLE, "online count hidden");
        require(bar.getBottom() < progress.getTop() && progress.getBottom() < online.getTop(), "rows intersect");
        require(progress.getLayout() != null && progress.getLayout().getLineEnd(0) == progress.length()
                && progress.getLayout().getEllipsisCount(0) == 0,
                "progress text clipped");
        require(online.getLayout() != null && online.getLayout().getLineCount() == 2
                && online.getLayout().getLineEnd(1) == online.length()
                && online.getLayout().getEllipsisCount(0) == 0 && online.getLayout().getEllipsisCount(1) == 0, "two-line count clipped");
        for (View row : new View[]{bar, progress, online}) {
            Rect rect = new Rect(row.getLeft(), row.getTop(), row.getRight(), row.getBottom());
            require(rect.left >= 0 && rect.top >= 0 && rect.right <= hud.getWidth()
                    && rect.bottom <= hud.getHeight(), "row outside HUD");
            float radius = Math.min(hud.getWidth(), hud.getHeight()) / 2f;
            for (int x : new int[]{rect.left, rect.right})
                for (int y : new int[]{rect.top, rect.bottom})
                    require(Math.hypot(x-hud.getWidth()/2f,y-hud.getHeight()/2f) <= radius,
                            "progress or viewer row exceeds circular safe area");
            for (ImageButton button : buttons) {
                if (button.getVisibility() == View.VISIBLE)
                    require(!Rect.intersects(rect, new Rect(button.getLeft(), button.getTop(),
                            button.getRight(), button.getBottom())), "row overlaps button");
            }
        }
    }

    private static <T> T field(Object owner, String name, Class<T> type) throws Exception {
        Field f = owner.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return type.cast(f.get(owner));
    }

    private static void tap(View view, float x, float y) {
        long now = SystemClock.uptimeMillis();
        MotionEvent down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0);
        MotionEvent up = MotionEvent.obtain(now, now + 10, MotionEvent.ACTION_UP, x, y, 0);
        try {
            require(view.dispatchTouchEvent(down) && view.dispatchTouchEvent(up), "tap not handled");
        } finally {
            down.recycle(); up.recycle();
        }
    }

    private static void layout(View view, int width, int height) {
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        view.layout(0, 0, width, height);
    }

    private static Bitmap renderBitmap(View view) {
        Bitmap b = Bitmap.createBitmap(view.getWidth(), view.getHeight(), Bitmap.Config.ARGB_8888);
        b.eraseColor(0xff101010);
        view.draw(new Canvas(b));
        return b;
    }

    private static Bitmap save(File dir, String name, View view) throws Exception {
        Bitmap b = renderBitmap(view);
        saveBitmap(dir, name, b);
        return b;
    }

    private static void saveBitmap(File dir, String name, Bitmap b) throws Exception {
        saveBitmap(dir, name, b, true);
    }

    private static void saveBitmap(File dir, String name, Bitmap b, boolean first) throws Exception {
        File output;
        if (android.os.Build.VERSION.SDK_INT == 19) {
            output = LegacyQookieTransferFixture.renderTarget(dir, name + ".png.b64", first);
        } else {
            File target = new File(dir, "qookie-geometry");
            require(target.isDirectory() || target.mkdirs(), "private render directory");
            output = new File(target, name + ".png.b64");
        }
        try (FileOutputStream out = new FileOutputStream(output);
             android.util.Base64OutputStream encoded = new android.util.Base64OutputStream(out,android.util.Base64.NO_WRAP)) {
            require(b.compress(Bitmap.CompressFormat.PNG, 100, encoded), "screenshot encode");
        }
        if (android.os.Build.VERSION.SDK_INT == 19) {
            require(output.equals(LegacyQookieTransferFixture.renderTarget(dir, name + ".png.b64", false)),
                    "render target changed");
        }
    }

    private static void require(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }
}
