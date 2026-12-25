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

    private static void awaitTargetFocus(Instrumentation inst, View v) throws Exception {
        require(v != null, "missing control");
        boolean[] focused = {false};
        boolean warned = false;
        long end = SystemClock.elapsedRealtime() + 4500L;
        do {
            ui(inst, () -> focused[0] = v.hasWindowFocus());
            if (focused[0]) return;
            if (!warned && Api28DebugWarning.acknowledge(inst)) {
                warned = true;
                android.util.Log.i("AU-QA", "recognized and acknowledged exact AOSP API28 Debug warning");
            }
            SystemClock.sleep(120);
        } while (SystemClock.elapsedRealtime() < end);
        throw new AssertionError("target window never focused id=" + v.getId() + focusOwner(inst, v));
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

    private static void captureAnimatedPage(Instrumentation inst, Activity a, String page,
                                            TextView expectedView, String expectedText) throws Exception {
        String owner=a instanceof MusicPlayerActivity?"music":"queue", frameName=owner+"-"+page;
        final int pageId=page.startsWith("lyrics")?R.id.pageLyric:R.id.pageMore;
        long until=SystemClock.elapsedRealtime()+6000;
        int consecutive=0, nullFrames=0, attempts=0;
        String diagnostic="no settled focus/target glyph";
        android.graphics.Bitmap last=null;
        try {
            do {
                TextMask[] reference={null};
                ui(inst,()->{
                    View active=a.findViewById(pageId);
                    if(a.hasWindowFocus()&&active.isShown()&&active.getAlpha()==1f
                            &&expectedView.isShown()&&expectedView.getText().toString().contains(expectedText))
                        reference[0]=maskFor(expectedView);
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
                    diagnostic="frame="+frameName+" target="+(ref==null?"unsettled":ref.bounds.toShortString())
                            +" gridBright="+light+" brightPixels="+bright+" nonzero="+nonzero+" maxChannel="+max
                            +" glyphCorrelation="+score[0]+" glyphContrast="+score[1]+" inkPixels="+score[2]
                            +" attempts="+attempts+" null="+nullFrames;
                    if(light>=8&&score[0]>=0.45&&score[1]>=20)consecutive++;else consecutive=0;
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
        awaitPage(inst,a,R.id.pagePlay,R.id.pageMore);
        awaitPage(inst,a,R.id.pagePlay,R.id.pageLyric);
        awaitTargetFocus(inst,a.findViewById(R.id.pagePlay));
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
        awaitRoundPlay(inst,a);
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

    /** Additional isolated animation-on run; original animation-off assertions still run unchanged. */
    static void runAnimated(Instrumentation inst, SharedPreferences prefs, Context ctx) throws Exception {
        require(com.RobinNotBad.BiliClient.ui.theme.DesignTokens.duration(190)>0,"system or project animation disabled");
        MusicDeviceAcceptance.FixturePage au=MusicDeviceAcceptance.opened;
        AudioManager am=(AudioManager)ctx.getSystemService(Context.AUDIO_SERVICE);
        int level=am.getStreamVolume(AudioManager.STREAM_MUSIC);
        require(au!=null && au.appliedPercent==41,"missing prepared AU gain");
        requireWatchViewport(au);
        ensurePaused(inst,au);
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
        } finally {
            if(cached!=null)ui(inst,cached::finish);
            AudioPlayerService.stopService(ctx);
            require(lyrics.delete(),"temporary fixture lyric cleanup");
        }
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
