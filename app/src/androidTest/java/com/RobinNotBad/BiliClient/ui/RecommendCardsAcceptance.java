package com.RobinNotBad.BiliClient.ui;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Base64;
import android.util.Base64OutputStream;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.TextView;

import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.video.local.LocalListActivity;
import com.RobinNotBad.BiliClient.activity.settings.RecommendSearchSettingsActivity;
import com.RobinNotBad.BiliClient.activity.video.RecommendActivity;
import com.RobinNotBad.BiliClient.adapter.video.VideoCardAdapter;
import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.util.RecommendationLayout;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

/** Offline: navigation/settings/RecyclerView are real; only video data are fixtures. */
final class RecommendCardsAcceptance {
    final Instrumentation i;
    final Context target;
    RecommendCardsAcceptance(Instrumentation i) { this.i = i; target = i.getTargetContext(); }
    static void require(boolean condition, String reason) { if (!condition) throw new AssertionError(reason); }

    // Fixed component/window information from the disposable AVD only. A post-mortem
    // dumpsys would show the launcher after instrumentation exits, hiding the cause.
    private String activeWindow() {
        android.view.accessibility.AccessibilityNodeInfo root = i.getUiAutomation().getRootInActiveWindow();
        String owner = "none";
        if (root != null) {
            owner = root.getPackageName() + "/" + root.getClassName();
            for (String text : new String[]{"Detected problems with API compatibility", "This app was built for an older version of Android",
                    "Allow", "Start", "取消", "推荐页卡片布局", "双列卡片"}) {
                if (!root.findAccessibilityNodeInfosByText(text).isEmpty()) owner += " [" + text + "]";
            }
            root.recycle();
        }
        return owner + (Build.VERSION.SDK_INT >= 21 ? SettingsAcceptance.Focus21.components(i) : "");
    }

    // Main-thread AssertionError must reach the test runner, not terminate the target process
    // and replace the failing condition with an uninformative "Process crashed".
    private void ui(Runnable check) {
        final Throwable[] error = {null};
        i.runOnMainSync(() -> {
            try { check.run(); } catch (Throwable t) { error[0] = t; }
        });
        if (error[0] != null) throw new AssertionError("recommendation fixture UI", error[0]);
    }

    private void stage(String msg) {
        Bundle status = new Bundle();
        status.putString("stream", "\nrecommendation fixture: " + msg + "\n");
        i.sendStatus(0, status);
    }

