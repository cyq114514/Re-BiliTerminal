package com.RobinNotBad.BiliClient.ui;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.Layout;
import android.util.Base64;
import android.util.Base64OutputStream;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;

/**
 * 版本代号彩蛋在旧系统上的验收（含 Dalvik 的 API 19）：由 scripts/ui/settings-acceptance.sh 的
 * codename 阶段通过 {@code am instrument -e suite codename} 驱动，每次缩放一个进程。
 *
 * <p>与 {@link SettingsAcceptance} 同样的约束：只用框架类型，不链接应用类与资源 id；回调一律用显式的
 * 匿名类（API 19 上 lambda 会让这个 runner NoClassDefFoundError）。
 * 检查：关于页入口显示且文案正确 → 真实点击入口进代号页 → 缩放确实生效、标题单行、文字完整、
 * 页面用自己的底色 → 能滚到底 → 点顶栏回到关于页。
 */
final class CodenameAcceptance {
    private static final String BASE = "com.RobinNotBad.BiliClient.";
    private static final String ABOUT = BASE + "activity.settings.AboutActivity";
    private static final String PAGE = BASE + "activity.settings.VersionCodenameActivity";
    private static final String[] PAGE_TEXTS = {"codename_caption", "codename_title", "codename_subtitle",
            "codename_message", "codename_footer"};

    private final Instrumentation runner;
    private final Context target;
    private String prefix;
    private volatile boolean pageDestroyed;
    private boolean acknowledgedApiWarning;
    private Activity resumed; // accessed only on the main thread

    CodenameAcceptance(Instrumentation runner) {
        this.runner = runner;
        target = runner.getTargetContext();
    }

