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
import android.text.Layout;
import android.util.DisplayMetrics;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.TextView;
import android.widget.HorizontalScrollView;
import android.widget.ScrollView;

import androidx.recyclerview.widget.RecyclerView;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.event.SnackEvent;
import com.RobinNotBad.BiliClient.activity.settings.SettingRepliesActivity;
import com.RobinNotBad.BiliClient.activity.user.WatchLaterActivity;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.RoundGeometry;
import com.RobinNotBad.BiliClient.util.ScreenProfile;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;

/** Real Watch Later activity + adapter + physical menu touches, with only the HTTP transport replaced. */
public final class WatchLaterMenuContract {
    private static final long A = 74072101L, B = A + 1, C = A + 2;
    private static final String FIRST = "离线回归甲：一段足够长的视频标题，检查高倍缩放下长按操作菜单的完整可见性";
    private static final String SECOND = "离线回归乙", THIRD = "离线回归丙";
    private static final String[] OPTIONS = {"播放这条", "从这条按列表连播", "视频详情", "移出稍后再看"};
    private static final String[] KEYS = {"dpi", "player", "ui_landscape", "ui_rotatory_enable",
            "ui_rotatory_sensitivity", ScreenProfile.KEY_ROUND_ENABLED, ScreenProfile.KEY_MODE,
            SharedPreferencesUtil.QOOKIE_COVER_CARD_STYLE, SharedPreferencesUtil.LIST_EDGE_MOTION,
            SharedPreferencesUtil.SCREEN_CENTER_SCROLL_ENABLE, SharedPreferencesUtil.PAGE_ECHO_TIPS,
            SharedPreferencesUtil.PRIVACY_MODE, SharedPreferencesUtil.SNACKBAR_ENABLE, SharedPreferencesUtil.HIWEAR_ANNOUNCEMENT_AUTO_CHECK, SharedPreferencesUtil.UPDATE_CHECK_ON_START,
            SharedPreferencesUtil.MESSAGE_UPDATE_CHECK_ENABLE, SharedPreferencesUtil.DYNAMIC_UPDATE_CHECK_ENABLE,
            "tutorial_pager_WatchLaterActivity"};

    private final Instrumentation inst;
    private final Context ctx;
    private final SharedPreferences prefs;
    private final boolean round, legacy, stateMode;
    private final int scale;
    private final String prefix;
    private final DisplayMetrics physical = new DisplayMetrics();
    private WatchLaterActivity activity;
    private final ArrayList<Long> rows = new ArrayList<>(Arrays.asList(A, B, C));
    private final AtomicInteger reads = new AtomicInteger(), views = new AtomicInteger(), deletes = new AtomicInteger();
    private final ArrayList<Long> deleted = new ArrayList<>();
    private final AtomicReference<String> badRequest = new AtomicReference<>();
    private volatile String deleteMode = "code-failure";
    private final AtomicReference<String> readFailure = new AtomicReference<>("");
    private final AtomicReference<String> observedReadFailure = new AtomicReference<>("");
    private volatile CountDownLatch blocked, release;
    private volatile String lastFilter = "";
    private String lastConfirmationTouch="not yet issued", lastConfirmSample="";
    private final MessageWitness messages = new MessageWitness();
    public static final class MessageWitness {
        final AtomicInteger playFailed = new AtomicInteger(), deleteFailed = new AtomicInteger();
        @Subscribe(threadMode = ThreadMode.POSTING)
        public void receive(SnackEvent message) {
            if ("视频暂时无法播放".equals(message.getMessage())) playFailed.incrementAndGet();
            if ("删除失败，错误码：-500".equals(message.getMessage()) || "删除失败".equals(message.getMessage()))
                deleteFailed.incrementAndGet();
        }
    }

    WatchLaterMenuContract(Instrumentation inst, boolean round, int scale, boolean stateMode) {
        this.inst = inst;
        ctx = inst.getTargetContext(); prefs = SharedPreferencesUtil.getSharedPreferences();
        this.round = round; this.scale = scale; this.stateMode = stateMode;
        legacy = inst instanceof KitkatWatchUiDeviceTest;
        prefix = "watch-later-" + (round ? "round" : "square") + "-" + scale + "-"
                + (stateMode ? "removal" : "options");
    }

    static void standard(Instrumentation inst, boolean stateMode) throws Exception {
        boolean round = ScreenProfile.isRoundScreen(inst.getTargetContext());
        for (int scale : stateMode ? new int[]{100,150,180} : new int[]{180,150,100})
            new WatchLaterMenuContract(inst, round, scale, stateMode).run();
    }

