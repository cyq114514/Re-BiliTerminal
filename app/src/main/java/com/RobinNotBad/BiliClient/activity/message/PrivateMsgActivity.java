package com.RobinNotBad.BiliClient.activity.message;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.Animation;
import android.view.animation.TranslateAnimation;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.ui.theme.DesignTokens;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.EmoteActivity;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.activity.settings.SettingQookiePrivateMsgActivity;
import com.RobinNotBad.BiliClient.adapter.message.PrivateMsgAdapter;
import com.RobinNotBad.BiliClient.api.ImageApi;
import com.RobinNotBad.BiliClient.api.PrivateMsgApi;
import com.RobinNotBad.BiliClient.api.UserInfoApi;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
import com.RobinNotBad.BiliClient.model.PrivateMessage;
import com.RobinNotBad.BiliClient.ui.widget.BowSendButton;
import com.RobinNotBad.BiliClient.ui.widget.MarqueeTextView;
import com.RobinNotBad.BiliClient.ui.widget.recycler.CustomLinearManager;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.ForegroundTicker;
import com.RobinNotBad.BiliClient.util.ClickGuard;
import com.RobinNotBad.BiliClient.util.SendGuard;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.PickImageUtil;
import com.RobinNotBad.BiliClient.util.PrivateMsgScrollHelper;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.StringUtil;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Timer;
import java.util.TimerTask;

public class PrivateMsgActivity extends BaseActivity {

