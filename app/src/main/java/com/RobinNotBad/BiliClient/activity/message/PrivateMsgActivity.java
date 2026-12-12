package com.RobinNotBad.BiliClient.activity.message;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.EmoteActivity;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.adapter.message.PrivateMsgAdapter;
import com.RobinNotBad.BiliClient.api.ImageApi;
import com.RobinNotBad.BiliClient.api.PrivateMsgApi;
import com.RobinNotBad.BiliClient.model.PrivateMessage;
import com.RobinNotBad.BiliClient.ui.widget.BowSendButton;
import com.RobinNotBad.BiliClient.ui.widget.MarqueeTextView;
import com.RobinNotBad.BiliClient.ui.widget.ScrollRefreshHelper;
import com.RobinNotBad.BiliClient.ui.widget.recycler.CustomLinearManager;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.SendGuard;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.PickImageUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.StringUtil;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Timer;
import java.util.TimerTask;

public class PrivateMsgActivity extends BaseActivity {
    JSONObject allMsg = new JSONObject();
    List<PrivateMessage> list = Collections.synchronizedList(new ArrayList<>());
    JSONArray emoteArray = new JSONArray();
    RecyclerView msgView;
    /** 嵌入列表顶部、随滚动的刷新按钮；点击等价于一次 refresh() */
    View scrollRefreshChip;
    boolean scrollRefreshChipAttached = false;
    /** 首屏加载指示：数据回来前 msg_view 是空的，用户看到的是"顿一下但没有加载中" */
    View msgLoading;
    EditText contentEt;
    //hint 跑马灯覆盖层（2026-11-14 反馈）：未输入且未聚焦时展示长文案滚动
    MarqueeTextView hintMarquee;
    /** 发送键：qookie 主题下是弓形 BowSendButton，经典主题下是普通 ImageButton */
    View sendBtn;
    BowSendButton bowBtn;
    /** 仅 qookie 主题（PLAYER_QOOKIE_GLOBAL_ENABLE）启用图纸弓形状态机；经典主题保持 1.4.9 原行为。
     *  与播放器 qookie 主题开关统一：关掉 qookie 主题后私信页也回到 1.4.9 原版样式。 */
    boolean qookieStyle = true;

    /** 给可能存在的功能按钮绑定点击（新版/旧版布局二选一，另一套容器为 GONE） */
    private void bindAuxClick(int id, View.OnClickListener listener) {
        View v = findViewById(id);
        if (v != null) v.setOnClickListener(listener);
    }

    View layout_input;
    PrivateMsgAdapter adapter;
    long uid;
    boolean isLoadingMore = false;
    Timer refreshTimer;
    /** 滚动停稳后延迟恢复输入区/发送键的定时器 */
    Timer animTimer;
    //经典主题输入区动画可见态；qookie 主题弓形发送键动画可见态
    boolean inputAnimVisible = true;
    boolean sendBtnAnimVisible = true;
    //发私信键的滚动隐藏阈值：连续滚动累计超过该距离（按屏幕密度换算 px）才隐藏，
    //避免表冠/触摸的轻微滚动就触发（太灵敏）。停滚恢复时清零累积。
    /** 阈值默认值（dp），实际值由 qookie 私信设置提供，缺省回退到此值。 */
    private static final int SCROLL_HIDE_THRESHOLD_DP_DEFAULT =
            com.RobinNotBad.BiliClient.activity.settings.SettingQookiePrivateMsgActivity.HIDE_THRESHOLD_DEFAULT;
    private float scrollHideAccumPx = 0f;
    private int scrollHideThresholdPx = -1; // -1 表示尚未按密度计算
    //refreshTimer 在后台线程创建，onDestroy 可能早于它：靠该标志闭合"销毁后 Timer 才被创建"的竞态
    volatile boolean destroyed;
    //图片上传+发送进行中禁止再次触发，防止连点重复发图
    volatile boolean sendingImage;
    /** 文本消息正在发送：从点发送到服务端回包之前不再接受第二条（1.4.5） */
    volatile boolean sendingText;
    /**
     * 同一时刻只允许一次 refresh 在飞（用户反馈 2026-11-07：发一条消息连弹好几条）。
     *
     * <p>refresh 有三个入口：15 秒定时器、发送成功回调、回到页面，可能并发。两个线程若在
     * 去重之前都读到同一个 lastSeqno，就会拿到同一批"边界之后的消息"，各自追加一遍。
     * 主线程按 msgSeqno 去重能挡住重复项，但多打一次请求、多一次 notify 更容易出重影，
     * 所以入口处先做 CAS 互斥。
     */
    private final java.util.concurrent.atomic.AtomicBoolean refreshInFlight =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    //相册选图；回调在主线程，IO 与网络在 sendPic 里转后台线程
    private final ActivityResultLauncher<String> pickImageLauncher =
            registerForActivityResult(new ActivityResultContracts.GetContent(), uri -> {
                //选图后不直接上传：先让用户确认，避免手滑把图片发出去
                if (uri != null) confirmSendPic(uri);
            });