    void run(Bundle args) throws Exception {
        // Instrumentation.onCreate 启动的线程可能早于 Application.onCreate：先等它跑完
        runner.waitForIdleSync();
        check((BASE + "re.test").equals(target.getPackageName())
                && ("goldfish".equals(Build.HARDWARE) || "ranchu".equals(Build.HARDWARE)),
                "requires disposable debug emulator");
        int scale = Integer.parseInt(args.getString("scale"));
        prefix = "codename-" + scale;

        SharedPreferences prefs = target.getSharedPreferences("default", Context.MODE_PRIVATE);
        //开发者模式：当前版本还没走到登记的版本周期时，关于页据此预览最新一条代号
        check(prefs.edit().putBoolean("setup", true).putBoolean("crash_report_enabled_v2", false)
                .putBoolean("crash_report_notice_v2", true).putBoolean("usage_stats_enabled_v2", false)
                .putBoolean("disclaimer_shown", true).putBoolean("night_reminder_enable", false)
                .putBoolean("developer", true).putFloat("dpi", scale / 100f).commit(), "seed");

        observeLifecycle();
        final Activity about = runner.startActivitySync(new Intent().setClassName(target, ABOUT)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        //入口卡片排在头像、标题、版本卡片之后，放大字号后落在首屏之外：先找到它，再滚进可视区
        View card = awaitView(about, "codename_card", false);
        TextView entryTitle = (TextView) card.findViewById(id("codename_card_title"));
        TextView entryHint = (TextView) card.findViewById(id("codename_card_hint"));
        String entry = String.valueOf(entryTitle.getText());
        check(entry.endsWith("Vinland") && entryHint.getText().toString().equals("点击查看版本彩蛋"),
                "entry card text: " + entry + " / " + entryHint.getText());
        checkTextsComplete(new TextView[]{entryTitle, entryHint});
        reveal(about, card);
        card = awaitView(about, "codename_card", true);
        capture("about");

        //真实点击入口
        Instrumentation.ActivityMonitor monitor = runner.addMonitor(PAGE, null, false);
        check(about.hasWindowFocus(), "about lost focus before tapping the entry");
        tap(card);
        final Activity page = runner.waitForMonitorWithTimeout(monitor, 10000);
        check(page != null, "tapping the entry did not open the codename page");
        awaitFocus(page);
        check(page.getResources().getDisplayMetrics().densityDpi == (int) (160 * (scale / 100f)),
                "app density not applied: " + page.getResources().getDisplayMetrics().densityDpi);

        String title = string("codename_001_title");
        TextView titleView = (TextView) page.findViewById(id("codename_title"));
        String shown = titleView.getText().toString();
        //API 21 起用 letterSpacing，更早的系统退回用空格把字拉开
        check(shown.equals(title) || shown.equals(spread(title)), "title: " + shown);
        check(titleView.getLayout() != null && titleView.getLayout().getLineCount() == 1, "title wrapped: " + shown);
        TextView[] texts = new TextView[PAGE_TEXTS.length];
        for (int i = 0; i < PAGE_TEXTS.length; i++) texts[i] = (TextView) page.findViewById(id(PAGE_TEXTS[i]));
        checkTextsComplete(texts);
        check(((TextView) page.findViewById(id("codename_message"))).getText().toString()
                .equals(string("codename_001_message")), "message text");
        int pageColor = target.getResources().getColor(resource("codename_001_page", "color"));
        View contentFrame = page.findViewById(android.R.id.content);
        check(contentFrame.getBackground() instanceof ColorDrawable
                && ((ColorDrawable) contentFrame.getBackground()).getColor() == pageColor,
                "page must paint its own background");
        View illustration = (View) page.findViewById(id("codename_illustration"));
        check(illustration instanceof ViewGroup && ((ViewGroup) illustration).getChildCount() == 1
                && ((ViewGroup) illustration).getChildAt(0).getHeight() > 0, "illustration missing");
        capture("page");

        //滚到底：底部小字完整可见
        final boolean[] bottom = new boolean[1];
        runner.runOnMainSync(new Runnable() {
            @Override public void run() {
                ScrollView scroll = (ScrollView) page.findViewById(id("scrollView"));
                View child = scroll.getChildAt(0);
                //ScrollView.scrollTo 不认 Integer.MAX_VALUE：按内容高度自己算上限
                int max = Math.max(0, child.getHeight() - (scroll.getHeight()
                        - scroll.getPaddingTop() - scroll.getPaddingBottom()));
                scroll.scrollTo(0, max);
                TextView footer = (TextView) page.findViewById(id("codename_footer"));
                Rect visible = new Rect();
                bottom[0] = scroll.getScrollY() == max && footer.isShown() && footer.getGlobalVisibleRect(visible)
                        && visible.height() == footer.getHeight() && visible.width() == footer.getWidth();
            }
        });
        check(bottom[0], "footer not fully visible at the end of the page");
        capture("page-bottom");

        //点顶栏返回：页面走完退出流程，关于页重新拿到焦点
        final boolean[] clicked = new boolean[1];
        runner.runOnMainSync(new Runnable() {
            @Override public void run() {
                clicked[0] = page.findViewById(id("top")).performClick();
            }
        });
        check(clicked[0], "top bar must be clickable");
        awaitFocus(about);
        check(pageDestroyed || page.isFinishing(), "codename page should have closed");
        check(about.findViewById(id("codename_card")).isShown(), "about page lost the entry after returning");
    }

    private void observeLifecycle() {
        ((android.app.Application) target.getApplicationContext()).registerActivityLifecycleCallbacks(
                new android.app.Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityCreated(Activity a, Bundle state) { }
            @Override public void onActivityStarted(Activity a) { }
            @Override public void onActivityResumed(Activity a) { resumed = a; }
            @Override public void onActivityPaused(Activity a) { if (resumed == a) resumed = null; }
            @Override public void onActivityStopped(Activity a) { }
            @Override public void onActivitySaveInstanceState(Activity a, Bundle state) { }
            @Override public void onActivityDestroyed(Activity a) {
                if (PAGE.equals(a.getClass().getName())) pageDestroyed = true;
            }
        });
    }

