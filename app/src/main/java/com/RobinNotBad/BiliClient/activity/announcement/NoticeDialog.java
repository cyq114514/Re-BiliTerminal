package com.RobinNotBad.BiliClient.activity.announcement;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.net.Uri;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.google.android.material.button.MaterialButton;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.hiwear.HiwearAccountActivity;
import com.RobinNotBad.BiliClient.hiwear.HiwearForeground;
import com.RobinNotBad.BiliClient.hiwear.HiwearPrivateStore;
import com.RobinNotBad.BiliClient.hiwear.NoticeLinks;
import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;
import com.RobinNotBad.BiliClient.ui.widget.RotaryScrollView;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.ScreenProfile;

/** Q100 (#264) announcement actions, shared between history and opt-in home prompts. */
final class NoticeDialog extends Dialog {
    private final Activity host;
    private final HiwearAnnouncement item;
    private final boolean automatic;
    private final LinearLayout column;
    private final RotaryScrollView scroll;
    private final TextView detail, status;
    private final MaterialButton reaction, cancel, close;
    private final ScaleGestureDetector pinch;
    private float scale = 1;
    private boolean multi, busy;
    private long generation;
    private HiwearForeground foreground;
    private HiwearForeground.Reaction state;

    NoticeDialog(Activity host, HiwearAnnouncement item, boolean automatic) {
        super(host, android.R.style.Theme_DeviceDefault_NoActionBar_Fullscreen);
        this.host = host;
        setOwnerActivity(host);
        this.item = item;
        this.automatic = automatic;
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        scroll = new RotaryScrollView(host);
        ScreenProfile.Profile profile = ScreenProfile.current(host);
        int side = host.getResources().getDimensionPixelSize(R.dimen.activity_padding_horizontal);
        boolean round = profile.roundUi || profile.deviceRound;
        int edge = round ? profile.heightPx / 3 : side;
        int x = round ? Math.max(side, profile.widthPx / 7) : side;
        scroll.setPadding(x, edge, x, edge);
        scroll.setClipToPadding(false);
        scroll.setFocusableInTouchMode(true);
        scroll.setDescendantFocusability(android.view.ViewGroup.FOCUS_BEFORE_DESCENDANTS);
        column = new LinearLayout(host);
        column.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(column, -1, -2);
        setContentView(scroll);
        scroll.requestFocus();
        detail = text(item.displayTitle()+"\n论坛作者："+item.authorName+"\n"+item.toDetailText());
        button("放大正文", () -> zoom(scale + .2f));
        button("缩小正文", () -> zoom(scale - .2f));
        button("恢复字号", () -> zoom(1));
        button("查看原文（外部浏览器）", this::original);
        if (HiwearAccountActivity.canOpenNotice(item))
            button("查看公告附件", () -> host.startActivity(HiwearAccountActivity.openNotice(host,item)));
        button("HiWear 账号与已保存附件", () -> host.startActivity(HiwearAccountActivity.open(host)));
        reaction = button("查询我的点赞状态 · "+item.likeCount, this::react);
        if (!HiwearAccountActivity.canOpenNotice(item)) reaction.setVisibility(View.GONE);
        for (String url : item.downloadLinks)
            button("匿名保存到设备 · "+NoticeLinks.label(url), () -> save(url));
        status = text("");
        cancel = button("取消操作", () -> stop("已取消，请重新确认状态"));
        cancel.setVisibility(View.GONE);
        close = button("关闭公告", this::dismiss);
        pinch = new ScaleGestureDetector(host, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector detector) {
                zoom(scale * detector.getScaleFactor());
                return true;
            }
        });
        pinch.setQuickScaleEnabled(false);
    }

    private TextView text(String value) {
        TextView view = new TextView(host);
        view.setTextColor(android.graphics.Color.WHITE);
        view.setTextSize(12);
        view.setText(value);
        column.addView(view, -1, -2);
        return view;
    }

    private MaterialButton button(String label, Runnable action) {
        MaterialButton b = new MaterialButton(host);
        b.setAllCaps(false);
        b.setSingleLine(false);
        b.setEllipsize(null);
        b.setTextSize(12);
        b.setText(label);
        b.setOnClickListener(v -> { if (!busy || v == cancel || v == close) action.run(); });
        column.addView(b, -1, -2);
        return b;
    }

    private void zoom(float value) {
        scale = Math.max(.8f, Math.min(2f, value));
        detail.setTextSize(12 * scale);
    }

    @Override public boolean dispatchGenericMotionEvent(MotionEvent event) {
        if (com.RobinNotBad.BiliClient.util.RotaryScrollHelper.isRotaryScroll(event)
                && scroll.dispatchGenericMotionEvent(event)) return true;
        return super.dispatchGenericMotionEvent(event);
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) multi = false;
        pinch.onTouchEvent(event);
        if (!multi && event.getPointerCount() > 1) {
            multi = true;
            MotionEvent end = MotionEvent.obtain(event);
            end.setAction(MotionEvent.ACTION_CANCEL);
            super.dispatchTouchEvent(end);
            end.recycle();
        }
        return multi || super.dispatchTouchEvent(event);
    }

    private boolean live() {
        return isShowing() && getWindow().getDecorView().hasWindowFocus()
                && !host.isFinishing() && !host.isDestroyed();
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (!focused) { stop(""); return; }
        detail.postOnAnimation(() -> {
            if (!live()) return;
            if (automatic && !HiwearChecks.local(host).getBoolean("enabled", false)) { dismiss(); return; }
            if (detail.getGlobalVisibleRect(new android.graphics.Rect())) HiwearChecks.mark(item);
        });
    }

    @Override protected void onStop() {
        stop("");
        super.onStop();
    }

    private void original() {
        Uri url = Uri.parse("https://bbs.hiwear.net/posts/"+item.postId+"/");
        try { host.startActivity(new Intent(Intent.ACTION_VIEW, url).addCategory(Intent.CATEGORY_BROWSABLE)); }
        catch (RuntimeException unavailable) { status.setText("无法打开浏览器\n"+url); }
    }

    private void stop(String message) {
        generation++;
        if (foreground != null) foreground.detach();
        foreground = null;
        state = null;
        finishAction(message);
    }

    private void finishAction(String message) {
        busy = false;
        cancel.setVisibility(View.GONE);
        reaction.setText(state == null ? "查询我的点赞状态 · "+item.likeCount :
                (state.liked ? "取消点赞 · " : "点赞 · ")+state.count);
        status.setText(message);
        if (!message.isEmpty()) status.post(() -> {
            if (live()) scroll.scrollTo(0,status.getTop() + scroll.getPaddingTop() - scroll.getHeight()/3);
        });
    }

    // No account store is opened by merely reading or prompting.
    private void start(String message, Runnable action) {
        if (busy || !live()) return;
        busy = true;
        status.setText(message);
        cancel.setVisibility(View.VISIBLE);
        cancel.post(() -> {
            if (busy) scroll.scrollTo(0,cancel.getTop() + cancel.getHeight()/2
                    + scroll.getPaddingTop() - scroll.getHeight()/2);
        });
        long token = ++generation;
        CenterThreadPool.run(() -> {
            HiwearForeground opened = null;
            try { opened = HiwearPrivateStore.foreground(host.getApplicationContext()); }
            catch (RuntimeException ignored) {}
            HiwearForeground ready = opened;
            CenterThreadPool.runOnUiThread(() -> {
                if (token != generation || !live()) return;
                if (ready == null) { stop("本机状态不可用"); return; }
                foreground = ready;
                action.run();
            });
        });
    }

    private void react() {
        boolean query = state == null;
        start(query ? "正在查询…" : "正在提交…", () ->
                foreground.react(item,state,(result,error) -> {
                    if (!live()) return;
                    state = result;
                    if (result != null) item.likeCount = result.count;
                    finishAction(result == null ? error : query ? "已查询，请确认操作" :
                            result.liked ? "点赞成功" : "已取消点赞");
                }));
    }

    private void save(String url) {
        start("正在保存…", () -> {
            long started = SystemClock.elapsedRealtime();
            foreground.savePublic(url,(bytes,total) -> {
                if (live()) status.setText(HiwearAccountActivity.progressText(started,bytes,total));
            },(ok,msg,providers,file) -> {
                if (live()) finishAction(ok ? msg+"，请到已保存附件查看" : msg);
            });
        });
    }
}