    //表情面板：选中表情码（如 [dog]）追加进输入框，随文本一起发送；
    //拉取会话时服务端下发 e_infos，收发双方都渲染成表情图（PrivateMsgAdapter 已支持）
    private final ActivityResultLauncher<Intent> emoteLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                Intent data = result.getData();
                if (result.getResultCode() == RESULT_OK && data != null && data.hasExtra("text")) {
                    contentEt.append(data.getStringExtra("text"));
                }
            });

    /**
     * 私信·发送页状态机（README §6）：
     * 收起态——只显示底部弓形「发私信」键；
     * 展开态——上方输入区展开、弓形键变右向箭头「发送」；
     * 点击空白或滚动 → 收起，但绝不清空已输入内容。
     */
    boolean inputExpanded = false;
    /** 有新消息未读：收起态弓形键显示「新消息」并闪烁；仅收起态点击响应回底部 */
    boolean hasNewMessage = false;
    Timer newMsgBlinkTimer;

    /** 展开输入区：显示输入区、弓形键切到「发送」箭头态。 */
    void expandInput() {
        if (inputExpanded) return;
        inputExpanded = true;
        //有新消息时进入输入态：不再闪烁（展开态弓形键显示发送箭头）
        stopBlink();
        if (layout_input != null) layout_input.setVisibility(View.VISIBLE);
        if (bowBtn != null) bowBtn.setExpanded(true);
    }

    /** 收起输入区：隐藏输入区、弓形键回到「发私信」。不清空 EditText 内容。 */
    void collapseInput() {
        if (!inputExpanded) return;
        inputExpanded = false;
        if (layout_input != null) layout_input.setVisibility(View.GONE);
        if (bowBtn != null) {
            bowBtn.setExpanded(false);
            bowBtn.setLabel(hasNewMessage ? "新消息" : "发私信");
        }
    }

    /** 有新消息且处于收起态：弓形键显示「新消息」并闪烁。输入态不响应。 */
    void showNewMessage() {
        hasNewMessage = true;
        if (inputExpanded) return; //正在输入不打断
        if (bowBtn != null) {
            bowBtn.setLabel("新消息");
            startBlink();
        }
    }

    void clearNewMessage() {
        hasNewMessage = false;
        stopNewBlink();
        if (bowBtn != null) bowBtn.setLabel("发私信");
    }

    private void startBlink() {
        stopNewBlink();
        if (bowBtn == null || destroyed) return;
        final boolean[] on = {false};
        newMsgBlinkTimer = new Timer();
        newMsgBlinkTimer.schedule(new TimerTask() {
            @Override
            public void run() {
                runOnUiThread(() -> {
                    if (bowBtn == null || destroyed) return;
                    on[0] = !on[0];
                    bowBtn.setAlpha(on[0] ? 1f : 0.35f);
                });
            }
        }, 0, 500);
    }

    private void stopBlink() {
        if (newMsgBlinkTimer != null) { newMsgBlinkTimer.cancel(); newMsgBlinkTimer = null; }
        if (bowBtn != null) bowBtn.setAlpha(1f);
    }

    private void stopNewBlink() {
        stopBlink();
    }

    /** 返回聊天底部并清除新消息提示。 */
    private void scrollToBottomAndClear() {
        if (msgView != null && adapter != null && !list.isEmpty()) {
            msgView.scrollToPosition(list.size() - 1);
        }
        clearNewMessage();
    }

    //1在上面0在下面；show=true 显示、false 隐藏；up=true 向上滑入/向下滑出
    private android.view.animation.TranslateAnimation getViewAnimation(
            View view, boolean show, boolean up) {
        int height = view.getMeasuredHeight() + 2;
        android.view.animation.TranslateAnimation anim = new android.view.animation.TranslateAnimation(
                0, 0,
                (show ? (up ? height : -height) : 0),
                (show ? 0 : (up ? -height : height)));
        anim.setDuration(200);
        anim.setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator());
        anim.setFillAfter(true);
        anim.setAnimationListener(new android.view.animation.Animation.AnimationListener() {
            @Override
            public void onAnimationStart(android.view.animation.Animation a) {
                if (show) view.setVisibility(View.VISIBLE);
            }
            @Override
            public void onAnimationEnd(android.view.animation.Animation a) {
                if (!show) view.setVisibility(View.GONE);
            }
            @Override
            public void onAnimationRepeat(android.view.animation.Animation a) { }
        });
        return anim;
    }

    /**
     * qookie 主题弓形发送键的淡出/淡入（README：滚动时发私信键隐藏、停滚后重新显示）。
     * 用透明度而非位移：按钮在原位淡出消失，不会“弹到上面去”。
     */
    private android.view.animation.AlphaAnimation fadeSendBtn(final boolean show) {
        android.view.animation.AlphaAnimation anim =
                new android.view.animation.AlphaAnimation(show ? 0f : 1f, show ? 1f : 0f);
        anim.setDuration(160);
        anim.setFillAfter(true);
        anim.setAnimationListener(new android.view.animation.Animation.AnimationListener() {
            @Override public void onAnimationStart(android.view.animation.Animation a) {
                if (show) sendBtn.setVisibility(View.VISIBLE);
            }
            @Override public void onAnimationEnd(android.view.animation.Animation a) {
                if (!show) sendBtn.setVisibility(View.GONE);
            }
            @Override public void onAnimationRepeat(android.view.animation.Animation a) { }
        });
        return anim;
    }

    /** 滚动中：qookie 主题隐藏弓形发送键（含展开的输入区一起收起），经典主题隐藏输入区。 */
    private void onUserScrolling() {
        if (qookieStyle) {
            //收起全部展开内容（不影响已输入文本）
            collapseInput();
            //发私信弓形键随滚动淡出隐藏（原位消失，不上弹）
            if (sendBtnAnimVisible && sendBtn != null) {
                sendBtnAnimVisible = false;
                sendBtn.clearAnimation();
                sendBtn.startAnimation(fadeSendBtn(false));
            }
        } else {
            if (inputAnimVisible && layout_input != null) {
                inputAnimVisible = false;
                layout_input.startAnimation(getViewAnimation(layout_input, false, false));
            }
        }
        //停滚后恢复：先撤掉旧定时器，避免堆积
        if (animTimer != null) { animTimer.cancel(); animTimer = null; }
    }

    /** 停滚：250ms 后重新显示弓形键/输入区（qookie/经典各自的目标）。 */
    private void scheduleRestoreOnIdle() {
        if (animTimer != null) { animTimer.cancel(); animTimer = null; }
        animTimer = new Timer();
        animTimer.schedule(new TimerTask() {
            @Override
            public void run() {
                runOnUiThread(() -> {
                    if (destroyed) return;
                    //停稳后清零滚动累积，下一轮须重新累计到阈值才隐藏
                    scrollHideAccumPx = 0f;
                    if (qookieStyle) {
                        if (!sendBtnAnimVisible && sendBtn != null) {
                            sendBtnAnimVisible = true;
                            sendBtn.clearAnimation();
                            sendBtn.startAnimation(fadeSendBtn(true));
                        }
                    } else {
                        if (!inputAnimVisible && layout_input != null) {
                            inputAnimVisible = true;
                            layout_input.startAnimation(getViewAnimation(layout_input, true, false));
                        }
                    }
                });
            }
        }, 250);
    }

    /** 未输入且未聚焦 → 显示跑马灯覆盖层；聚焦（用户要输入）或有文本 → 隐藏 */
    private void updateHintMarquee() {
        if (hintMarquee == null || contentEt == null) return;
        boolean show = contentEt.getText().length() == 0 && !contentEt.hasFocus();
        hintMarquee.setVisibility(show ? View.VISIBLE : View.GONE);
        //覆盖层底是半透明的（#a0242424，与输入框一致以透出背景），下层 EditText 的原 hint
        //会透出来跟滚动文案叠成重影——覆盖层显示期间把下层 hint 置空，隐藏时恢复
        if (show) contentEt.setHint("");
        else contentEt.setHint(R.string.hint_private_message);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        //仅 qookie 主题（播放器 qookie 主题开关 PLAYER_QOOKIE_GLOBAL_ENABLE）用图纸弓形私信页；
        //关闭 qookie 主题后私信页回到 1.4.9 原版布局，与播放器回原版保持同一口径。
        qookieStyle = SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE, false);
        setContentView(qookieStyle ? R.layout.activity_private_msg : R.layout.activity_private_msg_classic);

        msgView = findViewById(R.id.msg_view);
        msgLoading = findViewById(R.id.msg_loading);
        contentEt = findViewById(R.id.msg_input_et);
        //hint 跑马灯覆盖层（2026-11-14 反馈）：TextView 的 marquee 不作用于 hint，
        //未输入且未聚焦时用覆盖层展示长文案滚动；applyTo 会设 focusable(true)，
        //这里关掉并保持 clickable=false，触摸穿透到下层 EditText 处理聚焦与光标
        hintMarquee = findViewById(R.id.hint_marquee);
        hintMarquee.setFocusable(false);
        hintMarquee.setClickable(false);
        contentEt.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                updateHintMarquee();
            }
        });
        contentEt.setOnFocusChangeListener((v, hasFocus) -> updateHintMarquee());
        updateHintMarquee();
        sendBtn = findViewById(R.id.send_btn);
        //展开/收起的目标容器（含更多面板 + 输入行）
        layout_input = findViewById(R.id.layout_input_box);

        if (qookieStyle) {
            //图纸几何：viewBox 440 中大圆即屏幕（直径 350），弓形发送键控制点跨度 212.2，
            //故整块输入停靠区宽度 = 屏宽 × 212.2/350 ≈ 60.6%，水平居中——
            //这样弓形键与各按钮相对屏幕的大小与图纸逐点一致（不再占满整宽）。
            View dock = findViewById(R.id.input_dock);
            if (dock != null) {
                int screenW = getResources().getDisplayMetrics().widthPixels;
                int dockW = Math.round(screenW * (BowSendButton.CTRL_HALF * 2f / 350f));
                android.widget.FrameLayout.LayoutParams lp =
                        (android.widget.FrameLayout.LayoutParams) dock.getLayoutParams();
                lp.width = dockW;
                lp.gravity = android.view.Gravity.BOTTOM | android.view.Gravity.CENTER_HORIZONTAL;
                dock.setLayoutParams(lp);
            }
            //qookie 主题：图纸弓形状态机（gen_dm_keyboard 同心圆弧弓形，底色主题色自绘）
            bowBtn = (BowSendButton) sendBtn;
            //初始为收起态：仅显示「发私信」，输入区整块 GONE。
            bowBtn.setExpanded(false);
            bowBtn.setLabel(hasNewMessage ? "新消息" : "发私信");
            //README §6：点「发私信」→展开输入区、键变「发送」；展开态点键→发送；
            //收起态若有新消息→回底部。长按「发私信」→回底部。
            sendBtn.setOnClickListener(view -> {
                if (!inputExpanded) {
                    if (hasNewMessage) scrollToBottomAndClear();
                    else expandInput();
                } else {
                    performSendText();
                }
            });
            sendBtn.setOnLongClickListener(view -> {
                //qookie 私信设置：长按发私信回到底部（README ⑥），默认开
                boolean longPressBottom = SharedPreferencesUtil.getBoolean(
                        SharedPreferencesUtil.QOOKIE_PM_LONG_PRESS_BOTTOM, true);
                if (longPressBottom && !inputExpanded) {
                    scrollToBottomAndClear();
                    MsgUtil.showMsg("已回到最新消息");
                    return true;
                }
                return false;
            });
        } else {
            //经典主题：保持 1.4.9 原行为——输入区常显，发送键直接发送文本。
            //发送底色跟随主题强调色（background_privatemsg_send 是 ShapeDrawable，ThemeApplier 不处理）
            if (sendBtn.getBackground() instanceof android.graphics.drawable.GradientDrawable) {
                android.graphics.drawable.GradientDrawable sendBg =
                        (android.graphics.drawable.GradientDrawable) sendBtn.getBackground().mutate();
                sendBg.setColor(com.RobinNotBad.BiliClient.ui.theme.ThemeManager.getPrimary());
                sendBtn.setBackground(sendBg);
            }
            sendBtn.setOnClickListener(view -> performSendText());
        }

        //输入功能面板：新版（表情/图片/换行同一行，无收起按钮）为默认；
        //设置「旧版私信输入布局」开启后恢复 2×2 带收起按钮。两套互斥，点 ➕ 都能展开/收起。
        View layoutExtra = findViewById(R.id.layout_extra);
        boolean legacy = SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.PRIVATE_MSG_LEGACY_LAYOUT, false);
        View extraNew = findViewById(R.id.layout_extra_new);
        View extraLegacy = findViewById(R.id.layout_extra_legacy);
        if (extraNew != null) extraNew.setVisibility(legacy ? View.GONE : View.VISIBLE);
        if (extraLegacy != null) extraLegacy.setVisibility(legacy ? View.VISIBLE : View.GONE);
        findViewById(R.id.more_btn).setOnClickListener(v ->
                layoutExtra.setVisibility(layoutExtra.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));
        View collapseBtn = findViewById(R.id.collapse_btn);
        if (collapseBtn != null) collapseBtn.setOnClickListener(v -> layoutExtra.setVisibility(View.GONE));

        //手动换行：复用 StringUtil.insertAtCursor（与写评论/发动态同一口径，
        //有选区时替换选区），不改 Enter 键的默认行为（仍是换行，不是发送）
        View.OnClickListener newlineClick = view -> StringUtil.insertAtCursor(contentEt, "\n");
        //表情面板入口：business=im 拉不到时 EmoteActivity 内部会回落到 reply 面板
        View.OnClickListener emoteClick = view -> {
            Intent emoteIntent = new Intent(this, EmoteActivity.class);
            emoteIntent.putExtra("from", "im");
            emoteLauncher.launch(emoteIntent);
        };
        bindAuxClick(R.id.emote_new_btn, emoteClick);
        bindAuxClick(R.id.emote_btn, emoteClick);
        bindAuxClick(R.id.newline_new_btn, newlineClick);
        bindAuxClick(R.id.newline_btn, newlineClick);

        Intent intent = getIntent();
        uid = intent.getLongExtra("uid", 114514);
        Log.e("", String.valueOf(uid));
        //恢复上次退出时留下的草稿（按 uid 隔离），光标放到末尾
        restoreDraft();

        //拦截风险提示改成可关闭的弹窗（用户反馈 2026-11-07）：点「不再提醒」写偏好，
        //也可以在 设置 → 偏好设置 → 功能 →「私信拦截提示」里重新打开
        if (SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.PRIVATE_MSG_WARN_ENABLE, true)) {
            new com.RobinNotBad.BiliClient.util.AdaptiveDialog.Builder(this)
                    .setTitle("提示")
                    .setMessage("私信有可能被拦截\n尽量不要用终端发私信喵")
                    .setNegativeButton("不再提醒", (d, which) ->
                            SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.PRIVATE_MSG_WARN_ENABLE, false))
                    .setPositiveButton("我知道了", (d, which) -> {
                    })
                    .show();
        }

        CenterThreadPool.run(() -> {
            try {
                //先把会话标记已读，再拉消息：此前放在拉取之后，用户快速返回消息页时
                //服务端还没收到 ack，列表仍显示未读（2026-11-21 反馈）。
                if (SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.PRIVATE_MSG_AUTO_READ_ENABLE, true)) {
                    try {
                        PrivateMsgApi.updateAck(uid, 1, 0);
                    } catch (Exception e) {
                        Log.e("PrivateMsgActivity", "标记已读失败", e);
                    }
                }
                allMsg = PrivateMsgApi.getPrivateMsg(uid, 50, 0, 0);
                if (allMsg == null || allMsg.length() == 0) {
                    runOnUiThread(() -> {
                        //失败也要收转圈，否则整个页面只剩一个永远转的加载盘
                        if (msgLoading != null) msgLoading.setVisibility(View.GONE);
                        MsgUtil.showMsg("无法加载私信，请检查网络或登录状态");
                    });
                    return;
                }
                list = PrivateMsgApi.getPrivateMsgList(allMsg);
                Collections.reverse(list);
                emoteArray = PrivateMsgApi.getEmoteJsonArray(allMsg);
                //talkerUid 传给适配器：长按撤回时作为 gRPC SendMsg 的接收方
                adapter = new PrivateMsgAdapter(list, emoteArray, this, uid);
                
                runOnUiThread(() -> {
                    CustomLinearManager manager = new CustomLinearManager(this);
                    manager.setStackFromEnd(true);
                    msgView.setLayoutManager(manager);
                    msgView.setAdapter(adapter);
                    //嵌入列表顶部、随滚动的刷新按钮；与下拉刷新页统一开关控制
                    if (!scrollRefreshChipAttached) {
                        scrollRefreshChip = findViewById(R.id.scroll_refresh_chip);
                        ScrollRefreshHelper.attach(scrollRefreshChip, msgView, this::refresh);
                        ScrollRefreshHelper.setShown(scrollRefreshChip,
                                SharedPreferencesUtil.getBoolean(
                                        SharedPreferencesUtil.REFRESH_SCROLL_BUTTON_ENABLE, true));
                        scrollRefreshChipAttached = true;
                    }
                    //列表已上屏，同帧收掉首屏转圈：避免"转圈先停、消息后到"的空窗
                    if (msgLoading != null) msgLoading.setVisibility(View.GONE);
                    msgView.addOnScrollListener(new RecyclerView.OnScrollListener() {
                        @Override
                        public void onScrollStateChanged(@NonNull RecyclerView recyclerView, int newState) {
                            super.onScrollStateChanged(recyclerView, newState);
                            if (newState == RecyclerView.SCROLL_STATE_DRAGGING
                                    && !recyclerView.canScrollVertically(-1) && !isLoadingMore) {
                                loadMore();
                                Log.e("", "滑动到顶部，开始刷新");
                            }
                            //停滚后重新显示发私信键/输入区（用户要求：滚动时隐藏、停止时重现）
                            if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                                scheduleRestoreOnIdle();
                            }
                            //图纸状态机：滚到底部看到最新消息时，若有未读新消息则清除提示
                            if (newState == RecyclerView.SCROLL_STATE_IDLE
                                    && !recyclerView.canScrollVertically(1) && hasNewMessage) {
                                clearNewMessage();
                            }
                        }

                        @Override
                        public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                            super.onScrolled(recyclerView, dx, dy);
                            //README §6：滚动时收起全部展开内容（不影响已输入内容），
                            //发私信弓形键/输入区随滚动隐藏。累计滚动距离达到阈值才触发隐藏，
                            //避免表冠/触摸轻微滚动过于灵敏；停滚后阈值累积清零。
                            if (dy != 0) {
                                if (scrollHideThresholdPx < 0) {
                                    int thresholdDp = SharedPreferencesUtil.getInt(
                                            SharedPreferencesUtil.QOOKIE_PM_HIDE_THRESHOLD_DP,
                                            SCROLL_HIDE_THRESHOLD_DP_DEFAULT);
                                    if (thresholdDp < 1) thresholdDp = SCROLL_HIDE_THRESHOLD_DP_DEFAULT;
                                    scrollHideThresholdPx = Math.round(thresholdDp
                                            * getResources().getDisplayMetrics().density);
                                }
                                scrollHideAccumPx += Math.abs(dy);
                                if (scrollHideAccumPx >= scrollHideThresholdPx) {
                                    onUserScrolling();
                                    scrollHideAccumPx = 0f;
                                }
                                //表冠滚动只产生 onScrolled、不一定走 SCROLL_STATE_IDLE，
                                //因此每次滚动都调度 debounce 恢复，停滚 250ms 即重现。
                                scheduleRestoreOnIdle();
                            }
                        }
                    });

                    //README §6：点击空白处收起展开区（不影响已输入内容）。
                    //挂在 RecyclerView 的触摸上：按下若处于展开态则收起，不拦截事件继续滚动。
                    msgView.addOnItemTouchListener(new RecyclerView.SimpleOnItemTouchListener() {
                        @Override
                        public boolean onInterceptTouchEvent(@NonNull RecyclerView rv, @NonNull MotionEvent e) {
                            if (qookieStyle && e.getAction() == MotionEvent.ACTION_DOWN && inputExpanded)
                                collapseInput();
                            return false;
                        }
                    });

                    Timer newRefreshTimer = new Timer();
                    refreshTimer = newRefreshTimer;
                    //赋值后复核销毁位：页面在后台加载完成前被关掉时，onDestroy 只 cancel 到 null，
                    //不在这里自取消就会留下一个 15s 周期、强持有 Activity 的孤儿 Timer 线程
                    if (destroyed) {
                        newRefreshTimer.cancel();
                        refreshTimer = null;
                        return;
                    }
                    newRefreshTimer.schedule(new TimerTask() {
                        @Override
                        public void run() {
                            refresh();
                        }
                    }, 15000, 15000);
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (msgLoading != null) msgLoading.setVisibility(View.GONE);
                    MsgUtil.err(e);
                });
            }
        });

        View.OnClickListener picClick = view -> {
            if (sendingImage) MsgUtil.showMsg("正在发送图片，稍等喵~");
            //没有系统文件选择器的手表/精简 ROM 上 GetContent 会直接抛，统一走安全入口
            else PickImageUtil.launchSafe(pickImageLauncher);
        };
        bindAuxClick(R.id.pic_new_btn, picClick);
        bindAuxClick(R.id.pic_btn, picClick);
    }

    /** 展开态点击弓形「发送」键：执行文本发送（从原 sendBtn 点击逻辑抽出）。 */
    private void performSendText() {
        //文本发送此前无防抖，连点重复发两条（图片路径有 sendingImage 守卫，文本没有）（E-02）。
        //现在统一走 SendGuard：3 秒内同一会话只放行一次，重复点击会明确提示「请勿频繁点击」
        CenterThreadPool.run(() -> {
            try {
                //保留原始文本（含首尾/连续换行），只用 trim 判断是否为空
                String content = contentEt.getText().toString();
                if (!content.trim().isEmpty()) {
                    //「发送成功」之前不允许再发：SendGuard 只挡 3 秒，弱网下服务端回包更慢，
                    //期间再点就会真发出去两条（1.4.5）
                    if (sendingText) {
                        runOnUiThread(() -> MsgUtil.showMsg("上一条还在发送，稍等喵~"));
                        return;
                    }
                    if (!SendGuard.tryAcquire("private_msg_" + uid)) return;
                    sendingText = true;
                    // PiliPlus 格式：content 包裹为 JSON。
                    // 原来手工拼串只转义双引号，正文出现 \n、\t、\\ 时会生成非法 JSON，
                    // 服务端解析失败回"请求错误"——交给 JSONObject 按 JSON 规则转义
                    String contentJson = new JSONObject().put("content", content).toString();
                    JSONObject result = PrivateMsgApi.sendMsg(
                            SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0),
                            uid,
                            PrivateMessage.TYPE_TEXT,
                            System.currentTimeMillis() / 1000,
                            contentJson);
                    runOnUiThread(() -> {
                        sendingText = false;
                        if (result.optInt("code", -1) == 0) {
                            //成功才清空；失败保留原文，避免用户辛苦打的字被丢掉
                            contentEt.setText("");
                            SharedPreferencesUtil.removeValue(draftKey());
                            MsgUtil.showMsg("发送成功");
                            refresh();
                            //发送成功回到收起态（图纸初始态：仅底部发私信键）
                            collapseInput();
                        } else {
                            String msg = result.optString("message", result.optString("msg", "发送失败"));
                            //失败允许立刻重试，不让人干等 3 秒
                            SendGuard.reset("private_msg_" + uid);
                            MsgUtil.showMsg("发送失败：" + msg);
                        }
                    });
                } else {
                    runOnUiThread(() -> MsgUtil.showMsg("你还木有输入喵~"));
                }
            } catch (Exception e) {
                sendingText = false;
                SendGuard.reset("private_msg_" + uid);
                runOnUiThread(() -> MsgUtil.showMsg("发送失败：" + e.getMessage()));
            }
        });
    }

    /** 发图前的确认：选图后不再直接上传，避免手滑发出。 */
    private void confirmSendPic(Uri uri) {
        new AdaptiveDialog.Builder(this)
                .setTitle("发送图片")
                .setMessage("确定发送这张图片吗？")
                .setPositiveButton("发送", (dialog, which) -> sendPic(uri))
                .setNegativeButton("取消", null)
                .show();
    }

    private String draftKey() {
        return "private_msg_draft_" + uid;
    }

    /** 按会话保存草稿；空白输入视为没有草稿，直接清键。 */
    private void saveDraft() {
        if (contentEt == null || uid <= 0) return;
        String text = contentEt.getText().toString();
        if (text.trim().isEmpty()) SharedPreferencesUtil.removeValue(draftKey());
        else SharedPreferencesUtil.putString(draftKey(), text);
    }

    private void restoreDraft() {
        if (contentEt == null || uid <= 0) return;
        String text = SharedPreferencesUtil.getString(draftKey(), "");
        if (!text.isEmpty()) {
            contentEt.setText(text);
            contentEt.setSelection(text.length());
        }
        updateHintMarquee();
    }

    private void sendPic(Uri uri) {
        sendingImage = true;
        MsgUtil.showMsg("正在上传图片...");
        CenterThreadPool.run(() -> {
            try {
                ImageApi.PreparedImage prepared = ImageApi.prepareImage(this, uri);
                ImageApi.UploadedImage image = ImageApi.uploadImage(prepared.data, prepared.fileName,
                        prepared.mimeType, ImageApi.BIZ_IM, null);
                JSONObject result = PrivateMsgApi.sendPicMsg(
                        SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0), uid,
                        image.url, image.width, image.height,
                        prepared.mimeType.substring("image/".length()), prepared.data.length);
                if (destroyed) return;
                runOnUiThread(() -> {
                    if (result.optInt("code", -1) == 0) {
                        MsgUtil.showMsg("发送成功");
                        refresh();
                    } else {
                        String msg = result.optString("message", result.optString("msg", "发送失败"));
                        MsgUtil.showMsg("发送失败：" + msg);
                    }
                });
            } catch (Exception e) {
                if (!destroyed) runOnUiThread(() -> MsgUtil.err(e));
            } finally {
                sendingImage = false;
            }
        });
    }
    @Override
    protected void onPause() {
        //正常返回/切后台都会走这里，把没发出去的文本留下来
        saveDraft();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        saveDraft();
        destroyed = true;
        if (refreshTimer != null) refreshTimer.cancel();
        refreshTimer = null;
        //停滚恢复定时器不取消会在页面销毁后继续持有 Activity
        if (animTimer != null) { animTimer.cancel(); animTimer = null; }
        //新消息闪烁定时器不取消会在页面销毁后继续持有 Activity
        stopBlink();
        super.onDestroy();
    }

    private void refresh() {
        if (destroyed || list.isEmpty() || adapter == null) return;
        //已有一次在飞：本次直接放弃，等它回来后的下一次定时器再拉
        if (!refreshInFlight.compareAndSet(false, true)) return;
        CenterThreadPool.run(() -> {
            try {
                int oldListSize = list.size();
                long lastSeqno = list.get(list.size() - 1).msgSeqno;
                JSONObject msgResult = PrivateMsgApi.getPrivateMsg(uid, 50, lastSeqno, 0);
                ArrayList<PrivateMessage> newList = PrivateMsgApi.getPrivateMsgList(msgResult);
                if (!newList.isEmpty()) {
                    //原先循环条件与循环体各解析一次表情数组：N 条新消息就要重复解析 2N 次
                    JSONArray newEmotes = PrivateMsgApi.getEmoteJsonArray(msgResult);
                    for (int i = 0; i < newEmotes.length(); ++i) {
                        emoteArray.put(newEmotes.getJSONObject(i));
                    }
                    Collections.reverse(newList);
                    runOnUiThread(() -> {
                        if (destroyed || adapter == null) return;
                        //追加去重（用户反馈 2026-11-07：同一条消息偶发重复弹出）：
                        //服务端 seq 窗口偶发重叠/多端同步时基线不推进，按 msgSeqno 过滤
                        java.util.Set<Long> seen = new java.util.HashSet<>();
                        for (PrivateMessage m : list) seen.add(PrivateMsgAdapter.keyOf(m));
                        int added = 0;
                        boolean incoming = false;
                        long myMid = SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0);
                        for (PrivateMessage msg : newList) {
                            if (msg == null || !seen.add(PrivateMsgAdapter.keyOf(msg))) continue;
                            if (msg.uid != myMid) incoming = true; //对方发来的（非自己发的）
                            list.add(msg);
                            adapter.notifyItemInserted(list.size() - 1);
                            added++;
                        }
                        if (added > 0) {
                            adapter.notifyItemRangeChanged(oldListSize - 1, list.size());
                            msgView.smoothScrollToPosition(list.size() - 1);
                            //README §6（仅 qookie 主题）：收到对方新消息，收起态弓形键变「新消息」闪烁；输入态不响应
                            if (incoming && qookieStyle) showNewMessage();
                        }
                        //撤回事件（msg_type=5）入列后，把它引用的原消息行重绑成「已撤回」提示行
                        //（对方/其他端撤回时原消息早已入列且内容可见，靠事件触发隐藏）。
                        //事件行本身在适配器里折叠成 0 高，这里的通知只影响原消息行
                        for (PrivateMessage newMsg : newList) {
                            if (newMsg == null || newMsg.type != PrivateMessage.TYPE_RETRACT
                                    || newMsg.retractTargetKey == 0) continue;
                            for (int i = 0; i < list.size(); i++) {
                                PrivateMessage origin = list.get(i);
                                if (origin != null && origin.type != PrivateMessage.TYPE_RETRACT
                                        && origin.msgId == newMsg.retractTargetKey) {
                                    adapter.notifyItemChanged(i);
                                    break;
                                }
                            }
                        }
                    });
                }
            } catch (Exception e) {
                Log.e("PrivateMsgActivity", "refresh error", e);
            } finally {
                refreshInFlight.set(false);
            }
        });
    }

    @SuppressLint("SuspiciousIndentation")
    private void loadMore() {
        isLoadingMore = true;
        MsgUtil.showMsg("加载更多中...");
        CenterThreadPool.run(() -> {
            try {
                int hasMore = allMsg.optInt("has_more", 0);
                if (hasMore == 1 && !list.isEmpty()) {
                    allMsg = PrivateMsgApi.getPrivateMsg(uid, 15, 0, list.get(0).msgSeqno);
                    Log.e("", allMsg.toString());
                    ArrayList<PrivateMessage> newList = PrivateMsgApi.getPrivateMsgList(allMsg);
                    Collections.reverse(newList);

                    //同上：表情数组只解析一次，避免循环内重复解析
                    JSONArray moreEmotes = PrivateMsgApi.getEmoteJsonArray(allMsg);
                    for (int i = 0; i < moreEmotes.length(); ++i) {
                        emoteArray.put(moreEmotes.getJSONObject(i));
                    }

                    runOnUiThread(() -> {
                        adapter.addItem(newList);
                        MsgUtil.showMsg("已加载更多消息！");
                    });
                } else {
                    runOnUiThread(() -> MsgUtil.showMsg("没有更多消息了"));
                }
            } catch (Exception e) {
                runOnUiThread(() -> MsgUtil.showMsg("加载失败：" + e.getMessage()));
            } finally {
                isLoadingMore = false;
            }
        });
    }
}
