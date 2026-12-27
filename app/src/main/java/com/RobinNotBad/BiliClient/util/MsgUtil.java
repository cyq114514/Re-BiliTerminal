package com.RobinNotBad.BiliClient.util;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.database.SQLException;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.ContextCompat;
import androidx.core.view.ViewCompat;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.DialogActivity;
import com.RobinNotBad.BiliClient.activity.ShowTextActivity;
import com.RobinNotBad.BiliClient.event.SnackEvent;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
import com.RobinNotBad.BiliClient.ui.theme.UiAlpha;
import com.google.android.material.snackbar.Snackbar;
import com.google.android.material.snackbar.SnackbarContentLayout;

import org.greenrobot.eventbus.EventBus;
import org.json.JSONException;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.io.Writer;

public class MsgUtil {
    private static Toast toast;

    public static void showMsg(String str) {
        Logu.i(str);
        if (SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.SNACKBAR_ENABLE, true)) {
            CenterThreadPool.runOnUiThread(() -> EventBus.getDefault().postSticky(new SnackEvent(str)));
        } else {
            toast(str);
        }
    }

    public static void showMsgLong(String str) {
        Logu.i("long", str);
        showMsgLongWithoutLogging(str);
    }

    /** Server-provided descriptions must not be copied to the application log. */
    public static void showMsgLongWithoutLogging(String str) {
        if (SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.SNACKBAR_ENABLE, true)) {
            CenterThreadPool.runOnUiThread(() -> EventBus.getDefault().postSticky(new SnackEvent(str, Snackbar.LENGTH_LONG)));
        } else {
            toastLong(str);
        }
    }

    public static void toast(String str) {
        CenterThreadPool.runOnUiThread(() -> toastInternal(str, BiliTerminal.context));
    }

    public static void toastLong(String str) {
        CenterThreadPool.runOnUiThread(() -> toastLongInternal(str, BiliTerminal.context));
    }

    private static void toastInternal(String str, Context context) {
        if (toast != null) toast.cancel();
        toast = Toast.makeText(context, str, Toast.LENGTH_SHORT);
        toast.show();
    }

    private static void toastLongInternal(String str, Context context) {
        if (toast != null) toast.cancel();
        toast = Toast.makeText(context, str, Toast.LENGTH_LONG);
        toast.show();
    }

    public static void processSnackEvent(SnackEvent snackEvent, View view) {
        processSnackEvent(snackEvent, view, 0);
    }

    /**
     * @param bottomInsetPx 提示条抬高的底部余量 px。圆屏列表页把容器底部安全余量移进了
     *                      列表（贴弧滚动），Snackbar 挂在内容容器上会重新落进弧区下巴，
     *                      由调用方（BaseActivity）传回该余量把提示条抬回圆内；其余场景传 0。
     */
    public static void processSnackEvent(SnackEvent snackEvent, View view, int bottomInsetPx) {
        long currentTime = System.currentTimeMillis();

        int duration;
        if (snackEvent.getDuration() > 0) duration = snackEvent.getDuration();
        else if (snackEvent.getDuration() == Snackbar.LENGTH_SHORT) duration = 1950;
        else if (snackEvent.getDuration() == Snackbar.LENGTH_INDEFINITE)
            duration = Integer.MAX_VALUE;
        else duration = 2750;

        long endTime = snackEvent.getStartTime() + duration;
        if (currentTime >= endTime) {
            EventBus.getDefault().removeStickyEvent(snackEvent);
        } else {
            createSnack(view, snackEvent.getMessage(), (int) (endTime - currentTime), null, bottomInsetPx)
                    .show();
        }

    }

    public static void snackText(View view, CharSequence text) {
        createSnack(view, text).show();
    }

    public static void snackTextLong(View view, CharSequence text) {
        createSnack(view, text, Snackbar.LENGTH_LONG).show();
    }

    public static Snackbar createSnack(View view, CharSequence text) {
        return createSnack(view, text, Snackbar.LENGTH_SHORT);
    }

    public static Snackbar createSnack(View view, CharSequence text, int duration) {
        return createSnack(view, text, duration, null, 0);
    }

    @SuppressLint({"ClickableViewAccessibility", "RestrictedApi"})
    public static Snackbar createSnack(View view, CharSequence text, int duration, Action action) {
        return createSnack(view, text, duration, action, 0);
    }

    @SuppressLint({"ClickableViewAccessibility", "RestrictedApi"})
    public static Snackbar createSnack(View view, CharSequence text, int duration, Action action, int bottomInsetPx) {
        Snackbar snackbar;
        snackbar = Snackbar.make(view, text, duration);
        snackbar.setTextColor(ThemeManager.getOnSurface());
        snackbar.setActionTextColor(ThemeManager.getOnSurfaceVariant());
        View snackBarView = snackbar.getView();
        snackBarView.setOnTouchListener((v, event) -> false);

        // 2026-11-28 全项目视觉审计 P1-4：
        // 旧提示条是 52% 灰、全宽、直角的 Material 默认块，和玻璃卡片语言完全两张皮。
        // 这里改成 dialog_bg 底 + 10dp 圆角 + 0.5dp 发丝描边 + 左右 12dp 外边距的浮条；
        // 圆屏的 bottomInsetPx 抬升逻辑保留（它负责把提示条抬出下巴），只在其上再加 8dp 呼吸位。
        //
        // 2026-11-29：底色/描边必须在这里自己折算全局透明度。UiAlpha 的树遍历只认
        // 资源背景的 ConstantState，而这条背景是代码 new 的 GradientDrawable，永远匹配不到——
        // 表现为点赞/三连/删除/发送等操作后的提示条不跟「面板透明度」设置。
        int alphaPercent = UiAlpha.percent();
        GradientDrawable snackBg = new GradientDrawable();
        snackBg.setShape(GradientDrawable.RECTANGLE);
        snackBg.setColor(UiAlpha.fade(
                ContextCompat.getColor(view.getContext(), R.color.dialog_bg), alphaPercent));
        snackBg.setCornerRadius(ToolsUtil.dp2px(10));
        snackBg.setStroke(Math.max(1, ToolsUtil.dp2px(0.5f)),
                UiAlpha.fade(ThemeManager.getOutlineVariant(), alphaPercent));
        // 先清掉 Material 默认的 backgroundTint，否则它会盖在新底色上
        ViewCompat.setBackgroundTintList(snackBarView, null);
        snackBarView.setBackground(snackBg);

        ViewGroup.LayoutParams rawLp = snackBarView.getLayoutParams();
        if (rawLp instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) rawLp;
            int side = ToolsUtil.dp2px(12);
            lp.leftMargin = side;
            lp.rightMargin = side;
            lp.bottomMargin = bottomInsetPx + ToolsUtil.dp2px(8);
            snackBarView.setLayoutParams(lp);
        }

        SnackbarContentLayout contentLayout = ((SnackbarContentLayout) ((FrameLayout) snackBarView).getChildAt(0));

        if (action != null) snackbar.setAction(action.getText(), action.getOnClickListener());
        else if (duration == Snackbar.LENGTH_INDEFINITE || duration >= 5000) {
            snackbar.setAction("x", (view1 -> snackbar.dismiss()));
            Button actionView = contentLayout.getActionView();
            //actionView.setTextSize(ToolsUtil.sp2px(13));
            actionView.setMinWidth(ToolsUtil.dp2px(30));
            actionView.setMinimumWidth(ToolsUtil.dp2px(30));
            actionView.setMaxWidth(ToolsUtil.dp2px(48));
            actionView.setPadding(0, 0, ToolsUtil.dp2px(4), 0);
        }

        TextView msgView = contentLayout.getMessageView();
        msgView.setMaxLines(8);
        msgView.setTextSize(13);
        msgView.setPadding(0, 0, ToolsUtil.dp2px(4), 0);

        return snackbar;
    }

    public static void err(Throwable e) {
        err(null, e);
    }

    public static void err(String desc, Throwable e) {
        Context context = BiliTerminal.context;
        if (desc != null) Log.e("debug-error", desc);
        e.printStackTrace();

        StringBuilder output = new StringBuilder(TextUtils.isEmpty(desc) ? "" : desc + "\n");

        String e_str = e.toString();

        if (e instanceof IOException) {
            showMsg(context.getString(R.string.err_network));
            return;
        } else if (e instanceof JSONException) {
            output.append(context.getString(R.string.err_json));

            if (SharedPreferencesUtil.getBoolean("dev_jsonerr_detailed", false)) {
                Writer writer = new StringWriter();
                PrintWriter printWriter = new PrintWriter(writer);
                e.printStackTrace(printWriter);
                showText(output.toString(), writer.toString());
                return;
            } else if (SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0) == 0) {
                output.append(context.getString(R.string.err_login_first));
            } else if (e_str.contains("-352") || e_str.contains("22015") || e_str.contains("65056"))
                output.append(context.getString(R.string.err_rejected));
            else {
                output.append(e_str.replace("org.json.JSONException:", ""));
            }
        } else if (e instanceof IndexOutOfBoundsException) {
            if (SharedPreferencesUtil.getBoolean("dev_recyclererr_detailed", false)) {
                Writer writer = new StringWriter();
                PrintWriter printWriter = new PrintWriter(writer);
                e.printStackTrace(printWriter);
                showText(desc + "Adapter错误", writer.toString());
                return;
            } else {
                output.append("遇到Adapter错误：\n无需上报，除非你在某个界面经常遇到");
            }
        } else if (e instanceof SQLException) output.append(context.getString(R.string.err_sql));
        else {
            output.append("错误：");
            output.append(e_str);
        }

        showMsgLong(output.toString());
    }

    /**
     * 接口错误提示：「显示详细接口错误」打开时把完整信息放进可滚动、可复制的详情页，
     * 否则只弹一句短提示（默认行为不变）。
     */
    public static void apiErrorDetail(String shortMsg, String detail) {
        if (SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.API_ERROR_DETAIL, false)
                && detail != null && !detail.isEmpty()) {
            showText("接口错误详情", detail);
        } else {
            showMsgLong(shortMsg);
        }
    }

    public static void showText(String title, String text) {
        Context context = BiliTerminal.context;
        Intent testIntent = new Intent()
                .setClass(context, ShowTextActivity.class)
                .putExtra("title", title)
                .putExtra("content", text)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(testIntent);
    }

    /** 公告详情页：正文下方列出点赞、查看原文与附件下载按钮。 */
    public static void showText(com.RobinNotBad.BiliClient.model.HiwearAnnouncement announcement) {
        showText(announcement, null, -1);
    }

    /** 公告详情页（带可左右翻阅的公告列表与当前下标）。 */
    public static void showText(com.RobinNotBad.BiliClient.model.HiwearAnnouncement announcement,
                                java.util.ArrayList<com.RobinNotBad.BiliClient.model.HiwearAnnouncement> list,
                                int index) {
        if (announcement == null) return;
        Context context = BiliTerminal.context;
        Intent intent = new Intent()
                .setClass(context, ShowTextActivity.class)
                .putExtra("title", announcement.displayTitle())
                .putExtra("content", announcement.toDetailText())
                .putExtra("hiwear_announcement", announcement)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (list != null && !list.isEmpty()) {
            intent.putExtra("hiwear_announcement_list", list);
            intent.putExtra("hiwear_announcement_index", Math.max(0, Math.min(index, list.size() - 1)));
        }
        context.startActivity(intent);
    }

    public static void showDialog(String title, String content) {
        Context context = BiliTerminal.context;
        Intent intent = new Intent(context, DialogActivity.class);
        intent.putExtra("title", title);
        intent.putExtra("content", content);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
    }

    /** 公告弹窗：正文下方展示点赞、查看原文与附件下载按钮。 */
    public static void showDialog(com.RobinNotBad.BiliClient.model.HiwearAnnouncement announcement) {
        if (announcement == null) return;
        Context context = BiliTerminal.context;
        Intent intent = new Intent(context, DialogActivity.class);
        intent.putExtra("title", announcement.displayTitle());
        intent.putExtra("content", announcement.toDetailText());
        intent.putExtra("hiwear_announcement", announcement);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
    }

    public static void showDialog(String title, String content, int wait_time) {
        Context context = BiliTerminal.context;
        Intent intent = new Intent(context, DialogActivity.class);
        intent.putExtra("title", title);
        intent.putExtra("content", content);
        intent.putExtra("wait_time", wait_time);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
    }

    /**
     * 与 {@link #showDialog(String, String, int)} 相同，但把「已展示」标记交给弹窗 Activity 在真正可见时写入。
     * 首屏在延迟回调里已销毁时不会启动弹窗，自然也不会写标记，下次启动仍会提示。
     */
    public static void showDialog(String title, String content, int wait_time, String markShownKey) {
        Context context = BiliTerminal.context;
        Intent intent = new Intent(context, DialogActivity.class);
        intent.putExtra("title", title);
        intent.putExtra("content", content);
        intent.putExtra("wait_time", wait_time);
        if (markShownKey != null && !markShownKey.isEmpty()) {
            intent.putExtra("mark_shown_key", markShownKey);
        }
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
    }

    /**
     * 带「为什么会这样」可点击解释的提示弹窗：正文末尾给一个链接，点击后切换为原因说明。
     * whyContent 为空时退化为普通 showDialog。
     */
    public static void showDialogWithWhy(Context context, String title, String content, String whyContent) {
        Intent intent = new Intent(context, DialogActivity.class);
        intent.putExtra("title", title);
        intent.putExtra("content", content);
        if (whyContent != null && !whyContent.isEmpty()) {
            intent.putExtra("why_content", whyContent);
        }
        context.startActivity(intent);
    }

    public static class Action {
        private String text;
        private View.OnClickListener onClickListener;

        public Action(String text, View.OnClickListener onClickListener) {
            this.text = text;
            this.onClickListener = onClickListener;
        }

        public String getText() {
            return text;
        }

        public void setText(String text) {
            this.text = text;
        }

        public View.OnClickListener getOnClickListener() {
            return onClickListener;
        }

        public void setOnClickListener(View.OnClickListener onClickListener) {
            this.onClickListener = onClickListener;
        }
    }

}