    @SuppressWarnings("unchecked") void run() throws Exception {
        require("com.RobinNotBad.BiliClient.re.test".equals(ctx.getPackageName())
                && ("goldfish".equals(Build.HARDWARE) || "ranchu".equals(Build.HARDWARE))
                && prefs.getLong(SharedPreferencesUtil.mid, 0) == 0
                && prefs.getString(SharedPreferencesUtil.cookies, "").isEmpty()
                && prefs.getString(SharedPreferencesUtil.csrf, "").isEmpty(), "offline account-free debug guest required");
        Map<String, ?> before = prefs.getAll();
        boolean force = BiliTerminal.DPI_FORCE_CHANGE;
        final int originalContextConfig = ctx.getResources().getConfiguration().densityDpi;
        final int originalContextMetrics = ctx.getResources().getDisplayMetrics().densityDpi;
        Field clientField = NetWorkUtil.class.getDeclaredField("INSTANCE");
        clientField.setAccessible(true);
        AtomicReference<OkHttpClient> clients = (AtomicReference<OkHttpClient>) clientField.get(null);
        OkHttpClient fixture = new OkHttpClient.Builder().addInterceptor(chain -> respond(chain.request())).build();
        OkHttpClient previous = clients.getAndSet(fixture);
        Throwable primary = null;
        int[] original = null;
        boolean registered = false;
        try {
            ((android.view.WindowManager)ctx.getSystemService(Context.WINDOW_SERVICE)).getDefaultDisplay().getRealMetrics(physical);
            original = probeDensity();
            EventBus.getDefault().register(messages);
            registered = true;
            inst.runOnMainSync(() -> {
                SharedPreferences.Editor e = prefs.edit().putFloat("dpi", scale / 100f)
                        .putBoolean("ui_landscape", false).putString("player", "terminalPlayer")
                        .putBoolean("ui_rotatory_enable", true).putInt("ui_rotatory_sensitivity", 100)
                        .putBoolean(ScreenProfile.KEY_ROUND_ENABLED, round)
                        .putString(ScreenProfile.KEY_MODE, round ? ScreenProfile.MODE_NAME_ROUND : ScreenProfile.MODE_NAME_SQUARE)
                        .putBoolean(SharedPreferencesUtil.QOOKIE_COVER_CARD_STYLE, false)
                        .putBoolean(SharedPreferencesUtil.LIST_EDGE_MOTION, false)
                        .putBoolean(SharedPreferencesUtil.SCREEN_CENTER_SCROLL_ENABLE, false)
                        .putBoolean(SharedPreferencesUtil.PAGE_ECHO_TIPS, false)
                        .putBoolean(SharedPreferencesUtil.PRIVACY_MODE, false)
                        .putBoolean(SharedPreferencesUtil.SNACKBAR_ENABLE, true)
                        .putBoolean(SharedPreferencesUtil.HIWEAR_ANNOUNCEMENT_AUTO_CHECK, false).putBoolean(SharedPreferencesUtil.UPDATE_CHECK_ON_START, false)
                        .putBoolean(SharedPreferencesUtil.MESSAGE_UPDATE_CHECK_ENABLE, false)
                        .putBoolean(SharedPreferencesUtil.DYNAMIC_UPDATE_CHECK_ENABLE, false)
                        .putBoolean("tutorial_pager_WatchLaterActivity", false);
                require(e.commit(), "fixture preferences");
                BiliTerminal.DPI_FORCE_CHANGE = true;
            });
            activity = (WatchLaterActivity) inst.startActivitySync(new Intent(ctx, WatchLaterActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            await(() -> active() == activity.getWindow().getDecorView() && listReady(3), 8000, "actual Watch Later list");
            final int[] dpi = new int[2];
            inst.runOnMainSync(() -> {
                activity.getWindowManager().getDefaultDisplay().getRealMetrics(physical);
                dpi[0] = activity.getResources().getConfiguration().densityDpi;
                dpi[1] = activity.getResources().getDisplayMetrics().densityDpi;
            });
            int expected = (int) (physical.densityDpi * (scale / 100f));
            require(dpi[0] == expected && dpi[1] == expected && ScreenProfile.isRoundUi(activity) == round,
                    "actual density/shape mismatch " + Arrays.toString(dpi) + " expected=" + expected);
            require(physical.widthPixels > 0 && physical.heightPixels > 0, "physical frame unavailable");
            if (legacy && Build.VERSION.SDK_INT == 19)
                require(physical.widthPixels == 240 && physical.heightPixels == 240, "API19 physical 240 square");
            require(reads.get() == 1 && "0".equals(lastFilter), "initial real Watch Later query");
            if (stateMode) removal(); else options();
            require(badRequest.get() == null, "unexpected synthetic mutation " + badRequest.get());
            stage("complete");
        } catch (Exception | Error failure) {
            primary = failure;
            if (activity != null) try {
                View owned = active();
                if (owned != null) capture(owned, "failure");
            } catch (Exception | Error diagnostic) { failure.addSuppressed(diagnostic); }
            throw failure;
        } finally {
            CountDownLatch pending = release;
            if (pending != null) pending.countDown();
            try {
                final int[] restoredMetrics = new int[3];
                if (activity != null) {
                    WatchLaterActivity closing = activity;
                    inst.runOnMainSync(closing::finish);
                    inst.waitForIdleSync();
                }
                inst.runOnMainSync(() -> {
                    SharedPreferences.Editor e = prefs.edit();
                    for (String key : KEYS) restore(e, key, before.get(key));
                    require(e.commit(), "restore scoped prefs");
                    BiliTerminal.DPI_FORCE_CHANGE = true;
                    Context fitted = BiliTerminal.getFitDisplayContext(ctx);
                    restoredMetrics[0] = fitted.getResources().getDisplayMetrics().densityDpi;
                    restoredMetrics[1] = ctx.getResources().getConfiguration().densityDpi;
                    restoredMetrics[2] = ctx.getResources().getDisplayMetrics().densityDpi;
                });
                try {
                    if (original != null) require(Arrays.equals(original, probeDensity()), "fresh forced density restore");
                } finally { inst.runOnMainSync(() -> BiliTerminal.DPI_FORCE_CHANGE = force); }
                if (original != null) {
                    require(Arrays.equals(original, probeDensity()), "fresh ordinary density restore");
                    require(restoredMetrics[0] == original[1] && restoredMetrics[1] == originalContextConfig
                            && restoredMetrics[2] == originalContextMetrics && BiliTerminal.DPI_FORCE_CHANGE == force,
                            "actual application/configuration density or force flag leaked");
                }
            } catch (Exception | Error cleanup) {
                if (primary != null) primary.addSuppressed(cleanup); else throw cleanup;
            } finally {
                if (registered) EventBus.getDefault().unregister(messages);
                inst.runOnMainSync(() -> BiliTerminal.DPI_FORCE_CHANGE = force);
                if (!clients.compareAndSet(fixture, previous)) {
                    AssertionError cleanup = new AssertionError("fixture HTTP client ownership changed");
                    if (primary != null) primary.addSuppressed(cleanup); else throw cleanup;
                }
            }
        }
    }

    private int[] probeDensity() throws Exception {
        Activity page = inst.startActivitySync(new Intent(ctx, SettingRepliesActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try {
            await(() -> active() == page.getWindow().getDecorView(), 6500, "fresh settings density witness");
            int[] witness = new int[2];
            inst.runOnMainSync(() -> {
                witness[0] = page.getResources().getConfiguration().densityDpi;
                witness[1] = page.getResources().getDisplayMetrics().densityDpi;
            });
            return witness;
        } finally {
            inst.runOnMainSync(page::finish);
            inst.waitForIdleSync();
        }
    }

    private static void restore(SharedPreferences.Editor e, String key, Object v) {
        if (v == null) e.remove(key);
        else if (v instanceof Boolean) e.putBoolean(key, (Boolean)v);
        else if (v instanceof String) e.putString(key, (String)v);
        else if (v instanceof Integer) e.putInt(key, (Integer)v);
        else if (v instanceof Float) e.putFloat(key, (Float)v);
        else if (v instanceof Long) e.putLong(key, (Long)v);
        else throw new AssertionError("unexpected fixture preference type");
    }

    private Response respond(Request req) throws java.io.IOException {
        String path = req.url().encodedPath(), reply = "{\"code\":-404}";
        int statusCode = 200;
        boolean bili = req.isHttps() && "api.bilibili.com".equals(req.url().host());
        if (bili && "GET".equals(req.method()) && "/x/v2/history/toview/web".equals(path)) {
            lastFilter = req.url().queryParameter("viewed");
            if (!"0".equals(lastFilter) && !"2".equals(lastFilter)) badRequest.set("invalid list filter");
            reads.incrementAndGet();
            synchronized (rows) {
                StringBuilder page = new StringBuilder("{\"code\":0,\"data\":{\"list\":[");
                for (int i = 0; i < rows.size(); i++) {
                    if (i > 0) page.append(',');
                    long aid = rows.get(i);
                    page.append("{\"aid\":").append(aid).append(",\"bvid\":\"BV1fixture001\",\"title\":\"")
                            .append(title(aid)).append("\",\"pic\":\"\",\"owner\":{\"name\":\"Fixture\"},\"stat\":{\"view\":1},\"duration\":60,\"progress\":0}");
                }
                reply = page.append("]}}").toString();
            }
            // A code error on the new post-delete GET must retain the confirmed
            // local deletion AND the unrelated rows. Later GETs return real data.
            String failure = readFailure.getAndSet("");
            observedReadFailure.set(failure);
            if ("server".equals(failure)) reply = "{\"code\":-500}";
            else if ("http".equals(failure)) {statusCode=503; reply="{\"code\":0,\"data\":{\"list\":[]}}";}
            else if ("null-list".equals(failure)) reply="{\"code\":0,\"data\":{\"list\":null}}";
            else if (!failure.isEmpty()) {
                String invalid = "null-row".equals(failure) ? "null"
                        : "missing-aid".equals(failure) ? "{\"title\":\"Missing\"}"
                        : "{\"aid\":0,\"title\":\"Invalid\"}";
                reply = reply.substring(0,reply.length()-3) + "," + invalid + "]}}";
            }
        } else if (bili && "GET".equals(req.method()) && "/x/web-interface/view".equals(path)) {
            if (!String.valueOf(A).equals(req.url().queryParameter("aid"))) badRequest.set("play action targeted other video");
            views.incrementAndGet(); // Unavailable fixture: no player launch, no list removal.
        } else if (bili && "POST".equals(req.method()) && "/x/v2/history/toview/del".equals(path)) {
            Buffer b = new Buffer();
            req.body().writeTo(b);
            String body = b.readUtf8();
            long aid = body.equals("aid=" + A + "&csrf=") ? A : body.equals("aid=" + B + "&csrf=") ? B
                    : body.equals("aid=" + C + "&csrf=") ? C : -1;
            if (aid < 0) badRequest.set("wrong delete target or nonempty csrf");
            synchronized (deleted) { deleted.add(aid); }
            deletes.incrementAndGet();
            if (blocked != null) {
                blocked.countDown();
                try {
                    // Keep the synthetic delete in flight while the test proves the deferred
                    // refresh path; a short gate used to expire during slow high-scale proofs
                    // and release the delete early, making the test race its own fixture.
                    if (!release.await(300, TimeUnit.SECONDS)) throw new java.io.IOException("fixture gate timeout");
                } catch (InterruptedException e) { throw new java.io.IOException("fixture gate interrupted", e); }
            }
            String mode = deleteMode;
            if ("success".equals(mode)) {
                synchronized (rows) { rows.remove(Long.valueOf(aid)); }
                reply="{\"code\":0}";
            } else if ("http".equals(mode)) {
                statusCode=503; reply="{\"code\":0}";
            } else if ("missing".equals(mode)) reply="{}";
            else if ("null".equals(mode)) reply="{\"code\":null}";
            else reply="{\"code\":-500}";
        } else if (!"GET".equals(req.method())) badRequest.set("unexpected write");
        // Every request terminates here, including unrelated GETs. No socket or real account.
        return new Response.Builder().request(req).protocol(Protocol.HTTP_1_1)
                .code(statusCode).message("offline fixture").body(ResponseBody.create(MediaType.parse("application/json"), reply)).build();
    }

    private static String title(long aid) { return aid == A ? FIRST : aid == B ? SECOND : THIRD; }

    private void verifyListCrown() throws Exception {
        View root = activity.getWindow().getDecorView();
        RecyclerView list = activity.recyclerView;
        ScrollWitness before = settledScroll(root, list);
        if (!before.canDown && !before.canUp) {
            ScrollWitness second = settledScroll(root, list);
            require(!second.canDown && !second.canUp && before.receipt().equals(second.receipt()),
                    "list overflow changed");
            status("WATCH_LATER_LIST " + prefix + " fits=" + before.receipt() + ">" + second.receipt());
            return;
        }
        boolean forward = before.canDown;
        int[] edges = new int[3];
        inst.runOnMainSync(() -> {
            edges[0] = list.getPaddingTop();
            edges[1] = list.getPaddingBottom();
            edges[2] = list.getHeight();
        });
        String start = before.receipt();
        for (int i = 0; i < 2; i++) {
            boolean down = i == 0 ? forward : !forward;
            require(down ? before.canDown : before.canUp, "list cannot reverse");
            long now = SystemClock.uptimeMillis();
            MotionEvent.PointerProperties p = new MotionEvent.PointerProperties();
            p.id = 0;
            MotionEvent.PointerCoords c = new MotionEvent.PointerCoords();
            c.setAxisValue(MotionEvent.AXIS_SCROLL, down ? -1f : 1f);
            MotionEvent event = MotionEvent.obtain(now, now, MotionEvent.ACTION_SCROLL, 1,
                    new MotionEvent.PointerProperties[]{p}, new MotionEvent.PointerCoords[]{c},
                    0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_ROTARY_ENCODER, 0);
            boolean[] routed = new boolean[1];
            try {
                inst.runOnMainSync(() -> routed[0] = activity.dispatchGenericMotionEvent(event));
            } finally { event.recycle(); }
            inst.waitForIdleSync();
            ScrollWitness after = settledScroll(root, list);
            require(routed[0] && before.moved(after, down) && active() == root, "list crown did not move");
            boolean[] stable = new boolean[1];
            inst.runOnMainSync(() -> stable[0] = edges[0] == list.getPaddingTop()
                    && edges[1] == list.getPaddingBottom() && list.getHeight() == edges[2] && edges[2] > edges[0] + edges[1]);
            require(stable[0], "list insets changed during crown scroll");
            start += ">" + after.receipt();
            before = after;
        }
        status("WATCH_LATER_LIST " + prefix + (forward ? " forward=" : " backward=")
                + start + " padding=" + edges[0] + "," + edges[1] + " height=" + edges[2]);
    }

    private void options() throws Exception {
        verifyListCrown();
        View last = openRow(C);
        back(last);
        await(() -> active() == activity.getWindow().getDecorView()
                && (!kitKatSecond(A) || menuState(last, true)), 4500, "last card menu dismissed");
        require(deletes.get() == 0 && listReady(3), "last card Back changed list");
        stage("last-back");
        View menu = openRow(A);
        capture(menu, "opened"); // original entry frame, diagnostic only
        RecyclerView list = menu.findViewById(R.id.dialog_list);
        crown(menu, list); // exact observed overflow/non-overflow receipt
        for (int i = 0; i < OPTIONS.length; i++) {
            readable(menu, OPTIONS[i], true);
            proof(menu, "option" + i, OPTIONS[i]);
            stage("option" + i);
        }
        String cancelText=ctx.getString(android.R.string.cancel);
        Rect cancel = readable(menu, cancelText, true);
        proof(menu, "cancel", cancelText);
        Rect currentCancel=readable(menu,cancelText,true);
        require(cancel.equals(currentCancel),"cancel target moved after its compositor proof");
        tap(menu, currentCancel);
        await(() -> active() == activity.getWindow().getDecorView(), 4500, "actual menu cancel");
        require(deletes.get() == 0 && listReady(3), "cancel changed list");
        stage("cancel");
        if (scale != 100) return;
        AtomicInteger picks = new AtomicInteger();
        inst.runOnMainSync(() -> new AdaptiveDialog.Builder(activity).setTitle("操作")
                .setItems(new String[]{"试验一", "试验二"}, (d,w) -> picks.incrementAndGet())
                .setNegativeButton(android.R.string.cancel,null).show());
        View ordinary = awaitDialog(null, true);
        Rect ordinaryAction = readable(ordinary, "试验一", true);
        tap(ordinary, ordinaryAction);
        await(() -> picks.get() == 1 && active() == ordinary, 3000, "generic action must keep its original dialog");
        back(ordinary);
        await(() -> active() == activity.getWindow().getDecorView(), 4000, "generic menu Back");
        stage("ordinary");
    }

    private void removal() throws Exception {
        View host = activity.getWindow().getDecorView();
        // The locally compacted filter strip must still expose every complete
        // label through real touch, including the destructive action (not invoked).
        readableFilter(host,"全部");
        readableFilter(host,"未看完");
        readableFilter(host,"清除已看完");
        readableFilter(host,"全部");
        if (scale == 100) {
            tap(host, readableFilter(host, "未看完"));
            await(() -> reads.get() == 2 && "2".equals(lastFilter) && listReady(3), 5500, "actual selected server filter");
            stage("filter");
        }
        final int initialReads = reads.get();
        final String filter = lastFilter, cancelText = ctx.getString(android.R.string.cancel);
        View menu = openRow(A);
        tap(menu, readable(menu, OPTIONS[0], true));
        await(() -> views.get() == 1 && messages.playFailed.get() == 1 && active() == menu, 5500, "ordinary play request and same menu");
        require(deletes.get() == 0, "play removed item");
        stage("ordinary");
        View confirm = confirm(menu,A);
        readable(confirm, cancelText,true); readable(confirm,"移除",true);
        proof(confirm, "confirm", "移除", cancelText);
        tapConfirmation(confirm,cancelText);
        awaitConfirmation(() -> active() == menu, 5000, "cancel must reveal same original menu",confirm,menu);
        require(deletes.get() == 0 && listReady(3), "cancel unexpectedly deleted row");
        menuProof(menu,"cancelled");
        stage("cancelled");
        // Do the original valid code -500 failure and valid code 0 success first.
        // This means an old-product negative can actually reach the user's stale-menu bug.
        confirm = confirm(menu,A);
        tapConfirmation(confirm,"移除");
        awaitConfirmation(() -> deletes.get() == 1 && messages.deleteFailed.get() == 1 && active() == menu,
                5500,"failure must retain exact original menu",confirm,menu);
        require(listReady(3) && reads.get() == initialReads, "failed deletion changed list or reloaded");
        menuProof(menu,"failed");
        stage("failed");
        deleteMode = "success";
        readFailure.set("server");
        confirm = confirm(menu,A);
        final View removalConfirm = confirm;
        tapConfirmation(confirm,"移除");
        awaitConfirmation(() -> deletes.get() == 2 && reads.get() >= initialReads+1 && listReady(2) && active() == host
                && !attached(menu) && !attached(removalConfirm),
                7500, "successful remove must retire exact owning menu and refresh list",removalConfirm,menu);
        requireRemaining(initialReads+1,filter,"server");
        readable(host,SECOND,true);
        proof(host,"success",SECOND);
        stage("success");
        // Each error is a distinct actual page GET via its existing refresh entry.
        int nextReads = initialReads+1;
        for (String problem : new String[]{"http","null-row","missing-aid","zero-aid","null-list"}) {
            readFailure.set(problem);
            require(activity.triggerRefresh(), "existing page refresh entry unavailable");
            final int expected = ++nextReads;
            await(() -> reads.get() == expected && listReady(2) && active() == host, 6500, "malformed read retired");
            requireRemaining(expected,filter,problem);
            stage("read-"+problem);
        }
        readable(host,SECOND,true); proof(host,"malformed",SECOND);
        require(activity.triggerRefresh(), "existing page reread entry unavailable");
        final int reread = ++nextReads;
        await(() -> reads.get() == reread && listReady(2) && active() == host, 6500, "actual valid reread");
        requireRemaining(reread,filter,"");
        readable(host,SECOND,true); proof(host,"reread",SECOND);
        stage("reread");
        View secondMenu = openRow(B);
        // An ambiguous protocol failure must never mutate or dismiss this menu.
        for (String mode : new String[]{"http","missing","null"}) {
            deleteMode=mode;
            int expectedDelete=deletes.get()+1, expectedFailure=messages.deleteFailed.get()+1;
            confirm=confirm(secondMenu,B);
            tapConfirmation(confirm,"移除");
            awaitConfirmation(() -> deletes.get()==expectedDelete && messages.deleteFailed.get()==expectedFailure
                    && active()==secondMenu,5500,"invalid delete must keep same owning menu: "+mode,confirm,secondMenu);
            require(listReady(2) && reads.get()==reread && rowExists(B) && rowExists(C), "invalid delete mutated list");
            menuProof(secondMenu,mode+"-failed");
            stage(mode+"-failed");
        }
        deleteMode="success";
        blocked = new CountDownLatch(1); release = new CountDownLatch(1);
        confirm = confirm(secondMenu,B);
        tapConfirmation(confirm,"移除");
        require(blocked.await(4, TimeUnit.SECONDS), "second real delete did not start; "+lastConfirmationTouch);
        awaitConfirmation(() -> active() == secondMenu, 4500, "second confirmation must close",confirm,secondMenu);
        back(secondMenu);
        await(() -> active() == host && !attached(secondMenu), 5000, "user Back closes only original menu");
        physicalLongPress(C);
        for (int i=0; i<3; i++) {
            require(active() == host, "pending removal allowed a duplicate item menu");
            SystemClock.sleep(100);
        }
        require(activity.triggerRefresh(), "existing refresh entry unavailable");
        beginDeferredProof(host,reread);
        final boolean[] queued = new boolean[1];
        inst.runOnMainSync(() -> queued[0] = activity.swipeRefreshLayout.isRefreshing());
        require(queued[0] && reads.get() == reread, "read raced ahead of pending deletion");
        readable(host,SECOND,true); proof(host,"deferred",SECOND);
        require(reads.get()==reread,"deferred response unexpectedly raced during proof");
        stage("deferred"); deferred=null;
        release.countDown();
        await(() -> reads.get() == reread+1 && filter.equals(lastFilter) && listReady(1)
                && active() == host && !rowExists(B), 7500,"second removal reconciled correct current list");
        blocked = null; release = null;
        View finalMenu = openRow(C);
        require(active() == finalMenu && finalMenu != secondMenu && finalMenu != menu, "next item's menu invalidated by old callback");
        back(finalMenu);
        await(() -> active() == host && !attached(finalMenu), 4500, "next menu Back");
        View lastMenu = openRow(C);
        confirm = confirm(lastMenu,C);
        final View lastConfirm = confirm;
        tapConfirmation(confirm,"移除");
        awaitConfirmation(() -> reads.get() == reread+2 && filter.equals(lastFilter)
                && listReady(0) && active() == host && !attached(lastMenu) && !attached(lastConfirm),
                7500, "legitimate code0 empty list",lastConfirm,lastMenu);
        final boolean[] empty = new boolean[1];
        inst.runOnMainSync(() -> empty[0] = activity.emptyView.isShown()
                && "稍后再看是空的~".contentEquals(activity.emptyView.getText()));
        require(empty[0], "last removal must show actual empty state");
        synchronized (deleted) { require(deleted.equals(Arrays.asList(A,A,B,B,B,B,C)), "exact real delete target order"); }
        readable(host,"稍后再看是空的~",false); proof(host,"repeated","稍后再看是空的~");
        stage("repeated");
    }

    private void requireRemaining(int expected,String filter,String responseFailure) throws Exception {
        require(reads.get()==expected && filter.equals(lastFilter) && readFailure.get().isEmpty()
                && responseFailure.equals(observedReadFailure.get()) && !rowExists(A) && rowExists(B) && rowExists(C),
                "confirmed deletion or unrelated remaining rows did not survive actual refresh: "+responseFailure);
    }

    private void menuProof(View menu,String name) throws Exception {
        readable(menu,OPTIONS[3],true); proof(menu,name,OPTIONS[3]);
    }

    private View confirm(View menu,long aid) throws Exception {
        tap(menu, readable(menu, OPTIONS[3], true));
        View actual = awaitDialog(menu, false);
        final boolean[] correct = new boolean[1];
        inst.runOnMainSync(() -> {
            TextView message = actual.findViewById(R.id.dialog_message);
            correct[0] = message != null && ctx.getString(R.string.watch_later_remove_confirm,title(aid))
                    .contentEquals(message.getText());
        });
        require(correct[0], "actual confirmation refers to wrong video");
        return actual;
    }

    private boolean listReady(int count) {
        final boolean[] ready = new boolean[1];
        inst.runOnMainSync(() -> ready[0] = activity != null && activity.recyclerView.getAdapter() != null
                && activity.recyclerView.getAdapter().getItemCount() == count && !activity.swipeRefreshLayout.isRefreshing()
                && !activity.recyclerView.isComputingLayout() && !activity.recyclerView.hasPendingAdapterUpdates());
        return ready[0];
    }

    private boolean rowExists(long aid) throws Exception {
        // Query the actual adapter's item model, not the fixture server's array.
        final boolean[] present = new boolean[1];
        final Throwable[] error = new Throwable[1];
        inst.runOnMainSync(() -> {
            try {
                RecyclerView.Adapter<?> a = activity.recyclerView.getAdapter();
                Field f = a.getClass().getDeclaredField("videoCardList");
                f.setAccessible(true);
                for (Object value : (List<?>)f.get(a)) {
                    com.RobinNotBad.BiliClient.model.VideoCard card = (com.RobinNotBad.BiliClient.model.VideoCard)value;
                    if (card.aid == aid) present[0] = true;
                }
            } catch (Exception ex) { error[0] = ex; }
        });
        if (error[0] != null) throw new AssertionError(error[0]);
        return present[0];
    }

    private int actualRowPosition(long aid) throws Exception {
        final int[] position={-1};
        final Throwable[] error={null};
        inst.runOnMainSync(() -> {
            try {
                position[0]=rowPositionOnMain(aid);
            } catch(Exception|Error failure){error[0]=failure;}
        });
        if(error[0]!=null)throw new AssertionError(error[0]);
        require(position[0]>=0,"missing actual adapter row: "+aid);
        return position[0];
    }

    private int rowPositionOnMain(long aid) throws Exception {
        RecyclerView.Adapter<?> a=activity.recyclerView.getAdapter();
        Field f=a.getClass().getDeclaredField("videoCardList");f.setAccessible(true);
        List<?> cards=(List<?>)f.get(a);
        int position=-1;
        for(int i=0;i<cards.size();i++)if(((com.RobinNotBad.BiliClient.model.VideoCard)cards.get(i)).aid==aid){
            require(position<0,"duplicate actual adapter owner");
            position=i;
        }
        return position;
    }

    private View openRow(long aid) throws Exception {
        physicalLongPress(aid);
        return awaitDialog(null, true);
    }

    // BEGIN KITKAT SECOND CARD
    private boolean kitKatSecond(long aid) {
        return legacy && Build.VERSION.SDK_INT == 19 && round && scale == 180 && !stateMode && aid == A;
    }

    // Read the real OnDismiss result and selected item. Never clear the field,
    // call the listener, or accept a stale dialog on the same activity.
    private boolean menuState(View root, boolean retired) throws Exception {
        Field menu = WatchLaterActivity.class.getDeclaredField("itemMenu");
        Field selected = WatchLaterActivity.class.getDeclaredField("itemMenuAid");
        menu.setAccessible(true);
        selected.setAccessible(true);
        boolean[] ok = {false};
        inst.runOnMainSync(() -> {
            try {
                android.app.Dialog dialog = (android.app.Dialog) menu.get(activity);
                long aid = selected.getLong(activity);
                if (retired) {
                    ok[0] = !root.isAttachedToWindow() && dialog == null && aid == 0;
                } else {
                    View list = root.findViewById(R.id.dialog_list);
                    Object token = root.getWindowToken();
                    // One main-thread snapshot: actual A dialog AND the
                    // still visible list in that same attached window.
                    ok[0] = aid == A && dialog != null && dialog.isShowing() && dialog.getWindow() != null
                            && dialog.getWindow().getDecorView() == root && root.isAttachedToWindow()
                            && root.isShown() && root.hasWindowFocus() && token != null
                            && list != null && list.isShown() && list.isAttachedToWindow()
                            && list.getWindowToken() == token;
                }
            } catch (IllegalAccessException unavailable) {
                ok[0] = false;
            }
        });
        return ok[0];
    }
    private boolean mayReleaseCard(View host, boolean second, long limit) throws Exception {
        View current=active();
        if(current==host)return !second;
        if(current==null)return false;
        if(second)return menuState(current,false) && SystemClock.uptimeMillis()<limit;
        final boolean[] menu={false};
        inst.runOnMainSync(() -> {
            View list=current.findViewById(R.id.dialog_list);
            menu[0]=list!=null&&list.isShown()&&list.isAttachedToWindow();
        });
        return menu[0];
    }
    // END KITKAT SECOND CARD

    private void physicalLongPress(long aid) throws Exception {
        View host = activity.getWindow().getDecorView();
        String text = title(aid);
        Rect target = null;
        View targetRow=null;
        int targetPosition=-1;
        for (int i = 0; i < 24; i++) {
            // Resample the actual row AFTER the known transient snackbar has
            // naturally disappeared. If it already fits, no scroll is required.
            await(() -> {
                final boolean[] gone={false};
                inst.runOnMainSync(() -> gone[0]=visibleSnackbar(host)==null);
                return active()==host && gone[0];
            },15000,"known status snackbar covers actual card");
            ScrollWitness witness=settledScroll(host,activity.recyclerView);
            int position=actualRowPosition(aid);
            final Rect[] point = new Rect[1];
            final View[] measuredRow={null};
            final boolean[] forward={position>=witness.pos};
            final int[] desired={0};
            inst.runOnMainSync(() -> {
                LinearLayoutManager manager=(LinearLayoutManager)activity.recyclerView.getLayoutManager();
                View row=manager.findViewByPosition(position);
                if (row!=null) {
                    TextView label=findText(row,text);
                    require(label!=null && activity.recyclerView.getChildAdapterPosition(row)==position
                            && row.isLongClickable(),"actual row identity/long click lost: "+aid);
                    int slop=ViewConfiguration.get(row.getContext()).getScaledTouchSlop();
                    int[] hit=safeRowPoint(host,row,slop);
                    if(hit!=null) {
                        point[0]=new Rect(hit[0],hit[1],hit[0]+1,hit[1]+1);
                        measuredRow[0]=row;
                        return;
                    }
                    int[] xy=new int[2];row.getLocationOnScreen(xy);
                    Rect viewport=visible(activity.recyclerView);
                    int delta=xy[1]+row.getHeight()/2-viewport.centerY();
                    forward[0]=delta>=0;
                    desired[0]=Math.abs(delta);
                } else {
                    desired[0]=visible(activity.recyclerView).height();
                }
            });
            if (point[0] != null && !point[0].isEmpty() && safePoint(point[0].centerX(), point[0].centerY())) {
                // Prove the actual adapter aid and exact holder still own this
                // target after the settled geometry sample, before any DOWN.
                if(rowOwnsPoint(host,aid,position,measuredRow[0],point[0].centerX(),point[0].centerY())){
                    target=point[0];targetRow=measuredRow[0];targetPosition=position;break;
                }
                continue;
            }
            require(forward[0]?witness.canDown:witness.canUp,
                    "actual row not reachable after settled unobscured viewport: "+aid+" "+witness.receipt());
            scroll(host,activity.recyclerView,forward[0],desired[0]);
        }
        require(target != null, "actual card unreachable by physical scroll: " + aid);
        int x = target.centerX(), y = target.centerY();
        if (!stateMode) {
            require(rowOwnsPoint(host, aid, targetPosition, targetRow, x, y), "lost card before screenshot");
            capture(host, aid == C ? "last-card" : "first-card");
        }
        String[] preDown=legacy&&Build.VERSION.SDK_INT==19&&!round&&scale==150&&stateMode?new String[]{"unavailable"}:null;
        boolean preDownOwner=active()==host;
        boolean preDownOwned=preDownOwner&&rowOwnsPoint(host,aid,targetPosition,targetRow,x,y,preDown);
        String preDownMessage="long press exact adapter/holder/target changed before DOWN"+(preDown==null?"":" stage="+(preDownOwner?preDown[0]:"outer-owner"));
        require(preDownOwned,preDownMessage);
        long down = SystemClock.uptimeMillis();
        boolean pending=false;
        try {
            pointer(down, MotionEvent.ACTION_DOWN, x, y);pending=true;
            SystemClock.sleep(ViewConfiguration.getLongPressTimeout()+180L);
            // On KitKat a scrolling parent defers CheckForTap; UP can cancel
            // a still queued CheckForLongPress. For the second card after Back,
            // require the actual new menu inside the original ownership budget.
            boolean second=kitKatSecond(aid);
            long limit=SystemClock.uptimeMillis()+1500;
            // Long-press deliberately opens an owned app dialog while the
            // original card's gesture is held. Android keeps its touch stream.
            await(() -> {
                return mayReleaseCard(host,second,limit);
            },1500,"long press left the actual host or its real menu before UP");
            pointer(down, MotionEvent.ACTION_UP, x, y);pending=false;
        } catch(Exception|Error failure) {
            if(pending)try{pointer(down,MotionEvent.ACTION_CANCEL,x,y);}catch(RuntimeException|Error cancel){failure.addSuppressed(cancel);}
            throw failure;
        }
        inst.waitForIdleSync();
    }

    private boolean rowOwnsPoint(View host,long aid,int position,View row,int x,int y) throws Exception {
        return rowOwnsPoint(host,aid,position,row,x,y,null);
    }
    // The diagnostic preserves every short circuit, on the same main callback.
    // A false predicate still denies the original DOWN; no later retry/sample.
    private boolean rowOwnsPoint(View host,long aid,int position,View row,int x,int y,String[] diagnostic) throws Exception {
        final boolean[] owned={false};
        final Throwable[] error={null};
        inst.runOnMainSync(() -> {
            try{
                RecyclerView list=activity.recyclerView;
                int slop=ViewConfiguration.get(host.getContext()).getScaledTouchSlop();
                String stage;
                if(!(row!=null&&row.isAttachedToWindow()&&row.getParent()==list&&list.getRootView()==host))
                    stage="holder";
                else if(!(list.getScrollState()==RecyclerView.SCROLL_STATE_IDLE&&!list.isComputingLayout()&&!list.hasPendingAdapterUpdates()))
                    stage="list-motion";
                else if(!(rowPositionOnMain(aid)==position&&list.getChildAdapterPosition(row)==position&&findText(row,title(aid))!=null))
                    stage="row-identity";
                else if(!(row.isLongClickable()&&visible(row).contains(x,y)&&paddedViewport(list).contains(x,y)))
                    stage="row-geometry";
                else if(!(inputPoint(host,x,y,slop)&&!pointCoveredBySnackbar(host,x,y)&&belongsTo(row,topmostAt(host,x,y))))
                    stage="point";
                else {owned[0]=true;stage="ok";}
                if(diagnostic!=null)diagnostic[0]=stage;
            }catch(Exception|Error failure){error[0]=failure;}
        });
        if(error[0]!=null)throw new AssertionError(error[0]);
        boolean sameOwner=active()==host;
        if(diagnostic!=null&&!sameOwner)diagnostic[0]="inner-owner";
        return sameOwner&&owned[0];
    }

    private View awaitDialog(View previous, boolean list) throws Exception {
        final View[] found = new View[1];
        await(() -> {
            View root = active();
            if (root == null || root == previous || root == activity.getWindow().getDecorView()) return false;
            final boolean[] match = new boolean[1];
            inst.runOnMainSync(() -> {
                View content = root.findViewById(list ? R.id.dialog_list : R.id.dialog_message);
                match[0] = content != null && content.isShown() && content.getWindowToken() != null;
            });
            if (match[0]) found[0] = root;
            return match[0];
        }, 6500, "distinct actual " + (list ? "item menu" : "confirmation") + " window");
        return found[0];
    }

    // Read the actual focused decor; never select arbitrary same-package stale/underlying dialogs.
    private View active() throws Exception {
        AccessibilityNodeInfo node = inst.getUiAutomation().getRootInActiveWindow();
        int resolvedId = -1;
        if (node != null) try {
            if (ctx.getPackageName().contentEquals(node.getPackageName() == null ? "" : node.getPackageName())
                    && node.refresh() && node.isVisibleToUser()) resolvedId = node.getWindowId();
        } finally { node.recycle(); }
        final int id = resolvedId;
        final View[] found = new View[1];
        final Throwable[] problem = new Throwable[1];
        inst.runOnMainSync(() -> {
            try {
                for (View view : windowViews()) {
                    if (view == null || !view.hasWindowFocus() || !view.isShown() || !view.isAttachedToWindow()) continue;
                    AccessibilityNodeInfo own = view.createAccessibilityNodeInfo();
                    if (own != null) try {
                        if (id >= 0 && own.getWindowId() == id) {
                            if (found[0] != null && found[0] != view) throw new AssertionError("ambiguous focused window");
                            found[0] = view;
                        }
                    } finally { own.recycle(); }
                }
                if (found[0] == null && Build.VERSION.SDK_INT == 28) {
                    // Android 9 (especially Wear) occasionally drops the active-root
                    // result or reports a stale window id. All views in this observer
                    // belong to our process; the sole focused attached window is the
                    // actual owner. During a dialog transition two decor windows can
                    // transiently report focus, so return null and let await() retry
                    // instead of failing the observer step.
                    for (View view : windowViews()) {
                        if (view == null || !view.hasWindowFocus() || !view.isShown() || !view.isAttachedToWindow()) continue;
                        if (found[0] != null && found[0] != view) {
                            found[0] = null;
                            break;
                        }
                        found[0] = view;
                    }
                }
            } catch (Exception | Error failure) { problem[0] = failure; }
        });
        if (problem[0] != null) throw new AssertionError("actual decor observer", problem[0]);
        return found[0];
    }

    @SuppressWarnings("unchecked") private static List<View> windowViews() throws Exception {
        if (Build.VERSION.SDK_INT >= 29) return WindowViews29.views();
        // Only the read-only decor observer is legacy. No hidden input API or
        // product-side reflection; actual input still uses Instrumentation.
        Class<?> type = Class.forName("android.view.WindowManagerGlobal");
        Object manager = type.getMethod("getInstance").invoke(null);
        Field field = type.getDeclaredField("mViews");
        field.setAccessible(true);
        return new ArrayList<>((List<View>)field.get(manager));
    }

    @android.annotation.TargetApi(29) private static final class WindowViews29 {
        static List<View> views() { return android.view.inspector.WindowInspector.getGlobalWindowViews(); }
        static void reduceInsets(View root,Rect area){
            android.view.WindowInsets insets=root.getRootWindowInsets();
            if(insets==null)return;
            android.graphics.Insets g=insets.getSystemGestureInsets(),m=insets.getMandatorySystemGestureInsets(),
                    t=insets.getTappableElementInsets();
            area.left+=Math.max(g.left,Math.max(m.left,t.left));area.top+=Math.max(g.top,Math.max(m.top,t.top));
            area.right-=Math.max(g.right,Math.max(m.right,t.right));area.bottom-=Math.max(g.bottom,Math.max(m.bottom,t.bottom));
        }
    }

    private boolean attached(View root) {
        boolean[] present = new boolean[1];
        inst.runOnMainSync(() -> present[0] = root.isAttachedToWindow() && root.isShown());
        return present[0];
    }

    private HorizontalScrollView filterStrip(TextView view){
        for(View parent=view;parent!=null;parent=parent.getParent() instanceof View?(View)parent.getParent():null)
            if(parent instanceof HorizontalScrollView)return (HorizontalScrollView)parent;
        return null;
    }

    private int measuredHorizontalRange(HorizontalScrollView strip){
        if(strip.getChildCount()!=1)return 0;
        return Math.max(0,strip.getChildAt(0).getWidth()
                -(strip.getWidth()-strip.getPaddingLeft()-strip.getPaddingRight()));
    }

    /** Full glyph readability remains mandatory. A real safe clickable point
     * may be off the exact glyph center on the curved edge. */
    private Rect filterHit(View root,TextView label,Rect glyph,int slop){
        if(glyph==null||glyph.isEmpty()||!label.isClickable()||!label.isEnabled())return null;
        if(inputPoint(root,glyph.centerX(),glyph.centerY(),slop)
                &&!pointCoveredBySnackbar(root,glyph.centerX(),glyph.centerY())
                &&belongsTo(label,topmostAt(root,glyph.centerX(),glyph.centerY())))return glyph;
        Rect area=new Rect(glyph);
        if(!area.intersect(visible(label))||!area.intersect(inputInterior(root,slop)))return null;
        for(int y=area.top;y<area.bottom;y+=2)
            for(int x=area.left;x<area.right;x+=2)
                if(inputPoint(root,x,y,slop)&&!pointCoveredBySnackbar(root,x,y)
                        &&belongsTo(label,topmostAt(root,x,y)))return new Rect(x,y,x+1,y+1);
        return null;
    }

    private void settledFilter(View root,HorizontalScrollView strip) throws Exception{
        int[] previous={Integer.MIN_VALUE,0};
        await(()->{
            if(active()!=root)return false;
            boolean[] stable={false};
            inst.runOnMainSync(()->{
                if(!strip.isAttachedToWindow()||!strip.isShown()||strip.getRootView()!=root)return;
                int x=strip.getScrollX(),range=measuredHorizontalRange(strip);
                if(x<0||x>range){previous[0]=Integer.MIN_VALUE;previous[1]=0;return;}
                previous[1]=x==previous[0]?previous[1]+1:0;
                previous[0]=x;stable[0]=previous[1]>=2;
            });
            return stable[0];
        },2500,"actual filter horizontal viewport did not settle");
    }

    private Rect readableFilter(View root,String label) throws Exception {
        String lastGeometry="";
        for(int attempt=0;attempt<12;attempt++){
            await(() -> active()==root,1500,"filter owner");
            final Rect[] found={null};
            final HorizontalScrollView[] strip={null};
            final int[] coords=new int[5];
            final boolean[] direction={false},canScroll={false};
            final String[] geometry={""};
            inst.runOnMainSync(() -> {
                TextView v=findText(root.findViewById(R.id.filterBar),label);
                require(v!=null && v.isClickable(),"missing filter action "+label);
                Rect glyph=fullText(v);
                int slop=ViewConfiguration.get(v.getContext()).getScaledTouchSlop();
                found[0]=filterHit(root,v,glyph,slop);
                if(found[0]!=null)return;
                HorizontalScrollView owner=filterStrip(v);
                int[] xy=new int[2];v.getLocationOnScreen(xy);
                geometry[0]="label="+label+" at="+xy[0]+","+xy[1]+" size="+v.getWidth()+"x"+v.getHeight()
                        +" glyph="+glyph+" visible="+visible(v)+" lines="+(v.getLayout()==null?-1:v.getLayout().getLineCount())
                        +" slop="+slop+" round="+round+" physical="+physical.widthPixels+"x"+physical.heightPixels;
                if(owner==null){geometry[0]+=" no-scroll-owner";return;}
                strip[0]=owner;
                Rect bounds=paddedViewport(owner);
                int delta=xy[0]+v.getWidth()/2-bounds.centerX();
                direction[0]=delta>=0;
                int range=measuredHorizontalRange(owner),offset=owner.getScrollX();
                int remaining=direction[0]?range-offset:offset;
                canScroll[0]=remaining>0&&offset>=0&&offset<=range;
                geometry[0]+=" strip="+owner.getWidth()+"x"+owner.getHeight()
                        +" padded="+bounds+" childWidth="+(owner.getChildCount()==1?owner.getChildAt(0).getWidth():-1)
                        +" offset="+offset+" range="+range+" frameworkCan="+owner.canScrollHorizontally(direction[0]?1:-1)
                        +" remaining="+remaining+" forward="+direction[0]+" delta="+delta;
                if(!canScroll[0]||!bounds.intersect(inputInterior(root,slop)))return;
                int bestSpan=0,bestY=0,bestStart=0,bestEnd=0;
                // Search the real padded/masked strip for a complete safe
                // directed path; do not try blind repeated drags at a clipped edge.
                for(int off=0;off<=bounds.height()/2;off+=2){
                    int[] ys=off==0?new int[]{bounds.centerY()}:new int[]{bounds.centerY()-off,bounds.centerY()+off};
                    for(int y:ys){
                        if(y<bounds.top||y>=bounds.bottom)continue;
                        int left=bounds.left+1,right=bounds.right-2;
                        while(left<right&&(!inputPoint(root,left,y,slop)
                                ||!belongsTo(owner,topmostAt(root,left,y))))left++;
                        while(right>left&&(!inputPoint(root,right,y,slop)
                                ||!belongsTo(owner,topmostAt(root,right,y))))right--;
                        int span=right-left;
                        if(span<=slop+3||span<=bestSpan)continue;
                        int distance=Math.min(span,Math.max(slop+3,Math.min(remaining,Math.abs(delta))+slop));
                        int start=direction[0]?right:left,end=start+(direction[0]?-distance:distance);
                        if(!scrollPathOwned(root,owner,start,y,end,y,slop))continue;
                        bestSpan=span;bestY=y;bestStart=start;bestEnd=end;
                        if(distance>=remaining+slop)break;
                    }
                    if(bestSpan>0&&Math.abs(bestStart-bestEnd)>=remaining+slop)break;
                }
                geometry[0]+=" path="+bestStart+","+bestY+"->"+bestEnd+","+bestY+" span="+bestSpan;
                if(bestSpan<=slop+3)return;
                coords[0]=bestStart;coords[1]=bestEnd;coords[2]=bestY;coords[3]=offset;coords[4]=slop;
            });
            lastGeometry=geometry[0];
            if(found[0]!=null)return found[0];
            require(strip[0]!=null && coords[0]!=coords[1] && canScroll[0],
                    "full actual filter label unreachable: "+label+" "+lastGeometry);
            long down=SystemClock.uptimeMillis();boolean pending=false;
            StringBuilder sentX=new StringBuilder();
            try{
                final boolean[] same={false};
                inst.runOnMainSync(()->{
                    int x=strip[0].getScrollX(),range=measuredHorizontalRange(strip[0]);
                    same[0]=x==coords[3]&&(direction[0]?x<range:x>0)
                            &&scrollPathOwned(root,strip[0],coords[0],coords[2],coords[1],coords[2],
                            ViewConfiguration.get(strip[0].getContext()).getScaledTouchSlop());
                });
                require(active()==root&&same[0],"filter swipe exact owner, geometry and before offset: "+lastGeometry);
                pointer(down,MotionEvent.ACTION_DOWN,coords[0],coords[2]);pending=true;sentX.append(coords[0]);
                for(int i=1;i<=5;i++){
                    SystemClock.sleep(35);
                    int x=WatchLaterFilterDrag.coordinate(coords[0],coords[1],coords[4],i);
                    pointer(down,MotionEvent.ACTION_MOVE,x,coords[2]);sentX.append(',').append(x);
                }
                SystemClock.sleep(100);
                await(() -> active()==root,700,"filter swipe owner before UP");
                pointer(down,MotionEvent.ACTION_UP,coords[1],coords[2]);pending=false;sentX.append(',').append(coords[1]);
            }catch(Exception|Error failure){
                if(pending)try{pointer(down,MotionEvent.ACTION_CANCEL,coords[1],coords[2]);}
                catch(RuntimeException|Error cancel){failure.addSuppressed(cancel);}
                throw failure;
            }
            inst.waitForIdleSync();
            settledFilter(root,strip[0]);
            final boolean[] moved={false};
            inst.runOnMainSync(()->moved[0]=strip[0].isAttachedToWindow()&&strip[0].getRootView()==root
                    &&(direction[0]?strip[0].getScrollX()>coords[3]:strip[0].getScrollX()<coords[3]));
            boolean ownerActive=active()==root;
            if(!ownerActive||!moved[0]){
                // Fixed numeric/state fields only. Sent input is not proof of the receiving view.
                String[] geometryAtFailure={""};
                inst.runOnMainSync(()->{
                    HorizontalScrollView h=strip[0];
                    boolean verticalAncestor=false;
                    for(android.view.ViewParent a=h.getParent();a!=null;a=a.getParent())
                        if(a instanceof android.widget.ScrollView){verticalAncestor=true;break;}
                    geometryAtFailure[0]=" slop="+coords[4]+" screen="+physical.widthPixels+","+physical.heightPixels
                            +" round="+round+" strip="+h.getWidth()+","+h.getHeight()
                            +" child="+(h.getChildCount()==1?h.getChildAt(0).getMeasuredWidth():-1)
                            +" pad="+h.getPaddingLeft()+","+h.getPaddingRight()+" offset="+coords[3]+","+h.getScrollX()
                            +" range="+measuredHorizontalRange(h)+" y="+coords[2]+" sentX="+sentX
                            +" active="+ownerActive+" attached="+h.isAttachedToWindow()+" sameRoot="+(h.getRootView()==root)
                            +" focus="+root.hasWindowFocus()+" verticalAncestor="+verticalAncestor;
                });
                throw new AssertionError("actual horizontal filter swipe did not move: "+lastGeometry
                        +"\nWL_FILTER"+geometryAtFailure[0]);
            }
        }
        throw new AssertionError("full actual filter label unreachable: "+label+" "+lastGeometry);
    }

    private Rect readable(View root, String label, boolean scrolling) throws Exception {
        boolean forward = true;
        View previousBody=null;
        android.os.IBinder previousToken=null;
        int[] previousGeometry=null;
        for (int attempt = 0; attempt < 24; attempt++) {
            await(() -> active() == root, 1500, "label owner changed before actual touch: " + label);
            final Rect[] readable = new Rect[1];
            final View[] viewport = new View[1];
            final boolean[] canDown = new boolean[1], canUp = new boolean[1];
            final int[] delta = new int[1];
            final int[][] sample={null};
            final android.os.IBinder[] token={null};
            inst.runOnMainSync(() -> {
                TextView v = findText(root, label);
                if (v != null) readable[0] = fullText(v);
                if (!scrolling) return;
                viewport[0]=root.findViewById(R.id.dialog_list);
                if(viewport[0]==null||!viewport[0].isShown())viewport[0]=root.findViewById(R.id.dialog_scroll);
                if(viewport[0]==null||!viewport[0].isShown())viewport[0]=root.findViewById(R.id.recyclerView);
                if(viewport[0]!=null&&viewport[0].isShown()) {
                    canDown[0] = viewport[0].canScrollVertically(1);
                    canUp[0] = viewport[0].canScrollVertically(-1);
                    if (v != null) {
                        int[] xy = new int[2]; v.getLocationOnScreen(xy);
                        Rect clip = visible(viewport[0]);
                        delta[0] = xy[1] + v.getHeight()/2 - clip.centerY();
                        View body=viewport[0];
                        if(body instanceof ScrollView && body.getId()==R.id.dialog_scroll
                                && body.getRootView()==root && body.hasWindowFocus()
                                && !body.isLayoutRequested() && !v.isLayoutRequested()){
                            Rect bounds=paddedViewport(body);
                            token[0]=body.getWindowToken();
                            sample[0]=new int[]{bounds.left,bounds.top,bounds.right,bounds.bottom,
                                    body.getScrollY(),xy[0],xy[1],v.getWidth(),v.getHeight(),
                                    canUp[0]?1:0,canDown[0]?1:0};
                        }
                    }
                }
            });
            if (readable[0] != null) return readable[0];
            if (!scrolling) { SystemClock.sleep(120); continue; }
            if (viewport[0] == null) break;
            // An observed move does not mean the previous scroll has stopped.
            // Spend the existing attempts on stationary samples before planning
            // another stroke. Never retry a failed DOWN gate or replay input.
            if(viewport[0] instanceof ScrollView){
                boolean settled=previousBody==viewport[0] && token[0]!=null && previousToken==token[0]
                        && sample[0]!=null && Arrays.equals(previousGeometry,sample[0]);
                previousBody=viewport[0];previousToken=token[0];previousGeometry=sample[0];
                if(!settled){SystemClock.sleep(90);continue;}
            }
            previousBody=null;previousToken=null;previousGeometry=null;
            if (delta[0] != 0) forward = delta[0] > 0;
            if (forward && !canDown[0]) forward = false;
            else if (!forward && !canUp[0]) forward = true;
            if ((forward && !canDown[0]) || (!forward && !canUp[0])) break;
            if(viewport[0] instanceof ScrollView)
                scrollConfirmation(root,(ScrollView)viewport[0],forward,Math.abs(delta[0]));
            else scroll(root, viewport[0], forward, Math.abs(delta[0]));
        }
        throw new AssertionError("whole actual glyph layout/circle/touch target unreachable: " + label);
    }

    private Rect fullText(TextView v) {
        Layout l = v.getLayout();
        Rect clip = visible(v);
        // Explicitly intersect the real scroll viewport even if an ancestor
        // deliberately draws outside its padding. A clipped accessibility node
        // is not proof that every line of text is actually within the viewport.
        for (View ancestor = v; ancestor.getParent() instanceof View; ) {
            ancestor = (View)ancestor.getParent();
            if (ancestor instanceof RecyclerView || ancestor instanceof ScrollView
                    || ancestor instanceof HorizontalScrollView) {
                if (!clip.intersect(paddedViewport(ancestor))) return null;
            }
        }
        if (l == null || clip.isEmpty() || !v.isShown() || !v.isEnabled() || l.getLineCount() == 0) return null;
        if (l.getLineEnd(l.getLineCount()-1) != v.getText().length()) return null;
        int[] xy = new int[2]; v.getLocationOnScreen(xy);
        Rect ink = new Rect();
        int x = xy[0] + v.getCompoundPaddingLeft() - v.getScrollX();
        int y = xy[1] + v.getTotalPaddingTop() - v.getScrollY();
        for (int i = 0; i < l.getLineCount(); i++) {
            if (l.getEllipsisCount(i) != 0) return null;
            Rect line = new Rect(x + (int)Math.floor(l.getLineLeft(i)), y + l.getLineTop(i),
                    x + (int)Math.ceil(l.getLineRight(i)), y + l.getLineBottom(i));
            if (line.isEmpty() || !clip.contains(line) || !safeRect(line)) return null;
            ink.union(line);
        }
        if (ink.isEmpty() || !safePoint(ink.centerX(), ink.centerY())) return null;
        return ink;
    }

    private static TextView findText(View view, String text) {
        if (!view.isShown()) return null;
        if (view instanceof TextView && text.contentEquals(((TextView)view).getText())) return (TextView)view;
        if (view instanceof ViewGroup) {
            ViewGroup g = (ViewGroup)view;
            for (int i = 0; i < g.getChildCount(); i++) {
                TextView found = findText(g.getChildAt(i), text);
                if (found != null) return found;
            }
        }
        return null;
    }

    private Rect visible(View view) {
        Rect r = new Rect();
        if (!view.getGlobalVisibleRect(r)) return new Rect(); // False may leave row-local bounds in r.
        int[] xy = new int[2]; view.getRootView().getLocationOnScreen(xy);
        r.offset(xy[0], xy[1]);
        if (!r.intersect(0,0,physical.widthPixels,physical.heightPixels)) r.setEmpty();
        return r;
    }
    private Rect paddedViewport(View view){
        Rect clip=visible(view);
        // ViewGroup.getClipToPadding() is API 21. AndroidX RecyclerView
        // implements its own getter on API 19; the real confirmation ScrollView
        // has default clip-to-padding, and the locally created filter HSV opts in.
        // Conservatively require the padded rectangle for both scroll views.
        boolean clipPadding=view instanceof RecyclerView?((RecyclerView)view).getClipToPadding()
                :view instanceof ScrollView||view instanceof HorizontalScrollView;
        if(clipPadding){
            int[] xy=new int[2];view.getLocationOnScreen(xy);
            Rect inner=new Rect(xy[0]+view.getPaddingLeft(),xy[1]+view.getPaddingTop(),
                    xy[0]+view.getWidth()-view.getPaddingRight(),xy[1]+view.getHeight()-view.getPaddingBottom());
            if(!clip.intersect(inner))clip.setEmpty();
        }
        return clip;
    }

    /** Every injected point is proved inside the owned padded scroll viewport
     * and the physical input-safe circle, not just inside an accessibility rect. */
    private boolean scrollPathOwned(View root,View scroll,int x0,int y0,int x1,int y1,int slop){
        if(!scroll.isAttachedToWindow()||!scroll.isShown()||scroll.getRootView()!=root)return false;
        Rect viewport=paddedViewport(scroll);
        for(int i=0;i<=5;i++){
            // Validate the exact samples that the input injector will send.
            int x=x0==x1?x0:WatchLaterFilterDrag.coordinate(x0,x1,slop,i);
            int y=y0+(y1-y0)*i/5;
            if(!viewport.contains(x,y)||!inputPoint(root,x,y,slop)
                    ||pointCoveredBySnackbar(root,x,y)||!belongsTo(scroll,topmostAt(root,x,y)))return false;
        }
        return true;
    }

    /** Find any actually visible Snackbar, even if an older same-id view is attached first. */
    private static boolean effectivelyVisible(View view) {
        if (!view.isShown()) return false;
        for (View v = view; v != null; v = v.getParent() instanceof View ? (View) v.getParent() : null)
            if (v.getAlpha() < .05f) return false;
        return true;
    }
    private View visibleSnackbar(View root) {
        if (!(root instanceof ViewGroup)) return null;
        ViewGroup parent = (ViewGroup) root;
        for (int i = 0; i < parent.getChildCount(); i++) {
            View child = parent.getChildAt(i);
            if (child.getId() == com.google.android.material.R.id.snackbar_text
                    && effectivelyVisible(child) && !visible(child).isEmpty()) return child;
            View nested = visibleSnackbar(child);
            if (nested != null) return nested;
        }
        return null;
    }
    private boolean pointCoveredBySnackbar(View root, int x, int y) {
        View snack = visibleSnackbar(root);
        if (snack == null) return false;
        View bar = snack.getParent() instanceof View ? (View) snack.getParent() : snack;
        return visible(bar).contains(x, y) || visible(snack).contains(x, y);
    }
    private View topmostAt(View view, int x, int y) {
        if (!view.isShown()) return null;
        Rect bounds = visible(view);
        if (bounds.isEmpty() || !bounds.contains(x, y)) return null;
        if (!(view instanceof ViewGroup)) return view;
        ViewGroup group = (ViewGroup) view;
        for (int i = group.getChildCount() - 1; i >= 0; i--) {
            View child = group.getChildAt(i);
            if (!child.isShown()) continue;
            Rect boundsChild = visible(child);
            if (boundsChild.isEmpty() || !boundsChild.contains(x, y)) continue;
            View hit = topmostAt(child, x, y);
            if (hit != null) return hit;
        }
        return view;
    }
    private boolean belongsToList(View list, View view) {
        for (View v = view; v != null; v = v.getParent() instanceof View ? (View) v.getParent() : null)
            if (v == list) return true;
        return false;
    }
    private boolean belongsTo(View ancestor, View view) {
        for (View v = view; v != null; v = v.getParent() instanceof View ? (View) v.getParent() : null)
            if (v == ancestor) return true;
        return false;
    }
    /**
     * A tall card can be larger than the narrow list viewport at 1.8x. Its
     * geometric center may never sit inside the safe input band, but any
     * visible, unobstructed part of the card is a valid long-press target.
     */
    private int[] safeRowPoint(View root, View row, int slop) {
        Rect card = visible(row);
        Rect input = inputInterior(root, slop);
        if (!card.intersect(input) || !card.intersect(paddedViewport(activity.recyclerView))) return null;
        // Aim inside the actual visible slice, not at its rounded outer edge.
        int x0 = card.centerX(), y0 = card.centerY();
        int span = Math.max(physical.widthPixels, physical.heightPixels);
        for (int off = 0; off <= span; off += 4) {
            int[] xs = off == 0 ? new int[]{x0} : new int[]{x0 - off, x0 + off};
            for (int x : xs) {
                if (x < card.left || x >= card.right) continue;
                for (int y = y0 - 0; y < card.bottom; y += 2) {
                    if (y < card.top) { y = card.top - 2; continue; }
                    if (inputPoint(root, x, y, slop)
                            && !pointCoveredBySnackbar(root, x, y)
                            && belongsTo(row,topmostAt(root,x,y))) return new int[]{x, y};
                }
                for (int y = y0; y >= card.top; y -= 2) {
                    if (y >= card.bottom) continue;
                    if (inputPoint(root, x, y, slop)
                            && !pointCoveredBySnackbar(root, x, y)
                            && belongsTo(row,topmostAt(root,x,y))) return new int[]{x, y};
                }
            }
        }
        return null;
    }
    private String hitChain(View root, View list, int x, int y) {
        View hit = topmostAt(root, x, y);
        if (hit == null) return "none";
        StringBuilder out = new StringBuilder(hit.getClass().getSimpleName()).append('#').append(hit.getId());
        for (View v = hit; v != null && v != root; v = v.getParent() instanceof View ? (View) v.getParent() : null) {
            View parent = v.getParent() instanceof View ? (View) v.getParent() : null;
            if (parent == null) break;
            out.append(" < ").append(parent.getClass().getSimpleName()).append('#').append(parent.getId());
        }
        return out.append(belongsToList(list, hit) ? " [in-list]" : " [blocker]").toString();
    }
    private boolean safeRect(Rect r) {
        return !round || RoundGeometry.maxCornerDepth(r, physical.widthPixels/2, physical.heightPixels/2,
                RoundGeometry.radius(physical.widthPixels,physical.heightPixels)-1) <= 0f;
    }
    private boolean safePoint(int x,int y) {
        return x>=0 && y>=0 && x<physical.widthPixels && y<physical.heightPixels
                && (!round || RoundGeometry.isInsideCircle(x,y,physical.widthPixels/2,physical.heightPixels/2,
                RoundGeometry.radius(physical.widthPixels,physical.heightPixels)-2));
    }

    /** Intersect the real decor's visible window, physical safe insets, and
     * measured touch slop. System gesture bands are never injected into. */
    private Rect inputInterior(View root,int slop) {
        Rect area=new Rect(0,0,physical.widthPixels,physical.heightPixels), frame=new Rect();
        if(Build.VERSION.SDK_INT>=29) WindowViews29.reduceInsets(root,area);
        area.inset(Math.max(2,slop),Math.max(2,slop));
        root.getWindowVisibleDisplayFrame(frame);
        if(!area.intersect(frame)) area.setEmpty();
        return area;
    }
    private boolean inputPoint(View root,int x,int y,int slop) {
        return inputInterior(root,slop).contains(x,y)
                && (!round || RoundGeometry.isInsideCircle(x,y,physical.widthPixels/2,physical.heightPixels/2,
                Math.max(1,RoundGeometry.radius(physical.widthPixels,physical.heightPixels)-slop-2)));
    }
    private static final class ScrollWitness {
        final int pos,top,offset;
        final boolean canUp,canDown;
        ScrollWitness(RecyclerView list) {
            LinearLayoutManager manager=(LinearLayoutManager)list.getLayoutManager();
            pos=manager.findFirstVisibleItemPosition();
            View first=manager.findViewByPosition(pos);
            require(pos>=0 && first!=null,"actual visible row unavailable");
            int[] xy=new int[2];first.getLocationOnScreen(xy);top=xy[1];
            offset=list.computeVerticalScrollOffset();
            canUp=list.canScrollVertically(-1);canDown=list.canScrollVertically(1);
        }
        boolean moved(ScrollWitness after,boolean forward) {
            if(after==null)return false;
            int direction = after.pos==pos ? Integer.compare(top,after.top) : Integer.compare(after.pos,pos);
            return forward ? direction>0 : direction<0;
        }
        String receipt(){return pos+":"+top+":"+offset;}
    }
    private ScrollWitness settledScroll(View root,RecyclerView list) throws Exception {
        final ScrollWitness[] out=new ScrollWitness[1]; final Stationary stable=new Stationary();
        await(() -> {
            if(active()!=root){stable.reset();return false;}
            inst.runOnMainSync(() -> {
                out[0]=list.isAttachedToWindow() && list.isShown()
                        && list.getRootView()==root && list.getScrollState()==RecyclerView.SCROLL_STATE_IDLE
                        && !list.isComputingLayout() && !list.hasPendingAdapterUpdates()
                        && list.getLayoutManager() instanceof LinearLayoutManager ? new ScrollWitness(list):null;
                if(deferred!=null&&!deferred.ready(root,list,out[0],stable))out[0]=null;
            });
            return out[0]!=null;
        },3000,"actual scroll window did not settle");
        return out[0];
    }
    private void scroll(View root, View viewport, boolean forward) throws Exception {
        scroll(root,viewport,forward,0);
    }
    private void scroll(View root, View viewport, boolean forward, int desired) throws Exception {
        require(viewport instanceof RecyclerView,"real scroll owner must be the actual list");
        RecyclerView list=(RecyclerView)viewport;
        String failure=null;
        for(int attempt=0;attempt<3;attempt++){
            // A successful removal shows the app's real status Snackbar over the
            // bottom of the list. Its window is above the RecyclerView, so a drag
            // started over it never reaches the list; wait for the known transient
            // message (it can be posted asynchronously after the list update) and
            // retry the real gesture if it appeared during the first attempt.
            await(() -> {
                boolean[] gone={false};
                inst.runOnMainSync(() -> gone[0]=visibleSnackbar(root)==null);
                return gone[0]&&active()==root;
            },15000,"known status snackbar covers list scroll");
            ScrollWitness before=settledScroll(root,list);
            require(forward?before.canDown:before.canUp,"actual scroll direction unavailable");
            final Rect[] vis = new Rect[1]; final int[] slop = new int[1];
            final int[] safe = new int[3];
            inst.runOnMainSync(() -> {
                Rect candidate=visible(viewport);
                slop[0]=ViewConfiguration.get(viewport.getContext()).getScaledTouchSlop();
                if(!candidate.intersect(inputInterior(root,slop[0])))candidate.setEmpty();
                vis[0]=candidate;
                int x=candidate.centerX(), top=candidate.top+1, bottom=candidate.bottom-2;
                while(top<bottom && !(inputPoint(root,x,top,slop[0])
                        && !pointCoveredBySnackbar(root,x,top)))top++;
                while(bottom>top && !(inputPoint(root,x,bottom,slop[0])
                        && !pointCoveredBySnackbar(root,x,bottom)))bottom--;
                safe[0]=x;safe[1]=top;safe[2]=bottom;
            });
            Rect r=vis[0]; int x=safe[0],top=safe[1],bottom=safe[2],span=bottom-top;
            require(!r.isEmpty() && span>slop[0]+3,"menu scroll viewport clipped to "+r+" actualSlop="+slop[0]);
            int base=Math.min(span,Math.max(slop[0]+3,desired>0?desired+slop[0]:r.height()/2));
            int distance=attempt==0?base:attempt==1?Math.min(span,Math.max(base,span/2))
                    :Math.min(span,Math.max(base,span-2));
            int start,end;
            if(forward){
                // First try the requested stroke, then alternate starting points
                // and finally a full-height stroke so a small pointer movement
                // cannot be swallowed by the list's own touch slop.
                start=attempt==0?bottom:attempt==1?Math.min(bottom,top+distance):bottom;
                end=start-distance;
            }else{
                start=attempt==0?top:attempt==1?Math.max(top,bottom-distance):top;
                end=start+distance;
            }
            int direction=forward?-1:1;
            require(active()==root,"actual scroll owner changed before DOWN");
            long down=SystemClock.uptimeMillis(); boolean pending=false;
            try {
                pointer(down,MotionEvent.ACTION_DOWN,x,start);pending=true;
                pointer(down,MotionEvent.ACTION_MOVE,x,start+direction*(slop[0]+1));
                for(int step=1;step<=4;step++){
                    SystemClock.sleep(35);
                    int next=start+direction*(slop[0]+1)+(end-start-direction*(slop[0]+1))*step/4;
                    pointer(down,MotionEvent.ACTION_MOVE,x,next);
                }
                SystemClock.sleep(100);
                await(() -> active()==root,700,"scroll owner changed before UP");
                pointer(down,MotionEvent.ACTION_UP,x,end);pending=false;
            }catch(Exception|Error failure1){
                if(pending)try{pointer(down,MotionEvent.ACTION_CANCEL,x,end);}catch(RuntimeException|Error cancel){failure1.addSuppressed(cancel);}
                throw failure1;
            }
            if(deferred==null)inst.waitForIdleSync();
            ScrollWitness after=settledScroll(root,list);
            if(before.moved(after,forward)){
                android.util.Log.i("WATCH-LATER","actual scroll "+before.receipt()+" -> "+after.receipt()+" slop="+slop[0]+" span="+distance);
                return;
            }
            final boolean[] snackVisible={false};
            final String[] hit={""}, listState={""};
            inst.runOnMainSync(() -> {
                snackVisible[0]=visibleSnackbar(root)!=null;
                hit[0]=hitChain(root,list,x,start);
                listState[0]=list.getScrollState()+" range="+list.computeVerticalScrollRange()
                        +" extent="+list.computeVerticalScrollExtent()+" offset="+list.computeVerticalScrollOffset()
                        +" canDown="+list.canScrollVertically(1)+" canUp="+list.canScrollVertically(-1);
            });
            failure="actual directed touch did not move list: "+before.receipt()+" -> "+after.receipt()
                    +" attempt="+(attempt+1)+" forward="+forward+" snack="+snackVisible[0]
                    +" x="+x+" start="+start+" end="+end+" slop="+slop[0]+" span="+distance
                    +" list="+r+" top="+top+" bottom="+bottom+" hit="+hit[0]+" state="+listState[0];
            SystemClock.sleep(150);
        }
        throw new AssertionError(failure);
    }
    private void scrollConfirmation(View root,ScrollView scroll,boolean forward,int desired) throws Exception {
        int[] stroke={0,0,0,0};boolean[] ok={false};
        inst.runOnMainSync(()->{
            require(scroll.getId()==R.id.dialog_scroll&&scroll.getRootView()==root,
                    "not the actual confirmation body scroll");
            Rect clip=paddedViewport(scroll);
            int slop=ViewConfiguration.get(scroll.getContext()).getScaledTouchSlop();
            if(!clip.intersect(inputInterior(root,slop)))return;
            int x=clip.centerX(),top=clip.top+1,bottom=clip.bottom-2;
            while(top<bottom&&!inputPoint(root,x,top,slop))top++;
            while(bottom>top&&!inputPoint(root,x,bottom,slop))bottom--;
            if(bottom-top<=slop+3||!scroll.canScrollVertically(forward?1:-1))return;
            int distance=Math.min(bottom-top,Math.max(slop+3,desired+slop));
            int start=forward?bottom:top,end=start+(forward?-distance:distance);
            if(!scrollPathOwned(root,scroll,x,start,x,end,slop))return;
            stroke[0]=x;stroke[1]=start;stroke[2]=end;stroke[3]=scroll.getScrollY();
            ok[0]=true;
        });
        require(ok[0]&&active()==root,"actual confirmation scroll owner/viewport unavailable");
        int x=stroke[0],start=stroke[1],end=stroke[2];
        final boolean[] fresh={false};
        inst.runOnMainSync(()->fresh[0]=scroll.getScrollY()==stroke[3]
                &&scroll.canScrollVertically(forward?1:-1)&&scrollPathOwned(root,scroll,x,start,x,end,
                ViewConfiguration.get(scroll.getContext()).getScaledTouchSlop()));
        require(fresh[0]&&active()==root,"confirmation scroll geometry changed before DOWN");
        long down=SystemClock.uptimeMillis();boolean pending=false;
        try{
            pointer(down,MotionEvent.ACTION_DOWN,x,start);pending=true;
            for(int i=1;i<=5;i++){SystemClock.sleep(35);pointer(down,MotionEvent.ACTION_MOVE,x,start+(end-start)*i/5);}
            SystemClock.sleep(100);
            await(()->active()==root,700,"confirmation scroll owner before UP");
            pointer(down,MotionEvent.ACTION_UP,x,end);pending=false;
        }catch(Exception|Error failure){
            if(pending)try{pointer(down,MotionEvent.ACTION_CANCEL,x,end);}
            catch(RuntimeException|Error cancel){failure.addSuppressed(cancel);}
            throw failure;
        }
        inst.waitForIdleSync();
        await(()->{
            boolean[] moved={false};
            inst.runOnMainSync(()->moved[0]=scroll.isAttachedToWindow()&&scroll.getRootView()==root
                    &&(forward?scroll.getScrollY()>stroke[3]:scroll.getScrollY()<stroke[3]));
            return active()==root&&moved[0];
        },2000,"actual confirmation touch scroll did not move");
    }

    private void crown(View root, RecyclerView list) throws Exception {
        ScrollWitness before=settledScroll(root,list);
        if(!before.canDown && !before.canUp){
            // Independently sample actual stationary layout and both boundaries.
            SystemClock.sleep(120);
            ScrollWitness again=settledScroll(root,list);
            require(!again.canUp&&!again.canDown&&before.pos==again.pos&&before.top==again.top&&before.offset==again.offset,
                    "ambiguous no-overflow witness");
            status("WATCH_LATER_CROWN "+prefix+" overflow=0 direction=none before="+before.receipt()+" after="+again.receipt());
            return;
        }
        boolean forward=before.canDown;
        final boolean[] routed = new boolean[1];
        require(active() == root, "crown owner");
        long now = SystemClock.uptimeMillis();
        MotionEvent.PointerProperties p = new MotionEvent.PointerProperties(); p.id=0;
        MotionEvent.PointerCoords c = new MotionEvent.PointerCoords(); c.setAxisValue(MotionEvent.AXIS_SCROLL,forward?-1f:1f);
        MotionEvent event = MotionEvent.obtain(now,now,MotionEvent.ACTION_SCROLL,1,
                new MotionEvent.PointerProperties[]{p},new MotionEvent.PointerCoords[]{c},0,0,1f,1f,0,0,InputDevice.SOURCE_ROTARY_ENCODER,0);
        try {
            inst.runOnMainSync(() -> routed[0] = root.dispatchGenericMotionEvent(event));
        } finally { event.recycle(); }
        inst.waitForIdleSync();
        ScrollWitness after=settledScroll(root,list);
        require(routed[0] && before.moved(after,forward) && active() == root, "actual menu crown route did not scroll");
        status("WATCH_LATER_CROWN "+prefix+" overflow=1 direction="+(forward?"forward":"backward")
                +" before="+before.receipt()+" after="+after.receipt());
        capture(root,"crown");
    }
    private static final class ConfirmationTapWitness {
        final View owner;
        final TextView button;
        final Rect glyph;
        final OfflineFeedDeviceEvidence.EntryTarget pixels;
        ConfirmationTapWitness(View owner,TextView button,Rect glyph,OfflineFeedDeviceEvidence.EntryTarget pixels){
            this.owner=owner;this.button=button;this.glyph=new Rect(glyph);this.pixels=pixels;
        }
        boolean same(ConfirmationTapWitness x){
            return x!=null&&owner==x.owner&&button==x.button&&glyph.equals(x.glyph)&&pixels.same(x.pixels);
        }
    }

    private ConfirmationTapWitness confirmationTapWitness(View owner,String label){
        ConfirmationTapWitness[] result={null};
        inst.runOnMainSync(()->{
            TextView button=findText(owner,label);
            if(!owner.isAttachedToWindow()||!owner.hasWindowFocus()||button==null
                    ||!button.isAttachedToWindow()||button.getRootView()!=owner||!button.isEnabled()
                    ||!button.isClickable()||!effectivelyVisible(button))return;
            Rect glyph=fullText(button);
            if(glyph==null)return;
            int x=glyph.centerX(),y=glyph.centerY();
            if(!inputPoint(owner,x,y,ViewConfiguration.get(button.getContext()).getScaledTouchSlop())
                    ||pointCoveredBySnackbar(owner,x,y)||!belongsTo(button,topmostAt(owner,x,y)))return;
            Rect viewport=visible(button);
            for(View ancestor=button;ancestor.getParent() instanceof View;){
                ancestor=(View)ancestor.getParent();
                if(ancestor instanceof ScrollView||ancestor instanceof RecyclerView||ancestor instanceof HorizontalScrollView)
                    if(!viewport.intersect(paddedViewport(ancestor)))return;
            }
            OfflineFeedDeviceEvidence.EntryTarget pixels=OfflineFeedDeviceEvidence.completeOwnedTextGlyph(activity,owner,button,viewport);
            if(pixels!=null)result[0]=new ConfirmationTapWitness(owner,button,glyph,pixels);
        });
        return result[0];
    }

    private String confirmationGeometry(View owner,String label){
        String[] detail={""};
        inst.runOnMainSync(()->{
            TextView button=findText(owner,label);
            Rect glyph=button==null?null:fullText(button);
            detail[0]="owner="+System.identityHashCode(owner)+" focused="+owner.hasWindowFocus()
                    +" attached="+owner.isAttachedToWindow()+" label="+label+" glyph="+glyph
                    +" button="+(button==null?"missing":System.identityHashCode(button)+" clickable="+button.isClickable()
                    +" enabled="+button.isEnabled()+" shown="+button.isShown()+" visible="+visible(button))
                    +" hit="+(glyph==null?"none":hitChain(owner,button,glyph.centerX(),glyph.centerY()));
        });
        return detail[0];
    }

    /** Confirm the exact new dialog and real rendered/touchable positive or
     * negative button twice before issuing ONE touch. Do not retry a failed
     * destructive action or assume a layout text node received the click. */
    private void tapConfirmation(View owner,String label) throws Exception{
        lastConfirmSample="";
        lastConfirmationTouch="no gesture issued for owner="+System.identityHashCode(owner)+" label="+label;
        try{readable(owner,label,true);}
        catch(AssertionError failure){
            throw new AssertionError(failure.getMessage()+"; "+confirmationGeometry(owner,label),failure);
        }
        long deadline=SystemClock.uptimeMillis()+5500;
        // Wear may still be transitioning its input window after the button
        // first renders. Require continuous identical samples before one tap.
        long stableSince=0;
        ConfirmationTapWitness previous=null,stable=null;
        double[] quality=null;
        do{
            await(()->active()==owner,1500,"actual confirmation owner before rendered button proof");
            ConfirmationTapWitness before=confirmationTapWitness(owner,label);
            if(before==null){previous=null;SystemClock.sleep(100);continue;}
            Bitmap frame=inst.getUiAutomation().takeScreenshot();
            if(frame==null){previous=null;SystemClock.sleep(110);continue;}
            try{
                require(frame.getWidth()==physical.widthPixels&&frame.getHeight()==physical.heightPixels,
                        "confirmation button physical screenshot resolution");
                ConfirmationTapWitness after=confirmationTapWitness(owner,label);
                double[] score=before.pixels.score(frame);
                boolean valid=active()==owner&&before.same(after)&&score[0]>=.45&&score[1]>=20;
                if(valid&&previous!=null&&previous.same(before)){
                    if(SystemClock.uptimeMillis()-stableSince>=450){
                        stable=after;quality=score;break;
                    }
                }else{
                    stableSince=SystemClock.uptimeMillis();
                }
                previous=valid?after:null;
            }finally{frame.recycle();}
            SystemClock.sleep(110);
        }while(SystemClock.uptimeMillis()<deadline);
        require(stable!=null,"no two stable actual clickable confirmation glyph frames: "+confirmationGeometry(owner,label));
        ConfirmationTapWitness fresh=confirmationTapWitness(owner,label);
        require(active()==owner&&stable.same(fresh),"confirmation button changed immediately before DOWN: "+confirmationGeometry(owner,label));
        int x=stable.glyph.centerX(),y=stable.glyph.centerY();
        String beforeCounts=deletes.get()+","+reads.get()+","+messages.deleteFailed.get();
        lastConfirmationTouch=confirmationGeometry(owner,label)+" score="+quality[0]+" contrast="+quality[1]
                +" before deletes="+deletes.get()+" reads="+reads.get()+" failures="+messages.deleteFailed.get();
        long down=SystemClock.uptimeMillis();boolean pending=false;
        try{
            // The same actual target was just sampled and rendered; ensure
            // focus/owner remains current immediately before physical input.
            require(active()==owner&&stable.same(confirmationTapWitness(owner,label)),
                    "confirmation tap owner/target changed before DOWN: "+lastConfirmationTouch);
            pointer(down,MotionEvent.ACTION_DOWN,x,y);pending=true;
            SystemClock.sleep(55);
            await(()->active()==owner,700,"actual confirmation owner before UP");
            final TextView observed=stable.button;
            inst.runOnMainSync(()->lastConfirmationTouch+=" pressed="+observed.isPressed()
                    +" focused="+observed.isFocused()+" touchMode="+observed.isInTouchMode());
            final boolean[] same={false};
            final TextView expected=stable.button;
            inst.runOnMainSync(()->same[0]=expected.isAttachedToWindow()&&expected.isClickable()&&expected.isEnabled()
                    &&expected.getRootView()==owner&&findText(owner,label)==expected&&visible(expected).contains(x,y)
                    &&inputPoint(owner,x,y,ViewConfiguration.get(expected.getContext()).getScaledTouchSlop())
                    &&belongsTo(expected,topmostAt(owner,x,y)));
            require(same[0],"confirmation button moved or changed during the single press: "+lastConfirmationTouch);
            pointer(down,MotionEvent.ACTION_UP,x,y);pending=false;
        }catch(Exception|Error failure){
            if(pending)try{pointer(down,MotionEvent.ACTION_CANCEL,x,y);}
            catch(RuntimeException|Error cancel){failure.addSuppressed(cancel);}
            throw failure;
        }
        inst.waitForIdleSync();
        lastConfirmSample=" xy="+x+","+y+" before="+beforeCounts+" after="+deletes.get()+","+reads.get()+","+messages.deleteFailed.get();
        lastConfirmationTouch+=" after single DOWN/UP deletes="+deletes.get()+" reads="+reads.get()
                +" failures="+messages.deleteFailed.get()+" active="+System.identityHashCode(active());
    }

    private void awaitConfirmation(Condition condition,long timeout,String reason,View confirm,View menu) throws Exception{
        try{await(condition,timeout,reason);}
        catch(AssertionError failure){
            String state,sample="";
            try{View actual=active();state="active="+System.identityHashCode(actual)
                    +" confirm="+System.identityHashCode(confirm)+" confirmAttached="+attached(confirm)
                    +" menu="+System.identityHashCode(menu)+" menuAttached="+attached(menu)
                    +" deletes="+deletes.get()+" reads="+reads.get()+" failures="+messages.deleteFailed.get();
                if(!lastConfirmSample.isEmpty())sample="\nWL_CONFIRM"+lastConfirmSample+" final="+deletes.get()+","+reads.get()+","+messages.deleteFailed.get()
                        +" owner="+(actual==confirm?"confirm":actual==menu?"menu":"other")+" attached="+attached(confirm)+","+attached(menu);}
            catch(Exception|Error diagnostic){state="owner state unavailable: "+diagnostic.getClass().getSimpleName();}
            throw new AssertionError(reason+"; "+state+"; "+lastConfirmationTouch+sample,failure);
        }
    }

    private void tap(View root, Rect r) throws Exception {
        await(() -> active() == root, 1500, "actual tap owner");
        final boolean[] safe=new boolean[1];
        inst.runOnMainSync(() -> safe[0]=inputPoint(root,r.centerX(),r.centerY(),ViewConfiguration.get(root.getContext()).getScaledTouchSlop()));
        require(safe[0] && active()==root, "actual tap safe point/owner");
        long down=SystemClock.uptimeMillis();boolean pending=false;
        try {
            pointer(down,MotionEvent.ACTION_DOWN,r.centerX(),r.centerY());pending=true;
            SystemClock.sleep(55);
            // A click is performed only by an owned, unchanged press.
            await(() -> active()==root,700,"tap owner changed before UP");
            pointer(down,MotionEvent.ACTION_UP,r.centerX(),r.centerY());pending=false;
        }catch(Exception|Error failure){
            if(pending)try{pointer(down,MotionEvent.ACTION_CANCEL,r.centerX(),r.centerY());}catch(RuntimeException|Error cancel){failure.addSuppressed(cancel);}
            throw failure;
        }
        inst.waitForIdleSync();
    }
    private void pointer(long down,int action,int x,int y) {
        MotionEvent e = MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,x,y,0);
        e.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try { inst.sendPointerSync(e); } finally { e.recycle(); }
    }
    private void back(View owner) throws Exception {
        require(active() == owner, "actual Back owner");
        inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
        inst.waitForIdleSync();
    }

    private OfflineFeedDeviceEvidence.EntryTarget[] layoutTargets(View owner,String... labels) {
        OfflineFeedDeviceEvidence.EntryTarget[][] targets={null};
        inst.runOnMainSync(() -> {
            OfflineFeedDeviceEvidence.EntryTarget[] result=new OfflineFeedDeviceEvidence.EntryTarget[labels.length];
            for(int i=0;i<labels.length;i++){
                TextView text=findText(owner,labels[i]);
                if(text==null||fullText(text)==null)return;
                Rect viewport=visible(text);
                for(View ancestor=text;ancestor.getParent() instanceof View;){
                    ancestor=(View)ancestor.getParent();
                    if(ancestor instanceof RecyclerView||ancestor instanceof ScrollView
                            ||ancestor instanceof HorizontalScrollView){
                        if(!viewport.intersect(paddedViewport(ancestor)))return;
                    }
                }
                result[i]=OfflineFeedDeviceEvidence.completeOwnedTextGlyph(activity,owner,text,viewport);
                if(result[i]==null)return;
            }
            targets[0]=result;
        });
        return targets[0];
    }
    private static boolean sameTargets(OfflineFeedDeviceEvidence.EntryTarget[] a,OfflineFeedDeviceEvidence.EntryTarget[] b){
        if(a==null||b==null||a.length!=b.length)return false;
        for(int i=0;i<a.length;i++)if(!a[i].same(b[i]))return false;
        return true;
    }
    private static double[] scores(OfflineFeedDeviceEvidence.EntryTarget[] targets,Bitmap actual){
        double minScore=1,minContrast=255;
        for(OfflineFeedDeviceEvidence.EntryTarget target:targets){
            double[] s=target.score(actual);minScore=Math.min(minScore,s[0]);minContrast=Math.min(minContrast,s[1]);
        }
        return new double[]{minScore,minContrast};
    }
    private void proof(View owner,String name,String... labels) throws Exception {
        long deadline=SystemClock.uptimeMillis()+5500;
        Bitmap first=null;double[] firstScore=null;
        OfflineFeedDeviceEvidence.EntryTarget[] previous=null;
        try {
            do {
                await(() -> active()==owner,1500,"glyph proof owner");
                OfflineFeedDeviceEvidence.EntryTarget[] before=layoutTargets(owner,labels);
                if(before==null){if(first!=null){first.recycle();first=null;}previous=null;SystemClock.sleep(100);continue;}
                Bitmap frame=inst.getUiAutomation().takeScreenshot();
                if(frame==null){if(first!=null){first.recycle();first=null;}previous=null;SystemClock.sleep(110);continue;}
                boolean keep=false;
                try {
                    require(frame.getWidth()==physical.widthPixels && frame.getHeight()==physical.heightPixels,"frame physical resolution");
                    OfflineFeedDeviceEvidence.EntryTarget[] after=layoutTargets(owner,labels);
                    double[] score=scores(before,frame);
                    boolean valid=active()==owner && sameTargets(before,after) && score[0]>=.45 && score[1]>=20;
                    if(valid&&first!=null&&sameTargets(previous,before)){
                        // Both independent compositor frames contain all actual target glyphs
                        // and known blank background, in the identical owned geometry.
                        saveFrame(first,name+"-first",firstScore);
                        saveFrame(frame,name,score);
                        return;
                    }
                    if(first!=null){first.recycle();first=null;}previous=null;
                    if(valid){first=frame;firstScore=score;previous=before;keep=true;}
                }finally{if(!keep)frame.recycle();}
                SystemClock.sleep(110);
            }while(SystemClock.uptimeMillis()<deadline);
            throw new AssertionError("no two stable actual complete glyph compositor frames for "+name);
        }finally{if(first!=null)first.recycle();}
    }
    private void capture(View owner,String name) throws Exception {
        // Entry/failure/crown screenshots are original diagnostics, never a glyph PASS.
        require(active()==owner,"capture actual owned window only");
        Bitmap actual=inst.getUiAutomation().takeScreenshot();
        require(actual!=null,"no compositor frame");
        try{
            require(active()==owner,"window changed during diagnostic capture");
            saveFrame(actual,name,null);
        }finally{actual.recycle();}
    }
    private void saveFrame(Bitmap actual,String name,double[] score) throws Exception {
        require(actual.getWidth()==physical.widthPixels && actual.getHeight()==physical.heightPixels,"frame physical resolution");
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        require(actual.compress(Bitmap.CompressFormat.PNG,100,data), "encode actual frame");
        byte[] png = data.toByteArray();
        require(png.length > 500, "empty frame");
        // Keep both runners' original synthetic PNGs in the app-private fixture
        // directory. The standard host binds the exact raw receipts and reads
        // these names independently of Android/data's best-effort global pull.
        File dir = new File(ctx.getFilesDir(),"watch-later-menu");
        require(dir.isDirectory() || dir.mkdirs(), "evidence directory");
        try (FileOutputStream out = new FileOutputStream(new File(dir,prefix+"-"+name+".png"+(legacy?".b64":"")))) {
            out.write(legacy ? android.util.Base64.encode(png,android.util.Base64.NO_WRAP) : png);
        }
        StringBuilder digest = new StringBuilder();
        for (byte b : MessageDigest.getInstance("SHA-256").digest(png)) digest.append(String.format(java.util.Locale.ROOT,"%02x",b&255));
        String quality=score==null?" diagnostic":String.format(java.util.Locale.ROOT," score=%.6f contrast=%.3f",score[0],score[1]);
        status("WATCH_LATER_FRAME " + prefix + "-" + name + " " + physical.widthPixels + "x" + physical.heightPixels + " " + digest+quality);
    }
    private void stage(String name) { status("WATCH_LATER_STAGE " + prefix + " " + name); }
    private void status(String text) {
        Bundle b = new Bundle(); b.putString("stream",text+"\n"); inst.sendStatus(2,b);
    }
    private interface Condition { boolean check() throws Exception; }
    private void await(Condition c,long ms,String error) throws Exception {
        long until = SystemClock.uptimeMillis()+ms;
        boolean warning = false;
        do {
            if (c.check()) return;
            if (!warning && Build.VERSION.SDK_INT == 28) warning = Api28DebugWarning.acknowledge(inst);
            if(deferred==null)inst.waitForIdleSync(); SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis()<until);
        throw new AssertionError(error);
    }
    private static void require(boolean ok,String message) { if (!ok) throw new AssertionError(message); }

    // Only the standard API30 round case, only while the fixture intentionally
    // holds deletion and refresh together. Queue idle is unrelated to list idle:
    // the spinner runs until the test itself releases the HTTP response.
    private DeferredProof deferred;
    private void beginDeferredProof(View host,int expectedReads) throws Exception {
        if (legacy || !round || Build.VERSION.SDK_INT!=30) {
            inst.waitForIdleSync();
            return;
        }
        deferred=new DeferredProof(host,expectedReads);
        settledScroll(host,activity.recyclerView);
    }

    // BEGIN STATIONARY LIST
    private static final class Stationary {
        private boolean seen;
        private int position,top,offset;
        void reset(){seen=false;}
        boolean sample(int p,int y,int dy){
            boolean same=seen && position==p && top==y && offset==dy;
            position=p;top=y;offset=dy;seen=true;
            return same;
        }
    }
    // END STATIONARY LIST

    private final class DeferredProof {
        final View owner;
        final int expectedReads;
        android.os.IBinder token;
        DeferredProof(View host,int expectedReads){owner=host;this.expectedReads=expectedReads;}
        boolean ready(View root,RecyclerView list,ScrollWitness witness,Stationary stable){
            if (root!=owner || list!=activity.recyclerView || root!=activity.getWindow().getDecorView()
                    || root.getWindowToken()==null || !root.hasWindowFocus()
                    || list.getWindowToken()!=root.getWindowToken() || witness==null || list.isLayoutRequested()
                    || blocked.getCount()!=0 || release.getCount()!=1 || reads.get()!=expectedReads
                    || !activity.swipeRefreshLayout.isRefreshing()){
                stable.reset();
                return false;
            }
            if(token==null)token=root.getWindowToken();
            if(token!=root.getWindowToken()){stable.reset();return false;}
            return stable.sample(witness.pos,witness.top,witness.offset);
        }
    }
}