    /** API 21 起才有的 letterSpacing 不可用时，页面用空格把字拉开 */
    private static String spread(String text) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            if (i > 0) out.append(' ');
            out.append(text.charAt(i));
        }
        return out.toString();
    }

    private void status(String message) {
        Bundle b = new Bundle();
        b.putString("stream", "\nCODENAME " + prefix + " " + message + "\n");
        runner.sendStatus(0, b);
    }

    private int id(String name) {
        return resource(name, "id");
    }

    private String string(String name) {
        return target.getString(resource(name, "string"));
    }

    /** 按资源类型取名：控件 id、字符串、颜色各有各的命名空间，不能用控件 id 去取字符串 */
    private int resource(String name, String type) {
        int id = target.getResources().getIdentifier(name, type, target.getPackageName());
        check(id != 0, "missing " + type + " resource " + name);
        return id;
    }

    /** 等页面拿到窗口焦点并且控件已经排好版；requireVisible 时还要它有可见部分 */
    private View awaitView(final Activity activity, final String resource, final boolean requireVisible) {
        final int id = id(resource);
        final View[] result = new View[1];
        long end = SystemClock.uptimeMillis() + 20000;
        do {
            SystemClock.sleep(100);
            if (!activity.hasWindowFocus()) acknowledgeApi28DebugWarning();
            runner.runOnMainSync(new Runnable() {
                @Override public void run() {
                    if (activity.hasWindowFocus()) result[0] = find(activity.getWindow().getDecorView(), id, requireVisible);
                }
            });
        } while (result[0] == null && SystemClock.uptimeMillis() < end);
        if (result[0] == null) {
            String[] details = {""};
            runner.runOnMainSync(new Runnable() {
                @Override public void run() {
                    View card = activity.findViewById(id);
                    View decor = activity.getWindow().getDecorView();
                    details[0] = ",focus=" + activity.hasWindowFocus()
                        + ",resumed=" + (activity == resumed) + ",destroyed=" + activity.isDestroyed()
                        + ",attached=" + decor.isAttachedToWindow() + ",sameToken="
                        + (card != null && card.getWindowToken() != null && card.getWindowToken() == decor.getWindowToken())
                        + ",warningAck=" + acknowledgedApiWarning + ",finishing=" + activity.isFinishing()
                        + ",visibleRequired=" + requireVisible + ",decor="
                        + activity.getWindow().getDecorView().getWidth() + "x" + activity.getWindow().getDecorView().getHeight()
                        + (card == null ? ",view=missing" : ",view=" + card.getWidth() + "x" + card.getHeight()
                        + ",visibility=" + card.getVisibility() + ",shown=" + card.isShown());
                }
            });
            android.view.accessibility.AccessibilityNodeInfo root = runner.getUiAutomation().getRootInActiveWindow();
            boolean ours = root != null && target.getPackageName().contentEquals(
                    root.getPackageName() == null ? "" : root.getPackageName());
            String owner = root == null ? "no-root" : String.valueOf(root.getPackageName());
            if (root != null) root.recycle();
            String system = "";
            if (Build.VERSION.SDK_INT == 28) try { system = LegacyFocus.read(runner, target); }
            catch (RuntimeException unavailable) { system = ",focusDiagnostics=unavailable"; }
            AssertionError failure = new AssertionError("not visible " + activity.getLocalClassName() + "/"
                    + resource + details[0] + ",appOwnedWindow=" + ours + ",activePackage="
                    + (owner.matches("[a-zA-Z0-9_.-]{1,160}") ? owner : "other") + system);
            if (ours) try { capture("readiness-failure"); }
            catch (Exception | AssertionError badShot) { failure.addSuppressed(badShot); }
            throw failure;
        }
        SystemClock.sleep(350);
        return result[0];
    }

    // Isolated API28 debug guest only. Record fixed component names/booleans, not UI text,
    // window titles, launch extras, screenshots of unknown windows, or complete dumpsys.
    @android.annotation.TargetApi(28)
    private static final class LegacyFocus {
        static String read(Instrumentation runner, Context target) {
            android.app.KeyguardManager lock = (android.app.KeyguardManager) target.getSystemService(Context.KEYGUARD_SERVICE);
            android.os.PowerManager power = (android.os.PowerManager) target.getSystemService(Context.POWER_SERVICE);
            return ",keyguard=" + (lock != null && lock.isKeyguardLocked())
                    + ",interactive=" + (power != null && power.isInteractive())
                    + ",wmFocus=" + component(runner, "dumpsys -t 2 window windows", "mCurrentFocus=")
                    + ",amResumed=" + component(runner, "dumpsys -t 2 activity activities", "mResumedActivity:");
        }
        private static String component(Instrumentation runner, String command, String field) {
            java.util.regex.Pattern cmp = java.util.regex.Pattern.compile("([A-Za-z0-9_.]+/[A-Za-z0-9_.$]+)");
            android.os.ParcelFileDescriptor fd = runner.getUiAutomation().executeShellCommand(command);
            if (fd == null) return "unavailable";
            try (java.io.BufferedReader lines = new java.io.BufferedReader(new java.io.InputStreamReader(
                    new android.os.ParcelFileDescriptor.AutoCloseInputStream(fd), java.nio.charset.StandardCharsets.UTF_8))) {
                String line;
                while ((line=lines.readLine()) != null) if (line.contains(field)) {
                    java.util.regex.Matcher m = cmp.matcher(line);
                    return m.find() ? m.group(1) : "no-component";
                }
            } catch (java.io.IOException | RuntimeException ignored) { return "unavailable"; }
            return "not-reported";
        }
    }

    private void awaitFocus(final Activity activity) {
        long end = SystemClock.uptimeMillis() + 15000;
        boolean focused = false;
        do {
            SystemClock.sleep(100);
            if (!activity.hasWindowFocus()) acknowledgeApi28DebugWarning();
            focused = activity.hasWindowFocus();
        } while (!focused && SystemClock.uptimeMillis() < end);
        check(focused, "no window focus on " + activity.getLocalClassName());
        SystemClock.sleep(350);
    }

    private static View find(View root, int id, boolean requireVisible) {
        if (!root.isShown() || root.getWidth() <= 0) return null;
        if (root.getId() == id && (!requireVisible || root.getGlobalVisibleRect(new Rect()))) return root;
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                View match = find(group.getChildAt(i), id, requireVisible);
                if (match != null) return match;
            }
        }
        return null;
    }

    /** 把控件滚到滚动区靠上的位置，保证它的中心点能被点到 */
    private void reveal(final Activity activity, final View view) {
        runner.runOnMainSync(new Runnable() {
            @Override public void run() {
                ScrollView scroll = (ScrollView) activity.findViewById(id("scrollView"));
                if (scroll == null) return;
                int top = 0;
                for (View v = view; v != null && v != scroll;
                     v = v.getParent() instanceof View ? (View) v.getParent() : null) {
                    top += v.getTop();
                }
                scroll.scrollTo(0, Math.max(0, top - scroll.getPaddingTop()));
            }
        });
        SystemClock.sleep(300);
    }

    private void tap(View view) {
        Rect rect = new Rect();
        check(view.getGlobalVisibleRect(rect) && !rect.isEmpty(), "tap target not visible");
        long now = SystemClock.uptimeMillis();
        for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
            MotionEvent event = MotionEvent.obtain(now, SystemClock.uptimeMillis(), action, rect.centerX(), rect.centerY(), 0);
            event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            try {
                runner.sendPointerSync(event);
            } finally {
                event.recycle();
            }
            SystemClock.sleep(60);
        }
    }

    /** 这一行文字的实际占宽：去掉行尾空白。换行处留在行末的空格不显示，但 Layout.getLineWidth 会把它算进去。 */
    private static float visibleLineWidth(TextView view, int line) {
        Layout layout = view.getLayout();
        CharSequence text = view.getText().subSequence(layout.getLineStart(line), layout.getLineEnd(line));
        int end = text.length();
        while (end > 0 && Character.isWhitespace(text.charAt(end - 1))) end--;
        return layout.getPaint().measureText(text, 0, end);
    }

    /** 每一行都没有省略、没有超出可用宽度，高度不被裁切 */
    private static void checkTextsComplete(TextView[] views) {
        for (TextView view : views) {
            Layout layout = view.getLayout();
            check(layout != null, "text not laid out");
            int available = view.getWidth() - view.getCompoundPaddingLeft() - view.getCompoundPaddingRight();
            for (int line = 0; line < layout.getLineCount(); line++) {
                check(layout.getEllipsisCount(line) == 0, "line " + line + " ellipsized: " + view.getText());
                float width = visibleLineWidth(view, line);
                check(width <= available + 1f,
                        "line " + line + " overflows " + width + " > " + available + ": " + view.getText());
            }
            check(layout.getHeight() <= view.getHeight() + 1, "text clipped: " + view.getText());
        }
    }

    private void acknowledgeApi28DebugWarning() {
        if (!acknowledgedApiWarning && Api28DebugWarning.acknowledge(runner)) {
            acknowledgedApiWarning = true;
            status("acknowledged exact AOSP Debug diagnostic");
        }
    }

    private void capture(String page) throws Exception {
        runner.waitForIdleSync();
        SystemClock.sleep(350);
        Bitmap screen = runner.getUiAutomation().takeScreenshot();
        check(screen != null, "no screenshot");
        File directory = new File(target.getFilesDir(), "settings-acceptance");
        check(directory.isDirectory() || directory.mkdir(), "cannot create private screenshot directory");
        try (FileOutputStream file = new FileOutputStream(new File(directory, prefix + "-" + page + ".png.b64"));
             Base64OutputStream out = new Base64OutputStream(file, Base64.NO_WRAP)) {
            check(screen.compress(Bitmap.CompressFormat.PNG, 100, out), "screenshot encoding");
        } finally {
            screen.recycle();
        }
        status("captured " + page);
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