    // Cold Wear AVDs can leave the onboarding/launcher window foreground even after
    // ActivityMonitor observed the app's onResume. Select only our already-existing
    // task, as from Recents; never tap through onboarding or a permission prompt.
    @android.annotation.TargetApi(30)
    private boolean foregroundFromWearStart(android.app.Activity own) throws java.io.IOException {
        if (Build.VERSION.SDK_INT != 30 || own.isDestroyed() || own.isFinishing()
                || !target.getPackageName().equals(own.getPackageName()) || own.getTaskId() < 0) return false;
        android.view.accessibility.AccessibilityNodeInfo root = i.getUiAutomation().getRootInActiveWindow();
        if (root == null) return false;
        boolean wearStart = false;
        try {
            if (!"com.google.android.wearable.sysui".contentEquals(root.getPackageName() == null ? "" : root.getPackageName())) return false;
            for (android.view.accessibility.AccessibilityNodeInfo node : root.findAccessibilityNodeInfosByText("Start")) {
                // This is an identity signal, not a click target: Wear may expose the prompt as a
                // content description. We do not click or dismiss any system window.
                wearStart = true;
                node.recycle();
            }
        } finally { root.recycle(); }
        if (!wearStart) return false;
        // AOSP 11 ActivityManagerShellCommand.runTaskFocus selects this task ID.
        int task = own.getTaskId();
        try (java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.InputStreamReader(
                new android.os.ParcelFileDescriptor.AutoCloseInputStream(i.getUiAutomation()
                        .executeShellCommand("am task focus " + task)), "UTF-8"))) {
            require(("Setting focus to task " + task).equals(reader.readLine()), "could not select our own emulator task");
            while (reader.readLine() != null) { /* wait for shell to close */ }
        }
        stage("selected app task from foreground Wear Start");
        return true;
    }

    private java.util.concurrent.atomic.AtomicReference<okhttp3.OkHttpClient> clients;
    private okhttp3.OkHttpClient previous;

    // Override only the anonymous feed fixture body, never the network or its policy.
    private volatile String feedFixture;

    @SuppressWarnings("unchecked")
    private void installFeed() throws Exception {
        // Let the real RecommendApi, callback, adapter, and row binding run. Inject at
        // transport only: a late real response can otherwise overwrite a manually attached adapter.
        org.json.JSONArray cards = new org.json.JSONArray();
        for (int n = 0; n < 12; n++) cards.put(new org.json.JSONObject()
                .put("title", "推荐视频 " + n + "：这是一条较长的测试标题")
                .put("card_goto", "av").put("idx", n + 1)
                .put("args", new org.json.JSONObject().put("aid", n + 1).put("up_name", "作者 " + n))
                .put("player_args", new org.json.JSONObject().put("duration", 123))
                .put("cover_left_text_1", "1.6 万观看"));
        feedFixture = new org.json.JSONObject().put("code", 0)
                .put("data", new org.json.JSONObject().put("items", cards)).toString();
        java.lang.reflect.Field client = com.RobinNotBad.BiliClient.util.NetWorkUtil.class.getDeclaredField("INSTANCE");
        client.setAccessible(true);
        clients = (java.util.concurrent.atomic.AtomicReference<okhttp3.OkHttpClient>)client.get(null);
        okhttp3.OkHttpClient fixture = new okhttp3.OkHttpClient.Builder().addInterceptor(chain ->
            new okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                .code(200).message("fixture")
                .body(okhttp3.ResponseBody.create(okhttp3.MediaType.parse("application/json"),
                    "/x/v2/feed/index".equals(chain.request().url().encodedPath()) ? feedFixture : "{\"code\":0,\"data\":{}}"))
                .build()).build();
        previous = clients.getAndSet(fixture);
    }

    void run(Bundle args) throws Exception {
        i.waitForIdleSync();
        require(("goldfish".equals(Build.HARDWARE) || "ranchu".equals(Build.HARDWARE))
                && "com.RobinNotBad.BiliClient.re.test".equals(target.getPackageName()), "test emulator only");
        android.accessibilityservice.AccessibilityServiceInfo info = i.getUiAutomation().getServiceInfo();
        info.flags |= android.accessibilityservice.AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
                | android.accessibilityservice.AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS;
        i.getUiAutomation().setServiceInfo(info);
        int scale = Integer.parseInt(args.getString("scale"));
        SharedPreferences p = target.getSharedPreferences("default", Context.MODE_PRIVATE);
        require(!p.contains("mid") || p.getLong("mid", 0L) == 0, "empty account required");
        require(p.edit().putFloat("dpi", scale/100f).putBoolean("player_ui_round", "round".equals(args.getString("shape")))
                .putBoolean("setup", true).putBoolean("crash_report_enabled_v2", false).putBoolean("crash_report_notice_v2", true)
                .putBoolean("crash_report_notice_121", true).putBoolean("hiwear_announcement_auto_check", false).putBoolean("update_check_on_start", false)
                .putBoolean("night_reminder_enable", false).putBoolean("usage_stats_enabled_v2", false)
                .putBoolean("disclaimer_shown", true).putInt("tutorial_ver_recommend", 999)
                .putInt("update_log_seen_code", Integer.MAX_VALUE).remove(RecommendationLayout.KEY)
                .putBoolean("home_app_recommend", true).putBoolean("home_app_recommend_sign", false)
                .putBoolean("ui_landscape", false).putBoolean(SharedPreferencesUtil.QOOKIE_COVER_CARD_STYLE, false).commit(), "seed");
        boolean detailOnly = "yes".equals(args.getString("detailOnly"));
        if (detailOnly) {
            boolean round = !"square".equals(args.getString("shape"));
            require(p.edit().putBoolean("player_ui_round", round)
                    .putString("round_ui_mode", "forced-round".equals(args.getString("shape")) ? "round" : "auto")
                    .commit(), "detail screen mode");
        }
        installFeed();
        try {
            exercise(args, scale, p);
        } finally {
            clients.set(previous);
        }
    }

    // Calibrate the emulator compositor separately from screenshots of the real cards.
    // Paint a temporary bright disc backdrop into the decor overlay, never into evidence PNGs.
    private void checkRoundMask(RecommendActivity feed) {
        android.graphics.drawable.ColorDrawable probe = new android.graphics.drawable.ColorDrawable(0xff19d76b);
        View decor = feed.getWindow().getDecorView();
        try {
            ui(() -> {
                require(decor.getWidth() == 240 && decor.getHeight() == 240, "unexpected round decor");
                probe.setBounds(0, 0, 240, 240);
                decor.getOverlay().add(probe);
                decor.invalidate();
            });
            i.waitForIdleSync();
            SystemClock.sleep(300);
            Bitmap shot = i.getUiAutomation().takeScreenshot();
            require(shot != null, "round compositor probe unavailable");
            try {
                require(shot.getWidth() == 240 && shot.getHeight() == 240, "unexpected framebuffer");
                boolean fullBuffer = true, centeredDisc = true;
                for (int pos : new int[]{8, 40, 120, 199, 231}) for (int axis = 0; axis < 2; axis++) {
                    int lo = 240, hi = -1;
                    for (int v = 0; v < 240; v++) {
                        int pixel = axis == 0 ? shot.getPixel(v,pos) : shot.getPixel(pos,v);
                        if (Math.abs(android.graphics.Color.red(pixel)-25) < 10
                                && Math.abs(android.graphics.Color.green(pixel)-215) < 10
                                && Math.abs(android.graphics.Color.blue(pixel)-107) < 10) {
                            lo=Math.min(lo,v); hi=Math.max(hi,v);
                        }
                    }
                    int span=hi-lo+1;
                    boolean symmetric = Math.abs(lo+hi-239)<=12;
                    fullBuffer &= lo<=2 && hi>=237;
                    boolean nearEdge = pos == 8 || pos == 231;
                    centeredDisc &= symmetric && (pos==120 ? span>=225 : nearEdge ? span>=65 && span<=110 : span>=150 && span<=205);
                }
                // Android screenshots are software framebuffers. Some Wear images include a
                // round mask; others export every pixel and mask only on physical glass. A
                // misaligned/partially masked image is neither and must still fail.
                require((fullBuffer || centeredDisc) && feed.getResources().getConfiguration().isScreenRound(),
                        "non-round device or asymmetric screenshot crop");
                stage("round framebuffer=" + (centeredDisc ? "centered-disc" : "full unmasked square"));
            } finally { shot.recycle(); }
        } finally { ui(() -> {decor.getOverlay().remove(probe); decor.invalidate();}); }
    }

    // A 24dp square must fit inside the visible tile AND within 4px of clearance
    // from the nominal round face. This operates on actual measured screen coordinates
    // whether or not Android's screenshot carries the final hardware mask.
    private static boolean roundHitArea(View tile, int scale) {
        Rect b = new Rect();
        if (!tile.getGlobalVisibleRect(b)) return false;
        int side = Math.round(24f*scale/100f);
        for (int x=b.left; x+side<=b.right; x+=2) for (int y=b.top; y+side<=b.bottom; y+=2) {
            int dx=Math.max(Math.abs(120-x), Math.abs(120-(x+side)));
            int dy=Math.max(Math.abs(120-y), Math.abs(120-(y+side)));
            if (dx*dx + dy*dy <= 116*116) return true;
        }
        return false;
    }

    // One real foreground task on the Wear AVD. LauncherDefault may reach LocalList while
    // offline, or the recommendation itself. Do not race Splash by starting a second CLEAR_TASK.
    private RecommendActivity openFeed(boolean wear, int scale) throws Exception {
        if (!wear) return (RecommendActivity) i.startActivitySync(new Intent(target, RecommendActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        Instrumentation.ActivityMonitor local = i.addMonitor(LocalListActivity.class.getName(), null, false);
        Instrumentation.ActivityMonitor recommend = i.addMonitor(RecommendActivity.class.getName(), null, false);
        try {
            String component = target.getPackageName() + "/com.RobinNotBad.BiliClient.LauncherDefault";
            try (java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.InputStreamReader(
                    new android.os.ParcelFileDescriptor.AutoCloseInputStream(i.getUiAutomation().executeShellCommand(
                            "am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n " + component)), "UTF-8"))) {
                boolean ok = false;
                for (String line; (line = reader.readLine()) != null;) if ("Status: ok".equals(line.trim())) ok = true;
                if (!ok) throw new AssertionError("launcher start failed: " + focusEvidence(null, scale));
            }
            long end = SystemClock.elapsedRealtime() + 30000;
            boolean selected = false;
            Activity seen = null;
            do {
                Activity ready = recommend.getLastActivity();
                if (ready == null) ready = local.getLastActivity();
                if (ready != null) {
                    seen = ready;
                    final Activity page = ready;
                    final boolean[] focused = {false};
                    ui(() -> focused[0] = !page.isFinishing() && !page.isDestroyed() && page.hasWindowFocus());
                    if (focused[0]) {
                        if (page instanceof RecommendActivity) return (RecommendActivity) page;
                        ui(() -> page.startActivity(new Intent(page, RecommendActivity.class)));
                        RecommendActivity feed = (RecommendActivity)i.waitForMonitorWithTimeout(recommend, 15000);
                        if (feed == null || feed.getTaskId() != page.getTaskId())
                            throw new AssertionError("did not navigate to recommendation in the launcher task: "
                                    + focusEvidence(feed == null ? page : feed, scale));
                        return feed;
                    }
                    acknowledgeRoundIntro();
                    if (!selected) selected = foregroundFromWearStart(page);
                }
                SystemClock.sleep(100);
            } while (SystemClock.elapsedRealtime() < end);
            throw new AssertionError("launcher never reached its foreground destination: " + focusEvidence(seen, scale));
        } finally {
            i.removeMonitor(recommend);
            i.removeMonitor(local);
        }
    }

    // A fresh round-watch installation can show this product introduction after the first page
    // resumes. Keep the app's actual selected theme. Never acknowledge an arbitrary dialog.
    private boolean wearFixture;

    private void acknowledgeRoundIntro() {
        if (!wearFixture) return;
        AccessibilityNodeInfo root = i.getUiAutomation().getRootInActiveWindow();
        if (root == null) return;
        try {
            if (!target.getPackageName().equals(String.valueOf(root.getPackageName()))) return;
            for (String s : new String[]{target.getString(R.string.round_qookie_title),
                    target.getString(R.string.round_qookie_intro), "恢复默认"}) {
                if (!exactDialogText(root, s, false)) return;
            }
            if (exactDialogText(root, "知道了", true))
                stage("confirmed the app's round Qookie introduction (default unchanged)");
        } finally { root.recycle(); }
    }

    private static boolean exactDialogText(AccessibilityNodeInfo root, String s, boolean press) {
        List<AccessibilityNodeInfo> nodes = root.findAccessibilityNodeInfosByText(s);
        try {
            for (AccessibilityNodeInfo node : nodes) {
                if (node.getText() == null || !s.contentEquals(node.getText())
                        || node.getWindowId() != root.getWindowId()
                        || !String.valueOf(root.getPackageName()).equals(String.valueOf(node.getPackageName()))) continue;
                if (!press) return true;
                if (node.isVisibleToUser() && node.isEnabled() && node.isClickable())
                    return node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            }
            return false;
        } finally { for (AccessibilityNodeInfo node : nodes) node.recycle(); }
    }

    // BEGIN PURE KITKAT SYSTEM ERROR IDENTITY
    static boolean systemStringIdentity(int id, String pkg, String type, String entry, String requested) {
        return id > 0 && "android".equals(pkg) && "string".equals(type)
                && requested != null && requested.equals(entry);
    }
    static boolean exactSystemNode(String expected, String actual, boolean button, String owner,
                                   String type, int rootWindow, int nodeWindow, boolean visible,
                                   boolean enabled, boolean clickable) {
        return expected != null && !expected.isEmpty() && expected.equals(actual)
                && "android".equals(owner) && rootWindow >= 0 && rootWindow < Integer.MAX_VALUE && nodeWindow == rootWindow
                && visible && (button ? ("android.widget.Button".equals(type) && enabled && clickable)
                                      : "android.widget.TextView".equals(type));
    }
    static String kitkatErrorKind(boolean qualified, boolean resources, int crash, int anr, int close, int wait) {
        if (qualified && resources && close == 1) {
            if (crash == 1 && anr == 0 && wait == 0) return "acore-crash";
            if (crash == 0 && anr == 1 && wait == 1) return "acore-anr";
        }
        return "other";
    }
    static boolean knownAcoreCrash(int sdk, boolean attempted, boolean liveWaitingSettings,
                                   boolean same, String kind) {
        return sdk == 19 && !attempted && liveWaitingSettings && same && "acore-crash".equals(kind);
    }
    // END PURE KITKAT SYSTEM ERROR IDENTITY

    // AOSP android-4.4_r1.2 AppErrorDialog/AppNotRespondingDialog both
    // expose the process name. Resolve the exact *current locale* framework
    // resource rather than guessing its text or clicking a generic OK.
    private static String systemErrorText(String key, boolean process) {
        try {
            android.content.res.Resources res = android.content.res.Resources.getSystem();
            int id = res.getIdentifier(key, "string", "android");
            if (id <= 0 || !systemStringIdentity(id, res.getResourcePackageName(id),
                    res.getResourceTypeName(id), res.getResourceEntryName(id), key)) return null;
            String value = process ? res.getString(id, "android.process.acore") : res.getString(id);
            if (value.isEmpty() || (process && (!value.contains("android.process.acore")
                    || value.equals("android.process.acore")))) return null;
            return value;
        } catch (RuntimeException unavailable) { return null; }
    }

    /** Counts exact text plus exact resource-ID matches, capped at ambiguous=2.
     * No action is performed and no actual text or unrecognised identifier
     * is serialized. A node without a reported view ID is not an exact match. */
    private static int[] systemErrorNodes(AccessibilityNodeInfo root, String expected,
                                          boolean button, String resourceName) {
        int[] count = {0, 0};
        if (expected == null) return count;
        List<AccessibilityNodeInfo> nodes = root.findAccessibilityNodeInfosByText(expected);
        try {
            for (AccessibilityNodeInfo node : nodes) {
                if (!node.refresh() || !exactSystemNode(expected, node.getText()==null?null:node.getText().toString(), button,
                        String.valueOf(node.getPackageName()), String.valueOf(node.getClassName()),
                        root.getWindowId(), node.getWindowId(), node.isVisibleToUser(),
                        node.isEnabled(), node.isClickable())) continue;
                count[0] = Math.min(2, count[0]+1);
                if (resourceName.equals(node.getViewIdResourceName())) count[1] = Math.min(2, count[1]+1);
            }
            return count;
        } finally { for (AccessibilityNodeInfo node : nodes) node.recycle(); }
    }

    // No window text, screenshots or interaction with unknown KitKat windows.
    // A process-name match is only a diagnostic hint, never a dismissal policy.
    private String kitkatFocusEvidence() { return kitkatFocusEvidence(null); }

    // Optional observation only. Never interact from the diagnostic.
    private String kitkatFocusEvidence(AccessibilityNodeInfo[] exactCrash) {
        AccessibilityNodeInfo root = i.getUiAutomation().getRootInActiveWindow();
        if (root == null) return "root=absent";
        try {
            if (!root.refresh()) return "root=stale";
            int id = root.getWindowId();
            String owner = String.valueOf(root.getPackageName());
            if (!"android".equals(owner))
                return "root=" + (target.getPackageName().equals(owner) ? "app" : "other");
            boolean acoreMention = false;
            for (AccessibilityNodeInfo node : root.findAccessibilityNodeInfosByText("android.process.acore")) {
                try {
                    acoreMention |= id >= 0 && node.getWindowId() == id && node.isVisibleToUser()
                            && "android".equals(String.valueOf(node.getPackageName()));
                } finally { node.recycle(); }
            }
            boolean frame = "android.widget.FrameLayout".equals(String.valueOf(root.getClassName()));
            String prefix = "root=android frame=" + frame
                    + " rootVisible=" + root.isVisibleToUser() + " acoreMention=" + acoreMention;
            // Only this offline API19 classifier inspects the active
            // root. Classify the precise known fixture process, not all crash,
            // permission/consent or generic Android dialogs.
            if (id < 0 || id == Integer.MAX_VALUE || !frame || !root.isVisibleToUser() || !acoreMention) return prefix + " exactError=other";
            String crash = systemErrorText("aerr_process", true), anr = systemErrorText("anr_process", true);
            String close = systemErrorText("force_close", false), wait = systemErrorText("wait", false);
            boolean resources = crash != null && anr != null && close != null && wait != null
                    && !crash.equals(anr) && !close.equals(wait);
            int[] c = systemErrorNodes(root, crash, false, "android:id/message");
            int[] a = systemErrorNodes(root, anr, false, "android:id/message");
            int[] ok = systemErrorNodes(root, close, true, "android:id/button1");
            int[] w = systemErrorNodes(root, wait, true, "android:id/button2");
            // More than one text match, even if IDs disagree, is ambiguous.
            String kind = kitkatErrorKind(true, resources && c[0]==c[1] && a[0]==a[1]
                    && ok[0]==ok[1] && w[0]==w[1], c[1], a[1], ok[1], w[1]);
            AccessibilityNodeInfo again = i.getUiAutomation().getRootInActiveWindow();
            boolean same = false;
            if (again != null) try {
                same = again.refresh() && root.equals(again) && again.getWindowId() == id && again.isVisibleToUser()
                        && "android".equals(String.valueOf(again.getPackageName()))
                        && "android.widget.FrameLayout".equals(String.valueOf(again.getClassName()));
                if (same) same = java.util.Arrays.equals(c,systemErrorNodes(again,crash,false,"android:id/message"))
                        && java.util.Arrays.equals(a,systemErrorNodes(again,anr,false,"android:id/message"))
                        && java.util.Arrays.equals(ok,systemErrorNodes(again,close,true,"android:id/button1"))
                        && java.util.Arrays.equals(w,systemErrorNodes(again,wait,true,"android:id/button2"));
                if (exactCrash != null && same && "acore-crash".equals(kind))
                    exactCrash[0] = AccessibilityNodeInfo.obtain(again);
            } finally { again.recycle(); }
            return prefix + " exactError=" + (same ? kind : "other") + " resources=" + resources
                    + " sameRoot=" + same + " crash=" + c[0] + "," + c[1]
                    + " anr=" + a[0] + "," + a[1] + " close=" + ok[0] + "," + ok[1]
                    + " wait=" + w[0] + "," + w[1];
        } finally { root.recycle(); }
    }

    private String focusEvidence(Activity owner, int scale) {
        if (Build.VERSION.SDK_INT == 19) {
            try { return kitkatFocusEvidence(); }
            catch (RuntimeException unavailable) { return "root=unavailable"; }
        }
        if (Build.VERSION.SDK_INT != 30) return activeWindow();
        StringBuilder report = new StringBuilder();
        try {
            // This is the isolated, empty-account AVD checked in run(). Capture BEFORE it exits.
            Bitmap shot = i.getUiAutomation().takeScreenshot();
            if (shot != null) {
                try (Base64OutputStream out = new Base64OutputStream(new FileOutputStream(
                        new File(target.getFilesDir(), "rec-focus-" + scale + ".png.b64")), Base64.NO_WRAP)) {
                    if (shot.compress(Bitmap.CompressFormat.PNG, 100, out)) report.append(" captured-in-process");
                } finally { shot.recycle(); }
            }
            ui(() -> {
                Activity last = BiliTerminal.getInstanceActivityOnTop();
                report.append(" owner=").append(owner == null ? "none" : owner.getClass().getSimpleName())
                        .append('/').append(System.identityHashCode(owner))
                        .append(" trackedTop=").append(last == null ? "none" : last.getClass().getSimpleName())
                        .append('/').append(System.identityHashCode(last));
                if (last != null) report.append(" topTask=").append(last.getTaskId());
                if (owner != null) {
                    AccessibilityNodeInfo decor = owner.getWindow().getDecorView().createAccessibilityNodeInfo();
                    try {
                        report.append(" ownerTask=").append(owner.getTaskId())
                                .append(" decorWindow=").append(decor.getWindowId());
                    } finally { decor.recycle(); }
                }
            });
            AccessibilityNodeInfo root = i.getUiAutomation().getRootInActiveWindow();
            if (root != null) try { report.append(" activeWindowId=").append(root.getWindowId()); }
            finally { root.recycle(); }
        } catch (Exception | AssertionError ex) { report.append(" diagnostic=").append(ex.getClass().getSimpleName()); }
        return report.append(' ').append(activeWindow()).toString();
    }

    // One acknowledgement per isolated KitKat test process. No ANR, app
    // crash, unidentified window, generic OK, activity restart or test retry.
    private boolean acoreAttempted;
    private void acknowledgeAcore(RecommendSearchSettingsActivity settings,long deadline) {
        if (Build.VERSION.SDK_INT != 19 || acoreAttempted) return;
        AccessibilityNodeInfo[] observed = {null};
        try {
            kitkatFocusEvidence(observed);
            AccessibilityNodeInfo root = observed[0];
            if (root == null) return;
            String close = systemErrorText("force_close", false);
            if (close == null) return;
            List<AccessibilityNodeInfo> nodes = root.findAccessibilityNodeInfosByText(close);
            try {
                if (nodes.size() != 1) return;
                AccessibilityNodeInfo button = nodes.get(0);
                boolean[] waiting = {false};
                ui(() -> waiting[0] = !settings.isDestroyed() && !settings.isFinishing()
                        && settings.getWindow().getDecorView().isAttachedToWindow() && !settings.hasWindowFocus());
                AccessibilityNodeInfo[] fresh = {null};
                try {
                    kitkatFocusEvidence(fresh);
                    boolean same = fresh[0] != null && root.equals(fresh[0])
                            && root.getWindowId() == fresh[0].getWindowId();
                    if (!knownAcoreCrash(Build.VERSION.SDK_INT, acoreAttempted, waiting[0], same,
                            fresh[0] == null ? "other" : "acore-crash")) return;
                    if (!button.refresh() || !"android:id/button1".equals(button.getViewIdResourceName())
                            || !exactSystemNode(close, String.valueOf(button.getText()), true,
                            String.valueOf(button.getPackageName()), String.valueOf(button.getClassName()),
                            root.getWindowId(), button.getWindowId(), button.isVisibleToUser(),
                            button.isEnabled(), button.isClickable()) || SystemClock.elapsedRealtime() >= deadline) return;
                    acoreAttempted = true;
                    stage("API19 confirmed android.process.acore system crash at settings; one close attempt");
                    require(button.performAction(AccessibilityNodeInfo.ACTION_CLICK), "confirmed system crash did not close");
                } finally { if (fresh[0] != null) fresh[0].recycle(); }
            } finally { for (AccessibilityNodeInfo node : nodes) node.recycle(); }
        } finally { if (observed[0] != null) observed[0].recycle(); }
    }

    private Bitmap textFrame(TextView text) {
        require(text.isShown() && text.getWidth() > text.getCompoundPaddingLeft() + text.getCompoundPaddingRight()
                && text.getHeight() > 0, "empty text viewport " + text.getId());
        Bitmap pixels = Bitmap.createBitmap(text.getWidth(), text.getHeight(), Bitmap.Config.ARGB_8888);
        text.draw(new android.graphics.Canvas(pixels));
        return pixels;
    }

    // Keep the local draw assertion and require a change in the same visible screen region.
    // Never restart a finite marquee or count a replacement row/window as movement.
    private void awaitCoverRow(RecommendActivity feed,long deadline) {
        CoverMotionEvidence.RowReady ready=new CoverMotionEvidence.RowReady();
        boolean[] settled={false};
        while(SystemClock.elapsedRealtime()<deadline){
            ui(()->{
                RecyclerView list=feed.recyclerView;
                View row=list.getLayoutManager().findViewByPosition(0);
                Rect visible=new Rect();
                boolean laidOut=row!=null && row.isLaidOut() && row.isAttachedToWindow()
                        && row.getWindowToken()==feed.getWindow().getDecorView().getWindowToken()
                        && row.hasWindowFocus() && row.isShown() && row.getGlobalVisibleRect(visible)
                        && list.getScrollState()==RecyclerView.SCROLL_STATE_IDLE && !list.isAnimating()
                        && !list.isLayoutRequested() && !list.hasPendingAdapterUpdates()
                        && !row.isLayoutRequested() && row.findViewById(R.id.cover_shade)!=null
                        && row.getWidth()>list.getWidth()*0.7f;
                settled[0]=ready.sample(SystemClock.elapsedRealtime(),deadline,row,list.getWindowToken(),
                        laidOut,visible.left,visible.top,visible.width(),visible.height());
            });
            if(settled[0])return;
            SystemClock.sleep(32);
        }
        throw new AssertionError("cover row never settled before the original screen deadline");
    }

    private final class CoverMotion {
        final RecommendActivity feed;
        final TextView[] labels = new TextView[2];
        final Rect[] regions = new Rect[2];
        final int[][] initial = new int[2][], visible = new int[2][];
        final String[] content = new String[2];
        android.os.IBinder token;
        final boolean[] overflow = new boolean[2];
        final int[] availableWidth = new int[2], lineWidth = new int[2];
        final CoverMotionEvidence.Observation[] diagnostics = {
                new CoverMotionEvidence.Observation(), new CoverMotionEvidence.Observation()};
        final CoverMotionEvidence evidence = new CoverMotionEvidence(SystemClock.elapsedRealtime());

        CoverMotion(RecommendActivity feed) {
            this.feed = feed;
            ui(() -> {
                View row = feed.recyclerView.getLayoutManager().findViewByPosition(0);
                token = feed.getWindow().getDecorView().getWindowToken();
                labels[0] = row.findViewById(R.id.text_title);
                labels[1] = row.findViewById(R.id.text_upname);
                for (int n = 0; n < labels.length; n++) {
                    TextView text = labels[n];
                    regions[n] = region(text);
                    content[n] = text.getText().toString();
                    int space = text.getWidth() - text.getCompoundPaddingLeft() - text.getCompoundPaddingRight();
                    availableWidth[n] = space;
                    lineWidth[n] = Math.round(text.getLayout().getLineWidth(0));
                    overflow[n] = text.getLayout().getLineWidth(0) > space + 1;
                    if (overflow[n]) require(text.isSelected()
                            && text.getEllipsize() == android.text.TextUtils.TruncateAt.MARQUEE, "disabled marquee " + n);
                }
            });
            capture().recycle();
        }

        Rect region(TextView text) {
            Rect bounds = new Rect();
            int[] xy = new int[2];
            text.getLocationOnScreen(xy);
            View snack = feed.findViewById(com.google.android.material.R.id.snackbar_text);
            require(feed.hasWindowFocus() && text.hasWindowFocus() && text.isShown()
                    && text.getRootView() == feed.getWindow().getDecorView()
                    && (snack == null || !snack.isShown())
                    && text.getGlobalVisibleRect(bounds), "obscured cover label");
            int[] root = new int[2];
            text.getRootView().getLocationOnScreen(root);
            bounds.offset(root[0], root[1]);
            require(bounds.intersect(xy[0] + text.getCompoundPaddingLeft(), xy[1],
                    xy[0] + text.getWidth() - text.getCompoundPaddingRight(), xy[1] + text.getHeight())
                    && bounds.intersect(0, 0, 240, 240), "no visible text pixels");
            return bounds;
        }

        void checkOwner(int n) {
            View row = feed.recyclerView.getLayoutManager().findViewByPosition(0);
            TextView text = labels[n];
            require(row != null && row.findViewById(text.getId()) == text
                    && token != null && text.getWindowToken() == token
                    && content[n].contentEquals(text.getText()) && regions[n].equals(region(text)),
                    "cover label changed owner, content or position " + n);
        }

        Bitmap capture() {
            ui(() -> { for (int n = 0; n < labels.length; n++) checkOwner(n); });
            Bitmap screen = i.getUiAutomation().takeScreenshot();
            long capturedAt = SystemClock.elapsedRealtime();
            require(screen != null, "missing cover screen");
            try {
                // Even a late second frame is returned for the original PNG export.
                boolean[] changes = sample(screen);
                ui(() -> { for (int n = 0; n < labels.length; n++) checkOwner(n); });
                evidence.record(capturedAt, SystemClock.elapsedRealtime(), changes);
                return screen;
            } catch (RuntimeException | Error failure) {
                screen.recycle();
                throw failure;
            }
        }

        int[] pixels(Bitmap image, Rect r, int x, int y) {
            int[] values = new int[r.width() * r.height()];
            image.getPixels(values, 0, r.width(), x, y, r.width(), r.height());
            return values;
        }

        boolean[] sample(Bitmap screen) {
            boolean[] changes = new boolean[labels.length];
            require(screen.getWidth() == 240 && screen.getHeight() == 240, "missing cover screen");
            Bitmap readable = screen.copy(Bitmap.Config.ARGB_8888, false);
            require(readable != null, "unreadable cover screen");
            try {
                ui(() -> {
                    for (int n = 0; n < labels.length; n++) {
                        checkOwner(n);
                        if (!overflow[n] || evidence.moved[n]) continue;
                        TextView text = labels[n];
                        Rect r = regions[n];
                        int[] xy = new int[2];
                        text.getLocationOnScreen(xy);
                        int[] shown = pixels(readable, r, r.left, r.top);
                        Bitmap frame = textFrame(text);
                        try {
                            int[] ink = pixels(frame, r, r.left - xy[0], r.top - xy[1]);
                            if (visible[n] == null) {
                                visible[n] = shown;
                                initial[n] = ink;
                            } else {
                                changes[n] = CoverMotionEvidence.visibleMotion(r.left, r.top, r.width(), wearFixture,
                                        initial[n], ink, visible[n], shown, diagnostics[n]);
                            }
                        } finally { frame.recycle(); }
                    }
                });
            } finally { readable.recycle(); }
            return changes;
        }

        void verify(int scale) {
            boolean[] moved = evidence.moved;
            long until = evidence.start + CoverMotionEvidence.WINDOW_MS;
            while (!evidence.expired && ((overflow[0] && !moved[0]) || (overflow[1] && !moved[1]))
                    && SystemClock.elapsedRealtime() + 200 < until) {
                SystemClock.sleep(200);
                if (SystemClock.elapsedRealtime() >= until) break;
                capture().recycle();
            }
            for (int n = 0; n < labels.length; n++) {
                stage("scale=" + scale + " label=" + n + " overflow=" + overflow[n] + " moved=" + moved[n]
                        + " samples=" + evidence.samples + " elapsedMs=" + (SystemClock.elapsedRealtime() - evidence.start)
                        + " capturedMs=" + (evidence.acquired - evidence.start)
                        + " checkedMs=" + (evidence.completed - evidence.start) + " expired=" + evidence.expired);
                if (evidence.expired || (overflow[n] && !moved[n])) {
                    // Counts use the same masked pixels and fixed thresholds as the gate.
                    // A local/compositor change by itself is not proof of horizontal movement.
                    stage("cover motion diagnostic label=" + n + " viewport=" + regions[n].width()
                            + "x" + regions[n].height() + " available=" + availableWidth[n]
                            + " lineWidth=" + lineWidth[n] + " " + diagnostics[n].summary());
                }
                require(!evidence.expired, "cover frame outside 5000ms window");
                require(!overflow[n] || moved[n], "clipped static label " + n);
            }
        }

    }

    private void verifyScrolledTap(RecyclerView list, int scale, int mode, boolean round) {
        ui(() -> ((LinearLayoutManager) list.getLayoutManager()).scrollToPositionWithOffset(4, 0));
        i.waitForIdleSync();
        SystemClock.sleep(250);
        Rect hit = new Rect();
        ui(() -> {
            View tile = list.getLayoutManager().findViewByPosition(4);
            require(tile != null && tile.isClickable() && tile.getGlobalVisibleRect(hit), "missing scrolled tile");
            int side = Math.round(24f * scale / 100f);
            require(hit.width() >= side && hit.height() >= side, "scrolled hit too small " + hit);
            if (round) require(roundHitArea(tile, scale)
                    && Math.hypot(hit.centerX() - 120, hit.centerY() - 120) < 116, "tap outside face " + hit);
        });
        // Exercise touch dispatch through the card and adapter. The separate detail suite
        // verifies the destination itself, so intercept only that launch here.
        Instrumentation.ActivityMonitor monitor = i.addMonitor(
                com.RobinNotBad.BiliClient.activity.video.info.VideoInfoActivity.class.getName(), null, true);
        try {
            long down = SystemClock.uptimeMillis();
            for (int action : new int[]{android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP}) {
                android.view.MotionEvent event = android.view.MotionEvent.obtain(down, SystemClock.uptimeMillis(),
                        action, hit.centerX(), hit.centerY(), 0);
                event.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
                try { i.sendPointerSync(event); } finally { event.recycle(); }
            }
            long until = SystemClock.uptimeMillis() + 2000;
            while (monitor.getHits() == 0 && SystemClock.uptimeMillis() < until) SystemClock.sleep(50);
            i.waitForIdleSync();
            stage("scrolled mode=" + mode + " scale=" + scale + " hit=" + hit + " launches=" + monitor.getHits());
            require(monitor.getHits() == 1, "touch did not route exactly once to detail");
        } finally { i.removeMonitor(monitor); }
    }

    private void exercise(Bundle args, int scale, SharedPreferences p) throws Exception {
        stage("launching feed, scale=" + scale);
        wearFixture = Build.VERSION.SDK_INT == 30 && "round".equals(args.getString("shape"));
        final RecommendActivity feed = openFeed(wearFixture, scale);
        require(feed.getResources().getDisplayMetrics().densityDpi == (int)(160*(scale / 100f)), "app did not apply UI scale");
        final List<VideoCard> sample = new ArrayList<>(); // unrelated-list style control only
        final VideoCardAdapter[] adapter = new VideoCardAdapter[1];
        long loadedBy = SystemClock.elapsedRealtime() + 15000;
        do {
            ui(() -> {
                RecyclerView.Adapter<?> current = feed.recyclerView.getAdapter();
                if (current instanceof VideoCardAdapter && current.getItemCount() == 12)
                    adapter[0] = (VideoCardAdapter)current;
            });
            if (adapter[0] == null) SystemClock.sleep(100);
        } while (adapter[0] == null && SystemClock.elapsedRealtime() < loadedBy);
        require(adapter[0] != null, "real feed did not bind 12 fixture items");
        ui(() -> feed.setOnLoadMoreListener(null));
        if ("yes".equals(args.getString("detailOnly"))) {
            try {
                if (!feed.hasWindowFocus() && Build.VERSION.SDK_INT == 30) foregroundFromWearStart(feed);
                // This geometry check needs a real attached/resumed Activity and actual layout,
                // not a screenshot. System watch onboarding can retain input focus temporarily.
                new RecommendDetailStability(i).check(feed, !"square".equals(args.getString("shape")));
            } finally { ui(feed::finish); }
            return;
        }
        for (int mode : new int[]{2, 1, 0}) {
            Instrumentation.ActivityMonitor monitor = i.addMonitor(RecommendSearchSettingsActivity.class.getName(), null, false);
            final RecommendSearchSettingsActivity settings;
            try {
                ui(() -> feed.startActivity(new Intent(feed, RecommendSearchSettingsActivity.class)));
                settings = (RecommendSearchSettingsActivity)i.waitForMonitorWithTimeout(monitor, 12000);
            } finally {
                i.removeMonitor(monitor);
            }
            if (settings == null) throw new AssertionError("settings launch timed out: " + focusEvidence(feed, scale));
            stage("settings launched, mode=" + mode);
            long focusDeadline = SystemClock.elapsedRealtime() + 45000;
            boolean[] interactive = {false}, state = new boolean[3];
            boolean selectedTask = false;
            do {
                ui(() -> {
                    RecyclerView recycler = settings.recyclerView;
                    state[0] = settings.hasWindowFocus();
                    state[1] = recycler != null && recycler.isLaidOut();
                    state[2] = recycler != null && recycler.getLayoutManager() != null;
                    interactive[0] = state[0] && state[1] && state[2];
                });
                if (!interactive[0]) {
                    acknowledgeRoundIntro();
                    if (!state[0] && state[1] && state[2] && Build.VERSION.SDK_INT == 19)
                        acknowledgeAcore(settings,focusDeadline);
                    if (!selectedTask && Build.VERSION.SDK_INT == 30) selectedTask = foregroundFromWearStart(settings);
                    SystemClock.sleep(100);
                }
            } while (!interactive[0] && SystemClock.elapsedRealtime() < focusDeadline);
            if (!interactive[0]) throw new AssertionError("settings is not interactive; destroyed="
                    + settings.isDestroyed() + " focus=" + state[0] + " laidOut=" + state[1]
                    + " manager=" + state[2] + " " + focusEvidence(settings, scale));
            RecyclerView list = settings.recyclerView;
            ui(() -> ((LinearLayoutManager)list.getLayoutManager()).scrollToPositionWithOffset(1,0));
            i.waitForIdleSync();
            long deadline = SystemClock.elapsedRealtime() + 8000;
            boolean[] opened = {false};
            do {
                ui(() -> {
                    RecyclerView.ViewHolder vh = list.findViewHolderForAdapterPosition(1);
                    if (vh == null || !settings.hasWindowFocus()) return;
                    TextView name = vh.itemView.findViewById(R.id.setting_open_name);
                    require(name != null && "推荐页卡片布局".contentEquals(name.getText()), "settings entry");
                    opened[0] = vh.itemView.performClick();
                });
                if (!opened[0]) SystemClock.sleep(100);
            } while (!opened[0] && SystemClock.elapsedRealtime() < deadline);
            if (!opened[0]) throw new AssertionError("did not open chooser; settingsFocus=" + settings.hasWindowFocus()
                    + " destroyed=" + settings.isDestroyed() + " feedFocus=" + feed.hasWindowFocus() + " " + focusEvidence(settings, scale));
            stage("tapping mode=" + mode);
            new SettingsAcceptance(i).tapVisibleChoice(mode == 2 ? "双列卡片" : mode == 1 ? "单列大卡" : "跟随原设置");
            require(p.getInt(RecommendationLayout.KEY, -1) == mode, "choice not persisted");
            ui(settings::finish);
            i.waitForIdleSync();
            stage("return to feed, mode=" + mode);
            SystemClock.sleep(300);
            ui(() -> {
                feed.hideEmptyView();
                feed.setRefreshing(false);
                RecyclerView rv = feed.recyclerView;
                require(adapter[0] == rv.getAdapter(), "feed adapter replaced on navigation");
                require(adapter[0].getItemViewType(0) == mode, "card presentation");
                require(new VideoCardAdapter(feed, sample).getItemViewType(0) == 0, "other lists changed");
                require(mode == 2 ? rv.getLayoutManager() instanceof GridLayoutManager
                        && ((GridLayoutManager)rv.getLayoutManager()).getSpanCount() == 2
                        : !(rv.getLayoutManager() instanceof GridLayoutManager), "column count");
                if (mode != 1) ((LinearLayoutManager)rv.getLayoutManager()).scrollToPositionWithOffset(0,0);
            });
            if (mode != 1) {
                i.waitForIdleSync();
                SystemClock.sleep(250);
                ui(() -> {
                    RecyclerView rv = feed.recyclerView;
                    View first = rv.getLayoutManager().findViewByPosition(0);
                    require(first != null && first.getWidth() > 0, "no visible card");
                    if (mode == 2) {
                        View second = rv.getLayoutManager().findViewByPosition(1);
                        require(second != null && first.getTop() == second.getTop() && first.getRight() <= second.getLeft()
                                && first.getLeft() >= 0 && second.getRight() <= rv.getWidth(), "grid bounds");
                        if ("round".equals(args.getString("shape"))) require(roundHitArea(first, scale) && roundHitArea(second, scale),
                                "a real 24dp hit area is not available on both round-face tiles");
                        TextView title = first.findViewById(R.id.text_title);
                        View frame = first.findViewById(R.id.grid_cover_frame);
                        Rect t = new Rect(), f = new Rect();
                        require(title.getGlobalVisibleRect(t) && frame.getGlobalVisibleRect(f) && t.top >= f.bottom && t.width() >= 20,
                                "title and cover overlap/clipped");
                    }
                });
            }
            if (mode != 0) {
                // Do not capture a foreground Snackbar or an unfocused screen.
                long until = SystemClock.elapsedRealtime() + 24000;
                boolean selectedFeedTask = false;
                final boolean[] focusAndSnack = new boolean[2];
                long cleanSince = 0;
                long coverScroll = 0, coverCommand = 0, coverIdle = 0, coverLayout = 0;
                int cleanResets = 0;
                while (SystemClock.elapsedRealtime() < until) {
                    boolean[] clean = {false};
                    ui(() -> {
                        View snack = feed.findViewById(com.google.android.material.R.id.snackbar_text);
                        focusAndSnack[0] = feed.hasWindowFocus();
                        focusAndSnack[1] = snack != null && snack.isShown();
                        clean[0] = focusAndSnack[0] && !focusAndSnack[1];
                    });
                    if (clean[0]) {
                        // Recommendation layout preserves the prior scrolled anchor. Bring row
                        // zero into view once, after the Snackbar, so its finite marquee is
                        // observed during the same clean interval as the saved screenshot.
                        if (mode == 1 && coverScroll == 0) {
                            coverScroll = SystemClock.elapsedRealtime();
                            ui(() -> ((LinearLayoutManager)feed.recyclerView.getLayoutManager())
                                    .scrollToPositionWithOffset(0, 0));
                            coverCommand = SystemClock.elapsedRealtime() - coverScroll;
                            awaitCoverRow(feed,until);
                            coverIdle = SystemClock.elapsedRealtime() - coverScroll;
                            ui(() -> {
                                RecyclerView rv = feed.recyclerView;
                                View first = rv.getLayoutManager().findViewByPosition(0);
                                require(first != null && first.getWidth() > 0, "no visible card");
                                require(first.findViewById(R.id.cover_shade) != null
                                        && first.getWidth() > rv.getWidth()*0.7f, "not a full cover");
                            });
                            coverLayout = SystemClock.elapsedRealtime() - coverScroll;
                            continue;
                        }
                        if (cleanSince == 0) cleanSince = SystemClock.elapsedRealtime();
                        if (SystemClock.elapsedRealtime() - cleanSince >= 500) break;
                    } else {
                        if (cleanSince != 0) cleanResets++;
                        cleanSince = 0;
                        // Returning from settings can put the Wear onboarding task in front
                        // a second time. Select only our own task, once, as at settings launch.
                        if (!focusAndSnack[0] && Build.VERSION.SDK_INT == 30) {
                            acknowledgeRoundIntro();
                            if (!selectedFeedTask) selectedFeedTask = foregroundFromWearStart(feed);
                        }
                    }
                    SystemClock.sleep(100);
                }
                if (!(cleanSince != 0 && SystemClock.elapsedRealtime() - cleanSince >= 500))
                    throw new AssertionError("feed still obscured; focus=" + focusAndSnack[0]
                            + " snackbar=" + focusAndSnack[1] + " destroyed=" + feed.isDestroyed()
                            + " " + focusEvidence(feed, scale));
                if (mode == 2 && "round".equals(args.getString("shape"))) checkRoundMask(feed);
                if (mode == 1) {
                    stage("cover scroll to sample ms=" + (SystemClock.elapsedRealtime() - coverScroll)
                            + " commandMs=" + coverCommand + " rowStableMs=" + coverIdle
                            + " layoutMs=" + coverLayout + " cleanResets=" + cleanResets);
                }
                CoverMotion motion = mode == 1 ? new CoverMotion(feed) : null;
                if (motion == null) i.waitForIdleSync();
                SystemClock.sleep(150);
                Bitmap shot = motion == null ? i.getUiAutomation().takeScreenshot() : motion.capture();
                require(shot != null && shot.getWidth() == 240 && shot.getHeight() == 240, "expected 240px screen");
                File file = new File(target.getFilesDir(), "rec-" + scale + "-" + mode + ".png.b64");
                try (Base64OutputStream out = new Base64OutputStream(new FileOutputStream(file), Base64.NO_WRAP)) {
                    require(shot.compress(Bitmap.CompressFormat.PNG, 100, out), "screenshot");
                } finally { shot.recycle(); }
                if (motion != null) motion.verify(scale);
                verifyScrolledTap(feed.recyclerView, scale, mode, wearFixture);
            }
        }
        try {
            checkEmptyStates(feed, "round".equals(args.getString("shape")));
        } finally {
            ui(feed::finish);
        }
    }

    // Capture exact local, transformed and clipped geometry for the empty label and its parents.
    // Do not log content, URLs, or the full window tree.
    private static String emptyBounds(View tip) {
        StringBuilder report = new StringBuilder();
        for (View v = tip; v != null; v = v.getParent() instanceof View ? (View) v.getParent() : null) {
            Rect visible = new Rect();
            boolean shown = v.getGlobalVisibleRect(visible);
            report.append(" ").append(v.getClass().getSimpleName()).append(" layout=")
                    .append(new Rect(v.getLeft(), v.getTop(), v.getRight(), v.getBottom()))
                    .append(" measured=").append(v.getMeasuredWidth()).append('x').append(v.getMeasuredHeight())
                    .append(" translation=").append(v.getTranslationX()).append(',').append(v.getTranslationY())
                    .append(" scale=").append(v.getScaleX()).append(',').append(v.getScaleY())
                    .append(" visible=").append(shown ? visible : "none");
        }
        return report.toString();
    }

    /** Exercise real error/empty callbacks on the same scoped fixture; do not depend on a live outage. */
    private void checkEmptyStates(RecommendActivity feed, boolean round) {
        String normal = feedFixture;
        try {
            String[] responses = {"invalid-json", "{\"code\":0,\"data\":{\"items\":[]}}"};
            String[] messages = {"推荐加载失败，下拉重试", "暂无推荐内容\n下拉刷新重试"};
            for (int n = 0; n < responses.length; n++) {
                feedFixture = responses[n];
                String expected = messages[n];
                ui(feed::refreshRecommend);
                boolean[] ready = {false};
                long deadline = SystemClock.elapsedRealtime() + 10000;
                do {
                    i.waitForIdleSync();
                    ui(() -> {
                        TextView tip = feed.findViewById(R.id.emptyTip);
                        if (!tip.isShown() || !expected.contentEquals(tip.getText())
                                || tip.getWidth() == 0 || tip.getLayout() == null || tip.isLayoutRequested()) return;
                        ready[0] = true;
                        Rect bounds = new Rect();
                        if (!tip.getGlobalVisibleRect(bounds) || bounds.width() != tip.getWidth()
                                || bounds.height() != tip.getHeight())
                            throw new AssertionError("empty tip clipped by parent: " + bounds + emptyBounds(tip));
                        android.text.Layout text = tip.getLayout();
                        int last = text.getLineCount() - 1;
                        require(last >= 0 && text.getLineEnd(last) == expected.length()
                                && text.getLineBottom(last) <= tip.getHeight() - tip.getCompoundPaddingTop()
                                        - tip.getCompoundPaddingBottom(), "empty tip text cut off");
                        for (int line = 0; line <= last; line++)
                            require(text.getEllipsisCount(line) == 0, "empty tip ellipsized");
                        if (round) {
                            View header = feed.findViewById(R.id.top);
                            Rect headerBounds = new Rect();
                            require(header != null && header.getGlobalVisibleRect(headerBounds)
                                    && bounds.top >= headerBounds.bottom,
                                    "empty tip overlaps recommendation title: " + bounds + " / " + headerBounds);
                            View decor = feed.getWindow().getDecorView();
                            // getGlobalVisibleRect reports root-view coordinates, as in UiSmokeTest.
                            float cx = decor.getWidth() / 2f, cy = decor.getHeight() / 2f;
                            double dx = Math.max(Math.abs(bounds.left - cx), Math.abs(bounds.right - cx));
                            double dy = Math.max(Math.abs(bounds.top - cy), Math.abs(bounds.bottom - cy));
                            require(Math.hypot(dx,dy) <= Math.min(decor.getWidth(),decor.getHeight())/2f
                                    + 2f * feed.getResources().getDisplayMetrics().density,
                                    "empty tip outside round safe area: " + bounds);
                        } else {
                            View parent = (View)tip.getParent();
                            require(tip.getWidth() == parent.getWidth() - parent.getPaddingLeft()
                                    - parent.getPaddingRight(), "square empty tip lost full width");
                        }
                    });
                    if (!ready[0]) SystemClock.sleep(50);
                } while (!ready[0] && SystemClock.elapsedRealtime() < deadline);
                require(ready[0], "real feed did not render: " + expected);
            }
        } finally {
            feedFixture = normal;
        }
    }

}
