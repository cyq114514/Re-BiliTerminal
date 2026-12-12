package com.RobinNotBad.BiliClient.activity.message;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.View;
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
import com.RobinNotBad.BiliClient.adapter.message.PrivateMsgAdapter;
import com.RobinNotBad.BiliClient.api.ImageApi;
import com.RobinNotBad.BiliClient.api.PrivateMsgApi;
import com.RobinNotBad.BiliClient.api.UserInfoApi;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
import com.RobinNotBad.BiliClient.model.PrivateMessage;
import com.RobinNotBad.BiliClient.ui.widget.MarqueeTextView;
import com.RobinNotBad.BiliClient.ui.widget.recycler.CustomLinearManager;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.ClickGuard;
import com.RobinNotBad.BiliClient.util.SendGuard;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.PickImageUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.StringUtil;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Timer;
import java.util.TimerTask;

public class PrivateMsgActivity extends BaseActivity {
    JSONObject allMsg = new JSONObject();
    private TextView strangerMessageWarning;
    private boolean isNonMutualContact;
    private int relationRequestId;
    private boolean messageHistoryLoaded;

    List<PrivateMessage> list = Collections.synchronizedList(new ArrayList<>());
    JSONArray emoteArray = new JSONArray();
    RecyclerView msgView;
    /** 首屏加载指示：数据回来前 msg_view 是空的，用户看到的是"顿一下但没有加载中" */
    View msgLoading;
    EditText contentEt;
    //hint 跑马灯覆盖层（2026-11-14 反馈）：未输入且未聚焦时展示长文案滚动
    MarqueeTextView hintMarquee;
    ImageButton sendBtn;

    /** 给可能存在的功能按钮绑定点击（新版/旧版布局二选一，另一套容器为 GONE） */
    private void bindAuxClick(int id, View.OnClickListener listener) {
        View v = findViewById(id);
        if (v != null) v.setOnClickListener(listener);
    }

    View layout_input;
    PrivateMsgAdapter adapter;
    long uid;
    boolean isLoadingMore = false;
    Timer refreshTimer, animTimer;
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

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_private_msg);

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
        //发送按钮底色跟随主题强调色（用户反馈 2026-11-14）：background_privatemsg_send 是
        //ShapeDrawable，ThemeApplier 不处理（见该 drawable 注释里的已知限制），绑定时直接改
        //solid 色。mutate() 避免污染 drawable 共享缓存；从设置页换主题返回会重建本页，能吃到新色
        android.graphics.drawable.GradientDrawable sendBg =
                (android.graphics.drawable.GradientDrawable) sendBtn.getBackground().mutate();
        sendBg.setColor(ThemeManager.getPrimary());
        sendBtn.setBackground(sendBg);
        sendBtn.setColorFilter(ThemeManager.getOnPrimaryText());
        //动画目标用外层 box：2×2 功能面板展开时滚动，面板跟输入行一起藏、一起回
        layout_input = findViewById(R.id.layout_input_box);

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
                        Log.e("PrivateMsgActivity", "标记已读失败", e);
                    }
                }
                allMsg = PrivateMsgApi.getPrivateMsg(uid, 50, 0, 0);
                list = PrivateMsgApi.getPrivateMsgList(allMsg);
                Collections.reverse(list);
                emoteArray = PrivateMsgApi.getEmoteJsonArray(allMsg);
                //talkerUid 传给适配器：长按撤回时作为 gRPC SendMsg 的接收方
                adapter = new PrivateMsgAdapter(list, emoteArray, this, uid);
                
                runOnUiThread(() -> {
                    if (destroyed || isFinishing()) return;
                    CustomLinearManager manager = new CustomLinearManager(this);
                    manager.setStackFromEnd(true);
                    msgView.setLayoutManager(manager);
                    msgView.setAdapter(adapter);
                    messageHistoryLoaded = true;
                    updateStrangerMessageWarning();
                    //列表已上屏，同帧收掉首屏转圈：避免"转圈先停、消息后到"的空窗
                    if (msgLoading != null) msgLoading.setVisibility(View.GONE);
                    msgView.addOnScrollListener(new RecyclerView.OnScrollListener() {
                        @Override
                        public void onScrollStateChanged(@NonNull RecyclerView recyclerView, int newState) {
                            super.onScrollStateChanged(recyclerView, newState);
                            switch (newState) {
                                case RecyclerView.SCROLL_STATE_DRAGGING:
                                    if (!recyclerView.canScrollVertically(-1) && !isLoadingMore) {
                                        loadMore();
                                        Log.e("", "滑动到顶部，开始刷新");
                                    }
                                    break;
                                case RecyclerView.SCROLL_STATE_IDLE:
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
                            //原来的 canScrollVertically(0) 只要下方还有消息就为真，导致轻微滑动也
                            //隐藏输入框。测28改成只看 dy>=6（其实是手指上滑/看新消息），结果用户
                            //反馈"向下滚动时输入框不隐藏"——手指下滑看历史时 dy<0 根本不触发。
                            //测29改为**任一方向、任意幅度的纵向滚动都收起**（阈值 6 在圆屏慢速
                            //拖动时单帧 dy 常只有 2~3，正是"滑了却不收"的残留原因）；且无论当前
                            //是否已收起，先撤掉待显示定时器，避免刚收起又被上一次 IDLE 排的定时器弹回。
                            if (dy != 0) {
                                if (animTimer != null) { animTimer.cancel(); animTimer = null; }
                                if (animVisible && layout_input != null) {
                                    animVisible = false;
                                    setInputBoxVisible(layout_input, false);
                                }
                            }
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

        //文本发送此前无防抖，连点重复发两条（图片路径有 sendingImage 守卫，文本没有）（E-02）。
        //现在统一走 SendGuard：3 秒内同一会话只放行一次，重复点击会明确提示「请勿频繁点击」
        sendBtn.setOnClickListener(view -> CenterThreadPool.run(() -> {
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
        }));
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
        saveDraft();
        destroyed = true;
        if (refreshTimer != null) refreshTimer.cancel();
        refreshTimer = null;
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

    private void refresh() {
        if (destroyed || adapter == null) return;
        //已有一次在飞：本次直接放弃，等它回来后的下一次定时器再拉
        if (!refreshInFlight.compareAndSet(false, true)) return;
        CenterThreadPool.run(() -> {
            try {
                int oldListSize = list.size();
                long lastSeqno = oldListSize == 0 ? 0 : list.get(oldListSize - 1).msgSeqno;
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
                        for (PrivateMessage msg : newList) {
                            if (msg == null || !seen.add(PrivateMsgAdapter.keyOf(msg))) continue;
                            list.add(msg);
                            adapter.notifyItemInserted(list.size() - 1);
                            added++;
                        }
                        if (added > 0) {
                            if (oldListSize > 0) adapter.notifyItemChanged(oldListSize - 1);
                            updateStrangerMessageWarning();
                            msgView.smoothScrollToPosition(list.size() - 1);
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
                        if (destroyed) return;
                        adapter.addItem(newList);
                        updateStrangerMessageWarning();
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
