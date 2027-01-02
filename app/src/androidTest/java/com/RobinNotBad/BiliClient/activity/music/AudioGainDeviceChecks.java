package com.RobinNotBad.BiliClient.activity.music;

import android.app.Activity;
import android.app.Dialog;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.ui.Api28DebugWarning;
import com.RobinNotBad.BiliClient.ui.PlayerMoreSortTouch;
import com.RobinNotBad.BiliClient.ui.FailureWindowWitness;
import com.RobinNotBad.BiliClient.activity.settings.AudioPlayerMoreSortActivity;
import com.RobinNotBad.BiliClient.activity.settings.MusicPlayerMoreSortActivity;
import com.RobinNotBad.BiliClient.activity.settings.SettingTerminalPlayerActivity;
import com.RobinNotBad.BiliClient.util.PlayerMoreOrder;
import com.RobinNotBad.BiliClient.util.RoundLyricFocus;
import android.text.Spanned;
import android.text.style.StyleSpan;
import android.graphics.Typeface;
import android.view.KeyEvent;
import java.util.List;

import com.RobinNotBad.BiliClient.activity.player.AudioPlayerActivity;
import com.RobinNotBad.BiliClient.model.AudioSong;
import com.RobinNotBad.BiliClient.model.MusicQueue;
import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.service.AudioPlayerService;
import com.RobinNotBad.BiliClient.util.VolumeGainPanel;

import java.io.File;
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Collections;
import tv.danmaku.ijk.media.player.IjkMediaPlayer;

/** Runs in the offline AU instrumentation after the initial 403 -> backup -> real audio clock assertion. */
final class AudioGainDeviceChecks {
    private static void require(boolean pass, String reason) {
        if (!pass) throw new AssertionError(reason);
    }

    private interface Check { void run() throws Exception; }
    private static void ui(Instrumentation inst, Check check) throws Exception {
        Throwable[] failed = new Throwable[1];
        inst.runOnMainSync(() -> {
            try { check.run(); } catch (Throwable t) { failed[0] = t; }
        });
        if (failed[0] != null) throw new AssertionError("audio gain UI: " + failed[0], failed[0]);
    }

    private static SeekBar findBar(View v) {
        if (v instanceof SeekBar) return (SeekBar)v;
        if (v instanceof ViewGroup) {
            ViewGroup group = (ViewGroup)v;
            for (int i = 0; i < group.getChildCount(); i++) {
                SeekBar bar = findBar(group.getChildAt(i));
                if (bar != null) return bar;
            }
        }
        return null;
    }

    private static MotionEvent crown(float axis) {
        long now = SystemClock.uptimeMillis();
        MotionEvent.PointerProperties props = new MotionEvent.PointerProperties();
        props.id = 0;
        MotionEvent.PointerCoords coords = new MotionEvent.PointerCoords();
        coords.setAxisValue(MotionEvent.AXIS_SCROLL, axis);
        return MotionEvent.obtain(now, now, MotionEvent.ACTION_SCROLL, 1,
                new MotionEvent.PointerProperties[]{props}, new MotionEvent.PointerCoords[]{coords},
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_ROTARY_ENCODER, 0);
    }

    private static void turn(Dialog dialog, float axis) {
        MotionEvent ev = crown(axis);
        try { require(dialog.dispatchGenericMotionEvent(ev), "crown event not consumed by dialog"); }
        finally { ev.recycle(); }
    }

    /** Offline diagnostic only: capture focused window identity, never whole dumps or node text. */
    private static String focusOwner(Instrumentation inst, View target) {
        StringBuilder result = new StringBuilder();
        AccessibilityNodeInfo active = inst.getUiAutomation().getRootInActiveWindow();
        if (active != null) {
            try {
                Rect bounds = new Rect(); active.getBoundsInScreen(bounds);
                result.append(" active=").append(active.getPackageName()).append("/")
                        .append(active.getClassName()).append(" bounds=").append(bounds.toShortString());
            } finally { active.recycle(); }
        }
        int[] xy = new int[2]; target.getLocationOnScreen(xy);
        result.append(" targetXY=").append(xy[0]).append(",").append(xy[1])
                .append(" size=").append(target.getWidth()).append("x").append(target.getHeight())
                .append(" rotation=").append(target.getDisplay() == null ? -1 : target.getDisplay().getRotation());
        if (Build.VERSION.SDK_INT >= 21) {
            try (java.io.BufferedReader lines = new java.io.BufferedReader(new java.io.InputStreamReader(
                    new android.os.ParcelFileDescriptor.AutoCloseInputStream(
                            inst.getUiAutomation().executeShellCommand("dumpsys window windows"))))) {
                String line;
                while ((line = lines.readLine()) != null) {
                    line = line.trim();
                    if (line.startsWith("mCurrentFocus=") || line.startsWith("mFocusedApp="))
                        result.append(" ").append(line);
                }
            } catch (java.io.IOException | RuntimeException e) { result.append(" dump unavailable"); }
        }
        return result.toString();
    }

    private interface FocusFailure { String witness(View failed,long waitedMs); }

    private static void awaitTargetFocus(Instrumentation inst, View v) throws Exception {
        awaitTargetFocus(inst,v,null);
    }

    private static void awaitTargetFocus(Instrumentation inst, View v,FocusFailure diagnostic) throws Exception {
        require(v != null, "missing control");
        boolean[] focused = {false};
        boolean warned = false;
        long started=SystemClock.elapsedRealtime(), end=started+4500L;
        do {
            ui(inst, () -> focused[0] = v.hasWindowFocus());
            if (focused[0]) return;
            if (!warned && Api28DebugWarning.acknowledge(inst)) {
                warned = true;
                android.util.Log.i("AU-QA", "recognized and acknowledged exact AOSP API28 Debug warning");
            }
            SystemClock.sleep(120);
        } while (SystemClock.elapsedRealtime() < end);
        String detail=diagnostic==null?focusOwner(inst,v):diagnostic.witness(v,SystemClock.elapsedRealtime()-started);
        throw new AssertionError("target window never focused id=" + v.getId() + detail);
    }

    /** A focus callback can precede the first layout/transition frame on API 28. */
    private static void reveal(Instrumentation inst, View v) throws Exception {
        final Rect bounds = new Rect();
        final boolean[] seen = {false};
        final long end = SystemClock.elapsedRealtime() + 2200;
        do {
            ui(inst, () -> {
                require(v.isShown() && v.isEnabled(), "control not shown");
                require(v.hasWindowFocus(), "different window has input focus for " + v.getId());
                v.requestRectangleOnScreen(new Rect(0, 0, v.getWidth(), v.getHeight()), true);
                seen[0] = v.getLocalVisibleRect(bounds) && bounds.height() >= Math.min(12, v.getHeight());
            });
            if (seen[0]) return;
            SystemClock.sleep(80);
        } while (SystemClock.elapsedRealtime() < end);
        StringBuilder why = new StringBuilder();
        ui(inst, () -> {
            for (View n = v; n != null; n = n.getParent() instanceof View ? (View)n.getParent() : null) {
                int[] xy = new int[2]; n.getLocationOnScreen(xy);
                String name = "-";
                if (n.getId() > 0) {
                    try { name = n.getResources().getResourceEntryName(n.getId()); }
                    catch (android.content.res.Resources.NotFoundException ignored) { name = String.valueOf(n.getId()); }
                }
                Rect rect = new Rect(); boolean visible = n.getGlobalVisibleRect(rect);
                why.append(" ").append(name).append("@").append(xy[0]).append(",").append(xy[1])
                        .append(":").append(n.getWidth()).append("x").append(n.getHeight())
                        .append(" visible=").append(visible ? rect.toShortString() : "none");
            }
            Rect frame = new Rect(); v.getWindowVisibleDisplayFrame(frame);
            why.append(" visibleWindow=").append(frame.toShortString());
        });
        throw new AssertionError("unreachable control after layout" + why + focusOwner(inst, v));
    }

