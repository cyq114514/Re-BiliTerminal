package com.RobinNotBad.BiliClient.ui;

import android.app.Activity;
import android.app.Application;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.BuildConfig;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.settings.AudioPlayerMoreSortActivity;
import com.RobinNotBad.BiliClient.activity.settings.MusicPlayerMoreSortActivity;
import com.RobinNotBad.BiliClient.activity.settings.SettingSearchActivity;
import com.RobinNotBad.BiliClient.activity.settings.SettingMainActivity;
import com.RobinNotBad.BiliClient.activity.settings.SettingTerminalPlayerActivity;
import com.RobinNotBad.BiliClient.util.PlayerMoreOrder;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/** Real settings entry, long-press/drag, continued persistence and original focused app frames. */
public final class PlayerMoreSortTouch {
    public interface Capture { void save(Activity activity, String stage) throws Exception; }
    public interface Check { boolean test() throws Exception; }

    public static void require(boolean pass, String message) { if (!pass) throw new AssertionError(message); }

    public static void await(Check check, long millis, String message) throws Exception {
        long end = SystemClock.uptimeMillis() + millis;
        do {
            if (check.test()) return;
            SystemClock.sleep(65);
        } while (SystemClock.uptimeMillis() < end);
        throw new AssertionError(message);
    }

    public static final class Pages implements Application.ActivityLifecycleCallbacks, AutoCloseable {
        private final Application app;
        public final AtomicReference<Activity> resumed = new AtomicReference<>();
        private final List<Activity> created = Collections.synchronizedList(new ArrayList<>());
        public Pages(Instrumentation inst) {
            app = (Application)inst.getTargetContext().getApplicationContext();
            app.registerActivityLifecycleCallbacks(this);
        }
        @Override public void onActivityCreated(Activity a, Bundle state) { created.add(a); }
        @Override public void onActivityResumed(Activity a) { resumed.set(a); }
        @Override public void onActivityPaused(Activity a) { resumed.compareAndSet(a, null); }
        @Override public void onActivityStarted(Activity a) { }
        @Override public void onActivityStopped(Activity a) { }
        @Override public void onActivityDestroyed(Activity a) { resumed.compareAndSet(a, null); }
        @Override public void onActivitySaveInstanceState(Activity a, Bundle state) { }

        public Activity await(Instrumentation inst, Class<?> type, Activity notThis) throws Exception {
            AtomicReference<Activity> found = new AtomicReference<>();
            boolean[] warning = {false};
            PlayerMoreSortTouch.await(() -> {
                Activity a = resumed.get();
                if (a != null && a != notThis && type.isInstance(a)) {
                    inst.runOnMainSync(() -> {
                        if (!a.isFinishing() && !a.isDestroyed() && a.hasWindowFocus()) found.set(a);
                    });
                }
                // Same explicitly identified Android 9 debug warning, no arbitrary system-dialog dismiss.
                if (found.get() == null && !warning[0] && Build.VERSION.SDK_INT == 28)
                    warning[0] = Api28DebugWarning.acknowledge(inst);
                return found.get() != null;
            }, 7000, "did not reach a new focused " + type.getSimpleName());
            return found.get();
        }
        public int createdCount(Class<?> type) {
            synchronized (created) {
                int count = 0;
                for (Activity a : created) if (type.isInstance(a)) count++;
                return count;
            }
        }
        @Override public void close() { app.unregisterActivityLifecycleCallbacks(this); }
    }

    private static Class<?> type(PlayerMoreOrder.Target target) {
        return target == PlayerMoreOrder.Target.AUDIO ? AudioPlayerMoreSortActivity.class : MusicPlayerMoreSortActivity.class;
    }

    private static Rect screen(Activity a) {
        android.util.DisplayMetrics m = new android.util.DisplayMetrics();
        a.getWindowManager().getDefaultDisplay().getRealMetrics(m);
        return new Rect(0, 0, m.widthPixels, m.heightPixels);
    }

    private static Rect visible(Activity a, View v) {
        if (v == null || !v.isShown() || !v.hasWindowFocus() || v.getWidth() == 0) return null;
        Rect r = new Rect();
        if (!v.getGlobalVisibleRect(r)) return null;
        int[] root = new int[2]; v.getRootView().getLocationOnScreen(root);
        r.offset(root[0], root[1]);
        Rect s = screen(a);
        if (!r.intersect(s) || r.width() < 12 || r.height() < 12) return null;
        if (Build.VERSION.SDK_INT >= 23 && a.getResources().getConfiguration().isScreenRound()) {
            double x = r.exactCenterX() - s.exactCenterX(), y = r.exactCenterY() - s.exactCenterY();
            double radius = Math.min(s.width(), s.height()) / 2d - 4;
            if (x*x + y*y >= radius*radius) return null;
        }
        return r;
    }