    /** 本页实际使用 qookie 私信弓形样式时参与「qookie 主题全局豁免」（非圆屏同样可用）。 */
    @Override
    protected boolean isQookieStyledPage() {
        return useQookieCompose(
                SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE, false),
                SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.QOOKIE_PM_COMPOSE_ENABLE, false));
    }
    JSONObject allMsg = new JSONObject();
    private TextView strangerMessageWarning;
    private boolean isNonMutualContact;
    private int relationRequestId;
    private boolean messageHistoryLoaded;

    List<PrivateMessage> list = Collections.synchronizedList(new ArrayList<>());
    RecyclerView msgView;
    /** 首屏加载插画；不显示额外加载文案。 */
    View msgLoading;
    EditText contentEt;
    //hint 跑马灯覆盖层（2026-11-14 反馈）：未输入且未聚焦时展示长文案滚动
    MarqueeTextView hintMarquee;
    View sendBtn;
    private BowSendButton bowSendButton;
    private boolean composeExpanded;
    private boolean newMessagesBelow;
    private int qookieScrollDistance;
    private final Handler composeHandler = new Handler(Looper.getMainLooper());
    private final Runnable restoreComposeButton = () -> {
        qookieScrollDistance = 0;
        if (canRestoreComposeButton()) {
            bowSendButton.setVisibility(View.VISIBLE);
        }
    };

    /** 给可能存在的功能按钮绑定点击（新版/旧版布局二选一，另一套容器为 GONE） */
    private void bindAuxClick(int id, View.OnClickListener listener) {
        View v = findViewById(id);
        if (v != null) v.setOnClickListener(listener);
    }

    View layout_input;
    PrivateMsgAdapter adapter;
    long uid;
    boolean isLoadingMore = false;
    Timer animTimer;
    volatile boolean destroyed;
    private final ForegroundTicker refreshTicker = new ForegroundTicker(15000, () -> refresh(false));
    private boolean chatVisible;
    private volatile int visibilityEpoch;
    //图片上传+发送进行中禁止再次触发，防止连点重复发图
    volatile boolean sendingImage;
    /** 文本消息正在发送：从点发送到服务端回包之前不再接受第二条（1.4.5） */
    private boolean sendingText;
    private long draftAccountId;
    private long draftRevision;
    private long clearedBySendRevision = -1;
    // 主线程提交和接收刷新；保留一个后续触发，确保发送成功或回到页面不会漏刷新。
    private boolean refreshInFlight;
    private boolean refreshAgain;

    //测37：新消息插入/自动置底引起的程序性滚动标记。此期间 onScrolled 的 dy
    //不代表「用户在翻消息」，不据此收起输入框/弓形 composer，避免打断正在输入的状态。
    private boolean programmaticScroll;
    private final Handler programmaticScrollHandler = new Handler(Looper.getMainLooper());
    private final Runnable clearProgrammaticScroll = () -> programmaticScroll = false;

    //相册选图；回调在主线程，IO 与网络在 sendPic 里转后台线程
    private final ActivityResultLauncher<Intent> pickImageLauncher =
            PickImageUtil.registerSingle(this, uri -> {
                //选图后不直接上传：先让用户确认，避免手滑把图片发出去
                if (uri != null) confirmSendPic(uri);
            });

    //表情面板：选中表情码（如 [dog]）追加进输入框，随文本一起发送；
    //拉取会话时服务端下发 e_infos，收发双方都渲染成表情图（PrivateMsgAdapter 已支持）
    private final ActivityResultLauncher<Intent> emoteLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                Intent data = result.getData();
                if (result.getResultCode() == RESULT_OK && data != null && data.hasExtra("text")) {
                    //表情插入到光标位置，而不是固定追加到文本末尾
                    StringUtil.insertAtCursor(contentEt, data.getStringExtra("text"));
                }
            });

    boolean animVisible = true;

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

    /**
     * 是否使用 qookie 私信弓形输入样式。
     *
     * <p>不再要求圆屏：主题总开关（qookieEnabled）作为许可，用户再主动开启私信样式（composeEnabled）
     * 即可在非圆屏使用。
     */
    static boolean useQookieCompose(boolean qookieEnabled, boolean composeEnabled) {
        return qookieEnabled && composeEnabled;
    }

    private boolean canRestoreComposeButton() {
        return chatVisible && !destroyed && bowSendButton != null;
    }

    private void setComposeExpanded(boolean expanded) {
        if (bowSendButton == null || composeExpanded == expanded) return;
        composeExpanded = expanded;
        if (!expanded && contentEt.hasFocus()) {
            InputMethodManager keyboard = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (keyboard != null) keyboard.hideSoftInputFromWindow(contentEt.getWindowToken(), 0);
            contentEt.clearFocus();
        }
        layout_input.setVisibility(expanded ? View.VISIBLE : View.GONE);
        bowSendButton.setExpanded(expanded);
        updateComposeLabel();
    }

    private void updateComposeLabel() {
        if (bowSendButton == null) return;
        String label = newMessagesBelow ? "新消息" : "发私信";
        bowSendButton.setLabel(label);
        bowSendButton.setContentDescription(composeExpanded ? "发送私信" : label);
    }

    private void revealNewestMessages() {
        if (!list.isEmpty()) msgView.scrollToPosition(list.size() - 1);
        newMessagesBelow = false;
        updateComposeLabel();
    }

    private void bindQookieCompose() {
        bowSendButton = (BowSendButton) sendBtn;
        View dock = findViewById(R.id.input_dock);
        View parent = (View) dock.getParent();
        parent.addOnLayoutChangeListener((view, l, t, r, b, ol, ot, or, ob) -> {
            int available = r - l - view.getPaddingLeft() - view.getPaddingRight();
            if (available <= 0) return;
            int width = Math.min(available, Math.max(
                    Math.round(136 * getResources().getDisplayMetrics().density),
                    Math.round(available * BowSendButton.SPAN / 350f)));
            if (dock.getLayoutParams().width != width) {
                dock.getLayoutParams().width = width;
                dock.requestLayout();
            }
        });
        sendBtn.setOnClickListener(view -> {
            if (composeExpanded) sendText();
            else if (newMessagesBelow) revealNewestMessages();
            else setComposeExpanded(true);
        });
        sendBtn.setOnLongClickListener(view -> {
            if (composeExpanded || !getLongPressBottomPreference()) return false;
            revealNewestMessages();
            return true;
        });
        updateComposeLabel();
        msgView.addOnItemTouchListener(new RecyclerView.SimpleOnItemTouchListener() {
            @Override
            public boolean onInterceptTouchEvent(@NonNull RecyclerView rv, @NonNull MotionEvent event) {
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    //用户真实触摸即解除程序性滚动标记，之后滚动照常收起 composer
                    programmaticScroll = false;
                    programmaticScrollHandler.removeCallbacks(clearProgrammaticScroll);
                    setComposeExpanded(false);
                }
                return false;
            }
        });
    }

    private boolean getLongPressBottomPreference() {
        return SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.QOOKIE_PM_LONG_PRESS_BOTTOM, true);
    }

    /** 标记一段程序性滚动（新消息插入/自动置底），超时或用户真实触摸后自动解除。 */
    private void beginProgrammaticScroll() {
        programmaticScroll = true;
        programmaticScrollHandler.removeCallbacks(clearProgrammaticScroll);
        //置顶滚动是平滑滚动，通常 <600ms；留 1200ms 兜底，避免个别慢机型回调丢失后标记永久不消。
        programmaticScrollHandler.postDelayed(clearProgrammaticScroll, 1200);
    }

    private void onQookieMessageScroll(int dy) {
        if (dy == 0) return;
        if (newMessagesBelow && !msgView.canScrollVertically(1)) {
            newMessagesBelow = false;
            updateComposeLabel();
        }
        // Layout-driven scroll callbacks also fire when messages are appended.
        // Only user scroll should dismiss the composer, not async refresh or IME resize.
        if (msgView.getScrollState() == RecyclerView.SCROLL_STATE_IDLE) return;
        //测37：新私信插入/自动置底的程序性滚动不收起 composer。
        if (!PrivateMsgScrollHelper.shouldHideComposerOnScroll(dy, programmaticScroll)) return;
        int dp = Math.max(1, Math.min(240, SharedPreferencesUtil.getInt(
                SharedPreferencesUtil.QOOKIE_PM_HIDE_THRESHOLD_DP,
                SettingQookiePrivateMsgActivity.HIDE_THRESHOLD_DEFAULT)));
        int threshold = Math.max(1, Math.round(dp * getResources().getDisplayMetrics().density));
        qookieScrollDistance += Math.abs(dy);
        if (qookieScrollDistance >= threshold) {
            setComposeExpanded(false);
            bowSendButton.setVisibility(View.INVISIBLE);
            qookieScrollDistance = 0;
        }
        composeHandler.removeCallbacks(restoreComposeButton);
        composeHandler.postDelayed(restoreComposeButton, 250);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        boolean qookie = useQookieCompose(
                SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE, false),
                SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.QOOKIE_PM_COMPOSE_ENABLE, false));
        setContentView(qookie ? R.layout.activity_private_msg_qookie : R.layout.activity_private_msg);

        msgView = findViewById(R.id.msg_view);
        msgLoading = findViewById(R.id.msg_loading);
        contentEt = findViewById(R.id.msg_input_et);
        // 避免框架把上一账号的输入通过保存的 View 状态恢复；仅从账户+会话草稿键读取。
        contentEt.setSaveEnabled(false);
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
                draftRevision++;
                updateHintMarquee();
            }
        });
        contentEt.setOnFocusChangeListener((v, hasFocus) -> updateHintMarquee());
        updateHintMarquee();
        sendBtn = findViewById(R.id.send_btn);
        layout_input = findViewById(R.id.layout_input_box);
        if (qookie) {
            bindQookieCompose();
        } else {
            android.graphics.drawable.GradientDrawable sendBg =
                    (android.graphics.drawable.GradientDrawable) sendBtn.getBackground().mutate();
            sendBg.setColor(ThemeManager.getPrimary());
            sendBtn.setBackground(sendBg);
            ((ImageButton) sendBtn).setColorFilter(ThemeManager.getOnPrimaryText());
            sendBtn.setOnClickListener(view -> sendText());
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
        draftAccountId = currentAccountId();
        //恢复上次退出时留下的草稿（账户 + 会话隔离），光标放到末尾
        restoreDraft();

        strangerMessageWarning = findViewById(R.id.stranger_message_warning);
        strangerMessageWarning.setTextColor(ThemeManager.getOnSurfaceVariant());
        CenterThreadPool.run(() -> {
            try {
                //先把会话标记已读，再拉消息：此前放在拉取之后，用户快速返回消息页时
                //服务端还没收到 ack，列表仍显示未读（2026-11-21 反馈）。
                if (SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.PRIVATE_MSG_AUTO_READ_ENABLE, true)) {
                    try {
                        PrivateMsgApi.updateAck(uid, 1, 0);
                    } catch (Exception e) {
                        Log.w("PrivateMsgActivity", "标记已读失败");
                    }
                }
                JSONObject response = PrivateMsgApi.getPrivateMsg(uid, 50, 0, 0);
                ArrayList<PrivateMessage> firstPage = PrivateMsgApi.getPrivateMsgList(response);
                Collections.reverse(firstPage);
                org.json.JSONArray emotes = PrivateMsgApi.getEmoteJsonArray(response);
                runOnUiThread(() -> {
                    if (destroyed || isFinishing() || currentAccountId() != draftAccountId) return;
                    allMsg = response;
                    list = firstPage;
                    //talkerUid 传给适配器：长按撤回时作为 gRPC SendMsg 的接收方
                    adapter = new PrivateMsgAdapter(list, emotes, this, uid);
                    CustomLinearManager manager = new CustomLinearManager(this);
                    manager.setStackFromEnd(true);
                    msgView.setLayoutManager(manager);
                    msgView.setAdapter(adapter);
                    //测36：私信页（发私信）不显示 tips，移除 attachTipsOnly；tips 改到消息页显示。
                    //私信页取消「滚动到屏幕正中」——历史消息应贴顶连续排列，
                    //不再加半屏 top/bottom padding；否则拖动到顶触发加载更多的判定被 padding 干扰。
                    messageHistoryLoaded = true;
                    updateStrangerMessageWarning();
                    //列表已上屏，同帧收掉首屏加载插画，避免中间出现空窗
                    if (msgLoading != null) msgLoading.setVisibility(View.GONE);
                    PrivateMsgHistoryGesture historyGesture = new PrivateMsgHistoryGesture(msgView,
                            () -> msgView.post(this::loadMore));
                    msgView.addOnItemTouchListener(historyGesture);
                    msgView.addOnScrollListener(new RecyclerView.OnScrollListener() {
                        @Override
                        public void onScrollStateChanged(@NonNull RecyclerView recyclerView, int newState) {
                            super.onScrollStateChanged(recyclerView, newState);
                            switch (newState) {
                                case RecyclerView.SCROLL_STATE_DRAGGING:
                                    //测37：用户开始拖动 = 真实滚动，解除新消息的程序性滚动标记
                                    programmaticScroll = false;
                                    programmaticScrollHandler.removeCallbacks(clearProgrammaticScroll);
                                    break;
                                case RecyclerView.SCROLL_STATE_IDLE:
                                    if (bowSendButton != null) break;
                                    //用户反馈"滑半天输入框也不弹"：原来只有 !animVisible 时才安排显示，
                                    //且定时器可能被反复新建堆积。改为每次停滚都先取消旧定时器再重新安排，
                                    //250ms 即弹出，保证只要停止滑动就一定能恢复输入框。
                                    if (animTimer != null) { animTimer.cancel(); animTimer = null; }
                                    animTimer = new Timer();
                                    animTimer.schedule(new TimerTask() {
                                        @Override
                                        public void run() {
                                            runOnUiThread(() -> {
                                                if (!animVisible && layout_input != null) {
                                                    setInputBoxVisible(layout_input, true);
                                                    animVisible = true;
                                                }
                                            });
                                        }
                                    }, 250);
                                    break;
                            }
                        }

                        @Override
                        public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                            super.onScrolled(recyclerView, dx, dy);
                            historyGesture.afterScroll(recyclerView, dy);
                            if (recyclerView.getScrollState() != RecyclerView.SCROLL_STATE_DRAGGING) return;
                            if (bowSendButton != null) {
                                onQookieMessageScroll(dy);
                                return;
                            }
                            //原来的 canScrollVertically(0) 只要下方还有消息就为真，导致轻微滑动也
                            //隐藏输入框。测28改成只看 dy>=6（其实是手指上滑/看新消息），结果用户
                            //反馈"向下滚动时输入框不隐藏"——手指下滑看历史时 dy<0 根本不触发。
                            //测29改为**任一方向、任意幅度的纵向滚动都收起**（阈值 6 在圆屏慢速
                            //拖动时单帧 dy 常只有 2~3，正是"滑了却不收"的残留原因）；且无论当前
                            //是否已收起，先撤掉待显示定时器，避免刚收起又被上一次 IDLE 排的定时器弹回。
                            //测37：程序性滚动（新消息插入/自动置底）不收起输入框，避免打断正在输入。
                            if (PrivateMsgScrollHelper.shouldHideComposerOnScroll(dy, programmaticScroll)) {
                                if (animTimer != null) { animTimer.cancel(); animTimer = null; }
                                if (animVisible && layout_input != null) {
                                    animVisible = false;
                                    setInputBoxVisible(layout_input, false);
                                }
                            }
                        }
                    });


                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (msgLoading != null) msgLoading.setVisibility(View.GONE);
                    MsgUtil.showMsg("无法加载私信，请稍后重试");
                });
            }
        });

        View.OnClickListener picClick = view -> {
            if (sendingImage) MsgUtil.showMsg("正在发送图片，稍等喵~");
            //没有系统文件选择器的手表/精简 ROM 上 GetContent 会直接抛，统一走安全入口
            else PickImageUtil.launchImage(this, pickImageLauncher, 1);
        };
        bindAuxClick(R.id.pic_new_btn, picClick);
        bindAuxClick(R.id.pic_btn, picClick);

    }

    /** 主线程冻结输入、身份和版本，网络线程不访问编辑框。 */
    private void sendText() {
        String key = PrivateMsgDraftSnapshot.key(draftAccountId, uid);
        if (key == null || currentAccountId() != draftAccountId) {
            MsgUtil.showMsg("请重新进入当前账号的会话");
            return;
        }
        String text = contentEt.getText().toString();
        if (text.trim().isEmpty()) {
            MsgUtil.showMsg("你还木有输入喵~");
            return;
        }
        if (sendingText) {
            MsgUtil.showMsg("上一条还在发送，稍等喵~");
            return;
        }
        if (!SendGuard.tryAcquire(key)) return;
        sendingText = true;
        PrivateMsgDraftSnapshot sent = new PrivateMsgDraftSnapshot(draftAccountId, uid, draftRevision,
                text, SharedPreferencesUtil.getString(key, null));
        CenterThreadPool.run(() -> {
            boolean success = false;
            try {
                if (!destroyed && currentAccountId() == sent.accountId) {
                    String contentJson = new JSONObject().put("content", sent.text).toString();
                    JSONObject result = PrivateMsgApi.sendMsg(sent.accountId, sent.peerId,
                            PrivateMessage.TYPE_TEXT, System.currentTimeMillis() / 1000, contentJson);
                    success = result.optInt("code", -1) == 0;
                }
            } catch (Exception ignored) {
                // 请求、响应与异常字符串可能包含会话信息，不写日志。
            }
            final boolean delivered = success;
            runOnUiThread(() -> finishTextSend(sent, key, delivered));
        });
    }

    private void finishTextSend(PrivateMsgDraftSnapshot sent, String key, boolean success) {
        sendingText = false;
        if (!success) SendGuard.reset(key);
        if (destroyed || isFinishing() || !chatVisible
                || draftAccountId != sent.accountId || currentAccountId() != sent.accountId
                || uid != sent.peerId) return;
        if (!success) {
            MsgUtil.showMsg("发送失败，请稍后重试");
            return;
        }
        if (sent.matchesUnchangedDraft(currentAccountId(), uid, draftRevision,
                contentEt.getText().toString())) {
            contentEt.setText("");
            clearedBySendRevision = draftRevision;
            if (sent.matchesStoredDraft(SharedPreferencesUtil.getString(key, null))) {
                SharedPreferencesUtil.removeValue(key);
            }
            setComposeExpanded(false);
        }
        MsgUtil.showMsg("发送成功");
        refresh(true);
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

    private static long currentAccountId() {
        return SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0);
    }

    private String draftKey() {
        if (currentAccountId() != draftAccountId) return null;
        return PrivateMsgDraftSnapshot.key(draftAccountId, uid);
    }

    /** 按账户及会话保存草稿；空白输入直接清键。 */
    private void saveDraft() {
        String key = draftKey();
        if (contentEt == null || key == null || draftRevision == clearedBySendRevision) return;
        String text = contentEt.getText().toString();
        if (text.trim().isEmpty()) SharedPreferencesUtil.removeValue(key);
        else SharedPreferencesUtil.putString(key, text);
    }

    private void restoreDraft() {
        String key = draftKey();
        if (contentEt == null || key == null) return;
        // 旧键仅记录对方 uid，无法判断原所有者。不迁移、不读取也不覆盖旧值。
        String text = SharedPreferencesUtil.getString(key, "");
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
                        refresh(true);
                    } else {
                        MsgUtil.showMsg("发送图片失败，请稍后重试");
                    }
                });
            } catch (Exception e) {
                if (!destroyed) runOnUiThread(() -> MsgUtil.showMsg("发送图片失败，请稍后重试"));
            } finally {
                sendingImage = false;
            }
        });
    }
    private void setInputBoxVisible(View view, boolean show) {
        Animation previous = view.getAnimation();
        if (previous != null) {
            previous.setAnimationListener(null);
            view.clearAnimation();
        }
        int duration = DesignTokens.duration(DesignTokens.DURATION_ENTER_MS);
        if (duration == 0) {
            view.setVisibility(show ? View.VISIBLE : View.GONE);
            return;
        }
        int height = view.getMeasuredHeight() + 2;
        // 展开和收起都从下边缘进出；只在真正收起时释放布局位置。
        TranslateAnimation anim = new TranslateAnimation(0, 0, show ? height : 0, show ? 0 : height);
        anim.setDuration(duration);
        anim.setInterpolator(new AccelerateDecelerateInterpolator());
        anim.setFillAfter(true);
        anim.setAnimationListener(new Animation.AnimationListener() {
            @Override
            public void onAnimationStart(Animation animation) {
                if (show) view.setVisibility(View.VISIBLE);
            }

            @Override
            public void onAnimationEnd(Animation animation) {
                if (!show) view.setVisibility(View.GONE);
            }

            @Override
            public void onAnimationRepeat(Animation animation) {
            }
        });
        if (show) view.setVisibility(View.VISIBLE);
        view.startAnimation(anim);
    }

    @Override
    protected void onStart() {
        super.onStart();
        chatVisible = true;
        visibilityEpoch++;
        refreshTicker.start(false);
        if (messageHistoryLoaded) refresh(true);
    }

    @Override
    protected void onStop() {
        chatVisible = false;
        visibilityEpoch++;
        refreshAgain = false;
        refreshTicker.stop();
        composeHandler.removeCallbacks(restoreComposeButton);
        programmaticScrollHandler.removeCallbacks(clearProgrammaticScroll);
        programmaticScroll = false;
        if (bowSendButton != null) {
            bowSendButton.setVisibility(View.VISIBLE);
            qookieScrollDistance = 0;
        }
        super.onStop();
    }

    @Override
    protected void onResume() {
        super.onResume();
        int requestId = ++relationRequestId;
        if (!SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.PRIVATE_MSG_WARN_ENABLE, true)
                || uid == SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0) || hasPeerReply()) {
            isNonMutualContact = false;
            updateStrangerMessageWarning();
            return;
        }
        CenterThreadPool.run(() -> {
            Boolean mutualFollow = UserInfoApi.getMutualFollow(uid);
            runOnUiThread(() -> {
                if (destroyed || isFinishing() || requestId != relationRequestId) return;
                if (mutualFollow != null) isNonMutualContact = !mutualFollow;
                updateStrangerMessageWarning();
            });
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
        // onPause 已保存；销毁时不再用旧页面覆盖可能已重新打开的会话草稿。
        destroyed = true;
        refreshTicker.stop();
        composeHandler.removeCallbacks(restoreComposeButton);
        programmaticScrollHandler.removeCallbacks(clearProgrammaticScroll);
        //animTimer 由聊天动画创建，不取消的话会在页面销毁后继续持有 Activity
        if (animTimer != null) animTimer.cancel();
        animTimer = null;
        super.onDestroy();
    }

    private boolean hasPeerReply() {
        if (!messageHistoryLoaded) return false;
        for (PrivateMessage message : list) {
            if (message != null && message.uid == uid && message.msgStatus == 0
                    && message.type != PrivateMessage.TYPE_RETRACT
                    && message.type != PrivateMessage.TYPE_SYSTEM
                    && (message.msg_source < 8 || message.msg_source > 11)) {
                return true;
            }
        }
        return false;
    }

    private void updateStrangerMessageWarning() {
        boolean show = messageHistoryLoaded && isNonMutualContact && !hasPeerReply();
        strangerMessageWarning.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    private void refresh(boolean queueIfBusy) {
        if (destroyed || !chatVisible || adapter == null || currentAccountId() != draftAccountId) return;
        if (refreshInFlight) {
            if (queueIfBusy) refreshAgain = true;
            return;
        }
        final int epoch = visibilityEpoch;
        final long lastSeqno = list.isEmpty() ? 0 : list.get(list.size() - 1).msgSeqno;
        refreshInFlight = true;
        CenterThreadPool.run(() -> {
            ArrayList<PrivateMessage> result = null;
            org.json.JSONArray emotes = null;
            try {
                if (!destroyed && epoch == visibilityEpoch) {
                    JSONObject response = PrivateMsgApi.getPrivateMsg(uid, 50, lastSeqno, 0);
                    result = PrivateMsgApi.getPrivateMsgList(response);
                    emotes = PrivateMsgApi.getEmoteJsonArray(response);
                    Collections.reverse(result);
                }
            } catch (Exception e) {
                Log.w("PrivateMsgActivity", "刷新会话失败");
            } finally {
                ArrayList<PrivateMessage> messages = result;
                org.json.JSONArray receivedEmotes = emotes;
                runOnUiThread(() -> {
                    try {
                        if (!destroyed && chatVisible && epoch == visibilityEpoch && adapter != null
                                && currentAccountId() == draftAccountId && messages != null && !messages.isEmpty()) {
                            applyRefresh(messages, receivedEmotes);
                        }
                    } finally {
                        refreshInFlight = false;
                        boolean again = refreshAgain;
                        refreshAgain = false;
                        if (again) refresh(false);
                    }
                });
            }
        });
    }

    private void applyRefresh(ArrayList<PrivateMessage> newList, org.json.JSONArray emotes) {
        int oldListSize = list.size();
        //新私信是否跟随跳到底部：原仅用 !canScrollVertically(1) 严格贴底判断，
        //叠加正中留白 padding + stackFromEnd 后语义失真，出现「明明在底部却不跳」。
        //改为配置阈值：距底部多少 dp 内都算在底部（阈值 0 时退回严格贴底）。
        int followDp = SharedPreferencesUtil.getInt(
                SharedPreferencesUtil.QOOKIE_PM_FOLLOW_BOTTOM_THRESHOLD_DP,
                SettingQookiePrivateMsgActivity.FOLLOW_BOTTOM_THRESHOLD_DEFAULT);
        int followPx = Math.max(0, Math.round(followDp * getResources().getDisplayMetrics().density));
        // Scrollbar positions are estimates for mixed-height messages, not remaining pixels.
        // Never treat range=offset=extent=0 (unlaid-out/animating list) as evidence of proximity.
        RecyclerView.LayoutManager lm = msgView.getLayoutManager();
        View tail = lm == null || oldListSize == 0 ? null : lm.findViewByPosition(oldListSize - 1);
        int bottom = 0;
        if (tail != null) {
            bottom = lm.getDecoratedBottom(tail);
            if (tail.getLayoutParams() instanceof android.view.ViewGroup.MarginLayoutParams) {
                bottom += ((android.view.ViewGroup.MarginLayoutParams) tail.getLayoutParams()).bottomMargin;
            }
        }
        boolean wasAtBottom = PrivateMsgScrollHelper.followTail(msgView.canScrollVertically(1),
                oldListSize, tail != null, bottom, msgView.getHeight(), msgView.getPaddingBottom(), followPx);
        boolean follow = PrivateMsgHistoryGesture.mayFollowRefresh(wasAtBottom,
                contentEt.hasFocus(), msgView.getScrollState());
        adapter.addEmotes(emotes);
        //追加去重（用户反馈 2026-11-07：同一条消息偶发重复弹出）：
        //服务端 seq 窗口偶发重叠/多端同步时基线不推进，按 msgSeqno 过滤
        java.util.Set<Long> seen = new java.util.HashSet<>();
        for (PrivateMessage m : list) seen.add(PrivateMsgAdapter.keyOf(m));
        int added = 0;
        //测37：插入新消息与随后的自动置底都是程序性滚动，期间 onScrolled 的 dy
        //不应当成「用户在翻消息」收起输入区；先置标记，滚动稳定后再清。
        for (PrivateMessage msg : newList) {
            if (msg == null || !seen.add(PrivateMsgAdapter.keyOf(msg))) continue;
            if (added == 0) beginProgrammaticScroll();
            list.add(msg);
            adapter.notifyItemInserted(list.size() - 1);
            added++;
        }
        if (added > 0) {
            if (oldListSize > 0) adapter.notifyItemChanged(oldListSize - 1);
            updateStrangerMessageWarning();
            if (follow) {
                msgView.smoothScrollToPosition(list.size() - 1);
            } else if (bowSendButton != null && !wasAtBottom) {
                newMessagesBelow = true;
                updateComposeLabel();
            }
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
    }

    private void loadMore() {
        if (destroyed || !chatVisible || adapter == null || isLoadingMore
                || currentAccountId() != draftAccountId || list.isEmpty()
                || allMsg.optInt("has_more", 0) != 1) return;
        final int epoch = visibilityEpoch;
        final long account = draftAccountId;
        final long accountGeneration = NetWorkUtil.getAccountGeneration();
        final long before = list.get(0).msgSeqno;
        if (before <= 0) return;
        isLoadingMore = true;
        MsgUtil.showMsg("加载更多中...");
        CenterThreadPool.run(() -> {
            JSONObject page = null;
            ArrayList<PrivateMessage> messages = null;
            org.json.JSONArray emotes = null;
            try {
                if (!destroyed && epoch == visibilityEpoch && currentAccountId() == account
                        && NetWorkUtil.getAccountGeneration() == accountGeneration) {
                    page = PrivateMsgApi.getPrivateMsg(uid, 15, 0, before);
                    emotes = PrivateMsgApi.getEmoteJsonArray(page);
                    messages = PrivateMsgApi.getPrivateMsgList(page);
                    for (int j = messages.size() - 1; j >= 0; j--) {
                        PrivateMessage message = messages.get(j);
                        if (message == null || message.msgSeqno >= before) messages.remove(j);
                    }
                    Collections.reverse(messages);
                }
            } catch (Exception ignored) {
                messages = null;
            }
            final JSONObject received = page;
            final ArrayList<PrivateMessage> older = messages;
            final org.json.JSONArray receivedEmotes = emotes;
            runOnUiThread(() -> {
                try {
                    if (destroyed || !chatVisible || epoch != visibilityEpoch
                            || currentAccountId() != account
                            || NetWorkUtil.getAccountGeneration() != accountGeneration) return;
                    if (older == null) {
                        MsgUtil.showMsg("加载失败，请稍后重试");
                        return;
                    }
                    adapter.addEmotes(receivedEmotes);
                    int inserted = PrivateMsgHistoryGesture.prependPreservingViewport(msgView,
                            () -> adapter.addItem(older));
                    if (inserted > 0 || received.optInt("has_more", 0) != 1) allMsg = received;
                    updateStrangerMessageWarning();
                    MsgUtil.showMsg(inserted > 0 ? "已加载更多消息！" : "没有加载到更早的消息");
                } finally {
                    isLoadingMore = false;
                }
            });
        });
    }
}