    /** Inject a real display-coordinate gesture into the focused window, never View.performClick(). */
    private static void tap(Instrumentation inst, View v, boolean hold, float fraction) throws Exception {
        int[] xy = new int[2];
        awaitTargetFocus(inst, v);
        reveal(inst, v);
        inst.waitForIdleSync();
        ui(inst, () -> {
            Rect rect = new Rect();
            require(v.getLocalVisibleRect(rect), "no scroll-reachable touch rectangle: " + v.getId());
            int x = v instanceof SeekBar ? Math.round(v.getPaddingLeft()
                    + (v.getWidth() - v.getPaddingLeft() - v.getPaddingRight()) * fraction) : rect.centerX();
            int y = rect.centerY();
            require(rect.contains(x,y) && rect.height() >= Math.min(12, v.getHeight()),
                    "touch rectangle too small/clipped: " + rect + " id=" + v.getId());
            v.getLocationOnScreen(xy);
            xy[0] += x; xy[1] += y;
            android.util.Log.i("AU-QA", "touch id=" + v.getId() + " xy=" + xy[0] + "," + xy[1]
                    + " visible=" + rect + " size=" + v.getWidth() + "x" + v.getHeight() + " hold=" + hold);
        });
        long down = SystemClock.uptimeMillis();
        for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
            if (action == MotionEvent.ACTION_UP && hold)
                SystemClock.sleep(android.view.ViewConfiguration.getLongPressTimeout() + 180L);
            MotionEvent ev = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, xy[0], xy[1], 0);
            ev.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            try { inst.sendPointerSync(ev); } finally { ev.recycle(); }
        }
        inst.waitForIdleSync();
    }

    private static void swipe(Instrumentation inst, int x1, int y1, int x2, int y2) {
        long down = SystemClock.uptimeMillis();
        for (int i = 0; i <= 12; i++) {
            float t = i / 12f;
            MotionEvent ev = MotionEvent.obtain(down, SystemClock.uptimeMillis(),
                    i == 0 ? MotionEvent.ACTION_DOWN : i == 12 ? MotionEvent.ACTION_UP : MotionEvent.ACTION_MOVE,
                    x1 + (x2 - x1) * t, y1 + (y2 - y1) * t, 0);
            ev.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            try { inst.sendPointerSync(ev); } finally { ev.recycle(); }
            SystemClock.sleep(20);
        }
        inst.waitForIdleSync();
    }

    private static long clock(Activity a) {
        return a instanceof MusicDeviceAcceptance.FixturePage
                ? ((MusicDeviceAcceptance.FixturePage)a).gainTarget.getCurrentPosition() : AudioPlayerService.getPositionMs();
    }

    private static boolean playing(Activity a) {
        return a instanceof MusicDeviceAcceptance.FixturePage
                ? ((MusicDeviceAcceptance.FixturePage)a).gainTarget.isPlaying() : AudioPlayerService.isPlaying();
    }

    private static Object song(Activity a) {
        return a instanceof MusicDeviceAcceptance.FixturePage ? MusicQueue.get().current() : AudioPlayerService.getCurrentItem();
    }

    private static void checkTransport(Instrumentation inst, Activity a) throws Exception {
        View prev = a.findViewById(R.id.btnPrev), play = a.findViewById(R.id.btnPlay), next = a.findViewById(R.id.btnNext);
        reveal(inst, (View)play.getParent());
        final Object[] current = {null};
        ui(inst, () -> {
            Rect[] r = {new Rect(),new Rect(),new Rect()}; View[] keys = {prev,play,next};
            for (int i=0; i<3; i++) {
                require(keys[i].getGlobalVisibleRect(r[i]) && r[i].width()==keys[i].getWidth()
                        && r[i].height()==keys[i].getHeight(), "transport key cropped: "+r[i]);
            }
            require(!Rect.intersects(r[0],r[1]) && !Rect.intersects(r[1],r[2]) && !Rect.intersects(r[0],r[2]),
                    "overlapping previous/play/next: "+Arrays.toString(r));
            android.util.Log.i("AU-QA", "transport previous/play/next="+Arrays.toString(r));
            current[0] = song(a);
            require(current[0] != null && playing(a), "no current playing item");
        });
        tap(inst, play, false, .5f);
        long until = SystemClock.elapsedRealtime()+2500;
        while (playing(a) && SystemClock.elapsedRealtime()<until) SystemClock.sleep(60);
        require(!playing(a) && song(a) == current[0], "center touch did not pause this song");
        SystemClock.sleep(180);
        long before = clock(a);
        SystemClock.sleep(400);
        long paused = clock(a);
        require(Math.abs(paused-before) <= 150, "clock advanced while paused");
        tap(inst, play, false, .5f);
        until = SystemClock.elapsedRealtime()+4000;
        while ((!playing(a) || clock(a)<paused+150) && SystemClock.elapsedRealtime()<until) SystemClock.sleep(80);
        require(playing(a) && song(a)==current[0] && clock(a)>=paused+150, "center did not resume same item clock");
    }

    /** A real vertical gesture must reveal both action buttons without moving tabs or stealing the crown. */
    private static void roundPage(Instrumentation inst, Activity a, AudioManager am, int level,
                                  SharedPreferences prefs) throws Exception {
        View speaker = a.findViewById(R.id.btnVolume), more = a.findViewById(R.id.btnMore);
        awaitTargetFocus(inst, speaker);
        ScrollView[] scroll = {null};
        int[] tabs = new int[2];
        Rect viewport = new Rect();
        ui(inst, () -> {
            for (View n=speaker; n!=null; n=n.getParent() instanceof View ? (View)n.getParent() : null) {
                if (n instanceof ScrollView) { scroll[0]=(ScrollView)n; break; }
            }
            require(scroll[0] != null && scroll[0].getGlobalVisibleRect(viewport), "compact play viewport missing");
            a.findViewById(R.id.tabRow).getLocationOnScreen(tabs);
        });
        checkTransport(inst, a);
        int dir = level < am.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ? 1 : -1;
        for (int delta : new int[]{dir, -dir}) {
            ui(inst, () -> {
                MotionEvent ev = crown(delta);
                try { require(a.dispatchGenericMotionEvent(ev), "play crown not handled"); }
                finally { ev.recycle(); }
            });
            int expected = delta == dir ? level + dir : level;
            require(am.getStreamVolume(AudioManager.STREAM_MUSIC) == expected, "play crown did not use system volume");
        }
        require(Math.round(prefs.getFloat(VolumeGainPanel.KEY,-1)) == 41, "normal crown changed software gain");
        // No requestRectangleOnScreen or scrollTo: prove the user's finger can bring the row into view.
        for (int i=0; i<3; i++) {
            swipe(inst, viewport.centerX(), viewport.bottom - viewport.height()/6, viewport.centerX(),
                    viewport.top + viewport.height()/6);
            SystemClock.sleep(180);
        }
        ui(inst, () -> {
            require(scroll[0].getScrollY() > 0, "vertical touch did not scroll");
            int[] now = new int[2]; a.findViewById(R.id.tabRow).getLocationOnScreen(now);
            require(Arrays.equals(tabs,now), "page tabs moved with play content");
            Rect display = new Rect();
            require(a.findViewById(R.id.roundRoot).getGlobalVisibleRect(display), "missing round root");
            for (View v : new View[]{speaker,more}) {
                Rect hit = new Rect();
                require(v.getGlobalVisibleRect(hit) && hit.width()==v.getWidth() && hit.height()==v.getHeight(),
                        "button still clipped after touch scroll: "+hit);
                float dx = hit.exactCenterX() - display.exactCenterX(), dy = hit.exactCenterY() - display.exactCenterY();
                float radius = Math.min(display.width(), display.height()) / 2f;
                require(dx*dx+dy*dy < radius*radius, "button center outside physical circle");
                android.util.Log.i("AU-QA", "reachable round action "+v.getId()+" "+hit.toShortString());
            }
        });
        // Pick a latitude outside the seek bar: its own horizontal gestures are explicitly reserved.
        Rect seek = new Rect(); a.findViewById(R.id.seekBar).getGlobalVisibleRect(seek);
        int y = viewport.top + viewport.height()*2/3;
        if (seek.contains(viewport.centerX(), y)) y = viewport.top + viewport.height()/4;
        int x1 = viewport.left + viewport.width()*3/4, x2 = viewport.left + viewport.width()/4;
        swipe(inst, x1,y,x2,y);
        ui(inst, () -> require(a.findViewById(R.id.pageLyric).isShown(), "compact page swallowed left swipe"));
        swipe(inst, x2,y,x1,y);
        ui(inst, () -> require(a.findViewById(R.id.pagePlay).isShown(), "right swipe did not restore play"));
    }

    private static void panel(Instrumentation inst, Activity a, Class<?> owner, int button,
                              boolean longPress, AudioManager am, int systemLevel,
                              SharedPreferences prefs) throws Exception {
        final Dialog[] dlg = {null};
        tap(inst, a.findViewById(button), longPress, .5f);
        ui(inst, () -> {
            Field f = owner.getDeclaredField("fineGainDialog");
            f.setAccessible(true);
            dlg[0] = (Dialog) f.get(a);
            require(dlg[0] != null && dlg[0].isShowing(), "wrong gain dialog from " + owner.getSimpleName() + " entry=" + button);
        });
        inst.waitForIdleSync();
        ui(inst, () -> {
            Dialog d = dlg[0];
            SeekBar bar = findBar(d.getWindow().getDecorView());
            require(bar != null && bar.getMax() == 100 && bar.getProgress() == 41, "not 41% software gain");
            Rect visible = new Rect();
            // Reveal the control in the adaptive scroll container on the smallest displays.
            bar.requestRectangleOnScreen(new Rect(0, 0, bar.getWidth(), bar.getHeight()), true);
            require(bar.getGlobalVisibleRect(visible) && visible.width() > 0 && visible.height() > 0, "gain bar is unreachable");
            turn(d, +1f);
            require(bar.getProgress() == 42 && Math.round(prefs.getFloat(VolumeGainPanel.KEY, -1)) == 42,
                    "one detent must persist 41 -> 42");
            if (a instanceof MusicDeviceAcceptance.FixturePage)
                require(((MusicDeviceAcceptance.FixturePage)a).appliedPercent == 42, "no live native gain callback");
        });
        SeekBar slider = findBar(dlg[0].getWindow().getDecorView());
        tap(inst, slider, false, .25f);
        ui(inst, () -> {
            Dialog d = dlg[0];
            SeekBar bar = slider;
            int touched = bar.getProgress();
            require(touched >= 20 && touched <= 30 && Math.round(prefs.getFloat(VolumeGainPanel.KEY, -1)) == touched,
                    "touch gain not applied/persisted: " + touched);
            turn(d, 42 - touched);
            require(bar.getProgress() == 42, "crown restore");
            require(am.getStreamVolume(AudioManager.STREAM_MUSIC) == systemLevel, "fine adjustment changed system volume");
        });
        ViewGroup buttons = dlg[0].getWindow().getDecorView().findViewById(R.id.dialog_buttons);
        require(buttons != null && buttons.getChildCount() == 1, "missing persistent Done button");
        tap(inst, buttons.getChildAt(0), false, .5f);
        ui(inst, () -> require(!dlg[0].isShowing(), "Done not coordinate reachable"));
        inst.waitForIdleSync();
    }

    private static void verifyMore(Instrumentation inst, Activity a, Class<?> owner) throws Exception {
        tap(inst, a.findViewById(R.id.btnMore), false, .5f);
        View[] row = {null};
        ViewGroup list = a.findViewById(R.id.moreList);
        int duration = com.RobinNotBad.BiliClient.ui.theme.DesignTokens.duration(300);
        SystemClock.sleep(duration + 60L);
        for (int i=0; i<16; i++) {
            ui(inst, () -> {
                View center = list.getChildAt(list.getChildCount()/2);
                TextView label = center.findViewById(R.id.moreRowLabel);
                if ("无极调音".contentEquals(label.getText())) row[0] = center;
                else {
                    MotionEvent ev = crown(1);
                    try { require(a.dispatchGenericMotionEvent(ev), "menu crown not consumed"); }
                    finally { ev.recycle(); }
                }
            });
            if (row[0] != null) break;
            SystemClock.sleep(duration + 60L);
        }
        require(row[0] != null, "gain missing in More");
        tap(inst, row[0], false, .5f);
        ui(inst, () -> {
            Field f = owner.getDeclaredField("fineGainDialog"); f.setAccessible(true);
            Dialog d = (Dialog)f.get(a);
            require(d != null && d.isShowing() && findBar(d.getWindow().getDecorView()).getMax() == 100,
                    "More must open software gain, not system volume");
            d.dismiss();
        });
        inst.waitForIdleSync();
    }

    private static void awaitPage(Instrumentation inst, Activity a, int pageId, int hiddenId) throws Exception {
        long until = SystemClock.elapsedRealtime()+3000;
        boolean[] done = {false};
        do {
            ui(inst, () -> {
                View in = a.findViewById(pageId), out = a.findViewById(hiddenId);
                done[0] = in.isShown() && out.getVisibility() == View.GONE && in.getAlpha() == 1f
                        && in.getTranslationX() == 0f && in.getTranslationY() == 0f
                        && in.getScaleX()==1f && in.getScaleY()==1f;
            });
            if (done[0]) return;
            SystemClock.sleep(40);
        } while (SystemClock.elapsedRealtime()<until);
        throw new AssertionError("page transition did not settle: " + pageId);
    }

    private static void bentLyricGesture(Instrumentation inst, Rect display) {
        int x0 = display.centerX()-display.width()/3, x1 = display.centerX()+display.width()/4;
        int y0 = display.centerY()+display.height()/8, y1 = display.centerY()-display.height()/8;
        long down = SystemClock.uptimeMillis();
        for (int i=0; i<=12; i++) {
            float x = i<=6 ? x0 : x0+(x1-x0)*(i-6)/6f;
            float y = i<=6 ? y0+(y1-y0)*i/6f : y1;
            MotionEvent ev=MotionEvent.obtain(down,SystemClock.uptimeMillis(),
                    i==0?MotionEvent.ACTION_DOWN:i==12?MotionEvent.ACTION_UP:MotionEvent.ACTION_MOVE,x,y,0);
            ev.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            try { inst.sendPointerSync(ev); } finally { ev.recycle(); }
            SystemClock.sleep(20);
        }
    }

    private static void writeAnimatedFrame(Instrumentation inst, android.graphics.Bitmap bitmap,
                                           String label) throws Exception {
        File file=new File(inst.getTargetContext().getFilesDir(),"au-animation-"+label+".b64");
        try(java.io.FileOutputStream raw=new java.io.FileOutputStream(file);
            android.util.Base64OutputStream stream=new android.util.Base64OutputStream(raw,android.util.Base64.NO_WRAP)) {
            require(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,stream),"save observed screenshot");
        }
    }

    /** A real compositor readback. Never use the reference glyph mask as the evidence image. */
    private static android.graphics.Bitmap actualWatchFrame(Instrumentation inst) throws Exception {
        if (Build.VERSION.SDK_INT>=21) {
            // Native PNG from SurfaceFlinger. This avoids legacy UiAutomation resizing
            // or returning a previous activity's cached frame.
            try(android.os.ParcelFileDescriptor.AutoCloseInputStream png=
                        new android.os.ParcelFileDescriptor.AutoCloseInputStream(
                                inst.getUiAutomation().executeShellCommand("screencap -p"))) {
                return android.graphics.BitmapFactory.decodeStream(png);
            }
        }
        return inst.getUiAutomation().takeScreenshot();
    }

    private static final class TextMask {
        final Rect bounds;
        final int[] ink;
        TextMask[] focusRows;
        String geometryReceipt="";
        TextMask(Rect bounds,int[] ink){this.bounds=bounds;this.ink=ink;}
    }

    /** Test-only same-layout glyph reference; it is never uploaded as an actual screenshot. */
    private static TextMask maskFor(TextView target) {
        if(target.getWidth()<=0||target.getHeight()<=0||target.getWidth()>240||target.getHeight()>240)
            return null;
        if(target.getLayout()==null||target.getAlpha()<0.99f||target.getTranslationY()!=0||target.getTranslationX()!=0)
            return null;
        for(int line=0;line<target.getLayout().getLineCount();line++)
            if(target.getLayout().getEllipsisCount(line)!=0)return null; // retain failed actual frame
        // These two fixture widgets are untransformed, transparent text. Don't normalize
        // real layout/clipping with a scaled template.
        for(View v=target;v!=null;v=v.getParent() instanceof View?(View)v.getParent():null)
            if(v.getScaleX()!=1f||v.getScaleY()!=1f||v.getAlpha()<0.99f) return null;
        int[] xy=new int[2];target.getLocationOnScreen(xy);
        Rect bounds=new Rect(xy[0],xy[1],xy[0]+target.getWidth(),xy[1]+target.getHeight());
        Rect visible=new Rect();
        if(!target.getGlobalVisibleRect(visible)) return null;
        int[] root=new int[2];target.getRootView().getLocationOnScreen(root);
        visible.offset(root[0],root[1]);
        android.graphics.Bitmap template=android.graphics.Bitmap.createBitmap(target.getWidth(),target.getHeight(),
                android.graphics.Bitmap.Config.ARGB_8888);
        try {
            target.draw(new android.graphics.Canvas(template));
            int[] ink=new int[target.getWidth()*target.getHeight()];
            template.getPixels(ink,0,target.getWidth(),0,0,target.getWidth(),target.getHeight());
            Rect actualInk=new Rect();boolean seen=false;
            for(int y=0;y<bounds.height();y++)for(int x=0;x<bounds.width();x++){
                if((ink[y*bounds.width()+x]>>>24)<96)continue;
                int sx=bounds.left+x,sy=bounds.top+y;
                if(!seen){actualInk.set(sx,sy,sx+1,sy+1);seen=true;}
                else actualInk.union(sx,sy,sx+1,sy+1);
            }
            if(!seen||!visible.contains(actualInk)||!new Rect(0,0,240,240).contains(actualInk))return null;
            // Restrict to text ink plus a small local background border. Don't let
            // unrelated card/tab graphics satisfy the glyph correspondence.
            Rect crop=new Rect(actualInk);crop.inset(-3,-3);
            if(!crop.intersect(bounds)||!crop.intersect(0,0,240,240))return null;
            int[] region=new int[crop.width()*crop.height()];
            for(int y=0;y<crop.height();y++)for(int x=0;x<crop.width();x++)
                region[y*crop.width()+x]=ink[(crop.top-bounds.top+y)*bounds.width()+crop.left-bounds.left+x]>>>24;
            return new TextMask(crop,region);
        }finally{template.recycle();}
    }

    /** Preserve the exact logical focus, full physical ink and layout center.
     * Full natural line boxes include invisible font leading. Old Android font
     * metrics can extend that box past the clip even when every actual glyph is
     * intact. Never crop the reference to the viewport before examining ink. */
    private static TextMask centeredLyricMask(TextView target, String expectedFocus,
                                               boolean requireWrapped, boolean boundary) {
        return centeredLyricMask(target,expectedFocus,requireWrapped,boundary,new String[]{""});
    }

    private static TextMask rejectFocus(String[] detail,String reason) {
        detail[0]+=" reason="+reason;
        return null;
    }

    private static boolean nearFocusColor(int c,int focus) {
        return Math.abs(((c>>>16)&255)-((focus>>>16)&255))<=8
                &&Math.abs(((c>>>8)&255)-((focus>>>8)&255))<=8
                &&Math.abs((c&255)-(focus&255))<=8;
    }

    private static TextMask focusCrop(Rect ink,Rect available,Rect visible,int[] alpha) {
        Rect crop=new Rect(ink);crop.inset(-3,-2);
        if(!crop.intersect(available)||!crop.intersect(visible)||!crop.intersect(0,0,240,240))return null;
        int[] result=new int[crop.width()*crop.height()];
        for(int y=0;y<crop.height();y++)for(int x=0;x<crop.width();x++)
            result[y*crop.width()+x]=alpha[(crop.top-available.top+y)*available.width()+crop.left-available.left+x];
        return new TextMask(crop,result);
    }

    private static TextMask centeredLyricMask(TextView target,String expectedFocus,
                                               boolean requireWrapped,boolean boundary,String[] detail) {
        detail[0]="focus";
        if (!(target.getText() instanceof android.text.Spanned) || target.getLayout()==null
                || target.getAlpha()<.99f || target.getTranslationX()!=0f || target.getTranslationY()!=0f)
            return rejectFocus(detail,"unready-layer");
        android.text.Spanned text=(android.text.Spanned)target.getText();
        int start=-1,end=-1;
        for(android.text.style.StyleSpan span:text.getSpans(0,text.length(),android.text.style.StyleSpan.class)){
            if(span.getStyle()==android.graphics.Typeface.BOLD){
                if(start>=0)return rejectFocus(detail,"multiple-bold");
                start=text.getSpanStart(span);end=text.getSpanEnd(span);
            }
        }
        if(start<0||end<=start||!text.subSequence(start,end).toString().equals(expectedFocus))
            return rejectFocus(detail,"wrong-bold-identity");
        android.text.Layout layout=target.getLayout();
        int first=layout.getLineForOffset(start),last=layout.getLineForOffset(end-1);
        int lineCount=last-first+1;
        detail[0]+=" lines="+lineCount;
        if(requireWrapped&&last<=first)return rejectFocus(detail,"not-wrapped");
        if(boundary&&lineCount!=3)return rejectFocus(detail,"not-three-lines");
        if(requireWrapped&&!boundary&&lineCount!=2)return rejectFocus(detail,"not-two-lines");
        for(View v=target;v!=null;v=v.getParent() instanceof View?(View)v.getParent():null)
            if(v.getScaleX()!=1f||v.getScaleY()!=1f||v.getAlpha()<.99f||v.getTranslationX()!=0f
                    || v.getTranslationY()!=0f)return rejectFocus(detail,"ancestor-transform");
        // Focus color identifies glyphs from this selected span only, never
        // unrelated context that happens to be bright. The fixture has distinct
        // surrounding colors; reject ambiguity rather than count their ink.
        int focusColor=0,focusColors=0;
        android.text.style.ForegroundColorSpan[] colors=text.getSpans(0,text.length(),
                android.text.style.ForegroundColorSpan.class);
        for(android.text.style.ForegroundColorSpan color:colors)
            if(text.getSpanStart(color)==start&&text.getSpanEnd(color)==end){
                focusColor=color.getForegroundColor();focusColors++;
            }
        if(focusColors!=1)return rejectFocus(detail,"ambiguous-focus-color");
        for(android.text.style.ForegroundColorSpan color:colors)
            if((text.getSpanStart(color)!=start||text.getSpanEnd(color)!=end)
                    &&nearFocusColor(color.getForegroundColor(),focusColor))
                return rejectFocus(detail,"context-color-collision");
        int[] xy=new int[2];target.getLocationOnScreen(xy);
        int tx=xy[0]+target.getTotalPaddingLeft()-target.getScrollX();
        int ty=xy[1]+target.getTotalPaddingTop()-target.getScrollY();
        int left=240,right=0;
        for(int line=first;line<=last;line++){
            if(layout.getEllipsisCount(line)!=0)return rejectFocus(detail,"ellipsis");
            left=Math.min(left,(int)Math.floor(tx+layout.getLineLeft(line)));
            right=Math.max(right,(int)Math.ceil(tx+layout.getLineRight(line)));
        }
        int rawTop=layout.getLineTop(first),rawBottom=layout.getLineBottom(last);
        int top=ty+rawTop;
        float lineBottom=ty+rawBottom;
        if(last<layout.getLineCount()-1)lineBottom-=target.getLineSpacingExtra();
        float actualCenter=(top+lineBottom)/2f;
        Rect fullFocus=new Rect(left,top,right,(int)Math.ceil(lineBottom));
        Rect visible=new Rect();
        if(!target.getGlobalVisibleRect(visible))return rejectFocus(detail,"no-visible-rect");
        int[] root=new int[2];target.getRootView().getLocationOnScreen(root);
        visible.offset(root[0],root[1]);
        if(fullFocus.isEmpty()||visible.isEmpty())return rejectFocus(detail,"empty-box");
        View page=(View)((View)target.getParent()).getParent();
        int[] pageXY=new int[2];page.getLocationOnScreen(pageXY);
        float pageCenter=pageXY[1]+page.getHeight()/2f;
        View viewport=(View)target.getParent();
        int[] viewportXY=new int[2];viewport.getLocationOnScreen(viewportXY);
        int clipTop=viewportXY[1]+viewport.getPaddingTop();
        int clipBottom=viewportXY[1]+viewport.getHeight()-viewport.getPaddingBottom();
        float focusHeight=lineBottom-top;
        float minCenter=clipTop+focusHeight/2f;
        float maxCenter=clipBottom-focusHeight/2f;
        boolean fits=minCenter<=maxCenter;
        // Independently calculate the product's documented overflow fallback.
        // It still must retain every real fixture glyph. The API28 control
        // must continue to demonstrate the actual fitting three-line clamp.
        float expectedCenter=fits?Math.max(minCenter,Math.min(maxCenter,pageCenter))
                :(clipTop+clipBottom)/2f;
        detail[0]+=" box="+fullFocus.toShortString()+" visible="+visible.toShortString()
                +" rawLineHeight="+(rawBottom-rawTop)+" spacing="+target.getLineSpacingExtra()
                +" block="+focusHeight+" clip="+clipTop+","+clipBottom+" page="+pageCenter
                +" center="+actualCenter+" expected="+expectedCenter+" fit="+fits;
        if(focusHeight<=0||clipBottom<=clipTop)return rejectFocus(detail,"invalid-natural-geometry");
        if(!boundary&&!fits)return rejectFocus(detail,"ordinary-focus-too-tall");
        if(boundary&&android.os.Build.VERSION.SDK_INT>=28&&!fits)
            return rejectFocus(detail,"lost-fitting-boundary-control");
        if(boundary&&Math.abs(expectedCenter-pageCenter)<3f)return rejectFocus(detail,"not-boundary-clamp");
        if(!boundary&&last-first<=1&&Math.abs(expectedCenter-pageCenter)>2f)
            return rejectFocus(detail,"ordinary-not-physical-center");
        if(Math.abs(actualCenter-expectedCenter)>2f)return rejectFocus(detail,"wrong-line-box-center");

        // Draw the full un-clipped natural line range, including actual trailing
        // line spacing, the whole layout width and font-sized overhang guard.
        // Do not draw a clipped View into the bitmap: that would hide missing
        // glyphs and allow a partially visible focus to pass.
        int guard=Math.max(8,(int)Math.ceil(target.getTextSize()*2f));
        if(guard>120||layout.getWidth()<=0)return rejectFocus(detail,"invalid-reference-width");
        Rect available=new Rect(tx-guard,ty+rawTop-guard,
                tx+layout.getWidth()+guard,ty+rawBottom+guard);
        long area=(long)available.width()*available.height();
        if(area<=0||area>262144)return rejectFocus(detail,"reference-area");
        android.graphics.Bitmap reference=android.graphics.Bitmap.createBitmap(available.width(),available.height(),
                android.graphics.Bitmap.Config.ARGB_8888);
        try{
            android.graphics.Canvas canvas=new android.graphics.Canvas(reference);
            canvas.translate(tx-available.left,ty-available.top);
            layout.draw(canvas);
            int[] alpha=new int[(int)area];
            reference.getPixels(alpha,0,available.width(),0,0,available.width(),available.height());
            Rect allInk=new Rect();Rect[] rowInk=new Rect[lineCount];int[] counts=new int[lineCount];
            for(int i=0;i<lineCount;i++)rowInk[i]=new Rect();
            int inkCount=0;
            Rect screen=new Rect(0,0,240,240);
            for(int y=0;y<available.height();y++)for(int x=0;x<available.width();x++){
                int offset=y*available.width()+x,sx=available.left+x,sy=available.top+y;
                int c=alpha[offset],a=c>>>24;
                int localY=sy-ty;
                boolean isFocus=nearFocusColor(c,focusColor);
                // All strong row-box ink is checked conservatively; the exact
                // selected color is also checked outside the row box for overhang.
                // Context never contributes to selected-row counts/correlation.
                if(a>=96&&(isFocus||(localY>=rawTop&&localY<rawBottom))){
                    if(!visible.contains(sx,sy)||!screen.contains(sx,sy)||sy<clipTop||sy>=clipBottom
                            ||Math.hypot(sx-120,sy-120)>119)
                        return rejectFocus(detail,"uncropped-ink-outside-clip@"+sx+","+sy);
                }
                alpha[offset]=isFocus?a:0;
                if(a>=96&&isFocus){
                    if(allInk.isEmpty())allInk.set(sx,sy,sx+1,sy+1);
                    else allInk.union(sx,sy,sx+1,sy+1);
                    inkCount++;
                    // Guard-band ink is still checked above; each actual glyph
                    // row must independently contribute strong focus pixels.
                    int line=layout.getLineForVertical(localY)-first;
                    if(line>=0&&line<lineCount){
                        Rect row=rowInk[line];
                        if(row.isEmpty())row.set(sx,sy,sx+1,sy+1);
                        else row.union(sx,sy,sx+1,sy+1);
                        counts[line]++;
                    }
                }
            }
            detail[0]+=" ink="+allInk.toShortString()+" counts="+java.util.Arrays.toString(counts);
            if(inkCount<8||allInk.isEmpty()||Math.abs((allInk.top+allInk.bottom-1)/2f-expectedCenter)>9f)
                return rejectFocus(detail,"wrong-ink-center");
            TextMask result=focusCrop(allInk,available,visible,alpha);
            if(result==null)return rejectFocus(detail,"empty-focus-crop");
            result.focusRows=new TextMask[lineCount];
            for(int i=0;i<lineCount;i++){
                if(counts[i]<8)return rejectFocus(detail,"missing-focus-row-"+i);
                result.focusRows[i]=focusCrop(rowInk[i],available,visible,alpha);
                if(result.focusRows[i]==null)return rejectFocus(detail,"empty-row-crop-"+i);
            }
            if(requireWrapped){
                StringBuilder rowCounts=new StringBuilder();
                for(int count:counts){if(rowCounts.length()>0)rowCounts.append(',');rowCounts.append(count);}
                result.geometryReceipt=(boundary?"LYRIC_BOUNDARY_QA":"LYRIC_WRAPPED_QA")
                        +" branch="+(fits?"clamp":"overflow-leading")
                        +" lines="+lineCount+" page="+pageCenter+" clip="+clipTop+","+clipBottom
                        +" block="+focusHeight+" center="+actualCenter+" expected="+expectedCenter
                        +" ink="+allInk.top+","+allInk.bottom+" rows="+rowCounts;
            }
            return result;
        }finally{reference.recycle();}
    }

    /** Keep the original whole-lyric compositor correspondence for every glyph
     * inside the real clipped view, in addition to the stricter full-focus proof.
     * Only surrounding text beyond the intended viewport is excluded. */
    private static TextMask visibleLyricContextMask(TextView target) {
        Rect visible=new Rect();
        if(target.getLayout()==null||!target.getGlobalVisibleRect(visible))return null;
        int[] root=new int[2];target.getRootView().getLocationOnScreen(root);
        visible.offset(root[0],root[1]);
        if(!visible.intersect(0,0,240,240)||visible.isEmpty())return null;
        int[] xy=new int[2];target.getLocationOnScreen(xy);
        android.graphics.Bitmap reference=android.graphics.Bitmap.createBitmap(visible.width(),visible.height(),
                android.graphics.Bitmap.Config.ARGB_8888);
        try{
            android.graphics.Canvas canvas=new android.graphics.Canvas(reference);
            canvas.translate(xy[0]+target.getTotalPaddingLeft()-target.getScrollX()-visible.left,
                    xy[1]+target.getTotalPaddingTop()-target.getScrollY()-visible.top);
            target.getLayout().draw(canvas);
            int[] ink=new int[visible.width()*visible.height()];
            reference.getPixels(ink,0,visible.width(),0,0,visible.width(),visible.height());
            Rect actualInk=new Rect();boolean seen=false;
            for(int y=0;y<visible.height();y++)for(int x=0;x<visible.width();x++){
                if((ink[y*visible.width()+x]>>>24)<96)continue;
                int sx=visible.left+x,sy=visible.top+y;
                if(Math.hypot(sx-120,sy-120)>119)return null;
                if(!seen){actualInk.set(sx,sy,sx+1,sy+1);seen=true;}
                else actualInk.union(sx,sy,sx+1,sy+1);
            }
            if(!seen)return null;
            Rect crop=new Rect(actualInk);crop.inset(-3,-3);
            if(!crop.intersect(visible))return null;
            int[] alpha=new int[crop.width()*crop.height()];
            for(int y=0;y<crop.height();y++)for(int x=0;x<crop.width();x++)
                alpha[y*crop.width()+x]=ink[(crop.top-visible.top+y)*visible.width()+crop.left-visible.left+x]>>>24;
            return new TextMask(crop,alpha);
        }finally{reference.recycle();}
    }

    /** Correlate the actual screenshot luminance with the actual target's alpha glyph mask.
     *  A loading page or another page with unrelated bright pixels cannot stand in for lyrics.
     *  Allow a one-physical-pixel origin rounding error, never reflow or stretch evidence. */
    private static double[] glyphScore(TextMask m,int[] actual) {
        double best=-1,bestContrast=-1;int strong=0,clear=0;
        for(int a:m.ink){if(a>=160)strong++;else if(a<=8)clear++;}
        if(strong<8||clear<8)return new double[]{-1,-1,strong,clear};
        for(int dy=-1;dy<=1;dy++)for(int dx=-1;dx<=1;dx++){
            if(m.bounds.left+dx<0||m.bounds.right+dx>240||m.bounds.top+dy<0||m.bounds.bottom+dy>240)continue;
            double aSum=0,bSum=0,aa=0,bb=0,ab=0,inside=0,outside=0;
            for(int y=0;y<m.bounds.height();y++)for(int x=0;x<m.bounds.width();x++){
                int a=m.ink[y*m.bounds.width()+x];
                int c=actual[(m.bounds.top+y+dy)*240+m.bounds.left+x+dx];
                double b=0.2126*((c>>>16)&255)+0.7152*((c>>>8)&255)+0.0722*(c&255);
                aSum+=a;bSum+=b;aa+=a*a;bb+=b*b;ab+=a*b;
                if(a>=160)inside+=b;else if(a<=8)outside+=b;
            }
            double n=m.ink.length,variance=(aa-aSum*aSum/n)*(bb-bSum*bSum/n);
            double score=variance>0?(ab-aSum*bSum/n)/Math.sqrt(variance):-1;
            double contrast=inside/strong-outside/clear;
            if(score>best){best=score;bestContrast=contrast;}
        }
        return new double[]{best,bestContrast,strong,clear};
    }

    /** Independently resolve the expected first automatic lyric from the actual
     * service clock and the parsed local fixture, not from a product focus index. */
    private static String expectedClockLyric(Activity a) throws Exception {
        Field field=AudioPlayerActivity.class.getDeclaredField("lyrics");field.setAccessible(true);
        com.RobinNotBad.BiliClient.util.LyricProvider.Lyrics lyrics=
                (com.RobinNotBad.BiliClient.util.LyricProvider.Lyrics)field.get(a);
        if(lyrics==null||lyrics.isEmpty())return "";
        long clock=AudioPlayerService.getPositionMs();
        String expected=lyrics.lines.get(0).text;
        for(com.RobinNotBad.BiliClient.util.LyricProvider.Line line:lyrics.lines){
            if(line.timeMs>clock)break;
            expected=line.text;
        }
        return expected;
    }

    private static void captureAnimatedPage(Instrumentation inst, Activity a, String page,
                                            TextView expectedView, String expectedText) throws Exception {
        require(!page.startsWith("lyrics-wrap"),"wrapped fixtures require owned quiet compositor pair");
        String owner=a instanceof MusicPlayerActivity?"music":"queue", frameName=owner+"-"+page;
        final int pageId=page.startsWith("lyrics")?R.id.pageLyric:R.id.pageMore;
        final boolean centeredRoute=a instanceof AudioPlayerActivity && page.startsWith("lyrics");
        long until=SystemClock.elapsedRealtime()+(page.startsWith("lyrics-wrap")?3500:6000);
        int consecutive=0, nullFrames=0, attempts=0;
        String lastExpectedFocus="",lastGeometryReceipt="";
        String diagnostic="no settled focus/target glyph";
        android.graphics.Bitmap last=null;
        try {
            do {
                TextMask[] reference={null}, contextReference={null};
                String[] frameExpectedFocus={""},focusDetail={"unready-page"};
                ui(inst,()->{
                    View active=a.findViewById(pageId);
                    if(a.hasWindowFocus()&&active.isShown()&&active.getAlpha()==1f
                            &&expectedView.isShown()&&expectedView.getText().toString().contains(expectedText))
                        if (centeredRoute) {
                            require(expectedView.getParent() instanceof com.RobinNotBad.BiliClient.ui.widget.FocusedLyricFrame,
                                    "service-backed lyric viewport lost focused layout");
                            String actual=expectedView.getText().toString();
                            require(actual.contains("fixture line")&&actual.contains("second line")&&actual.contains("third"),
                                    "centered lyric viewport dropped its surrounding rows");
                            frameExpectedFocus[0]=page.equals("lyrics")?expectedClockLyric(a):expectedText;
                            reference[0]=centeredLyricMask(expectedView,frameExpectedFocus[0],
                                    page.startsWith("lyrics-wrap"),page.equals("lyrics-wrap-boundary"),focusDetail);
                            contextReference[0]=visibleLyricContextMask(expectedView);
                        } else reference[0]=maskFor(expectedView);
                });
                // Even a missing glyph should retain the last genuine app-focused frame.
                boolean[] focused={false};ui(inst,()->focused[0]=a.hasWindowFocus());
                if(!focused[0]){consecutive=0;SystemClock.sleep(90);continue;}
                android.graphics.Bitmap bitmap=actualWatchFrame(inst);attempts++;
                if(bitmap==null){nullFrames++;consecutive=0;}
                else {
                    if(last!=null)last.recycle();last=bitmap;
                    int width=bitmap.getWidth(),height=bitmap.getHeight();
                    if(width!=240||height!=240) {
                        diagnostic="wrong actual native screenshot dimensions "+width+"x"+height;
                        break;
                    }
                    int[] pixels=new int[width*height];
                    bitmap.getPixels(pixels,0,width,0,0,width,height);
                    int light=0,nonzero=0,bright=0,max=0;
                    for(int y=0;y<height;y++)for(int x=0;x<width;x++){
                        int c=pixels[y*width+x];
                        int peak=Math.max((c>>>16)&255,Math.max((c>>>8)&255,c&255));
                        if(peak!=0)nonzero++;
                        max=Math.max(max,peak);
                        if(peak>=100){
                            bright++;
                            if(x%4==0&&y%4==0)light++; // Preserve original nonblank threshold.
                        }
                    }
                    TextMask ref=reference[0];
                    double[] score=ref==null?new double[]{-1,-1,0,0}:glyphScore(ref,pixels);
                    double[] ctxScore=contextReference[0]==null?new double[]{-1,-1,0,0}:glyphScore(contextReference[0],pixels);
                    boolean contextOk=!centeredRoute||(ctxScore[0]>=0.45&&ctxScore[1]>=20);
                    double minRowScore=1,minRowContrast=255;
                    if(centeredRoute&&ref!=null){
                        for(TextMask row:ref.focusRows){
                            double[] rowScore=glyphScore(row,pixels);
                            minRowScore=Math.min(minRowScore,rowScore[0]);
                            minRowContrast=Math.min(minRowContrast,rowScore[1]);
                        }
                    }
                    boolean rowsOk=!centeredRoute||(ref!=null&&minRowScore>=0.45&&minRowContrast>=20);
                    diagnostic="frame="+frameName+" target="+(ref==null?"unsettled":ref.bounds.toShortString())
                            +" gridBright="+light+" brightPixels="+bright+" nonzero="+nonzero+" maxChannel="+max
                            +" glyphCorrelation="+score[0]+" glyphContrast="+score[1]+" inkPixels="+score[2]
                            +" attempts="+attempts+" null="+nullFrames
                            +(centeredRoute?" visibleContextCorrelation="+ctxScore[0]+" visibleContextContrast="+ctxScore[1]
                                +" minRowScore="+minRowScore+" minRowContrast="+minRowContrast+" "+focusDetail[0]:"");
                    String geometryReceipt=ref==null?"":ref.geometryReceipt;
                    if(centeredRoute&&(!frameExpectedFocus[0].equals(lastExpectedFocus)
                            ||!geometryReceipt.equals(lastGeometryReceipt)))consecutive=0;
                    lastExpectedFocus=frameExpectedFocus[0];
                    lastGeometryReceipt=geometryReceipt;
                    if(light>=8&&score[0]>=0.45&&score[1]>=20&&contextOk&&rowsOk)consecutive++;else consecutive=0;
                    if(consecutive>=2){
                        writeAnimatedFrame(inst,bitmap,frameName);
                        android.util.Log.i("AU-QA","rendered "+diagnostic);
                        return;
                    }
                }
                if(consecutive==0)ui(inst,()->{
                    if(a.hasWindowFocus())a.getWindow().getDecorView().postInvalidateOnAnimation();
                });
                SystemClock.sleep(90);
            }while(SystemClock.elapsedRealtime()<until);
            if(last!=null)writeAnimatedFrame(inst,last,frameName+"-failure");
            android.util.Log.e("AU-QA","no consecutive target frames "+diagnostic);
            throw new AssertionError("no consecutive compositor target frames: "+diagnostic);
        }finally{if(last!=null)last.recycle();}
    }

    /** One real owner sampled before the original user gesture. Only the
     * separate wrapped fixtures use this stricter quiet-compositor witness. */
    private static final class WrappedOwner {
        final AudioPlayerActivity activity;
        final TextView lyric;
        final View hint;
        final android.os.IBinder window;
        final CoverOwnerState nativeOwner;
        final boolean motion;
        int initialHint=-1;
        boolean initialShown;
        long actionMono=-1;

        WrappedOwner(AudioPlayerActivity a,TextView v,boolean motion) throws Exception {
            activity=a;lyric=v;this.motion=motion;
            hint=a.findViewById(R.id.crownHint);
            window=a.getWindow().getDecorView().getWindowToken();
            nativeOwner=coverOwnerState(a);
            require(hint!=null&&window!=null&&nativeOwner.service!=null&&nativeOwner.current!=null
                    &&nativeOwner.item!=null&&nativeOwner.readable&&!nativeOwner.servicePlaying
                    &&!nativeOwner.nativePlaying&&actualNative(a)==nativeOwner.current,
                    "wrapped fixture lacks a real paused native/lyric owner");
            checkOwner();
        }

        CoverOwnerState checkOwner() throws Exception {
            AudioPlayerActivity a=activity;
            Field page=AudioPlayerActivity.class.getDeclaredField("roundPage");page.setAccessible(true);
            Field resumed=AudioPlayerActivity.class.getDeclaredField("roundResumed");resumed.setAccessible(true);
            Field locked=AudioPlayerActivity.class.getDeclaredField("lockScreenActive");locked.setAccessible(true);
            require(a.hasWindowFocus()&&!a.isFinishing()&&!a.isDestroyed()&&resumed.getBoolean(a)
                    &&!locked.getBoolean(a)&&page.getInt(a)==1&&a.getWindow().getDecorView().getWindowToken()==window
                    &&lyric.getWindowToken()==window&&hint.getWindowToken()==window
                    &&a.findViewById(R.id.lyricLine)==lyric&&a.findViewById(R.id.crownHint)==hint
                    &&a.findViewById(R.id.pageLyric).isShown()&&a.findViewById(R.id.pageLyric).getAlpha()==1f
                    &&!a.findViewById(R.id.pagePlay).isShown()&&!a.findViewById(R.id.pageMore).isShown()
                    &&lyric.isShown(),"wrapped fixture window/active lyric owner changed");
            CoverOwnerState current=coverOwnerState(a);
            require(current.service==nativeOwner.service&&current.current==nativeOwner.current
                    &&actualNative(a)==nativeOwner.current&&current.item==nativeOwner.item
                    &&current.queueGeneration==nativeOwner.queueGeneration&&current.index==nativeOwner.index
                    &&current.resolving==nativeOwner.resolving&&current.readable
                    &&!current.servicePlaying&&!current.nativePlaying&&current.duration==nativeOwner.duration
                    &&Math.abs(current.position-nativeOwner.position)<=150,
                    "wrapped fixture paused native owner/clock changed");
            require((com.RobinNotBad.BiliClient.ui.theme.DesignTokens.duration(190)>0)==motion,
                    "wrapped fixture actual motion preference changed");
            return current;
        }

        void observeOriginalAction() throws Exception {
            checkOwner();
            initialHint=hint.getVisibility();initialShown=hint.isShown();
            actionMono=SystemClock.elapsedRealtime();
            // All three existing actions actually select a different lyric.
            // scrollRoundLyrics synchronously shows the hint on that change,
            // including the existing motion-off crown branch. Do not reveal it
            // with a second gesture or certify disappearance if never observed.
            require(initialHint==View.VISIBLE&&initialShown,
                    "real changed lyric did not visibly show its crown hint");
        }

        String ownerReceipt(CoverOwnerState state) {
            return System.identityHashCode(state.service)+","+System.identityHashCode(state.current)+","
                    +System.identityHashCode(state.item)+","+state.queueGeneration+","+state.index+","+state.resolving+","
                    +System.identityHashCode(window)+","+System.identityHashCode(lyric)+","+state.position+","+state.duration;
        }
    }

    private static WrappedOwner beforeWrappedAction(Instrumentation inst,AudioPlayerActivity player,
                                                    TextView lyric,boolean motion) throws Exception {
        WrappedOwner[] owner={null};
        ui(inst,()->owner[0]=new WrappedOwner(player,lyric,motion));
        return owner[0];
    }

    private static final class WrappedSample {
        CoverOwnerState owner;
        int hintVisibility;
        boolean hintShown;
        long mono;
        TextMask focus,context;
        String detail="";
        boolean gone(){return hintVisibility==View.GONE&&!hintShown;}
    }

    private static WrappedSample wrappedSample(WrappedOwner owner,String expected,boolean boundary,
                                               boolean makeMasks) throws Exception {
        WrappedSample sample=new WrappedSample();
        sample.owner=owner.checkOwner();
        sample.hintVisibility=owner.hint.getVisibility();sample.hintShown=owner.hint.isShown();
        sample.mono=SystemClock.elapsedRealtime();
        if(sample.gone()&&makeMasks){
            String actual=owner.lyric.getText().toString();
            require(actual.contains("fixture line")&&actual.contains("second line")&&actual.contains("third"),
                    "centered lyric viewport dropped its surrounding rows");
            require(owner.lyric.getParent() instanceof com.RobinNotBad.BiliClient.ui.widget.FocusedLyricFrame,
                    "service-backed lyric viewport lost focused layout");
            String[] detail={""};
            sample.focus=centeredLyricMask(owner.lyric,expected,true,boundary,detail);
            sample.context=visibleLyricContextMask(owner.lyric);
            sample.detail=detail[0];
        }
        return sample;
    }

    private static boolean sameWrappedMask(TextMask first,TextMask second) {
        if(first==null||second==null||!first.bounds.equals(second.bounds)||!Arrays.equals(first.ink,second.ink)
                ||!first.geometryReceipt.equals(second.geometryReceipt))return false;
        if(first.focusRows==null||second.focusRows==null)return first.focusRows==null&&second.focusRows==null;
        if(first.focusRows.length!=second.focusRows.length)return false;
        for(int i=0;i<first.focusRows.length;i++)
            if(!sameWrappedMask(first.focusRows[i],second.focusRows[i]))return false;
        return true;
    }

    private static String hexDigest(byte[] bytes) {
        StringBuilder hex=new StringBuilder(bytes.length*2);
        for(byte b:bytes){int n=b&255;hex.append(Character.forDigit(n>>>4,16)).append(Character.forDigit(n&15,16));}
        return hex.toString();
    }

    private static String sha256(String value) throws Exception {
        return hexDigest(java.security.MessageDigest.getInstance("SHA-256").digest(value.getBytes("UTF-8")));
    }

    /** Hash the exact PNG bytes written to the existing base64 evidence file,
     * not a second compression or a reference mask. The host checks both originals. */
    private static String writeWrappedFrame(Instrumentation inst,android.graphics.Bitmap bitmap,String label) throws Exception {
        java.security.MessageDigest digest=java.security.MessageDigest.getInstance("SHA-256");
        File file=new File(inst.getTargetContext().getFilesDir(),"au-animation-"+label+".b64");
        try(java.io.FileOutputStream raw=new java.io.FileOutputStream(file);
            java.security.DigestOutputStream stream=new java.security.DigestOutputStream(
                    new android.util.Base64OutputStream(raw,android.util.Base64.NO_WRAP),digest)){
            require(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,stream),"save actual quiet lyric screenshot");
        }
        return hexDigest(digest.digest());
    }

    private static final class WrappedFrame {
        android.graphics.Bitmap bitmap;
        WrappedSample pre,post;
        long quietSince,begin,end;
        int attempt,gridBright;
        double[] focusScore,contextScore;
        double minRowScore,minRowContrast;
        String geometry;
        String receipt(WrappedOwner owner,String stage,int seq,long start,String png) throws Exception {
            return "LYRIC_WRAPPED_FRAME stage="+stage+" seq="+seq+" attempt="+attempt
                    +" action="+owner.actionMono+" initialHint="+owner.initialHint+" initialShown="+owner.initialShown
                    +" start="+start+" quiet="+quietSince+" pre="+pre.mono+" begin="+begin+" end="+end+" post="+post.mono
                    +" hintPre="+pre.hintVisibility+" shownPre="+pre.hintShown
                    +" hintPost="+post.hintVisibility+" shownPost="+post.hintShown+" motion="+owner.motion
                    +" anchor="+owner.ownerReceipt(owner.nativeOwner)+" before="+owner.ownerReceipt(pre.owner)
                    +" after="+owner.ownerReceipt(post.owner)+" page=lyric paused=true focusSame=true"
                    +" geometry="+sha256(geometry)+" png="+png+" gridBright="+gridBright
                    +" score="+focusScore[0]+" contrast="+focusScore[1]
                    +" contextScore="+contextScore[0]+" contextContrast="+contextScore[1]
                    +" minRowScore="+minRowScore+" minRowContrast="+minRowContrast;
        }
    }

    private static void actualWrappedStatus(Instrumentation inst,String receipt) {
        Bundle result=new Bundle();result.putString("stream","\n"+receipt+"\n");
        inst.sendStatus(2,result);android.util.Log.i("AU-QA",receipt);
    }

    /** Existing hint feedback remains visible for its normal lifetime. No
     * dismiss, invalidation, animation override or extra time budget: wait for
     * natural GONE and observe two independently read 240x240 compositor frames,
     * with the same complete focused/context masks and paused owner pre/post. */
    private static void captureQuietWrappedPair(Instrumentation inst,WrappedOwner owner,
                                                String stage,String expected) throws Exception {
        boolean boundary=stage.equals("boundary");
        require(boundary||stage.equals("wrap")||stage.equals("wrap-static"),"unknown wrapped stage");
        require(owner.actionMono>=0,"wrapped stage did not observe its real gesture");
        String page=boundary?"lyrics-wrap-boundary":"lyrics-"+stage, label="queue-"+page;
        long start=SystemClock.elapsedRealtime(),until=start+3500,quietSince=-1;
        String diagnostic="waiting for natural GONE crown hint";
        int attempts=0;
        android.graphics.Bitmap last=null;
        WrappedFrame first=null;
        try {
            while(SystemClock.elapsedRealtime()<until){
                WrappedSample[] before={null};
                ui(inst,()->before[0]=wrappedSample(owner,expected,boundary,true));
                WrappedSample pre=before[0];
                if(!pre.gone()){
                    quietSince=-1;diagnostic="crown hint still shown visibility="+pre.hintVisibility+" shown="+pre.hintShown;
                }else{
                    if(quietSince<0)quietSince=pre.mono;
                    diagnostic=pre.detail;
                    // Observe an additional naturally quiet sample after the
                    // GONE traversal. The real PNGs still require visual review.
                    if(pre.mono-quietSince>=90&&pre.focus!=null&&pre.context!=null&&SystemClock.elapsedRealtime()<until){
                        long begin=SystemClock.elapsedRealtime();
                        android.graphics.Bitmap actual=actualWatchFrame(inst);attempts++;
                        long end=SystemClock.elapsedRealtime();
                        if(actual!=null){
                            if(last!=null&&(first==null||first.bitmap!=last))last.recycle();
                            last=actual;
                            WrappedSample[] after={null};
                            ui(inst,()->after[0]=wrappedSample(owner,expected,boundary,true));
                            WrappedSample post=after[0];
                            if(!post.gone())quietSince=-1;
                            if(post.gone()&&post.mono<=until&&SystemClock.elapsedRealtime()<=until
                                    &&sameWrappedMask(pre.focus,post.focus)&&sameWrappedMask(pre.context,post.context)
                                    &&actual.getWidth()==240&&actual.getHeight()==240){
                                int[] pixels=new int[240*240];actual.getPixels(pixels,0,240,0,0,240,240);
                                int light=0;
                                for(int y=0;y<240;y+=4)for(int x=0;x<240;x+=4){
                                    int c=pixels[y*240+x];
                                    if(Math.max((c>>>16)&255,Math.max((c>>>8)&255,c&255))>=100)light++;
                                }
                                double[] score=glyphScore(pre.focus,pixels),context=glyphScore(pre.context,pixels);
                                double minRowScore=1,minRowContrast=255;
                                for(TextMask row:pre.focus.focusRows){
                                    double[] rowScore=glyphScore(row,pixels);
                                    minRowScore=Math.min(minRowScore,rowScore[0]);
                                    minRowContrast=Math.min(minRowContrast,rowScore[1]);
                                }
                                diagnostic="quiet frame "+label+" attempt="+attempts+" focus="+score[0]+"/"+score[1]
                                        +" context="+context[0]+"/"+context[1]+" rows="+minRowScore+"/"+minRowContrast+" "+pre.detail;
                                if(light>=8&&score[0]>=0.45&&score[1]>=20&&context[0]>=0.45&&context[1]>=20
                                        &&minRowScore>=0.45&&minRowContrast>=20&&SystemClock.elapsedRealtime()<=until){
                                    WrappedFrame frame=new WrappedFrame();frame.bitmap=actual;frame.pre=pre;frame.post=post;
                                    frame.quietSince=quietSince;frame.begin=begin;frame.end=end;frame.attempt=attempts;
                                    frame.gridBright=light;frame.focusScore=score;frame.contextScore=context;
                                    frame.minRowScore=minRowScore;frame.minRowContrast=minRowContrast;
                                    frame.geometry=pre.focus.geometryReceipt;
                                    require(!frame.geometry.isEmpty(),"missing actual wrapped geometry");
                                    if(!boundary)frame.geometry=frame.geometry.replace("LYRIC_WRAPPED_QA ",
                                            "LYRIC_WRAPPED_QA stage="+stage+" ");
                                    if(first!=null&&first.attempt+1==frame.attempt&&first.quietSince==frame.quietSince
                                            &&first.post.mono<frame.pre.mono&&first.geometry.equals(frame.geometry)
                                            &&sameWrappedMask(first.post.focus,frame.pre.focus)
                                            &&sameWrappedMask(first.post.context,frame.pre.context)){
                                        String firstHash=writeWrappedFrame(inst,first.bitmap,label+"-first");
                                        String secondHash=writeWrappedFrame(inst,frame.bitmap,label);
                                        actualWrappedStatus(inst,first.receipt(owner,stage,1,start,firstHash));
                                        actualWrappedStatus(inst,frame.receipt(owner,stage,2,start,secondHash));
                                        actualWrappedStatus(inst,frame.geometry+" minRowScore="+minRowScore+" minRowContrast="+minRowContrast);
                                        return;
                                    }
                                    if(first!=null&&first.bitmap!=last)first.bitmap.recycle();
                                    first=frame;
                                    SystemClock.sleep(Math.min(90,Math.max(0,until-SystemClock.elapsedRealtime())));
                                    continue;
                                }
                            }else diagnostic="quiet frame changed hint/focus/geometry or exceeded original deadline "+pre.detail+" / "+post.detail;
                        }else diagnostic="missing actual compositor frame";
                    }
                }
                // A visible hint, null frame, changed owner/focus/mask or failed
                // compositor score always breaks the consecutive-pair witness.
                if(first!=null&&first.bitmap!=last)first.bitmap.recycle();
                first=null;
                SystemClock.sleep(Math.min(90,Math.max(0,until-SystemClock.elapsedRealtime())));
            }
            if(last!=null)writeAnimatedFrame(inst,last,label+"-failure");
            android.util.Log.e("AU-QA","no quiet wrapped compositor pair "+diagnostic);
            throw new AssertionError("no quiet wrapped compositor pair: "+diagnostic);
        } finally {
            if(first!=null&&first.bitmap!=last)first.bitmap.recycle();
            if(last!=null)last.recycle();
        }
    }

    private static void animatedLyrics(Instrumentation inst, Activity a, Class<?> owner) throws Exception {
        awaitPage(inst,a,R.id.pagePlay,R.id.pageMore);
        View page=a.findViewById(R.id.pageLyric);
        java.util.concurrent.atomic.AtomicBoolean moved=new java.util.concurrent.atomic.AtomicBoolean();
        android.view.ViewTreeObserver.OnPreDrawListener observer=()->{
            if (page.isShown() && (Math.abs(page.getTranslationX())>0.5f || page.getAlpha()<0.99f)) moved.set(true);
            return true;
        };
        ui(inst,()->page.getViewTreeObserver().addOnPreDrawListener(observer));
        try {
            tap(inst,a.findViewById(R.id.tabLyric),false,.5f);
            awaitPage(inst,a,R.id.pageLyric,R.id.pagePlay);
            require(moved.get(),"animation-on transition never rendered a displaced or fading frame");
        } finally { ui(inst,()->page.getViewTreeObserver().removeOnPreDrawListener(observer)); }
        // Wait for the actual parsed lyrics, not merely for a page view to exist.
        int lyricId=owner==MusicPlayerActivity.class?R.id.lyricText:R.id.lyricLine;
        TextView lyric=a.findViewById(lyricId);
        long until=SystemClock.elapsedRealtime()+4000;
        boolean[] visible={false};
        do {
            ui(inst,()-> visible[0]=lyric.getText().toString().contains("fixture line"));
            if (visible[0]) break; SystemClock.sleep(50);
        } while(SystemClock.elapsedRealtime()<until);
        require(visible[0],"fixture lyrics not rendered");
        captureAnimatedPage(inst,a,"lyrics",lyric,"fixture line");
        Rect screen=new Rect();ui(inst,()->require(a.findViewById(R.id.roundRoot).getGlobalVisibleRect(screen),"root invisible"));
        String first = highlighted(inst,lyric);
        bentLyricGesture(inst,screen);
        ui(inst,()->require(page.isShown() && manual(a,owner),"vertical lyric drag was lost/stolen by horizontal paging"));
        require(!highlighted(inst,lyric).equals(first),"real vertical gesture did not change selected lyric");
        // A distinct horizontal gesture must work after UP released the direction lock.
        swipe(inst,screen.centerX()-screen.width()/3,screen.centerY(),screen.centerX()+screen.width()/3,screen.centerY());
        awaitPage(inst,a,R.id.pagePlay,R.id.pageLyric);
    }

    private static void requireWatchViewport(Activity a) {
        android.util.DisplayMetrics metrics = new android.util.DisplayMetrics();
        a.getWindowManager().getDefaultDisplay().getRealMetrics(metrics);
        require(metrics.widthPixels == 240 && metrics.heightPixels == 240, "not a 240x240 fixture");
        int expectedDpi=288;
        require(a.getResources().getDisplayMetrics().densityDpi==expectedDpi,
                "fixture zoom not applied: expected "+expectedDpi+", actual "+a.getResources().getDisplayMetrics().densityDpi);
    }

    /** Hit the old destructive menu row while it is still drawn during leave animation. */
    private static void rejectStaleOverlayTap(Instrumentation inst, Activity a, Class<?> owner,
                                              String dangerousLabel) throws Exception {
        awaitPage(inst,a,R.id.pagePlay,R.id.pageMore);
        tap(inst,a.findViewById(R.id.btnMore),false,.5f);
        View overlay=a.findViewById(R.id.pageMore);
        ViewGroup list=a.findViewById(R.id.moreList);
        Field menuField=owner.getDeclaredField("roundMorePage");menuField.setAccessible(true);
        Field logicalPage=owner.getDeclaredField("roundPage");logicalPage.setAccessible(true);
        // A coarse input stream may have only one large MOVE between DOWN and UP. Verify
        // overshoot is consumed, rather than anchoring at the already-travelled position.
        SystemClock.sleep(com.RobinNotBad.BiliClient.ui.theme.DesignTokens.duration(200)+80L);
        Rect area=new Rect();int[] before={-1};
        ui(inst,()->{
            com.RobinNotBad.BiliClient.util.RoundMorePage menu=(com.RobinNotBad.BiliClient.util.RoundMorePage)menuField.get(a);
            before[0]=menu.getSelected();
            require(list.getGlobalVisibleRect(area)&&area.height()>=80,"more gesture target too small");
        });
        long gesture=SystemClock.uptimeMillis();
        for(int action:new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_MOVE,MotionEvent.ACTION_UP}) {
            int y=area.centerY()+(action==MotionEvent.ACTION_DOWN?36:-36);
            MotionEvent e=MotionEvent.obtain(gesture,SystemClock.uptimeMillis(),action,area.centerX(),y,0);
            e.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            try {inst.sendPointerSync(e);} finally {e.recycle();}
        }
        ui(inst,()->{
            com.RobinNotBad.BiliClient.util.RoundMorePage menu=(com.RobinNotBad.BiliClient.util.RoundMorePage)menuField.get(a);
            require(menu.getSelected()>before[0],"single large MOVE lost its overshoot");
        });
        ui(inst,()->{
            com.RobinNotBad.BiliClient.util.RoundMorePage menu=(com.RobinNotBad.BiliClient.util.RoundMorePage)menuField.get(a);
            require(logicalPage.getInt(a)==2,"more page not active");
            for(int i=0;i<16 && !dangerousLabel.equals(menu.getItems().get(menu.getSelected()).label);i++) {
                MotionEvent ev=crown(1);
                try {require(a.dispatchGenericMotionEvent(ev),"more crown not consumed");} finally {ev.recycle();}
            }
            require(dangerousLabel.equals(menu.getItems().get(menu.getSelected()).label),"danger row not reachable via crown");
        });
        View row=list.getChildAt(list.getChildCount()/2);
        TextView label=row.findViewById(R.id.moreRowLabel);
        boolean[] settled={false};long until=SystemClock.elapsedRealtime()+3000;
        do {
            ui(inst,()->settled[0]=dangerousLabel.contentEquals(label.getText()) && row.getTranslationY()==0f
                    && overlay.getTranslationY()==0f && overlay.getAlpha()==1f);
            if(settled[0])break;SystemClock.sleep(40);
        } while(SystemClock.elapsedRealtime()<until);
        require(settled[0],"danger row not rendered at center before back");
        captureAnimatedPage(inst,a,"more",label,dangerousLabel);
        // Observe the actual framework dispatch, not performClick nor a click after animations end.
        boolean[] delivered={false,false};int[] xy={0,0};
        boolean queuePage=owner==AudioPlayerActivity.class;
        Object current=song(a);
        ui(inst,()->{
            row.setOnTouchListener((v,event)->{
                if(overlay.isShown()) {
                    try {
                        if(logicalPage.getInt(a)==0){
                            if(event.getActionMasked()==MotionEvent.ACTION_DOWN)delivered[0]=true;
                            if(event.getActionMasked()==MotionEvent.ACTION_UP)delivered[1]=true;
                        }
                    }catch(IllegalAccessException e){throw new AssertionError(e);}
                }
                return false;
            });
            a.onBackPressed();
            Rect bounds=new Rect();require(logicalPage.getInt(a)==0 && overlay.isShown() && row.getGlobalVisibleRect(bounds),"did not enter visible outgoing overlay window");
            xy[0]=bounds.centerX();xy[1]=bounds.centerY();
        });
        try {
            long down=SystemClock.uptimeMillis();
            for(int action:new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP}) {
                MotionEvent event=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,xy[0],xy[1],0);
                event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
                try {inst.sendPointerSync(event);}finally {event.recycle();}
            }
            inst.waitForIdleSync();
            ui(inst,()->require(delivered[0] && delivered[1],"old row never received actual leaving tap; not a valid regression"));
            require(!a.isFinishing() && !a.isDestroyed(),"stale action closed the playback page");
            if(queuePage)require(AudioPlayerService.isRunning() && song(a)==current,"stale action stopped or replaced the queue");
            awaitPage(inst,a,R.id.pagePlay,R.id.pageMore);
            ui(inst,()->require(overlay.getTranslationY()==0f && overlay.getAlpha()==1f,"outgoing visual not reset"));
        } finally {ui(inst,()->row.setOnTouchListener(null));}
        android.util.Log.i("AU-QA","stale overlay tap rejected on "+owner.getSimpleName()+" label="+dangerousLabel);
    }

    private static boolean manual(Activity a, Class<?> owner) throws Exception {
        Field f=owner.getDeclaredField("lyricFocus"); f.setAccessible(true);
        return ((RoundLyricFocus)f.get(a)).isManual(SystemClock.uptimeMillis());
    }

    private static TextView lyricView(Activity a) {
        return a.findViewById(a instanceof MusicPlayerActivity?R.id.lyricText:R.id.lyricLine);
    }

    /** The actual bold centered lyric rendered by the real UI, not a setter or a test-injected index. */
    private static String highlighted(Instrumentation inst,TextView lyric) throws Exception {
        String[] selected={""};
        ui(inst,()->{
            CharSequence c=lyric.getText();
            if (!(c instanceof Spanned)) return;
            Spanned sp=(Spanned)c;
            for(StyleSpan s:sp.getSpans(0,sp.length(),StyleSpan.class)) {
                if(s.getStyle()==Typeface.BOLD) {
                    require(selected[0].isEmpty(),"multiple selected lyric rows");
                    selected[0]=sp.subSequence(sp.getSpanStart(s),sp.getSpanEnd(s)).toString();
                }
            }
        });
        require(!selected[0].isEmpty(),"no actual highlighted lyric");
        return selected[0];
    }

    private static String expectedLine(long position) {
        return position<3000?"fixture line":position<6000?"second line":position<9000?"third line":"fourth line";
    }

    private static void awaitRoundPlay(Instrumentation inst,Activity a) throws Exception {
        awaitRoundPlay(inst,a,null);
    }
    private static void awaitRoundPlay(Instrumentation inst,Activity a,FocusFailure diagnostic) throws Exception {
        awaitPage(inst,a,R.id.pagePlay,R.id.pageMore);
        awaitPage(inst,a,R.id.pagePlay,R.id.pageLyric);
        awaitTargetFocus(inst,a.findViewById(R.id.pagePlay),diagnostic);
        PlayerMoreSortTouch.ownedWindow(inst,a);
    }

    private static Rect reachPlay(Instrumentation inst, Activity a, View child) throws Exception {
        awaitRoundPlay(inst,a);
        awaitTargetFocus(inst,child);
        if(child instanceof android.widget.ImageView)
            return com.RobinNotBad.BiliClient.service.StandaloneQueueDeviceAcceptance.settledImageControl(inst,a,child);
        Rect visible=PlayerMoreSortTouch.visible(inst,a,child);
        if(visible!=null && visible.height()>=Math.min(24,child.getHeight()))return visible;
        // The existing compact-player code inserts a real ScrollView only if clipped.
        // Await that actual layout, not a test-created container or requestRectangleOnScreen.
        View[] scroll={null};
        PlayerMoreSortTouch.await(()->{
            ui(inst,()->{
                for(View n=child;n!=null;n=n.getParent() instanceof View?(View)n.getParent():null)
                    if(n instanceof ScrollView){scroll[0]=n;break;}
            });
            return scroll[0]!=null;
        },2500,"play target clipped without a real scrollable ancestor");
        return PlayerMoreSortTouch.reachable(inst,a,child,scroll[0]);
    }

    private static void tapTab(Instrumentation inst, Activity a, int tab, int target, int hidden) throws Exception {
        View v=a.findViewById(tab);
        Rect bounds=PlayerMoreSortTouch.visible(inst,a,v);
        require(bounds!=null,"tab not visibly reachable");
        PlayerMoreSortTouch.tap(inst,bounds);
        awaitPage(inst,a,target,hidden);
    }

    private static void ensurePaused(Instrumentation inst,Activity a) throws Exception {
        ensurePaused(inst,a,null);
    }
    private static void ensurePaused(Instrumentation inst,Activity a,FocusFailure diagnostic) throws Exception {
        awaitRoundPlay(inst,a,diagnostic);
        if(playing(a)) {
            IjkMediaPlayer owner=actualNative(a);
            Rect hit=reachPlay(inst,a,a.findViewById(R.id.btnPlay));
            require(actualNative(a)==owner&&playing(a),"actual native pause owner changed before physical input");
            PlayerMoreSortTouch.tap(inst,hit);
            PlayerMoreSortTouch.await(()->actualNative(a)==owner&&!playing(a)&&!owner.isPlaying(),3500,"actual pause not applied");
        }
    }

    private static IjkMediaPlayer actualNative(Activity a) throws Exception {
        if(a instanceof MusicDeviceAcceptance.FixturePage)return ((MusicDeviceAcceptance.FixturePage)a).gainTarget;
        Field service=AudioPlayerService.class.getDeclaredField("sInstance");
        service.setAccessible(true);
        Object instance=service.get(null);
        require(instance!=null,"no current real audio service");
        Field player=AudioPlayerService.class.getDeclaredField("player");
        player.setAccessible(true);
        IjkMediaPlayer current=(IjkMediaPlayer)player.get(instance);
        require(current!=null,"no actual native audio player");
        return current;
    }

    private static long nativeClock(Activity a) throws Exception { return actualNative(a).getCurrentPosition(); }

    private static int seekByTouch(Instrumentation inst, Activity a, float ratio) throws Exception {
        SeekBar bar=a.findViewById(R.id.seekBar);
        reachPlay(inst,a,bar);
        int[] target={0,0,0},last={Integer.MIN_VALUE,Integer.MIN_VALUE,-1};
        int seekWindow=PlayerMoreSortTouch.ownedWindow(inst,a);
        // The tiny layout physically scrolls the play button and bar in and out of view.
        // Do not tap a transient coordinate from an earlier ScrollView layout.
        PlayerMoreSortTouch.await(()->{
            Rect visible=PlayerMoreSortTouch.visible(inst,a,bar);
            if(visible==null){last[2]=-1;return false;}
            boolean[] stable={false};
            ui(inst,()->{
                int[] xy=new int[2];bar.getLocationOnScreen(xy);
                int usable=bar.getWidth()-bar.getPaddingLeft()-bar.getPaddingRight();
                if(usable<12||bar.getMax()<10000){last[2]=-1;return;}
                target[0]=xy[0]+bar.getPaddingLeft()+Math.round(usable*ratio);
                target[1]=visible.centerY();target[2]=Math.round(bar.getMax()*ratio);
                stable[0]=visible.contains(target[0],target[1])&&bar.isEnabled()
                        &&java.util.Arrays.equals(last,target);
                System.arraycopy(target,0,last,0,3);
            });
            return stable[0]&&PlayerMoreSortTouch.currentWindow(inst,a)==seekWindow;
        },2500,"seek track did not stabilize at the actual touch coordinate");
        IjkMediaPlayer nativeOwner=actualNative(a);
        long clockBefore=nativeOwner.getCurrentPosition();
        boolean queue=a instanceof AudioPlayerActivity;
        Field gesture=(queue?AudioPlayerActivity.class:MusicPlayerActivity.class).getDeclaredField("roundSeekOwner");
        gesture.setAccessible(true);
        int[] queueRevision={-1,-1};Object[] service={null};Field revision;
        if(queue){
            Field singleton=AudioPlayerService.class.getDeclaredField("sInstance");singleton.setAccessible(true);
            revision=AudioPlayerService.class.getDeclaredField("seekRevision");revision.setAccessible(true);
            ui(inst,()->{service[0]=singleton.get(null);queueRevision[0]=revision.getInt(service[0]);});
        }else revision=null;
        ui(inst,()->require(gesture.get(a)==null&&actualNative(a)==nativeOwner,"stale native seek before DOWN"));
        long down=SystemClock.uptimeMillis();boolean[] bound={false},cleared={false};
        PlayerMoreSortTouch.event(inst,down,MotionEvent.ACTION_DOWN,target[0],target[1]);
        try{ui(inst,()->{
            Object token=gesture.get(a);
            if(!queue){bound[0]=token==nativeOwner;return;}
            if(token==null||actualNative(a)!=nativeOwner)return;
            Field player=token.getClass().getDeclaredField("nativePlayer");
            Field endpoint=token.getClass().getDeclaredField("service");
            Field rev=token.getClass().getDeclaredField("revision");
            player.setAccessible(true);endpoint.setAccessible(true);rev.setAccessible(true);
            bound[0]=player.get(token)==nativeOwner&&endpoint.get(token)==service[0]
                    &&rev.getInt(token)==queueRevision[0]&&revision.getInt(service[0])==queueRevision[0];
        });}
        finally{PlayerMoreSortTouch.event(inst,down,MotionEvent.ACTION_UP,target[0],target[1]);}
        int[] progress={-1};ui(inst,()->{
            progress[0]=bar.getProgress();cleared[0]=gesture.get(a)==null;
            if(queue)queueRevision[1]=revision.getInt(service[0]);
        });
        String evidence="surface="+(queue?"queue":"music")+" window="+seekWindow+" xy="+target[0]+","+target[1]
                +" boundDown="+bound[0]+" clearedUp="+cleared[0]+" seekRevision="+queueRevision[0]+"->"+queueRevision[1]
                +" barAfter="+progress[0]+" target="+target[2]+" nativeBefore="+clockBefore;
        android.util.Log.i("AU-QA","ROUND_SEEK_TOUCH "+evidence);
        require(bound[0]&&cleared[0]&&(!queue||queueRevision[1]==queueRevision[0]+1),
                "physical seek did not reach the same native owner: "+evidence);
        try{
            PlayerMoreSortTouch.await(()->actualNative(a)==nativeOwner && Math.abs(nativeClock(a)-target[2])<=800,4500,
                    "actual native seek did not reach requested region "+target[2]);
        }catch(AssertionError failure){
            throw new AssertionError(failure.getMessage()+" "+evidence+" sameNative="+(actualNative(a)==nativeOwner)
                    +" nativeAfter="+nativeClock(a),failure);
        }
        android.util.Log.i("AU-QA","ROUND_LYRIC_SEEK target="+target[2]+" observed="+nativeClock(a)+" xy="+target[0]+","+target[1]);
        return target[2];
    }

    private static void verticalHold(Instrumentation inst, Rect screen, long down) {
        int x=screen.centerX(), y0=screen.centerY()+screen.height()/4, y1=screen.centerY()-screen.height()/4;
        PlayerMoreSortTouch.event(inst,down,MotionEvent.ACTION_DOWN,x,y0);
        for(int i=1;i<=8;i++) {
            PlayerMoreSortTouch.event(inst,down,MotionEvent.ACTION_MOVE,x,y0+(y1-y0)*i/8f);
            SystemClock.sleep(25);
        }
    }

    private static void verifyRefocus(Instrumentation inst, Activity a, Class<?> owner) throws Exception {
        awaitPage(inst,a,R.id.pagePlay,R.id.pageMore);
        ensurePaused(inst,a);
        seekByTouch(inst,a,.06f);
        PlayerMoreSortTouch.tap(inst,reachPlay(inst,a,a.findViewById(R.id.btnPlay)));
        PlayerMoreSortTouch.await(()->playing(a),3500,"cannot observe real playing lyric clock");
        tapTab(inst,a,R.id.tabLyric,R.id.pageLyric,R.id.pagePlay);
        TextView lyric=lyricView(a);
        Rect screen=new Rect();ui(inst,()->require(a.findViewById(R.id.roundRoot).getGlobalVisibleRect(screen),"lyric root hidden"));
        // The existing real bent gesture exercises absolute reading during the moving native clock.
        String before=highlighted(inst,lyric);
        long oldClock=nativeClock(a);
        bentLyricGesture(inst,screen);
        String anchored=highlighted(inst,lyric);
        require(!anchored.equals(before),"no manual selected lyric change");
        PlayerMoreSortTouch.await(()->nativeClock(a)>=oldClock+3200,4200,"native clock did not cross a fixture lyric boundary");
        require(highlighted(inst,lyric).equals(anchored),"manual lyric drifted with the real native clock");
        tapTab(inst,a,R.id.tabPlay,R.id.pagePlay,R.id.pageLyric);
        ensurePaused(inst,a);
        // A real accepted seek replaces the still-manual reading anchor, including backward seeks.
        seekByTouch(inst,a,.82f);
        tapTab(inst,a,R.id.tabLyric,R.id.pageLyric,R.id.pagePlay);
        final String sought=expectedLine(nativeClock(a));
        PlayerMoreSortTouch.await(()->highlighted(inst,lyric).equals(sought),3500,"actual seek did not refocus current native lyric");
        ui(inst,()->require(!manual(a,owner),"accepted seek still has manual lyric ownership"));
        captureAnimatedPage(inst,a,"lyrics-seek",lyric,sought);

        tapTab(inst,a,R.id.tabPlay,R.id.pagePlay,R.id.pageLyric);
        seekByTouch(inst,a,.06f);
        tapTab(inst,a,R.id.tabLyric,R.id.pageLyric,R.id.pagePlay);
        final String playingLine=expectedLine(nativeClock(a));
        PlayerMoreSortTouch.await(()->highlighted(inst,lyric).equals(playingLine),3500,"seek-back lyric did not settle");
        long down=SystemClock.uptimeMillis();
        verticalHold(inst,screen,down);
        final String held=highlighted(inst,lyric);
        require(!held.equals(playingLine),"manual hold did not change actual highlighted line");
        SystemClock.sleep(5200);
        require(held.equals(highlighted(inst,lyric)),"manual focus expired while finger still down");
        PlayerMoreSortTouch.event(inst,down,MotionEvent.ACTION_UP,screen.centerX(),screen.centerY()-screen.height()/4);
        long released=SystemClock.uptimeMillis();
        captureAnimatedPage(inst,a,"lyrics-manual",lyric,held);
        SystemClock.sleep(Math.max(0,released+4100-SystemClock.uptimeMillis()));
        require(held.equals(highlighted(inst,lyric)),"manual focus expired before five seconds after release");
        ui(inst,()->{
            MotionEvent fractional=crown(.08f);
            try { require(a.dispatchGenericMotionEvent(fractional),"fractional rotary sample not handled"); }
            finally { fractional.recycle(); }
        });
        // Past the old release deadline, but before the renewed fractional-crown deadline.
        SystemClock.sleep(1200);
        require(held.equals(highlighted(inst,lyric)),"fractional rotary operation failed to extend focus");
        PlayerMoreSortTouch.await(()->highlighted(inst,lyric).equals(playingLine),5600,"5-second refocus did not return to the actual playing line");
        ui(inst,()->require(!manual(a,owner),"focus timer still manual after refocus"));
        captureAnimatedPage(inst,a,"lyrics-follow",lyric,playingLine);
        // A genuinely interrupted seek must neither seek the native player nor reset a manual lyric.
        bentLyricGesture(inst,screen);
        String manualLine=highlighted(inst,lyric);
        require(!manualLine.equals(playingLine),"cancelled-seek fixture lacks actual manual anchor");
        tapTab(inst,a,R.id.tabPlay,R.id.pagePlay,R.id.pageLyric);
        SeekBar cancelBar=a.findViewById(R.id.seekBar);
        Rect cancelHit=reachPlay(inst,a,cancelBar);
        IjkMediaPlayer nativeOwner=actualNative(a);
        long originalClock=nativeClock(a);
        int x0=cancelHit.left+cancelHit.width()/4,x1=cancelHit.right-cancelHit.width()/5, y=cancelHit.centerY();
        long cancelledDown=SystemClock.uptimeMillis();
        PlayerMoreSortTouch.event(inst,cancelledDown,MotionEvent.ACTION_DOWN,x0,y);
        for(int step=1;step<=6;step++) {
            PlayerMoreSortTouch.event(inst,cancelledDown,MotionEvent.ACTION_MOVE,x0+(x1-x0)*step/6f,y);
            SystemClock.sleep(25);
        }
        PlayerMoreSortTouch.event(inst,cancelledDown,MotionEvent.ACTION_CANCEL,x1,y);
        SystemClock.sleep(300);
        require(actualNative(a)==nativeOwner && Math.abs(nativeClock(a)-originalClock)<=250,
                "cancelled real seek changed native playback clock/owner");
        tapTab(inst,a,R.id.tabLyric,R.id.pageLyric,R.id.pagePlay);
        require(manualLine.equals(highlighted(inst,lyric)),"cancelled seek lost actual manual lyric anchor");
        ui(inst,()->require(manual(a,owner),"cancelled seek reset manual state"));
        tapTab(inst,a,R.id.tabPlay,R.id.pagePlay,R.id.pageLyric);
    }

    private static void actualSortFrame(Instrumentation inst,android.graphics.Bitmap frame,String name) throws Exception {
        require(frame!=null && frame.getWidth()==240 && frame.getHeight()==240,"wrong original sorting frame");
        writeAnimatedFrame(inst,frame,name);
    }

    private static void twoPointer(Instrumentation inst,long down,int action,int x,int y) {
        MotionEvent.PointerProperties a=new MotionEvent.PointerProperties(), b=new MotionEvent.PointerProperties();
        a.id=0; b.id=1; a.toolType=b.toolType=MotionEvent.TOOL_TYPE_FINGER;
        MotionEvent.PointerCoords c=new MotionEvent.PointerCoords(), d=new MotionEvent.PointerCoords();
        c.x=x;c.y=y;c.pressure=1;c.size=1;
        d.x=x-20;d.y=y-10;d.pressure=1;d.size=1;
        MotionEvent ev=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,2,
                new MotionEvent.PointerProperties[]{a,b},new MotionEvent.PointerCoords[]{c,d},
                0,0,1,1,0,0,InputDevice.SOURCE_TOUCHSCREEN,0);
        try { inst.sendPointerSync(ev); } finally { ev.recycle(); }
    }

    private static void verifyOwnedMoreSort(Instrumentation inst,Activity a,Class<?> owner,SharedPreferences prefs) throws Exception {
        boolean music=owner==MusicPlayerActivity.class;
        PlayerMoreOrder.Target target=music?PlayerMoreOrder.Target.MUSIC:PlayerMoreOrder.Target.AUDIO;
        Class<?> sort=music?MusicPlayerMoreSortActivity.class:AudioPlayerMoreSortActivity.class;
        String surface=music?"music":"queue";
        Object prior=prefs.getAll().get(target.key);
        require(prefs.edit().remove(target.key).commit(),"isolate actual More order");
        try(PlayerMoreSortTouch.Pages routes=new PlayerMoreSortTouch.Pages(inst)) {
            View more=a.findViewById(R.id.btnMore);
            Rect hit=reachPlay(inst,a,more);
            int x=hit.centerX(),y=hit.centerY();
            // Almost five seconds is still a normal short action, not a sort launch.
            long down=SystemClock.uptimeMillis();
            PlayerMoreSortTouch.event(inst,down,MotionEvent.ACTION_DOWN,x,y);
            SystemClock.sleep(Math.max(0,down+4850-SystemClock.uptimeMillis()));
            require(routes.createdCount(sort)==0,"More hold fired early");
            require(SystemClock.uptimeMillis()-down<5000,"4.85-second test overshot actual threshold");
            PlayerMoreSortTouch.event(inst,down,MotionEvent.ACTION_UP,x,y);
            awaitPage(inst,a,R.id.pageMore,R.id.pagePlay);
            require(routes.createdCount(sort)==0,"short More unexpectedly launched sort");
            inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
            awaitPage(inst,a,R.id.pagePlay,R.id.pageMore);

            // A multi-pointer gesture and explicit cancel each invalidate the real queued hold.
            hit=reachPlay(inst,a,more);x=hit.centerX();y=hit.centerY();
            down=SystemClock.uptimeMillis();
            PlayerMoreSortTouch.event(inst,down,MotionEvent.ACTION_DOWN,x,y);
            twoPointer(inst,down,MotionEvent.ACTION_POINTER_DOWN|(1<<MotionEvent.ACTION_POINTER_INDEX_SHIFT),x,y);
            twoPointer(inst,down,MotionEvent.ACTION_POINTER_UP|(1<<MotionEvent.ACTION_POINTER_INDEX_SHIFT),x,y);
            PlayerMoreSortTouch.event(inst,down,MotionEvent.ACTION_UP,x,y);
            down=SystemClock.uptimeMillis();
            PlayerMoreSortTouch.event(inst,down,MotionEvent.ACTION_DOWN,x,y);
            PlayerMoreSortTouch.event(inst,down,MotionEvent.ACTION_CANCEL,x,y);
            // The actual horizontal paging gesture cancels both the pressed button and pending owner.
            down=SystemClock.uptimeMillis();
            PlayerMoreSortTouch.event(inst,down,MotionEvent.ACTION_DOWN,x,y);
            for(int i=1;i<=12;i++){
                PlayerMoreSortTouch.event(inst,down,MotionEvent.ACTION_MOVE,x-(x-10)*i/12f,y);
                SystemClock.sleep(25);
            }
            PlayerMoreSortTouch.event(inst,down,MotionEvent.ACTION_UP,10,y);
            awaitPage(inst,a,R.id.pageLyric,R.id.pagePlay);
            SystemClock.sleep(5200);
            require(routes.createdCount(sort)==0,"cancelled, multi-pointer or departed page launched sort");
            tapTab(inst,a,R.id.tabPlay,R.id.pagePlay,R.id.pageLyric);

            // A real app-owned foreground Activity supersedes input during a pending hold.
            hit=reachPlay(inst,a,more);x=hit.centerX();y=hit.centerY();
            down=SystemClock.uptimeMillis();
            PlayerMoreSortTouch.event(inst,down,MotionEvent.ACTION_DOWN,x,y);
            Activity settings=inst.startActivitySync(new Intent(inst.getTargetContext(),SettingTerminalPlayerActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            try {
                routes.await(inst,SettingTerminalPlayerActivity.class,null);
                SystemClock.sleep(5200);
                require(routes.createdCount(sort)==0,"paused/unfocused owner launched delayed sorting");
                // Do not inject cancellation before the assertion: actual focus/lifecycle must disarm it.
                PlayerMoreSortTouch.event(inst,down,MotionEvent.ACTION_CANCEL,x,y);
            } finally { ui(inst,settings::finish); }
            routes.await(inst,owner,null);

            hit=reachPlay(inst,a,more);x=hit.centerX();y=hit.centerY();
            down=SystemClock.uptimeMillis();
            PlayerMoreSortTouch.event(inst,down,MotionEvent.ACTION_DOWN,x,y);
            Activity sorting=routes.await(inst,sort,null);
            require(SystemClock.uptimeMillis()-down>=5000,"5 second hold fired too early");
            PlayerMoreSortTouch.event(inst,down,MotionEvent.ACTION_UP,x,y);
            require(routes.createdCount(sort)==1 && !prefs.contains(target.key),"hold fired twice or wrote default");
            List<String> order=PlayerMoreSortTouch.swapFirstTwo(inst,sorting,target,
                    (page,stage,frame)->actualSortFrame(inst,frame,surface+"-sort-"+stage));
            PlayerMoreSortTouch.backFromSort(inst,sorting,a,routes);
            require(routes.await(inst,owner,null)==a,"sort did not return to same player");
            PlayerMoreSortTouch.tap(inst,reachPlay(inst,a,more));
            awaitPage(inst,a,R.id.pageMore,R.id.pagePlay);
            ViewGroup list=a.findViewById(R.id.moreList);
            TextView label=list.getChildAt(list.getChildCount()/2).findViewById(R.id.moreRowLabel);
            String expected=music?"播放模式":"播放队列";
            ui(inst,()->require(expected.contentEquals(label.getText()),"sorted first/focused stable ID not honored"));
            ui(inst,()->{
                MotionEvent e=crown(1);
                try { require(a.dispatchGenericMotionEvent(e),"sorted more crown rejected"); }
                finally { e.recycle(); }
            });
            PlayerMoreSortTouch.await(()->{
                boolean[] correct={false};
                ui(inst,()->correct[0]="歌词页".contentEquals(label.getText()));
                return correct[0];
            },3000,"new menu order not actually applied");
            SystemClock.sleep(com.RobinNotBad.BiliClient.ui.theme.DesignTokens.duration(300)+100L);
            captureAnimatedPage(inst,a,"more-order",label,"歌词页");
            Rect sorted=PlayerMoreSortTouch.visible(inst,a,list.getChildAt(list.getChildCount()/2));
            require(sorted!=null,"sorted action not physically reachable");
            PlayerMoreSortTouch.tap(inst,sorted);
            awaitPage(inst,a,R.id.pageLyric,R.id.pageMore);
            tapTab(inst,a,R.id.tabPlay,R.id.pagePlay,R.id.pageLyric);
            require(PlayerMoreOrder.serialize(order).equals(PlayerMoreOrder.stored(target)),"actual menu changed stored order");
            String witness="PLAYER_MORE_QA "+surface+" holdEarly=true holdOnce=true cancelled=true pageOwner=true focusOwner=true realSort=true applied=true refocus=true seekCancel=true";
            Bundle report=new Bundle();report.putString("stream","\n"+witness+"\n");inst.sendStatus(2,report);
        } finally {
            SharedPreferences.Editor e=prefs.edit();
            if(prior instanceof String)e.putString(target.key,(String)prior);else e.remove(target.key);
            require(e.commit(),"restore preexisting fixture menu order");
        }
    }

    private static void rejectReplacedSeekOwner(Instrumentation inst, AudioPlayerActivity a,
                                                Context ctx, File media) throws Exception {
        awaitPage(inst,a,R.id.pagePlay,R.id.pageMore);
        ensurePaused(inst,a);
        SeekBar bar=a.findViewById(R.id.seekBar);
        Rect hit=reachPlay(inst,a,bar);
        int[] xy={0,hit.centerY()};
        ui(inst,()->{
            int[] point=new int[2];bar.getLocationOnScreen(point);
            xy[0]=point[0]+bar.getPaddingLeft()+Math.round((bar.getWidth()-bar.getPaddingLeft()-bar.getPaddingRight())*.9f);
            require(hit.contains(xy[0],xy[1]),"late seek tap target physically hidden");
        });
        Field owner=AudioPlayerActivity.class.getDeclaredField("roundSeekOwner");owner.setAccessible(true);
        Field dragging=AudioPlayerActivity.class.getDeclaredField("dragging");dragging.setAccessible(true);
        IjkMediaPlayer old=actualNative(a);
        long down=SystemClock.uptimeMillis();
        PlayerMoreSortTouch.event(inst,down,MotionEvent.ACTION_DOWN,xy[0],xy[1]);
        Object[] oldOwner={null};
        ui(inst,()->{
            oldOwner[0]=owner.get(a);
            require(oldOwner[0]!=null && !dragging.getBoolean(a),"real DOWN did not capture owner before deferred tracking");
        });
        // Same actual public startQueue route as selecting another playable cached item.
        VideoCard replacement=new VideoCard();
        replacement.aid=918273L;replacement.title="replacement seek owner";replacement.localPath=media.getAbsolutePath();
        AudioPlayerService.startQueue(ctx,Collections.singletonList(replacement),-1,"","fixture replacement");
        PlayerMoreSortTouch.await(()->AudioPlayerService.getCurrentItem()==replacement
                && AudioPlayerService.isPlaying() && actualNative(a)!=old && nativeClock(a)>=300,
                12000,"replacement cached owner did not actually play");
        IjkMediaPlayer current=actualNative(a);
        ui(inst,()->require(owner.get(a)==oldOwner[0] && !dragging.getBoolean(a),
                "old pending touch was not retained for the late-UP regression"));
        long before=nativeClock(a);
        require(before<4500,"replacement clock too late to distinguish rejected old seek");
        PlayerMoreSortTouch.event(inst,down,MotionEvent.ACTION_UP,xy[0],xy[1]);
        SystemClock.sleep(800);
        long after=nativeClock(a);
        ui(inst,()->require(owner.get(a)==null,"late UP never reached the real seek tracking listener"));
        require(actualNative(a)==current && AudioPlayerService.getCurrentItem()==replacement
                && after>=before && after-before<2200 && after<6500,
                "late UP from replaced player sought the new native queue item");
        // This is the moving playback page, not a static sorting frame. Preserve the
        // actual replacement owner and same physical focused app throughout capture.
        awaitRoundPlay(inst,a);
        int window=PlayerMoreSortTouch.ownedWindow(inst,a);
        require(actualNative(a)==current&&AudioPlayerService.getCurrentItem()==replacement,"replacement lost before original frame");
        android.graphics.Bitmap staleFrame=actualWatchFrame(inst);
        try {
            require(PlayerMoreSortTouch.ownedWindow(inst,a)==window&&actualNative(a)==current
                    &&AudioPlayerService.getCurrentItem()==replacement,"replacement lost during original frame");
            actualSortFrame(inst,staleFrame,"queue-stale-seek");
        } finally {if(staleFrame!=null)staleFrame.recycle();}
        Bundle result=new Bundle();
        result.putString("stream","\nPLAYER_MORE_STALE_SEEK queue nativeReplacement=true deferredDown=true lateUp=true rejected=true\n");
        inst.sendStatus(2,result);
        android.util.Log.i("AU-QA","STALE_ROUND_SEEK nativeBefore="+before+" nativeAfter="+after+" targetXY="+xy[0]+","+xy[1]);
    }

    private static IjkMediaPlayer coverNative() throws Exception {
        Field service=AudioPlayerService.class.getDeclaredField("sInstance");service.setAccessible(true);
        Object instance=service.get(null);
        if(instance==null)return null;
        Field current=AudioPlayerService.class.getDeclaredField("currentPlayer");current.setAccessible(true);
        return (IjkMediaPlayer)current.get(instance);
    }

    private static long coverNativeClock(Instrumentation inst,IjkMediaPlayer expected,boolean playing,String stage) throws Exception {
        long[] clock={-1};
        ui(inst,()->{
            IjkMediaPlayer current=coverNative();
            require(current==expected&&expected!=null,"actual native audio owner changed: "+stage
                    +" expected="+System.identityHashCode(expected)+" actual="+System.identityHashCode(current));
            boolean nativePlaying=expected.isPlaying(),servicePlaying=AudioPlayerService.isPlaying();
            clock[0]=expected.getCurrentPosition();
            require(nativePlaying==playing&&servicePlaying==playing,
                    "actual native audio playback changed: "+stage+" service="+servicePlaying
                            +" native="+nativePlaying+" expected="+playing+" clock="+clock[0]);
            require(clock[0]>=0,"native clock unavailable: "+stage);
        });
        return clock[0];
    }

    /** Numeric-only witness of the actual native/service/queue owner. Never
     * log titles, source paths, URLs or credentials from the offline fixture. */
    private static final class CoverOwnerState {
        AudioPlayerService service;
        IjkMediaPlayer current;
        Object item;
        int resolving=-1,index=-1;
        long queueGeneration=-1,position=-1,duration=-1;
        boolean servicePlaying,nativePlaying,readable;
        boolean same(IjkMediaPlayer expected,Object owner) {
            return expected!=null&&current==expected&&owner!=null&&item==owner;
        }
        long remaining(){return position>=0&&duration>=position?duration-position:-1;}
        String receipt(String stage,IjkMediaPlayer expected,Object owner) {
            return "COVER_NATIVE_STATE stage="+stage+" mono="+SystemClock.elapsedRealtime()
                    +" service="+System.identityHashCode(service)+" expected="+System.identityHashCode(expected)
                    +" native="+System.identityHashCode(current)+" song="+System.identityHashCode(item)
                    +" expectedSong="+System.identityHashCode(owner)+" queue="+queueGeneration
                    +" index="+index+" generation="+resolving+" position="+position+" duration="+duration
                    +" remaining="+remaining()+" servicePlaying="+servicePlaying
                    +" nativePlaying="+nativePlaying+" readable="+readable;
        }
    }

    private static CoverOwnerState coverOwnerState(Activity player) throws Exception {
        CoverOwnerState snapshot=new CoverOwnerState();
        Field service=AudioPlayerService.class.getDeclaredField("sInstance");service.setAccessible(true);
        snapshot.service=(AudioPlayerService)service.get(null);
        snapshot.current=coverNative();snapshot.item=song(player);
        com.RobinNotBad.BiliClient.model.AudioQueue queue=com.RobinNotBad.BiliClient.model.AudioQueue.get();
        snapshot.queueGeneration=queue.generation();snapshot.index=queue.getIndex();
        if(snapshot.service!=null){
            Field resolving=AudioPlayerService.class.getDeclaredField("resolvingGeneration");
            resolving.setAccessible(true);snapshot.resolving=resolving.getInt(snapshot.service);
        }
        snapshot.servicePlaying=AudioPlayerService.isPlaying();
        if(snapshot.current!=null)try{
            snapshot.position=snapshot.current.getCurrentPosition();
            snapshot.duration=snapshot.current.getDuration();
            snapshot.nativePlaying=snapshot.current.isPlaying();
            snapshot.readable=snapshot.position>=0&&snapshot.duration>0;
        }catch(RuntimeException ignored){
            // A replacement can be unprepared/released during diagnosis. Keep
            // its real identity and explicit unreadable clocks; do not pass it.
        }
        return snapshot;
    }

    private static void requireCoverOwnerForTouch(CoverOwnerState state,IjkMediaPlayer expected,
                                                   Object owner,boolean playing,String stage) {
        String receipt=state.receipt(stage,expected,owner);
        android.util.Log.i("AU-QA",receipt);
        require(state.same(expected,owner)&&state.readable&&state.servicePlaying==playing
                        &&state.nativePlaying==playing,
                "cover touch lost the actual native owner/playback before input: "+receipt);
        require(state.duration>=60000L&&state.remaining()>=5000L,
                "cover fixture too near native completion before input: "+receipt);
    }

    /** Return actual complete screen hit boxes. Used for both pre-input
     * assertion and read-only receipt at the real Window callback. */
    private static Rect[] coverTransportRects(Activity player) {
        View[] controls={player.findViewById(R.id.btnPrev),player.findViewById(R.id.btnPlay),
                player.findViewById(R.id.btnNext)};
        Rect[] rects=new Rect[3];
        for(int i=0;i<controls.length;i++){
            View v=controls[i];Rect visible=new Rect();int[] xy=new int[2];
            if(v==null||!v.isShown()||!v.isEnabled()||!v.hasWindowFocus()
                    ||!v.getGlobalVisibleRect(visible)||visible.width()!=v.getWidth()
                    ||visible.height()!=v.getHeight())return null;
            v.getLocationOnScreen(xy);
            rects[i]=new Rect(xy[0],xy[1],xy[0]+v.getWidth(),xy[1]+v.getHeight());
        }
        return rects;
    }

    private static boolean disjointTransport(Rect[] boxes) {
        return boxes!=null&&!Rect.intersects(boxes[0],boxes[1])
                &&!Rect.intersects(boxes[0],boxes[2])&&!Rect.intersects(boxes[1],boxes[2]);
    }

    private static String simpleBounds(Rect box) {
        return box.left+","+box.top+","+box.right+","+box.bottom;
    }

    /** One actual center touch only. The previous compositor pair already
     * revealed this stationary control; do not scroll it again or wait for the
     * whole window to become idle while the infinite cover animator is running.
     * Instead bound the target observation and prove real full sibling hit
     * geometry plus a genuine settled themed play disc before injecting input.
     * The temporary Window callback forwards each original event unchanged,
     * without altering any View's onTouch/onClick/gesture listeners. */
    private static void tapCoverTransport(Instrumentation inst,AudioPlayerActivity player,
                                          Object owner,IjkMediaPlayer expected,boolean playing,
                                          CoverPhaseFit.PlayDisk prior,String stage) throws Exception {
        View play=player.findViewById(R.id.btnPlay),cover=player.findViewById(R.id.coverCard);
        awaitTargetFocus(inst,play);
        long until=SystemClock.elapsedRealtime()+2500L;
        Rect[][] confirmed={null};CoverPhaseFit.PlayDisk observed=null;
        android.graphics.Bitmap last=null;
        try{
            do{
                float[] geom=new float[7];int[] colors=new int[2];Rect[][] before={null};
                ui(inst,()->{
                    requireCoverOwnerForTouch(coverOwnerState(player),expected,owner,playing,stage+"-before");
                    before[0]=coverTransportRects(player);
                    require(player.hasWindowFocus()&&disjointTransport(before[0]),
                            "cover transport sibling hit boxes clipped or overlap: "+Arrays.toString(before[0]));
                    require(coverGeometry(cover,play,geom)
                                    &&Math.abs(geom[1]-prior.centerX)<=2d&&Math.abs(geom[2]-prior.centerY)<=2d
                                    &&geom[5]==prior.expectedWidth&&geom[6]==prior.expectedHeight,
                            "cover center changed before actual transport touch");
                    colors[0]=com.RobinNotBad.BiliClient.ui.theme.ThemeManager.getPrimary();
                    colors[1]=com.RobinNotBad.BiliClient.ui.theme.ThemeManager.getOnPrimaryText();
                });
                android.graphics.Bitmap shot=actualWatchFrame(inst);
                if(shot==null){SystemClock.sleep(60);continue;}
                if(last!=null)last.recycle();last=shot;
                boolean[] stable={false};
                ui(inst,()->{
                    CoverOwnerState state=coverOwnerState(player);
                    String receipt=state.receipt(stage+"-observation",expected,owner);
                    android.util.Log.i("AU-QA",receipt);
                    require(state.same(expected,owner),"native owner changed while observing transport: "+receipt);
                    stable[0]=state.readable&&state.servicePlaying==playing&&state.nativePlaying==playing
                            &&player.hasWindowFocus()&&Arrays.equals(before[0],coverTransportRects(player));
                });
                if(!stable[0]||shot.getWidth()!=240||shot.getHeight()!=240){
                    SystemClock.sleep(60);continue;
                }
                int[] pixels=new int[240*240];shot.getPixels(pixels,0,240,0,0,240,240);
                observed=CoverPhaseFit.playDisk(pixels,240,240,geom[1],geom[2],
                        (int)geom[5],(int)geom[6],colors[0],colors[1]);
                if(observed.accepted()){
                    confirmed[0]=before[0];break;
                }
                SystemClock.sleep(60);
            }while(SystemClock.elapsedRealtime()<until);
            require(confirmed[0]!=null&&observed!=null&&observed.accepted(),
                    "no settled actual transport disc before "+stage+": "+observed);
            writeAnimatedFrame(inst,last,"queue-cover-"+stage+"-target");
        }finally{if(last!=null)last.recycle();}

        Rect target=confirmed[0][1];int x=target.centerX(),y=target.centerY();
        final android.view.Window window=player.getWindow();
        android.view.Window.Callback[] original={null},probe={null};
        int[] events={0,0,0,0,0};boolean[] callbackChanged={false};
        Throwable firstFailure=null;
        try{
            ui(inst,()->{
                requireCoverOwnerForTouch(coverOwnerState(player),expected,owner,playing,stage+"-inject");
                require(player.hasWindowFocus()&&Arrays.equals(confirmed[0],coverTransportRects(player)),
                        "actual transport hit geometry changed before one tap");
                original[0]=window.getCallback();require(original[0]!=null,"no active real window callback");
                probe[0]=new androidx.appcompat.view.WindowCallbackWrapper(original[0]){
                    @Override public boolean dispatchTouchEvent(MotionEvent event){
                        int action=event.getActionMasked();
                        Rect[] boxes=coverTransportRects(player);
                        int rawX=Math.round(event.getRawX()),rawY=Math.round(event.getRawY());
                        String hit="none";
                        if(boxes!=null){
                            if(!disjointTransport(boxes))hit="overlap";
                            else for(int i=0;i<boxes.length;i++)if(boxes[i].contains(rawX,rawY))
                                hit=new String[]{"prev","play","next"}[i];
                        }
                        boolean relevant=action==MotionEvent.ACTION_DOWN||action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL;
                        if(relevant){
                            if(action==MotionEvent.ACTION_DOWN)events[0]++;
                            if(action==MotionEvent.ACTION_UP)events[1]++;
                            if(action==MotionEvent.ACTION_CANCEL)events[2]++;
                            if(!"play".equals(hit)||rawX!=x||rawY!=y||!Arrays.equals(confirmed[0],boxes))events[3]++;
                        }
                        boolean handled=super.dispatchTouchEvent(event);
                        if(relevant){
                            if(handled)events[4]++;
                            String kind=action==MotionEvent.ACTION_DOWN?"down":action==MotionEvent.ACTION_UP?"up":"cancel";
                            android.util.Log.i("AU-QA","COVER_TOUCH_EVENT stage="+stage+" action="+kind
                                    +" hit="+hit+" x="+rawX+" y="+rawY+" eventMono="+event.getEventTime()
                                    +" receiveMono="+SystemClock.elapsedRealtime()+" handled="+handled);
                        }
                        return handled;
                    }
                };
                window.setCallback(probe[0]);
                android.util.Log.i("AU-QA","COVER_TOUCH_TARGET stage="+stage+" mono="+SystemClock.elapsedRealtime()
                        +" x="+x+" y="+y+" prev="+simpleBounds(confirmed[0][0])+" play="+simpleBounds(target)
                        +" next="+simpleBounds(confirmed[0][2]));
            });
            long start=SystemClock.elapsedRealtime(),down=SystemClock.uptimeMillis();
            for(int action:new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP}){
                MotionEvent event=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,x,y,0);
                event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
                try{inst.sendPointerSync(event);}finally{event.recycle();}
            }
            // runOnMainSync observes processing without waiting for global idle.
            ui(inst,()->{
                CoverOwnerState state=coverOwnerState(player);
                android.util.Log.i("AU-QA",state.receipt(stage+"-after",expected,owner));
                android.util.Log.i("AU-QA","COVER_TOUCH_DONE stage="+stage
                        +" elapsed="+(SystemClock.elapsedRealtime()-start)+" down="+events[0]
                        +" up="+events[1]+" cancel="+events[2]+" wrong="+events[3]+" handled="+events[4]);
                require(events[0]==1&&events[1]==1&&events[2]==0&&events[3]==0&&events[4]==2,
                        "one actual window transport touch was not handled at the exclusive play hit box");
                require(state.same(expected,owner),"actual native/song owner replaced after transport touch: "
                        +state.receipt(stage+"-after",expected,owner));
            });
        }catch(Exception|Error failure){
            firstFailure=failure;throw failure;
        }finally{
            if(probe[0]!=null&&original[0]!=null)try{
                ui(inst,()->{
                    if(window.getCallback()==probe[0])window.setCallback(original[0]);
                    else if(window.getCallback()!=original[0])callbackChanged[0]=true;
                });
            }catch(Exception|Error cleanup){
                if(firstFailure!=null)firstFailure.addSuppressed(cleanup);else throw cleanup;
            }
        }
        require(!callbackChanged[0],"transport Window callback changed during receipt");
    }

    /** A real pause tap can return before IJK's asynchronous native state changes.
     * Every sample must still be the same owner; require two consecutive real
     * paused samples within the existing 3.5s budget, then independently verify
     * the original 1350ms frozen-clock and animator/angle gates. */
    private static void awaitCoverPause(Instrumentation inst,AudioPlayerActivity player,
                                        Object owner,IjkMediaPlayer expected) throws Exception {
        long until=SystemClock.elapsedRealtime()+3500;
        int consecutive=0,samples=0;
        String[] diagnostic={""};boolean[] paused={false};
        do {
            ui(inst,()->{
                CoverOwnerState state=coverOwnerState(player);
                diagnostic[0]=state.receipt("pause-sample",expected,owner);
                android.util.Log.i("AU-QA",diagnostic[0]);
                require(state.same(expected,owner),"cover pause replaced native/song owner: "+diagnostic[0]);
                require(state.readable,"native pause clock unavailable: "+diagnostic[0]);
                paused[0]=!state.nativePlaying&&!state.servicePlaying;
            });
            samples++;
            consecutive=paused[0]?consecutive+1:0;
            if(consecutive>=2){
                android.util.Log.i("AU-QA","ROUND_COVER_PAUSE sameNative=true stableSamples="+consecutive
                        +" samples="+samples+" "+diagnostic[0]);
                return;
            }
            SystemClock.sleep(50);
        }while(SystemClock.elapsedRealtime()<until);
        throw new AssertionError("cover did not reach stable native pause after one tap"+diagnostic[0]);
    }

    /** Two actual focused compositor frames of offline asymmetric art, not a View.draw mock. */
    private static final class CoverFrame {
        android.graphics.Bitmap bitmap;
        float angle,cx,cy,inner,outer;
        CoverPhaseFit.Fit fit;
        CoverPhaseFit.PlayDisk disk;
    }

    /** A stationary sibling is the rotation center reference; also verify that
     * the cover's own transformed pivot agrees in actual screen coordinates. */
    private static boolean coverGeometry(View cover,View play,float[] geometry) {
        if(cover.getParent()!=play.getParent()||cover.getWidth()<=0||cover.getHeight()<=0
                ||play.getWidth()<=0||play.getHeight()<=0)return false;
        float px=cover.getPivotX(),py=cover.getPivotY();
        if(Math.abs(cover.getLeft()+px-play.getLeft()-play.getWidth()/2f)>2f
                ||Math.abs(cover.getTop()+py-play.getTop()-play.getHeight()/2f)>2f)return false;
        int[] coverAt=new int[2],playAt=new int[2];
        cover.getLocationOnScreen(coverAt);play.getLocationOnScreen(playAt);
        float[] transformed={0f,0f,px,py};cover.getMatrix().mapPoints(transformed);
        float cx=playAt[0]+play.getWidth()/2f,cy=playAt[1]+play.getHeight()/2f;
        if(Math.abs(coverAt[0]+transformed[2]-transformed[0]-cx)>2f
                ||Math.abs(coverAt[1]+transformed[3]-transformed[1]-cy)>2f)return false;
        geometry[0]=cover.getRotation();geometry[1]=cx;geometry[2]=cy;
        geometry[3]=Math.min(cover.getWidth(),cover.getHeight())*.49f;
        geometry[4]=Math.min(play.getWidth(),play.getHeight())*.46f;
        geometry[5]=play.getWidth();geometry[6]=play.getHeight();
        return geometry[3]>geometry[4];
    }

    private static CoverFrame coverFrame(Instrumentation inst,AudioPlayerActivity a,IjkMediaPlayer expected,
                                         String label) throws Exception {
        View cover=a.findViewById(R.id.coverCard),play=a.findViewById(R.id.btnPlay);
        // The initial awaitCoverRotation already revealed the real cover. Observing
        // either rotating frame must not request its changing transformed bounds
        // on screen again: that can scroll the window or outrun the compositor.
        awaitTargetFocus(inst,cover);
        long until=SystemClock.elapsedRealtime()+6000;
        android.graphics.Bitmap last=null;
        String diagnostic="no focused stable pivot";
        try {
            do{
                float[] geometry=new float[7];boolean[] usable={false};int[] colors=new int[2];
                ui(inst,()->{
                    colors[0]=com.RobinNotBad.BiliClient.ui.theme.ThemeManager.getPrimary();
                    colors[1]=com.RobinNotBad.BiliClient.ui.theme.ThemeManager.getOnPrimaryText();
                    Rect r=new Rect();
                    usable[0]=a.hasWindowFocus()&&cover.hasWindowFocus()&&cover.isShown()
                            &&cover.getLocalVisibleRect(r)&&r.width()>0&&r.height()>0&&coverNative()==expected
                            &&expected.isPlaying()&&coverGeometry(cover,play,geometry);
                });
                if(!usable[0]){SystemClock.sleep(80);continue;}
                android.graphics.Bitmap shot=actualWatchFrame(inst);
                if(shot==null){SystemClock.sleep(80);continue;}
                boolean retained=false;
                try{
                    float[] after=new float[7];
                    ui(inst,()->usable[0]=a.hasWindowFocus()&&cover.hasWindowFocus()&&cover.isShown()
                            &&coverNative()==expected&&expected.isPlaying()&&coverGeometry(cover,play,after)
                            &&Math.abs(after[1]-geometry[1])<2&&Math.abs(after[2]-geometry[2])<2
                            &&Math.abs(after[3]-geometry[3])<1&&Math.abs(after[4]-geometry[4])<1
                            &&after[5]==geometry[5]&&after[6]==geometry[6]
                            &&colors[0]==com.RobinNotBad.BiliClient.ui.theme.ThemeManager.getPrimary()
                            &&colors[1]==com.RobinNotBad.BiliClient.ui.theme.ThemeManager.getOnPrimaryText());
                    float lag=forwardAngle(geometry[0],after[0]);
                    if(!usable[0]||lag>12f||shot.getWidth()!=240||shot.getHeight()!=240)continue;
                    int[] pixels=new int[240*240];shot.getPixels(pixels,0,240,0,0,240,240);
                    CoverPhaseFit.PlayDisk disk=CoverPhaseFit.playDisk(pixels,240,240,geometry[1],geometry[2],
                            (int)geometry[5],(int)geometry[6],colors[0],colors[1]);
                    CoverPhaseFit.Fit fit=CoverPhaseFit.fit(pixels,240,240,geometry[1],geometry[2],
                            geometry[4],geometry[3]);
                    diagnostic="pivot="+geometry[1]+","+geometry[2]+" inner="+geometry[4]
                            +" outer="+geometry[3]+" lag="+lag+" "+disk+" "+fit;
                    // A correct-looking colour phase around stale Java geometry is
                    // not proof: the physically rendered stationary play disc and
                    // its theme-foreground glyph must agree with that pivot.
                    if(!disk.accepted()||!fit.accepted()){
                        if(last!=null)last.recycle();
                        last=shot;retained=true;
                        continue;
                    }
                    CoverFrame frame=new CoverFrame();frame.bitmap=shot;
                    frame.angle=(geometry[0]+lag/2f)%360f;frame.cx=geometry[1];frame.cy=geometry[2];
                    frame.inner=geometry[4];frame.outer=geometry[3];frame.fit=fit;frame.disk=disk;
                    android.util.Log.i("AU-QA","ROUND_COVER_FRAME "+label+" "+diagnostic+" viewAngle="+frame.angle);
                    retained=true;return frame;
                }finally{if(!retained)shot.recycle();}
            }while(SystemClock.elapsedRealtime()<until);
            if(last!=null)writeAnimatedFrame(inst,last,label+"-failure");
            throw new AssertionError("no unambiguous focused red/green cover phase from actual compositor: "+diagnostic);
        }finally{if(last!=null)last.recycle();}
    }

    private static CoverPhaseFit.PlayDisk verifyCoverPixels(Instrumentation inst,AudioPlayerActivity a,IjkMediaPlayer expected) throws Exception {
        CoverPhaseFit.assertControls();
        CoverFrame first=coverFrame(inst,a,expected,"queue-cover-a"),second=null;
        try{
            long before=coverNativeClock(inst,expected,true,"first pixel frame");
            long until=SystemClock.elapsedRealtime()+7000;
            while(forwardAngle(first.angle,coverAngle(inst,a))<32f&&SystemClock.elapsedRealtime()<until)
                SystemClock.sleep(80);
            second=coverFrame(inst,a,expected,"queue-cover-b");
            float turn=forwardAngle(first.angle,second.angle);
            double inkTurn=CoverPhaseFit.forward(first.fit.angle,second.fit.angle);
            long after=coverNativeClock(inst,expected,true,"second pixel frame");
            long elapsed=after-before;
            Object owner=song(a);
            ui(inst,()->android.util.Log.i("AU-QA",coverOwnerState(a).receipt("pixel-pair",expected,owner)));
            boolean samePivot=Math.abs(first.cx-second.cx)<2f&&Math.abs(first.cy-second.cy)<2f
                    &&Math.abs(first.inner-second.inner)<1f&&Math.abs(first.outer-second.outer)<1f
                    &&Math.abs(first.disk.centerX-second.disk.centerX)<2d
                    &&Math.abs(first.disk.centerY-second.disk.centerY)<2d
                    &&first.disk.expectedWidth==second.disk.expectedWidth
                    &&first.disk.expectedHeight==second.disk.expectedHeight;
            boolean actual=CoverPhaseFit.matches(first.fit,second.fit,turn)&&samePivot&&elapsed>200;
            writeAnimatedFrame(inst,first.bitmap,"queue-cover-a"+(actual?"":"-failure"));
            writeAnimatedFrame(inst,second.bitmap,"queue-cover-b"+(actual?"":"-failure"));
            String diagnostic="turn="+turn+" inkTurn="+inkTurn+" samePivot="+samePivot
                    +" clockMs="+elapsed+" first="+first.disk+" "+first.fit+" second="+second.disk+" "+second.fit;
            require(actual,"actual cover ink did not rotate with the View on the same advancing native clock: "+diagnostic);
            android.util.Log.i("AU-QA","ROUND_COVER_PIXELS "+diagnostic+" sameNative=true");
            return second.disk;
        }finally{first.bitmap.recycle();if(second!=null)second.bitmap.recycle();}
    }

    private static float coverAngle(Instrumentation inst, Activity player) throws Exception {
        float[] angle={0};
        ui(inst,()->angle[0]=player.findViewById(R.id.coverCard).getRotation());
        return angle[0];
    }

    private static float forwardAngle(float from,float to) {
        return ((to-from)%360f+360f)%360f;
    }

    /** Require actual visible View rotation on the real service-backed AU page. */
    private static float awaitCoverRotation(Instrumentation inst,Activity player,IjkMediaPlayer expected,float from,String stage) throws Exception {
        View cover=player.findViewById(R.id.coverCard);
        awaitTargetFocus(inst,cover);
        reveal(inst,cover);
        final long until=SystemClock.elapsedRealtime()+4500;
        do {
            float angle=coverAngle(inst,player), advanced=forwardAngle(from,angle);
            if(advanced>2f && advanced<100f){
                ui(inst,()->require(player.findViewById(R.id.pagePlay).isShown()
                        && cover.hasWindowFocus() && cover.getLocalVisibleRect(new Rect())
                        && AudioPlayerService.isPlaying(), "rotation was not on the visible active player: "+stage));
                coverNativeClock(inst,expected,true,stage);
                return angle;
            }
            SystemClock.sleep(60);
        }while(SystemClock.elapsedRealtime()<until);
        throw new AssertionError("round cover did not continue its rotation from the held angle: "+stage);
    }

    private static float requireFrozenCover(Instrumentation inst,Activity player,IjkMediaPlayer expected,
                                             boolean nativePlaying,String stage) throws Exception {
        Field field=AudioPlayerActivity.class.getDeclaredField("coverSpin");field.setAccessible(true);
        boolean[] stopped={false};
        long until=SystemClock.elapsedRealtime()+3000;
        do {
            ui(inst,()->{
                android.animation.ObjectAnimator animator=(android.animation.ObjectAnimator)field.get(player);
                stopped[0]=animator!=null&&!animator.isStarted();
            });
            if(stopped[0])break;
            SystemClock.sleep(50);
        }while(SystemClock.elapsedRealtime()<until);
        require(stopped[0],"hidden/paused cover still has animation callbacks: "+stage);
        float held=coverAngle(inst,player);
        long before=coverNativeClock(inst,expected,nativePlaying,stage);
        // Cross the normal one-second player refresh; it must not restart a hidden cover.
        SystemClock.sleep(1350);
        ui(inst,()->require(!((android.animation.ObjectAnimator)field.get(player)).isStarted(),
                "periodic refresh resurrected cover motion: "+stage));
        long afterClock=coverNativeClock(inst,expected,nativePlaying,stage);
        require(nativePlaying?afterClock>before+150:Math.abs(afterClock-before)<=150,
                "actual native clock changed contrary to playback intent: "+stage);
        float after=coverAngle(inst,player);
        float distance=forwardAngle(held,after);
        require(Math.min(distance,360f-distance)<0.5f,"cover angle drifted or snapped: "+stage);
        return held;
    }

    private static void chooseCoverMoreAction(Instrumentation inst,Activity player,String title) throws Exception {
        ViewGroup list=player.findViewById(R.id.moreList);
        int duration=com.RobinNotBad.BiliClient.ui.theme.DesignTokens.duration(190);
        View[] choice={null};
        for(int i=0;i<18;i++){
            SystemClock.sleep(duration+80L);
            ui(inst,()->{
                View row=list.getChildAt(list.getChildCount()/2);
                TextView label=row.findViewById(R.id.moreRowLabel);
                if(title.contentEquals(label.getText())) choice[0]=row;
                else {
                    MotionEvent event=crown(1);
                    try { require(player.dispatchGenericMotionEvent(event),"menu crown not consumed"); }
                    finally {event.recycle();}
                }
            });
            if(choice[0]!=null)break;
        }
        require(choice[0]!=null,"missing More action "+title);
        tap(inst,choice[0],false,.5f);
    }

    // Match the bounded host fixture: whole 38-minute animation command plus
    // 120-second actual initial remaining reserve. Never reset the clock or
    // re-pin a replacement native player to make an exhausted fixture pass.
    private static final long COVER_MIN_DURATION_MS=2430000L;
    private static final long COVER_MAX_DURATION_MS=2460000L;
    private static final long COVER_MIN_REMAINING_MS=2400000L;
    private static CoverOwnerState pinCoverFixture(Instrumentation inst,VideoCard expectedItem)throws Exception {
        CoverOwnerState[] initial={null};
        ui(inst,()->{
            // No Activity is opened yet. song(null) reads the actual service
            // queue, not a page-owned/synthetic player. This is the exact
            // singleton the later native/pointer owner records must retain.
            CoverOwnerState lease=coverOwnerState(null);
            com.RobinNotBad.BiliClient.model.AudioQueue queue=com.RobinNotBad.BiliClient.model.AudioQueue.get();
            require(lease.current!=null&&lease.service!=null&&lease.item==expectedItem&&queue.size()==1
                            &&lease.index==0&&lease.queueGeneration>=0&&lease.resolving>=0
                            &&lease.readable&&lease.nativePlaying&&lease.servicePlaying,
                    "initial cover actual singleton native owner is not playing");
            long duration=lease.duration,position=lease.position;
            require(duration>=COVER_MIN_DURATION_MS&&duration<=COVER_MAX_DURATION_MS
                            &&position>=0&&position<duration&&duration-position>=COVER_MIN_REMAINING_MS,
                    "cover fixture initial actual native remaining time outside bound");
            initial[0]=lease;
            android.util.Log.i("AU-QA","COVER_FIXTURE_LEASE mono="+SystemClock.elapsedRealtime()
                    +" service="+System.identityHashCode(lease.service)+" native="+System.identityHashCode(lease.current)
                    +" song="+System.identityHashCode(lease.item)+" queue="+lease.queueGeneration
                    +" index="+lease.index+" generation="+lease.resolving
                    +" duration="+duration+" position="+position+" remaining="+(duration-position));
        });
        return initial[0];
    }

    /** The original motion-on suite already starts this actual local queue/IJK.
     * Test the new round artwork motion without replacing the old gesture/gain checks. */
    private static void verifyRoundCoverMotion(Instrumentation inst,AudioPlayerActivity player,
                                                SharedPreferences prefs,Context ctx,IjkMediaPlayer expected) throws Exception {
        Object owner=song(player);
        require(expected!=null&&expected.getDuration()>=60000,"cover fixture is too short for same-native lifecycle test");
        coverNativeClock(inst,expected,true,"round fixture start");
        ui(inst,()->android.util.Log.i("AU-QA",coverOwnerState(player).receipt("fixture-start",expected,owner)));
        float angle=awaitCoverRotation(inst,player,expected,coverAngle(inst,player),"playing");
        CoverPhaseFit.PlayDisk stationary=verifyCoverPixels(inst,player,expected);
        tapCoverTransport(inst,player,owner,expected,true,stationary,"pause");
        awaitCoverPause(inst,player,owner,expected);
        angle=requireFrozenCover(inst,player,expected,false,"pause");
        tapCoverTransport(inst,player,owner,expected,false,stationary,"resume");
        awaitCoverRotation(inst,player,expected,angle,"resume");

        tap(inst,player.findViewById(R.id.tabLyric),false,.5f);
        awaitPage(inst,player,R.id.pageLyric,R.id.pagePlay);
        angle=requireFrozenCover(inst,player,expected,true,"lyrics");
        tap(inst,player.findViewById(R.id.tabPlay),false,.5f);
        awaitPage(inst,player,R.id.pagePlay,R.id.pageLyric);
        awaitCoverRotation(inst,player,expected,angle,"return from lyrics");

        tap(inst,player.findViewById(R.id.btnMore),false,.5f);
        angle=requireFrozenCover(inst,player,expected,true,"More overlay");
        chooseCoverMoreAction(inst,player,"锁屏模式");
        ui(inst,()->require(player.findViewById(R.id.lockOverlay).isShown(),"lock action did not open lock"));
        angle=requireFrozenCover(inst,player,expected,true,"lock");
        inst.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);
        awaitPage(inst,player,R.id.pagePlay,R.id.lockOverlay);
        awaitCoverRotation(inst,player,expected,angle,"unlock");

        Activity queue=inst.startActivitySync(new Intent(ctx,
                com.RobinNotBad.BiliClient.activity.player.AudioQueueActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try {
            require(queue instanceof com.RobinNotBad.BiliClient.activity.player.AudioQueueActivity,
                    "actual queue activity did not open");
            angle=requireFrozenCover(inst,player,expected,true,"background queue activity");
            require(playing(player)&&song(player)==owner,"view lifecycle stopped/replaced the audio");
        } finally {ui(inst,queue::finish);}
        awaitCoverRotation(inst,player,expected,angle,"foreground return");

        require(prefs.edit().putBoolean(com.RobinNotBad.BiliClient.util.SharedPreferencesUtil.DISABLE_ANIMATION,true).commit(),
                "disable test motion");
        try {angle=requireFrozenCover(inst,player,expected,true,"user motion setting");}
        finally {
            require(prefs.edit().putBoolean(com.RobinNotBad.BiliClient.util.SharedPreferencesUtil.DISABLE_ANIMATION,false).commit(),
                    "restore test motion");
        }
        awaitCoverRotation(inst,player,expected,angle,"re-enable user motion");
        require(song(player)==owner,"artwork motion changed the audio owner");
        android.util.Log.i("AU-QA","ROUND_COVER rotation=true pause=true lyrics=true more=true lock=true foreground=true motionSetting=true cancelHidden=true");
    }

    private static void awaitCoverDisposed(Instrumentation inst,AudioPlayerActivity page) throws Exception {
        Field spin=AudioPlayerActivity.class.getDeclaredField("coverSpin");spin.setAccessible(true);
        Field observer=AudioPlayerActivity.class.getDeclaredField("coverVisibilityObserver");observer.setAccessible(true);
        long until=SystemClock.elapsedRealtime()+4000;boolean[] disposed={false};
        do{
            ui(inst,()->disposed[0]=page.isDestroyed()&&spin.get(page)==null&&observer.get(page)==null);
            if(disposed[0])return;
            SystemClock.sleep(60);
        }while(SystemClock.elapsedRealtime()<until);
        throw new AssertionError("finished player retained artwork animator/visibility observer");
    }

    /** The same long native media remains playing as the real square Activity is
     * opened with motion explicitly enabled. Old square breathing must be live,
     * but no spin animator may be allocated or change the angle. */
    private static void verifySquareCoverMotion(Instrumentation inst, SharedPreferences prefs,Context ctx,
                                                 IjkMediaPlayer expected) throws Exception {
        String roundKey=com.RobinNotBad.BiliClient.util.ScreenProfile.KEY_ROUND_ENABLED;
        String modeKey=com.RobinNotBad.BiliClient.util.ScreenProfile.KEY_MODE;
        boolean hadRound=prefs.contains(roundKey),oldRound=prefs.getBoolean(roundKey,true);
        boolean hadMode=prefs.contains(modeKey);String oldMode=prefs.getString(modeKey,"round");
        AudioPlayerActivity page=null;
        require(prefs.edit().putBoolean(roundKey,false).putString(modeKey,"square").commit(),"square motion fixture");
        try{
            page=(AudioPlayerActivity)inst.startActivitySync(new Intent(ctx,AudioPlayerActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            AudioPlayerActivity square=page;requireWatchViewport(square);
            View cover=square.findViewById(R.id.coverCard);
            awaitTargetFocus(inst,cover);reveal(inst,cover);
            Field spin=AudioPlayerActivity.class.getDeclaredField("coverSpin");spin.setAccessible(true);
            Field breathe=AudioPlayerActivity.class.getDeclaredField("coverBreathe");breathe.setAccessible(true);
            boolean[] breathing={false};long until=SystemClock.elapsedRealtime()+3500;
            do{
                ui(inst,()->{
                    require(square.findViewById(R.id.roundRoot)==null&&square.hasWindowFocus()
                            &&cover.isShown()&&cover.getLocalVisibleRect(new Rect()),"real focused visible square cover missing");
                    require(com.RobinNotBad.BiliClient.ui.theme.DesignTokens.duration(1800)>0,
                            "square proof used disabled motion");
                    require(spin.get(square)==null&&cover.getRotation()==0f,"square cover allocated rotation");
                    android.animation.ObjectAnimator animator=(android.animation.ObjectAnimator)breathe.get(square);
                    breathing[0]=animator!=null&&animator.isStarted();
                });
                if(breathing[0])break;
                SystemClock.sleep(60);
            }while(SystemClock.elapsedRealtime()<until);
            require(breathing[0],"square proof never observed active original breathing");
            long before=coverNativeClock(inst,expected,true,"square motion start");
            SystemClock.sleep(1350); // cross the ordinary player refresh with motion enabled
            ui(inst,()->{
                android.animation.ObjectAnimator animator=(android.animation.ObjectAnimator)breathe.get(square);
                require(square.hasWindowFocus()&&cover.getLocalVisibleRect(new Rect())
                        &&spin.get(square)==null&&cover.getRotation()==0f&&animator!=null&&animator.isStarted(),
                        "square motion refresh unexpectedly started rotation or lost its real visible window");
            });
            long after=coverNativeClock(inst,expected,true,"square motion after refresh");
            require(after>before+150,"square view transition did not preserve native clock");
            android.util.Log.i("AU-QA","SQUARE_COVER motionEnabled=true focused=true breathing=true sameNative=true noRotationAnimator=true deltaMs="+(after-before));
        }finally{
            try {
                if(page!=null){AudioPlayerActivity square=page;ui(inst,square::finish);awaitCoverDisposed(inst,square);}
            } finally {
                SharedPreferences.Editor restore=prefs.edit();
                if(hadRound)restore.putBoolean(roundKey,oldRound);else restore.remove(roundKey);
                if(hadMode)restore.putString(modeKey,oldMode);else restore.remove(modeKey);
                require(restore.commit(),"restore shape after square cover proof");
            }
        }
    }

    private static void runCoverFixture(Instrumentation inst,SharedPreferences prefs,Context ctx) throws Exception {
        long until=SystemClock.elapsedRealtime()+6000;
        while(AudioPlayerService.isRunning()&&SystemClock.elapsedRealtime()<until)SystemClock.sleep(80);
        require(!AudioPlayerService.isRunning(),"previous AU service still running before cover fixture");
        File media=new File(ctx.getFilesDir(),"au-cover-motion.m4a");
        require(media.isFile()&&media.length()>0,"missing long stream-copied test fixture");
        File art=new File(ctx.getFilesDir(),"au-cover-motion-art.png");
        File lyrics=new File(ctx.getFilesDir(),"lyrics.json");
        require(!art.exists()&&!lyrics.exists(),"cover fixture would overwrite existing files");
        AudioPlayerActivity player=null;
        android.util.Log.i("AU-QA","COVER_FIXTURE_BEGIN mono="+SystemClock.elapsedRealtime());
        try{
            android.graphics.Bitmap bitmap=android.graphics.Bitmap.createBitmap(96,96,android.graphics.Bitmap.Config.ARGB_8888);
            try{
                android.graphics.Canvas canvas=new android.graphics.Canvas(bitmap);
                android.graphics.Paint paint=new android.graphics.Paint();
                paint.setColor(android.graphics.Color.RED);canvas.drawRect(0,0,48,96,paint);
                paint.setColor(android.graphics.Color.GREEN);canvas.drawRect(48,0,96,96,paint);
                try(java.io.FileOutputStream out=new java.io.FileOutputStream(art)){
                    require(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,out),"cover fixture art");
                }
            }finally{bitmap.recycle();}
            try(java.io.FileOutputStream out=new java.io.FileOutputStream(lyrics)){
                out.write("{\"source\":\"fixture\",\"lines\":[{\"t\":0,\"x\":\"cover fixture lyric\"}]}".getBytes("UTF-8"));
            }
            VideoCard item=new VideoCard();item.title="cover motion offline fixture";
            item.localPath=media.getAbsolutePath();item.cover=android.net.Uri.fromFile(art).toString();
            AudioPlayerService.startQueue(ctx,Collections.singletonList(item),-1,"","fixture");
            auAnimationPhase(inst,AuAnimationPhase.COVER_QUEUE_STARTED);
            until=SystemClock.elapsedRealtime()+18000;
            while((!AudioPlayerService.isPlaying()||AudioPlayerService.getPositionMs()<300)
                    &&SystemClock.elapsedRealtime()<until)SystemClock.sleep(80);
            require(AudioPlayerService.isPlaying()&&AudioPlayerService.getPositionMs()>=300,"long cover fixture not playing");
            CoverOwnerState lease=pinCoverFixture(inst,item);
            IjkMediaPlayer expected=lease.current;
            auAnimationPhase(inst,AuAnimationPhase.COVER_LEASE_PIN_RETURNED);
            Intent launch=new Intent(ctx,AudioPlayerActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            CoverTrace trace=CoverTrace.begin(launch,lease);
            try {
                if(trace!=null)trace.observe(inst,launch);
                auAnimationPhase(inst,AuAnimationPhase.COVER_START_ACTIVITY_ENTER,trace);
                CoverTrace.mark(trace,"CALL");
                player=(AudioPlayerActivity)inst.startActivitySync(launch);
                CoverTrace.mark(trace,"RETURN");
                auAnimationPhase(inst,AuAnimationPhase.COVER_START_ACTIVITY_RETURNED,trace);
            }finally{
                if(trace!=null)trace.close();
            }
            requireWatchViewport(player);
            auAnimationPhase(inst,AuAnimationPhase.WATCH_VIEWPORT_RETURNED);
            auAnimationPhase(inst,AuAnimationPhase.COVER_ROUND_PAGE_READY);
            verifyRoundCoverMotion(inst,player,prefs,ctx,expected);
            auAnimationPhase(inst,AuAnimationPhase.COVER_ROUND_MOTION_RETURNED);
            AudioPlayerActivity roundPlayer=player;
            ui(inst,roundPlayer::finish);
            awaitCoverDisposed(inst,roundPlayer);
            player=null;
            coverNativeClock(inst,expected,true,"round page closed");
            auAnimationPhase(inst,AuAnimationPhase.COVER_ROUND_DISPOSE_RETURNED);
            verifySquareCoverMotion(inst,prefs,ctx,expected);
            auAnimationPhase(inst,AuAnimationPhase.COVER_SQUARE_MOTION_RETURNED);
        }finally{
            try{
                if(player!=null)ui(inst,player::finish);
                AudioPlayerService.stopService(ctx);
                until=SystemClock.elapsedRealtime()+6000;
                while(AudioPlayerService.isRunning()&&SystemClock.elapsedRealtime()<until)SystemClock.sleep(80);
                require(!AudioPlayerService.isRunning(),"cover native service cleanup");
                require((!art.exists()||art.delete())&&(!lyrics.exists()||lyrics.delete()),"cover fixture cleanup");
                auAnimationPhase(inst,AuAnimationPhase.COVER_CLEANUP_RETURNED);
            }finally{android.util.Log.i("AU-QA","COVER_FIXTURE_END mono="+SystemClock.elapsedRealtime());}
        }
    }

    private static String selectedLyricText(Instrumentation inst, TextView lyric) throws Exception {
        String[] selected={""};
        ui(inst,()->{
            if (!(lyric.getText() instanceof android.text.Spanned)) return;
            android.text.Spanned text=(android.text.Spanned)lyric.getText();
            for(android.text.style.StyleSpan span:text.getSpans(0,text.length(),android.text.style.StyleSpan.class)){
                if(span.getStyle()==android.graphics.Typeface.BOLD)
                    selected[0]=text.subSequence(text.getSpanStart(span),text.getSpanEnd(span)).toString();
            }
        });
        return selected[0];
    }

    /** Separate actual cached playback, so the original fixture text/time and
     * sorting/seek/manual-refocus assertions stay untouched. */
    private static void verifyWrappedFocus(Instrumentation inst, Context ctx, File original) throws Exception {
        long until=SystemClock.elapsedRealtime()+6000;
        while(AudioPlayerService.isRunning()&&SystemClock.elapsedRealtime()<until)SystemClock.sleep(80);
        require(!AudioPlayerService.isRunning(),"previous audio service did not stop before wrap fixture");
        File folder=new File(ctx.getFilesDir(),"au-wrapped-lyric-fixture");
        require(!folder.exists()&&folder.mkdir(),"wrapped lyric fixture collision");
        File media=new File(folder,"track.m4a"),lyricsFile=new File(folder,"lyrics.json");
        AudioPlayerActivity player=null;
        try{
            try(java.io.InputStream in=new java.io.FileInputStream(original);
                java.io.OutputStream out=new java.io.FileOutputStream(media)){
                byte[] buffer=new byte[16384];int n;
                while((n=in.read(buffer))!=-1)out.write(buffer,0,n);
            }
            // The playhead remains on row one for the real short fixture.
            // Moving to a naturally wrapped row is a genuine manual action.
            String json="{\"source\":\"fixture\",\"lines\":[{\"t\":0,\"x\":\"fixture line\"},"
                    +"{\"t\":120000,\"x\":\"second line wraps here\"},{\"t\":240000,\"x\":\"third line\\nthree rows\\nboundary\"},"
                    +"{\"t\":360000,\"x\":\"fourth context phrase that wraps several times on a small watch\"}]}";
            try(java.io.FileOutputStream out=new java.io.FileOutputStream(lyricsFile)){
                out.write(json.getBytes("UTF-8"));
            }
            VideoCard item=new VideoCard();item.title="wrapped offline lyric fixture";item.localPath=media.getAbsolutePath();
            AudioPlayerService.startQueue(ctx,Collections.singletonList(item),-1,"","fixture");
            until=SystemClock.elapsedRealtime()+18000;
            while((!AudioPlayerService.isPlaying()||AudioPlayerService.getPositionMs()<300)
                    &&SystemClock.elapsedRealtime()<until)SystemClock.sleep(80);
            require(AudioPlayerService.isPlaying()&&AudioPlayerService.getPositionMs()>=300,
                    "wrapped lyric native fixture not playing");
            auAnimationPhase(inst,AuAnimationPhase.WRAPPED_NATIVE_READY);
            player=(AudioPlayerActivity)inst.startActivitySync(new Intent(ctx,AudioPlayerActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            requireWatchViewport(player);
            auAnimationPhase(inst,AuAnimationPhase.WRAPPED_PAGE_READY);
            final AudioPlayerActivity a=player;
            tap(inst,a.findViewById(R.id.btnPlay),false,.5f);
            until=SystemClock.elapsedRealtime()+3500;
            while(playing(a)&&SystemClock.elapsedRealtime()<until)SystemClock.sleep(60);
            require(!playing(a),"wrap fixture could not pause its real native clock");
            tap(inst,a.findViewById(R.id.tabLyric),false,.5f);
            awaitPage(inst,a,R.id.pageLyric,R.id.pagePlay);
            TextView lyric=a.findViewById(R.id.lyricLine);
            until=SystemClock.elapsedRealtime()+4000;
            while(!"fixture line".equals(selectedLyricText(inst,lyric))&&SystemClock.elapsedRealtime()<until)
                SystemClock.sleep(50);
            require("fixture line".equals(selectedLyricText(inst,lyric)),"wrong initial focus in wrapped fixture");
            Rect screen=new Rect();ui(inst,()->require(a.findViewById(R.id.roundRoot).getGlobalVisibleRect(screen),
                    "wrapped lyric root not visible"));
            WrappedOwner wrap=beforeWrappedAction(inst,a,lyric,true);
            bentLyricGesture(inst,screen);
            ui(inst,wrap::observeOriginalAction);
            require("second line wraps here".equals(selectedLyricText(inst,lyric)),
                    "vertical gesture did not select the wrapped lyric");
            captureQuietWrappedPair(inst,wrap,"wrap","second line wraps here");
            WrappedOwner boundaryOwner=beforeWrappedAction(inst,a,lyric,true);
            ui(inst,()->{
                MotionEvent ev=crown(1);
                try {require(a.dispatchGenericMotionEvent(ev),"three-line lyric crown was lost");}
                finally {ev.recycle();}
                boundaryOwner.observeOriginalAction();
            });
            String boundaryText="third line\nthree rows\nboundary";
            require(boundaryText.equals(selectedLyricText(inst,lyric)),"three-line boundary focus not selected");
            captureQuietWrappedPair(inst,boundaryOwner,"boundary",boundaryText);
            ui(inst,()->{
                MotionEvent ev=crown(-1);
                try {require(a.dispatchGenericMotionEvent(ev),"reverse from boundary was lost");}
                finally {ev.recycle();}
            });
            require("second line wraps here".equals(selectedLyricText(inst,lyric)),
                    "reverse crown did not return from the boundary lyric");
            ui(inst,()->{
                MotionEvent ev=crown(-1);
                try {require(a.dispatchGenericMotionEvent(ev),"reverse lyric crown was lost");}
                finally {ev.recycle();}
            });
            require("fixture line".equals(selectedLyricText(inst,lyric)),
                    "reverse crown did not return to previous lyric");
            boolean[] centered={false};
            until=SystemClock.elapsedRealtime()+2000;
            do {
                ui(inst,()->centered[0]=centeredLyricMask(lyric,"fixture line",false,false)!=null);
                if(centered[0])break;
                SystemClock.sleep(50);
            }while(SystemClock.elapsedRealtime()<until);
            require(centered[0],"return lyric did not settle to its center");
            SharedPreferences prefs=ctx.getSharedPreferences("default",Context.MODE_PRIVATE);
            String motionKey=com.RobinNotBad.BiliClient.util.SharedPreferencesUtil.DISABLE_ANIMATION;
            boolean motionWasDisabled=prefs.getBoolean(motionKey,false);
            require(prefs.edit().putBoolean(motionKey,true).commit(),"disable motion for static lyric check");
            try {
                WrappedOwner staticOwner=beforeWrappedAction(inst,a,lyric,false);
                ui(inst,()->{
                    MotionEvent ev=crown(1);
                    try {require(a.dispatchGenericMotionEvent(ev),"animation-off lyric crown was lost");}
                    finally {ev.recycle();}
                    staticOwner.observeOriginalAction();
                });
                require("second line wraps here".equals(selectedLyricText(inst,lyric)),
                        "motion-off crown did not select wrapped lyric");
                captureQuietWrappedPair(inst,staticOwner,"wrap-static","second line wraps here");
            } finally {
                require(prefs.edit().putBoolean(motionKey,motionWasDisabled).commit(),"restore motion preference");
            }
            android.util.Log.i("AU-QA","ROUND_LYRIC_CENTER wrapped=true native240 density288 physicalPixels=true reverseCrown=true motionOnOff=true threeLineAllInk=true boundaryGeometryRecorded=true quietPairs=3");
        }finally{
            if(player!=null)ui(inst,player::finish);
            AudioPlayerService.stopService(ctx);
            until=SystemClock.elapsedRealtime()+6000;
            while(AudioPlayerService.isRunning()&&SystemClock.elapsedRealtime()<until)SystemClock.sleep(80);
            require(!AudioPlayerService.isRunning(),"wrapped lyric service cleanup did not finish");
            require((!lyricsFile.exists()||lyricsFile.delete())&&(!media.exists()||media.delete())&&folder.delete(),
                    "wrapped lyric fixture cleanup");
        }
    }

    // BEGIN AU AFTER STALE PHASE RECEIPTS (diagnostic only)
    private enum AuAnimationPhase {
        STALE_SEEK_RETURNED,
        QUEUE_FINISH_BEFORE, QUEUE_FINISH_AFTER,
        QUEUE_STOP_BEFORE, QUEUE_STOP_AFTER,
        QUEUE_FIXTURE_DELETE_BEFORE, QUEUE_FIXTURE_DELETE_AFTER,
        COVER_BEFORE, COVER_QUEUE_STARTED, COVER_LEASE_PIN_RETURNED,
        COVER_START_ACTIVITY_ENTER, COVER_START_ACTIVITY_RETURNED, WATCH_VIEWPORT_RETURNED,
        COVER_ROUND_PAGE_READY, COVER_ROUND_MOTION_RETURNED, COVER_ROUND_DISPOSE_RETURNED,
        COVER_SQUARE_MOTION_RETURNED, COVER_CLEANUP_RETURNED, COVER_AFTER,
        WRAPPED_BEFORE, WRAPPED_NATIVE_READY, WRAPPED_PAGE_READY, WRAPPED_AFTER
    }

    // Diagnostic only. Reuse the pinned lease, never poll JNI or post work to the UI.
    private static final class CoverTrace extends Thread {
        final Thread runner=Thread.currentThread();
        final Thread main=android.os.Looper.getMainLooper().getThread();
        final String ids;
        final java.util.concurrent.CountDownLatch done=new java.util.concurrent.CountDownLatch(1);
        volatile String edge="BOUND";
        volatile CoverLaunchWitness28 witness;

        void observe(Instrumentation inst,Intent intent) {
            try { witness=CoverLaunchWitness28.attach(inst.getTargetContext(),intent); }
            catch(RuntimeException | LinkageError | OutOfMemoryError ignored) { }
        }
        void close() {
            done.countDown();
            try { if(witness!=null)witness.close(); }
            catch(RuntimeException | LinkageError | OutOfMemoryError ignored) { }
        }

        CoverTrace(Intent intent,CoverOwnerState lease) {
            super("AU-cover-observer");
            setDaemon(true);
            ids=" pid="+android.os.Process.myPid()+" intent="+System.identityHashCode(intent)
                    +" native="+System.identityHashCode(lease.current)+" queue="+lease.queueGeneration
                    +" generation="+lease.resolving;
        }
        static CoverTrace begin(Intent intent,CoverOwnerState lease) {
            if(Build.VERSION.SDK_INT!=28)return null;
            try {
                CoverTrace trace=new CoverTrace(intent,lease);
                trace.start();
                return trace;
            }catch(RuntimeException | LinkageError | OutOfMemoryError ignored){return null;}
        }
        static void mark(CoverTrace trace,String edge) {
            if(trace==null)return;
            trace.edge=edge;
            try {trace.write(edge,SystemClock.elapsedRealtime(),"NA","NA","");}
            catch(RuntimeException | LinkageError | OutOfMemoryError ignored){}
        }
        void write(String at,long mono,String worker,String ui,String observation) {
            String row="launch="+at+" mono="+mono+ids+" runner="+worker+" main="+ui+observation;
            android.util.Log.i("AU-Phase",row); // Existing host cutoff recovery.
            android.util.Log.i("AU-QA",row);    // Existing normal animation log.
        }
        static String classify(StackTraceElement[] frames) {
            boolean waiting=false;
            for(StackTraceElement frame:frames){
                String c=frame.getClassName(),m=frame.getMethodName();
                if(c.equals("java.lang.Object")&&m.equals("wait"))waiting=true;
                if(c.equals("android.os.BinderProxy")&&m.startsWith("transact"))return "BINDER";
                if(c.equals("android.app.Instrumentation")&&m.equals("startActivitySync"))
                    return waiting?"ACTIVITY_WAIT":"START";
                if(c.equals("android.app.Instrumentation")&&m.equals("sendStatus"))return "STATUS";
                if(c.equals("android.os.MessageQueue")&&m.equals("nativePollOnce"))return "POLL";
                if(c.equals("tv.danmaku.ijk.media.player.IjkMediaPlayer")&&frame.isNativeMethod())return "IJK";
                if(c.equals("com.RobinNotBad.BiliClient.activity.player.AudioPlayerActivity"))return "PLAYER";
                if(c.equals("android.app.ActivityThread")&&m.equals("performLaunchActivity"))return "LAUNCH";
            }
            return "UNKNOWN";
        }
        @Override public void run() {
            try {
                // Finite samples only. Drop snapshots straddling a transition.
                for(int delay:new int[]{5,55,420,420,600,150}){
                    if(done.await(delay,java.util.concurrent.TimeUnit.SECONDS))return;
                    String at=edge;
                    long mono=SystemClock.elapsedRealtime();
                    String worker=classify(runner.getStackTrace()),ui=classify(main.getStackTrace());
                    String observation="";
                    if("CALL".equals(at)){
                        try { observation=CoverLaunchWitness28.snapshot(witness); }
                        catch(RuntimeException | LinkageError | OutOfMemoryError ignored) {
                            observation=" life=UNAVAILABLE idle=UNAVAILABLE";
                        }
                    }
                    // Check after every observation, including lifecycle/queue:
                    // a launch that returned/threw while sampling must not supply CALL evidence.
                    if(done.getCount()==0)return;
                    if(at.equals(edge))write(at,mono,worker,ui,observation);
                }
            }catch(InterruptedException | RuntimeException | LinkageError | OutOfMemoryError ignored){}
        }
    }

    /** Live fixed phase categories for the API28 animation hang. Existing
     * instrumentation stdout is already retained if the outer job is cancelled.
     * No phase is a pass, native lease proof or prerequisite for acceptance.
     */
    private static void auAnimationPhase(Instrumentation inst, AuAnimationPhase phase) {
        auAnimationPhase(inst,phase,null);
    }
    private static void auAnimationPhase(Instrumentation inst, AuAnimationPhase phase,CoverTrace trace) {
        if(Build.VERSION.SDK_INT!=28)return;
        try {
            android.util.Log.i("AU-Phase","phase="+phase.name()+" mono="+SystemClock.elapsedRealtime());
        }catch(RuntimeException | LinkageError | OutOfMemoryError unavailable){
            // Independent of the instrumentation status channel.
        }
        try {
            Bundle report=new Bundle();
            report.putString("stream","\nAU_ANIMATION_PHASE phase="+phase.name()+"\n");
            boolean enter=phase==AuAnimationPhase.COVER_START_ACTIVITY_ENTER;
            CoverTrace.mark(trace,enter?"ENTER_SEND":"EXIT_SEND");
            inst.sendStatus(2,report);
            CoverTrace.mark(trace,enter?"ENTER_SENT":"EXIT_SENT");
        }catch(RuntimeException | LinkageError | OutOfMemoryError unavailable){
            CoverTrace.mark(trace,"STATUS_ERROR");
            // Best effort only; keep the original operation and its verdict.
        }
    }
    // END AU AFTER STALE PHASE RECEIPTS

    /** Additional isolated animation-on run; original animation-off assertions still run unchanged. */
    static void runAnimated(Instrumentation inst, SharedPreferences prefs, Context ctx) throws Exception {
        require(com.RobinNotBad.BiliClient.ui.theme.DesignTokens.duration(190)>0,"system or project animation disabled");
        MusicDeviceAcceptance.FixturePage au=MusicDeviceAcceptance.opened;
        AudioManager am=(AudioManager)ctx.getSystemService(Context.AUDIO_SERVICE);
        int level=am.getStreamVolume(AudioManager.STREAM_MUSIC);
        require(au!=null && au.appliedPercent==41,"missing prepared AU gain");
        requireWatchViewport(au);
        ensurePaused(inst,au,(failed,waited)->" AU_FOCUS_WITNESS"+FailureWindowWitness.capture(inst,au,failed,
                ()->MusicDeviceAcceptance.opened==au&&au.fixtureResumed,waited,
                "au-animation-music-focus-timeout-failure.b64",()->actualWatchFrame(inst)));
        seekByTouch(inst,au,.06f);
        animatedLyrics(inst,au,MusicPlayerActivity.class);
        verifyRefocus(inst,au,MusicPlayerActivity.class);
        verifyOwnedMoreSort(inst,au,MusicPlayerActivity.class,prefs);
        panel(inst,au,MusicPlayerActivity.class,R.id.btnVolume,true,am,level,prefs);
        verifyMore(inst,au,MusicPlayerActivity.class);
        rejectStaleOverlayTap(inst,au,MusicPlayerActivity.class,"关闭播放器");
        ui(inst,au::finish);inst.waitForIdleSync();
        require(prefs.edit().putFloat(VolumeGainPanel.KEY,41f).commit(),"seed queue gain");
        File media=new File(ctx.getFilesDir(),"au-qa.m4a");
        File lyrics=new File(media.getParentFile(),"lyrics.json");
        String json="{\"source\":\"fixture\",\"lines\":[{\"t\":0,\"x\":\"fixture line\"},{\"t\":3000,\"x\":\"second line\"},{\"t\":6000,\"x\":\"third line\"},{\"t\":9000,\"x\":\"fourth line\"}]}";
        require(!lyrics.exists(),"disposable fixture lyrics collision");
        try(java.io.FileOutputStream file=new java.io.FileOutputStream(lyrics)){file.write(json.getBytes("UTF-8"));}
        VideoCard item=new VideoCard();item.title="cached lyrics fixture";item.localPath=media.getAbsolutePath();
        AudioPlayerActivity cached=null;
        boolean reportAfterStale=false;
        try {
            AudioPlayerService.startQueue(ctx,Collections.singletonList(item),-1,"","fixture");
            long until=SystemClock.elapsedRealtime()+15000;
            while(SystemClock.elapsedRealtime()<until && AudioPlayerService.getPositionMs()<300)SystemClock.sleep(80);
            require(AudioPlayerService.isPlaying() && AudioPlayerService.getPositionMs()>=300,"cached fixture not playing");
            cached=(AudioPlayerActivity)inst.startActivitySync(new Intent(ctx,AudioPlayerActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            requireWatchViewport(cached);
            ensurePaused(inst,cached);
            seekByTouch(inst,cached,.06f);
            animatedLyrics(inst,cached,AudioPlayerActivity.class);
            verifyRefocus(inst,cached,AudioPlayerActivity.class);
            verifyOwnedMoreSort(inst,cached,AudioPlayerActivity.class,prefs);
            panel(inst,cached,AudioPlayerActivity.class,R.id.btnVolume,true,am,level,prefs);
            verifyMore(inst,cached,AudioPlayerActivity.class);
            rejectStaleOverlayTap(inst,cached,AudioPlayerActivity.class,"停止并退出");
            rejectReplacedSeekOwner(inst,cached,ctx,media);
            reportAfterStale=Build.VERSION.SDK_INT==28;
            if(reportAfterStale)auAnimationPhase(inst,AuAnimationPhase.STALE_SEEK_RETURNED);
        } finally {
            if(reportAfterStale&&cached!=null)auAnimationPhase(inst,AuAnimationPhase.QUEUE_FINISH_BEFORE);
            if(cached!=null)ui(inst,cached::finish);
            if(reportAfterStale&&cached!=null)auAnimationPhase(inst,AuAnimationPhase.QUEUE_FINISH_AFTER);
            if(reportAfterStale)auAnimationPhase(inst,AuAnimationPhase.QUEUE_STOP_BEFORE);
            AudioPlayerService.stopService(ctx);
            if(reportAfterStale)auAnimationPhase(inst,AuAnimationPhase.QUEUE_STOP_AFTER);
            if(reportAfterStale)auAnimationPhase(inst,AuAnimationPhase.QUEUE_FIXTURE_DELETE_BEFORE);
            require(lyrics.delete(),"temporary fixture lyric cleanup");
            if(reportAfterStale)auAnimationPhase(inst,AuAnimationPhase.QUEUE_FIXTURE_DELETE_AFTER);
        }
        auAnimationPhase(inst,AuAnimationPhase.COVER_BEFORE);
        runCoverFixture(inst,prefs,ctx);
        auAnimationPhase(inst,AuAnimationPhase.COVER_AFTER);
        auAnimationPhase(inst,AuAnimationPhase.WRAPPED_BEFORE);
        verifyWrappedFocus(inst,ctx,media);
        auAnimationPhase(inst,AuAnimationPhase.WRAPPED_AFTER);
    }

    static void run(Instrumentation inst, boolean round, SharedPreferences prefs, Context ctx) throws Exception {
        MusicDeviceAcceptance.FixturePage au = MusicDeviceAcceptance.opened;
        AudioManager am = (AudioManager)ctx.getSystemService(Context.AUDIO_SERVICE);
        int level = am.getStreamVolume(AudioManager.STREAM_MUSIC);
        require(au.gainTarget != null && au.appliedPercent == 41, "backup player did not receive saved gain");
        requireWatchViewport(au);
        IjkMediaPlayer first = au.gainTarget;
        if (round) roundPage(inst, au, am, level, prefs);
        panel(inst, au, MusicPlayerActivity.class, round ? R.id.btnVolume : R.id.btnFineGain, round, am, level, prefs);
        if (round) verifyMore(inst, au, MusicPlayerActivity.class);
        ui(inst, () -> {
            AudioSong song = MusicQueue.get().current(), next = new AudioSong();
            require(song != null, "missing first song");
            next.sid = song.sid + 1; next.title = "second fixture song";
            MusicQueue.get().setQueue(Arrays.asList(song, next), 0);
        });
        tap(inst, au.findViewById(R.id.btnNext), false, .5f);
        long until = SystemClock.elapsedRealtime() + 20000;
        boolean[] restarted = {false};
        while (SystemClock.elapsedRealtime() < until && !restarted[0]) {
            ui(inst, () -> {
                IjkMediaPlayer mp = au.gainTarget;
                restarted[0] = mp != null && mp != first && au.appliedPercent == 42 && mp.isPlaying()
                        && mp.getCurrentPosition() >= 300;
            });
            if (!restarted[0]) SystemClock.sleep(80);
        }
        require(restarted[0], "switch/retry did not restore 42% on new playing IJK");
        ui(inst, au::finish);
        inst.waitForIdleSync();
        require(prefs.edit().putFloat(VolumeGainPanel.KEY, 41f).commit(), "seed cache gain");
        VideoCard c = new VideoCard();
        c.title = "cached audio fixture";
        c.localPath = new File(ctx.getFilesDir(), "au-qa.m4a").getAbsolutePath();
        AudioPlayerActivity cached = null;
        try {
            AudioPlayerService.startQueue(ctx, Collections.singletonList(c), -1, "", "fixture");
            until = SystemClock.elapsedRealtime() + 15000;
            while (SystemClock.elapsedRealtime() < until && AudioPlayerService.getPositionMs() < 300) SystemClock.sleep(100);
            require(AudioPlayerService.isPlaying() && AudioPlayerService.getPositionMs() >= 300, "cached fixture did not play");
            cached = (AudioPlayerActivity)inst.startActivitySync(new Intent(ctx, AudioPlayerActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            if (round) roundPage(inst, cached, am, level, prefs);
            else {
                AudioPlayerActivity square=cached;
                ui(inst,()->{
                    Field spin=AudioPlayerActivity.class.getDeclaredField("coverSpin");spin.setAccessible(true);
                    IjkMediaPlayer nativePlayer=coverNative();
                    require(nativePlayer!=null&&nativePlayer.isPlaying()&&spin.get(square)==null
                            &&square.findViewById(R.id.coverCard).getRotation()==0f,"square native player rotated artwork");
                });
            }
            panel(inst, cached, AudioPlayerActivity.class, round ? R.id.btnVolume : R.id.volUp, true, am, level, prefs);
            if (round) verifyMore(inst, cached, AudioPlayerActivity.class);
            require(Math.round(prefs.getFloat(VolumeGainPanel.KEY, -1)) == 42
                    && am.getStreamVolume(AudioManager.STREAM_MUSIC) == level, "cached gain/OS level after close");
        } finally {
            if (cached != null) ui(inst, cached::finish);
            AudioPlayerService.stopService(ctx);
        }
    }
}