    public static Rect visible(Instrumentation inst, Activity a, View v) {
        AtomicReference<Rect> result = new AtomicReference<>();
        inst.runOnMainSync(() -> result.set(visible(a, v)));
        return result.get();
    }

    public static Rect reachable(Instrumentation inst, Activity a, View v, View viewport) throws Exception {
        for (int i = 0; i <= 8; i++) {
            Rect hit = visible(inst, a, v);
            if (hit != null && hit.height() >= Math.min(24, v.getHeight())) return hit;
            Rect scroll = visible(inst, a, viewport);
            require(scroll != null, "missing focused scroll viewport");
            int[] pos=new int[2];
            inst.runOnMainSync(()->v.getLocationOnScreen(pos));
            int x=scroll.centerX(), start=scroll.top+scroll.height()*3/4, end=scroll.top+scroll.height()/4;
            // A previously revealed control may now be above the viewport. Use the actual
            // screen coordinates to perform the opposite real gesture instead of scrolling blindly.
            if(pos[1]+v.getHeight()/2<scroll.centerY()){int swap=start;start=end;end=swap;}
            drag(inst,x,start,x,end,0);
        }
        throw new AssertionError("control not reachable by real scroll: " + v.getId());
    }

    public static void event(Instrumentation inst, long down, int action, float x, float y) {
        MotionEvent ev = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0);
        ev.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try { inst.sendPointerSync(ev); } finally { ev.recycle(); }
    }

    public static void tap(Instrumentation inst, Rect r) {
        long down = SystemClock.uptimeMillis();
        event(inst, down, MotionEvent.ACTION_DOWN, r.centerX(), r.centerY());
        event(inst, down, MotionEvent.ACTION_UP, r.centerX(), r.centerY());
        inst.waitForIdleSync();
    }

    public static void drag(Instrumentation inst, int x1, int y1, int x2, int y2, long hold) {
        long down = SystemClock.uptimeMillis();
        event(inst, down, MotionEvent.ACTION_DOWN, x1, y1);
        if (hold > 0) SystemClock.sleep(hold);
        for (int step = 1; step <= 20; step++) {
            float f = step / 20f;
            event(inst, down, MotionEvent.ACTION_MOVE, x1 + (x2-x1)*f, y1 + (y2-y1)*f);
            SystemClock.sleep(25);
        }
        SystemClock.sleep(80);
        event(inst, down, MotionEvent.ACTION_UP, x2, y2);
        inst.waitForIdleSync();
    }

    private static View findText(View v, String text) {
        if (v instanceof TextView && text.contentEquals(((TextView)v).getText())) return v;
        if (v instanceof ViewGroup) {
            ViewGroup group = (ViewGroup)v;
            for (int i=0; i<group.getChildCount(); i++) {
                View found = findText(group.getChildAt(i), text);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static Rect label(Instrumentation inst, Activity a, String text) {
        AtomicReference<Rect> hit = new AtomicReference<>();
        inst.runOnMainSync(() -> hit.set(visible(a, findText(a.findViewById(android.R.id.content), text))));
        return hit.get();
    }

    private static Rect labelWithScroll(Instrumentation inst, Activity a, String text) throws Exception {
        for (int i=0; i<=36; i++) {
            Rect r = label(inst, a, text);
            if (r != null) return r;
            View scroll = a.findViewById(R.id.recyclerView);
            if (scroll == null) scroll = a.findViewById(R.id.scrollView);
            if (scroll == null) { SystemClock.sleep(100); continue; }
            Rect viewport = visible(inst, a, scroll);
            if (viewport == null) { SystemClock.sleep(100); continue; }
            drag(inst, viewport.centerX(), viewport.top+viewport.height()*3/4,
                    viewport.centerX(), viewport.top+viewport.height()/4, 0);
        }
        throw new AssertionError("setting not naturally touch-reachable: " + text);
    }

    private static Rect row(Instrumentation inst, Activity a, int position, String expected) {
        AtomicReference<Rect> result = new AtomicReference<>();
        inst.runOnMainSync(() -> {
            RecyclerView list = a.findViewById(R.id.recyclerView);
            if (list == null || list.isComputingLayout()) return;
            RecyclerView.ViewHolder holder = list.findViewHolderForAdapterPosition(position);
            if (holder == null) return;
            TextView text = holder.itemView.findViewById(R.id.item);
            if (text != null && expected.contentEquals(text.getText())
                    && holder.itemView.getScaleX() == 1f && holder.itemView.getScaleY() == 1f)
                result.set(visible(a, text));
        });
        return result.get();
    }

    public static void firstTwo(Instrumentation inst, Activity activity, PlayerMoreOrder.Target target,
                                List<String> order) throws Exception {
        await(() -> row(inst, activity, 0, target.label(order.get(0))) != null
                        && row(inst, activity, 1, target.label(order.get(1))) != null,
                7000, "actual first two rows not visible in saved order: " + order);
    }

    private static void cancelDrag(Instrumentation inst, Activity a, PlayerMoreOrder.Target target) throws Exception {
        List<String> original=PlayerMoreOrder.ids(target,PlayerMoreOrder.stored(target));
        Object stored=SharedPreferencesUtil.getSharedPreferences().getAll().get(target.key);
        firstTwo(inst,a,target,original);
        Rect one=row(inst,a,0,target.label(original.get(0))), two=row(inst,a,1,target.label(original.get(1)));
        require(one!=null && two!=null,"cancel gesture rows unavailable");
        long down=SystemClock.uptimeMillis();
        event(inst,down,MotionEvent.ACTION_DOWN,one.centerX(),one.centerY());
        SystemClock.sleep(ViewConfiguration.getLongPressTimeout()+180L);
        int endY=two.centerY()+two.height()/5;
        for(int step=1;step<=20;step++) {
            event(inst,down,MotionEvent.ACTION_MOVE,one.centerX()+(two.centerX()-one.centerX())*step/20f,
                    one.centerY()+(endY-one.centerY())*step/20f);
            SystemClock.sleep(25);
        }
        // Prove the actual drag changed the displayed adapter position before cancelling;
        // simply cancelling an untouched press would not exercise rollback.
        require(SharedPreferencesUtil.getSharedPreferences().getAll().get(target.key)==stored
                || java.util.Objects.equals(stored,SharedPreferencesUtil.getSharedPreferences().getAll().get(target.key)),
                "active drag persisted before release");
        boolean[] moved={false};
        inst.runOnMainSync(()->{
            RecyclerView list=a.findViewById(R.id.recyclerView);
            RecyclerView.ViewHolder first=list.findViewHolderForAdapterPosition(0);
            if(first!=null){
                TextView label=first.itemView.findViewById(R.id.item);
                moved[0]=target.label(original.get(1)).contentEquals(label.getText());
            }
        });
        event(inst,down,MotionEvent.ACTION_CANCEL,two.centerX(),endY);
        require(moved[0],"cancel test did not actually reorder the dragged rows");
        firstTwo(inst,a,target,original);
        require(java.util.Objects.equals(stored,SharedPreferencesUtil.getSharedPreferences().getAll().get(target.key)),
                "cancelled drag persisted a partial edit");
    }

    /** One genuine ItemTouchHelper long press and drag; check persistence and real reordered rows. */
    public static List<String> swapFirstTwo(Instrumentation inst, Activity a, PlayerMoreOrder.Target target,
                                             Capture capture) throws Exception {
        List<String> expected = PlayerMoreOrder.ids(target, PlayerMoreOrder.stored(target));
        firstTwo(inst, a, target, expected);
        if (capture != null) capture.save(a, "before");
        Rect first = row(inst, a, 0, target.label(expected.get(0)));
        Rect second = row(inst, a, 1, target.label(expected.get(1)));
        require(first != null && second != null && second.centerY() > first.centerY(), "invalid drag geometry");
        // Drag past the target row center, still inside its actual visible/hittable region.
        int toY = second.centerY() + Math.max(0, second.height()/5);
        drag(inst, first.centerX(), first.centerY(), second.centerX(), toY,
                ViewConfiguration.getLongPressTimeout()+180L);
        Collections.swap(expected, 0, 1);
        String serialized = PlayerMoreOrder.serialize(expected);
        await(() -> serialized.equals(PlayerMoreOrder.stored(target)), 7000,
                "actual released drag did not persist " + target + " expected=" + serialized
                        + " actual=" + PlayerMoreOrder.stored(target));
        firstTwo(inst, a, target, expected);
        if (capture != null) capture.save(a, "after");
        return expected;
    }

    private static String entry(PlayerMoreOrder.Target target) {
        return target == PlayerMoreOrder.Target.AUDIO ? "圆屏音频「更多」排序" : "圆屏音乐「更多」排序";
    }

    private static void back(Instrumentation inst) { inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK); inst.waitForIdleSync(); }

    private static Activity open(Instrumentation inst, Pages pages, Activity settings, PlayerMoreOrder.Target t,
                                 Activity previous) throws Exception {
        tap(inst, labelWithScroll(inst, settings, entry(t)));
        return pages.await(inst, type(t), previous);
    }

    private static void restore(SharedPreferences.Editor e, String key, Object value) {
        if (value == null) e.remove(key);
        else if (value instanceof String) e.putString(key, (String)value);
        else if (value instanceof Integer) e.putInt(key, (Integer)value);
        else if (value instanceof Float) e.putFloat(key, (Float)value);
        else if (value instanceof Long) e.putLong(key, (Long)value);
        else if (value instanceof Boolean) e.putBoolean(key, (Boolean)value);
        else throw new AssertionError("unexpected fixture preference type");
    }

    public static void runSettings(Instrumentation inst, float scale, boolean legacy) throws Exception {
        Context ctx = inst.getTargetContext();
        require(BuildConfig.DEBUG && "com.RobinNotBad.BiliClient.re.test".equals(ctx.getPackageName())
                && ("goldfish".equals(Build.HARDWARE) || "ranchu".equals(Build.HARDWARE)),
                "disposable debug emulator only");
        SharedPreferences prefs = SharedPreferencesUtil.getSharedPreferences();
        require(SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid,0L)==0
                && SharedPreferencesUtil.getString(SharedPreferencesUtil.cookies,"").isEmpty(), "signed-out only");
        PlayerMoreOrder.Target audio = PlayerMoreOrder.Target.AUDIO, music = PlayerMoreOrder.Target.MUSIC;
        Map<String, ?> before = prefs.getAll();
        require(prefs.edit().putFloat("dpi",scale).remove(audio.key).remove(music.key).commit(),"seed sort defaults");
        try (Pages pages = new Pages(inst)) {
            for (PlayerMoreOrder.Target target : new PlayerMoreOrder.Target[]{audio,music}) {
                PlayerMoreOrder.Target other = target == audio ? music : audio;
                Object previousOther = prefs.getAll().get(other.key);
                String prefix = "player-more-" + target.name().toLowerCase(java.util.Locale.ROOT)
                        + "-" + Math.round(scale*100);
                Activity main=null,index=null;
                Activity settings;
                if (!legacy && target == audio) {
                    // Standard profiles follow the normal Settings → internal player → audio group,
                    // including real scrolling, rather than using the search title placement.
                    main=inst.startActivitySync(new Intent(ctx,SettingMainActivity.class)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    pages.await(inst,SettingMainActivity.class,null);
                    tap(inst,labelWithScroll(inst,main,"内置播放器设置"));
                    index=pages.await(inst,SettingTerminalPlayerActivity.class,null);
                    tap(inst,labelWithScroll(inst,index,"音量与音频"));
                    settings=pages.await(inst,SettingTerminalPlayerActivity.class,index);
                } else {
                    // The existing settings-search user route; actual row touch/drag still required.
                    settings=inst.startActivitySync(new Intent(ctx, SettingTerminalPlayerActivity.class)
                            .putExtra(SettingSearchActivity.EXTRA_SCROLL_TITLE,entry(target))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                }
                final Activity settingsMain=main,settingsIndex=index;
                try {
                    pages.await(inst, SettingTerminalPlayerActivity.class, null);
                    Rect r = labelWithScroll(inst,settings,entry(target));
                    require(r!=null,"explicit round scope missing");
                    save(inst, settings, prefix+"-entry", legacy);
                    Activity untouched = open(inst,pages,settings,target,null);
                    android.util.DisplayMetrics physical = new android.util.DisplayMetrics();
                    untouched.getWindowManager().getDefaultDisplay().getRealMetrics(physical);
                    int actualDensity = untouched.getResources().getDisplayMetrics().densityDpi;
                    require(Math.abs(actualDensity - Math.round(physical.densityDpi * scale)) <= 1,
                            "actual sort density " + actualDensity + " physical=" + physical.densityDpi + " scale=" + scale);
                    firstTwo(inst, untouched, target, target.defaultIds());
                    require(!prefs.contains(target.key), "opening sort persisted defaults");
                    cancelDrag(inst,untouched,target);
                    back(inst);
                    pages.await(inst, SettingTerminalPlayerActivity.class, null);
                    require(!prefs.contains(target.key), "leaving untouched sort persisted defaults");
                    Activity sorting = open(inst,pages,settings,target,untouched);
                    List<String> order = swapFirstTwo(inst, sorting, target,
                            (a,stage)->save(inst,a,prefix+"-"+stage,legacy));
                    inst.runOnMainSync(sorting::recreate);
                    Activity recreated = pages.await(inst,type(target),sorting);
                    firstTwo(inst,recreated,target,order);
                    require(PlayerMoreOrder.serialize(order).equals(PlayerMoreOrder.stored(target)),
                            "recreated sort lost persistence");
                    require(java.util.Objects.equals(previousOther,prefs.getAll().get(other.key)),
                            "other player order changed");
                    save(inst,recreated,prefix+"-recreated",legacy);
                    back(inst);
                    pages.await(inst,SettingTerminalPlayerActivity.class,null);
                    Activity reopened = open(inst,pages,settings,target,recreated);
                    firstTwo(inst,reopened,target,order);
                    back(inst);
                    pages.await(inst,SettingTerminalPlayerActivity.class,null);
                } finally {
                    // Close only fixture-owned sorting/settings pages on failure as well.
                    Activity active = pages.resumed.get();
                    if (active != null && type(target).isInstance(active)) inst.runOnMainSync(active::finish);
                    inst.runOnMainSync(settings::finish);
                    if (settingsIndex!=null) inst.runOnMainSync(settingsIndex::finish);
                    if (settingsMain!=null) inst.runOnMainSync(settingsMain::finish);
                    inst.waitForIdleSync();
                }
                String witness = "PLAYER_MORE_SORT " + prefix + " actualEntry=true untouched=true cancelled=true drag=true recreated=true reopened=true isolated=true";
                android.util.Log.i("AU-QA",witness);
                if (legacy) {
                    Bundle status = new Bundle();
                    status.putString("stream","\n"+witness+"\n");
                    inst.sendStatus(0,status);
                }
            }
        } finally {
            SharedPreferences.Editor e = prefs.edit();
            restore(e,"dpi",before.get("dpi"));
            restore(e,audio.key,before.get(audio.key));
            restore(e,music.key,before.get(music.key));
            require(e.commit(),"restore sort fixture");
        }
    }

    public static int ownedWindow(Instrumentation inst,Activity a) {
        boolean[] focused={false};
        inst.runOnMainSync(()->focused[0]=a.hasWindowFocus()&&!a.isFinishing());
        require(focused[0],"only focused app screenshot");
        AccessibilityNodeInfo node=inst.getUiAutomation().getRootInActiveWindow();
        require(node!=null,"no focused application node");
        try {
            require(inst.getTargetContext().getPackageName().contentEquals(node.getPackageName()),"not fixture app");
            return node.getWindowId();
        } finally {node.recycle();}
    }

    public static void save(Instrumentation inst, Activity a, String name, boolean legacy) throws Exception {
        int window=ownedWindow(inst,a);
        Bitmap bitmap;
        if (legacy && Build.VERSION.SDK_INT >= 21) {
            try (ParcelFileDescriptor.AutoCloseInputStream png = new ParcelFileDescriptor.AutoCloseInputStream(
                    inst.getUiAutomation().executeShellCommand("screencap -p"))) {
                bitmap = BitmapFactory.decodeStream(png);
            }
        } else bitmap = inst.getUiAutomation().takeScreenshot();
        require(bitmap != null,"no actual screen frame");
        try {
            require(ownedWindow(inst,a)==window,"focused window changed during actual capture");
            File dir = legacy ? new File(inst.getTargetContext().getFilesDir(),"player-more-sort")
                    : new File(inst.getTargetContext().getExternalFilesDir(null),"ui-shots");
            require(dir.isDirectory() || dir.mkdirs(),"screenshot directory");
            File out = new File(dir,name+(legacy?".png.b64":".png"));
            try (FileOutputStream raw = new FileOutputStream(out)) {
                if (legacy) {
                    try (android.util.Base64OutputStream encoded = new android.util.Base64OutputStream(raw,android.util.Base64.NO_WRAP)) {
                        require(bitmap.compress(Bitmap.CompressFormat.PNG,100,encoded),"save actual frame");
                    }
                } else require(bitmap.compress(Bitmap.CompressFormat.PNG,100,raw),"save actual frame");
            }
        } finally { bitmap.recycle(); }
    }
}
