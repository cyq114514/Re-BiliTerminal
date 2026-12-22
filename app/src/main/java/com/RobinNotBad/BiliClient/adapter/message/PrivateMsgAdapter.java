package com.RobinNotBad.BiliClient.adapter.message;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.text.TextUtils;
import android.text.style.ClickableSpan;
import android.util.Log;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.CopyTextActivity;
import com.RobinNotBad.BiliClient.activity.ImageViewerActivity;
import com.RobinNotBad.BiliClient.api.ImGrpcApi;
import com.RobinNotBad.BiliClient.model.PrivateMessage;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.GlideUtil;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
import com.RobinNotBad.BiliClient.ui.theme.UiAlpha;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.TerminalContext;
import com.RobinNotBad.BiliClient.util.ToolsUtil;
import com.bumptech.glide.Glide;
import com.bumptech.glide.load.DecodeFormat;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.request.target.Target;
import com.google.android.material.card.MaterialCardView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;

public class PrivateMsgAdapter extends RecyclerView.Adapter<PrivateMsgAdapter.ViewHolder> {
    private final List<PrivateMessage> mPrivateMsgList;
    private long selfUid = -1;
    private final PrivateMsgEmotes emotes = new PrivateMsgEmotes();
    private final Executor emoteWorker;
    private final Executor emoteUi;
    private final EmoteRenderer emoteRenderer;

    interface EmoteRenderer {
        SpannableStringBuilder render(String text, List<PrivateMsgEmotes.Entry> matches, Context context);
    }
    private final Context context;
    /** 会话对方 uid（撤回时作为 gRPC SendMsg 的接收方）；由 PrivateMsgActivity 传入 */
    private final long talkerUid;

    public static class ViewHolder extends RecyclerView.ViewHolder {
        final TextView timeTv;
        final TextView nameTv;
        final TextView textContentTv;
        final TextView tipTv;
        final TextView playTimesTv;
        final TextView upNameTv;
        final TextView videoTitleTv;
        final MaterialCardView textContentCard;
        final MaterialCardView videoCard;
        final ImageView picMsg;
        final ImageView videoCover;
        final LinearLayout root;
        // 只有主线程推进代次；后台只读取以跳过仍在队列中、已经失效的任务。
        private volatile long bindVersion;

        public ViewHolder(View view) {
            super(view);
            root = view.findViewById(R.id.msg_layout);
            timeTv = view.findViewById(R.id.msg_time);
            nameTv = view.findViewById(R.id.msg_name);
            textContentTv = view.findViewById(R.id.msg_text_content);
            tipTv = view.findViewById(R.id.msg_type_tip_text);
            playTimesTv = view.findViewById(R.id.text_viewcount);
            upNameTv = view.findViewById(R.id.text_upname);
            videoTitleTv = view.findViewById(R.id.text_title);
            textContentCard = view.findViewById(R.id.msg_type_text_card);
            videoCard = view.findViewById(R.id.cardView);
            picMsg = view.findViewById(R.id.msg_type_pic);
            videoCover = view.findViewById(R.id.img_cover);
        }
    }

    public PrivateMsgAdapter(List<PrivateMessage> msgList, JSONArray emoteArray, Context context, long talkerUid) {
        this(msgList, emoteArray, context, talkerUid, CenterThreadPool::run,
                new Handler(Looper.getMainLooper())::post, PrivateMsgEmotes::render);
    }

    PrivateMsgAdapter(List<PrivateMessage> msgList, JSONArray emoteArray, Context context, long talkerUid,
                      Executor emoteWorker, Executor emoteUi, EmoteRenderer emoteRenderer) {
        this.mPrivateMsgList = msgList;
        this.context = context;
        this.talkerUid = talkerUid;
        this.emoteWorker = emoteWorker;
        this.emoteUi = emoteUi;
        this.emoteRenderer = emoteRenderer;
        addEmotes(emoteArray);
    }

    public void addEmotes(JSONArray items) {
        emotes.merge(items);
    }

    // ---- 私信链接高亮 + 点击「复制/跳转」（测29）----
    //本轮补充：B站视频链接/b23.tv 短链/裸 BV 号/av 号也高亮，点击弹窗确认后再跳转。
    //审查修复：裸 BV/av 与 MsgVideoLinkResolver 同步加独立成词边界，
    //避免 nav12345 / sav7788 / xxBV1xx411c7mD 被误高亮以及跳转错误视频。
    private static final java.util.regex.Pattern URL_PATTERN = java.util.regex.Pattern.compile(
            "(https?://[\\w.-]+(?:\\.\\w[\\w.-]*)+[^\\s]*|www\\.[\\w.-]+\\.[a-zA-Z]{2,}[^\\s]*"
                    + "|b23\\.tv/[0-9A-Za-z]+"
                    + "|(?<![A-Za-z0-9])BV[0-9A-Za-z]{10}(?![A-Za-z0-9])"
                    + "|(?<![A-Za-z0-9])(?i:av)\\d{1,12}(?![A-Za-z0-9]))");

    /** 纯文本路径：先转成 Spannable 加链接，再设置并允许 span 点击。 */
    private void applyTextWithLinks(TextView tv, String text, int bubbleColor) {
        SpannableStringBuilder sb = new SpannableStringBuilder(text);
        linkifySpannable(sb, context, bubbleColor);
        tv.setText(sb);
        ensureLinkMovement(tv);
    }

    /** 在已有 Spannable（可能含表情 ImageSpan）上叠加链接 span；与表情重叠的区间跳过。 */
    private void linkifySpannable(SpannableStringBuilder sb, Context ctx, int bubbleColor) {
        if (ctx == null) return;
        java.util.regex.Matcher m = URL_PATTERN.matcher(sb);
        //链接色与主题强调色错开：自己发的气泡是 primary 底，链接若也用 primary 会「隐身」。
        int linkColor = com.RobinNotBad.BiliClient.util.MsgVideoLinkResolver.pickLinkColor(
                bubbleColor, ThemeManager.getTertiary());
        while (m.find()) {
            final int start = m.start(), end = m.end();
            //与表情图片重叠则跳过（避免链接点击吃掉表情长按复制）
            android.text.style.ImageSpan[] images = sb.getSpans(start, end, android.text.style.ImageSpan.class);
            if (images != null && images.length > 0) continue;
            //已有链接 span 则跳过（幂等，避免重复叠加）
            ClickableSpan[] existing = sb.getSpans(start, end, ClickableSpan.class);
            if (existing != null && existing.length > 0) continue;
            final String url = sb.subSequence(start, end).toString();
            sb.setSpan(new LinkClickSpan(url, ctx), start, end,
                    SpannableStringBuilder.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.setSpan(new android.text.style.ForegroundColorSpan(linkColor), start, end,
                    SpannableStringBuilder.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.setSpan(new android.text.style.UnderlineSpan(), start, end,
                    SpannableStringBuilder.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    /** TextView 默认不响应 ClickableSpan，需挂 LinkMovementMethod。 */
    private static void ensureLinkMovement(TextView tv) {
        if (tv.getMovementMethod() == null) {
            tv.setMovementMethod(android.text.method.LinkMovementMethod.getInstance());
        }
    }

    /** 链接点击：B站视频链接走应用内详情页，其余弹窗「复制 / 浏览器跳转」。 */
    private static final class LinkClickSpan extends ClickableSpan {
        private final String raw;
        private final Context ctx;

        LinkClickSpan(String raw, Context ctx) { this.raw = raw; this.ctx = ctx; }

        @Override
        public void onClick(View widget) {
            try {
                final com.RobinNotBad.BiliClient.util.MsgVideoLinkResolver.Result video =
                        com.RobinNotBad.BiliClient.util.MsgVideoLinkResolver.resolve(raw);
                if (video != null) {
                    //视频链接/BV号：联网取标题后弹窗显示「标题 + 取消/去看看」，
                    //避免误触离开私信页；标题请求失败用兜底标题，绝不影响跳转。
                    showVideoLinkDialog(video);
                } else {
                    //普通链接：醒目安全提示 + 取消/用浏览器打开，不再提供随意跳转。
                    showUnknownLinkDialog();
                }
            } catch (Throwable ignored) {
            }
        }

        /** 视频链接：后台取标题 → 主线程弹窗「取消 / 去看看」。 */
        private void showVideoLinkDialog(
                final com.RobinNotBad.BiliClient.util.MsgVideoLinkResolver.Result video) {
            CenterThreadPool.run(() -> {
                String title = fetchVideoTitle(video);
                final String shownTitle = title == null || title.isEmpty()
                        ? com.RobinNotBad.BiliClient.util.MsgVideoLinkResolver.VIDEO_TITLE_FALLBACK
                        : title;
                CenterThreadPool.runOnUiThread(() -> {
                    try {
                        new AdaptiveDialog.Builder(ctx)
                                .setTitle(shownTitle)
                                .setMessage(raw)
                                .setPositiveButton(
                                        com.RobinNotBad.BiliClient.util.MsgVideoLinkResolver.ACTION_GO_WATCH,
                                        (d, w) -> {
                                            try {
                                                if (video.isBvid())
                                                    TerminalContext.getInstance().enterVideoDetailPage(ctx, video.bvid);
                                                else TerminalContext.getInstance().enterVideoDetailPage(ctx, video.aid);
                                            } catch (Throwable t) {
                                                MsgUtil.showMsg("无法打开视频");
                                            }
                                        })
                                .setNegativeButton(
                                        com.RobinNotBad.BiliClient.util.MsgVideoLinkResolver.ACTION_CANCEL, null)
                                .show();
                    } catch (Throwable ignored) {
                    }
                });
            });
        }

        /** 后台读取视频标题；任何异常返回 null（调用方兜底），不阻塞、不影响跳转。 */
        private String fetchVideoTitle(
                com.RobinNotBad.BiliClient.util.MsgVideoLinkResolver.Result video) {
            try {
                com.RobinNotBad.BiliClient.model.VideoInfo info = video.isBvid()
                        ? com.RobinNotBad.BiliClient.api.VideoInfoApi.getVideoInfo(video.bvid)
                        : com.RobinNotBad.BiliClient.api.VideoInfoApi.getVideoInfo(video.aid);
                return info != null ? info.title : null;
            } catch (Throwable ignored) {
                return null;
            }
        }

        /** 普通链接：显示安全警告，动作「取消 / 用浏览器打开」。 */
        private void showUnknownLinkDialog() {
            final String full = raw.startsWith("http") ? raw : "https://" + raw;
            new AdaptiveDialog.Builder(ctx)
                    .setTitle(com.RobinNotBad.BiliClient.util.MsgVideoLinkResolver.WARN_UNKNOWN_LINK)
                    .setMessage(raw)
                    .setPositiveButton(
                            com.RobinNotBad.BiliClient.util.MsgVideoLinkResolver.ACTION_OPEN_BROWSER,
                            (d, w) -> {
                                try {
                                    Intent intent = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(full));
                                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                                    ctx.startActivity(intent);
                                } catch (Throwable t) {
                                    MsgUtil.showMsg("无法打开链接");
                                }
                            })
                    .setNegativeButton(
                            com.RobinNotBad.BiliClient.util.MsgVideoLinkResolver.ACTION_CANCEL, null)
                    .show();
        }
    }

    @Override
    public void onViewRecycled(@NonNull ViewHolder holder) {
        ++holder.bindVersion;
        super.onViewRecycled(holder);
    }

    @Override
    @NonNull
    public ViewHolder onCreateViewHolder(ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.cell_private_msg, parent, false);
        return new ViewHolder(view);
    }

    @SuppressLint("SetTextI18n")
    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        final long bind = ++holder.bindVersion;
        if (position < 0 || position >= mPrivateMsgList.size())
            return;
        PrivateMessage msg = mPrivateMsgList.get(position);
        if (msg == null)
            return;

        try {
            //行根可见性每 bind 复位：撤回事件行会把 root 置 GONE，holder 复用后不清回
            //VISIBLE 会让普通消息整行消失
            holder.root.setVisibility(View.VISIBLE);
            bindTime(holder, position, msg);
            holder.nameTv.setText(msg.name);
            if (selfUid == -1) {
                selfUid = SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, -1);
            }
            if (msg.uid == selfUid) {
                holder.root.setGravity(Gravity.END);
                //自己发送的气泡跟随主题强调色（用户反馈 2026-11-14）：原来写死 R.color.pink(#FBFB8787)，
                //与发送按钮的强调色 bili_pink(#FE679A) 都对不上。bind 期现取现用，异步 bind 也吃到当前主题
                //（与 UI 一致性批次主题色跟随同口径）。默认主题下气泡由软粉变为强调色，与发送按钮统一
                holder.textContentCard.setCardBackgroundColor(ThemeManager.getPrimary());
                holder.textContentCard.setStrokeWidth(0);
                holder.textContentTv.setTextColor(ThemeManager.getOnPrimary());
            } else {
                holder.root.setGravity(Gravity.START);
                holder.textContentCard.setCardBackgroundColor(ThemeManager.getSurfaceContainerHigh());
                holder.textContentTv.setTextColor(ThemeManager.getOnSurface());
                holder.textContentCard.setStrokeWidth(1);
            }
            //holder 复用会切换「自己 / 对方」底色，而 UiAlpha 的幂等缓存不含底色：
            //不在每次 bind 后重算，首屏新绑定的气泡可能完全没套透明度，复用 holder
            //又会沿用上一轮的颜色，表现为进入页面时气泡颜色/透明度不一致、滑动后才恢复
            UiAlpha.refreshCard(holder.textContentCard);
            if (holder.videoCard != null) UiAlpha.refreshCard(holder.videoCard);

            //服务端下发的撤回事件（msg_type=5）：被撤回的原消息行已就地显示「xx撤回了一条
            //消息」，事件行信息重复，整行折叠成 0 高，避免一条撤回出现两行提示
            //（2026-11-28 实测发现双行，与官方客户端单行口径对齐）。协议保证事件的 seqno
            //大于原消息，事件在列表里则原消息必然也在，折叠不丢信息
            if (msg.type == PrivateMessage.TYPE_RETRACT) {
                holder.root.setVisibility(View.GONE);
                return;
            }

            //被撤回的原消息：本地即时置位（自己撤回，msgStatus=1）或被列表中的撤回事件引用
            //（对方/其他端撤回，bind 时扫描事件）。服务端仍会返回原内容，客户端负责隐藏气泡、
            //就地渲染提示行。早退跳过末尾的长按菜单绑定：已撤回的消息不再提供复制/撤回
            if (msg.msgStatus == 1 || isRetractedByEvent(msg)) {
                holder.tipTv.setVisibility(View.VISIBLE);
                holder.tipTv.setText(msg.name.isEmpty() ? "已撤回" : msg.name + "撤回了一条消息");
                holder.nameTv.setVisibility(View.GONE);
                holder.picMsg.setVisibility(View.GONE);
                holder.videoCard.setVisibility(View.GONE);
                holder.textContentCard.setVisibility(View.GONE);
                return;
            }

            switch (msg.type) {
                case PrivateMessage.TYPE_TEXT:
                    holder.tipTv.setVisibility(View.GONE);
                    holder.picMsg.setVisibility(View.GONE);
                    holder.nameTv.setVisibility(View.VISIBLE);
                    holder.videoCard.setVisibility(View.GONE);
                    holder.textContentCard.setVisibility(View.VISIBLE);

                    if (msg.msg_source >= 8 && msg.msg_source <= 11) {
                        holder.tipTv.setText("此条消息为自动回复");
                        holder.tipTv.setVisibility(View.VISIBLE);
                    }

                    try {
                        String textContent = msg.content.getString("content");
                        //先渲染带链接的文本（点击链接弹「复制/跳转」）
                        final int bubbleColor = msg.uid == selfUid ? ThemeManager.getPrimary() : ThemeManager.getSurfaceContainerHigh();
                        applyTextWithLinks(holder.textContentTv, textContent, bubbleColor);
                        List<PrivateMsgEmotes.Entry> matches = emotes.match(textContent);
                        if (!matches.isEmpty()) {
                            emoteWorker.execute(() -> {
                                if (holder.bindVersion != bind || !ToolsUtil.isHostAlive(context)) return;
                                SpannableStringBuilder content = emoteRenderer.render(textContent, matches, context);
                                emoteUi.execute(() -> {
                                    // 插入/删除会改变 position，而 ViewHolder 复用不一定改变 position。
                                    // 在最终 UI 回调内验证这一轮绑定，而不是在线程池读取旧下标。
                                    if (holder.bindVersion == bind && ToolsUtil.isHostAlive(context)) {
                                        //表情渲染后仍要给其中的链接加可点击 span
                                        linkifySpannable(content, context, bubbleColor);
                                        holder.textContentTv.setText(content);
                                    }
                                });
                            });
                        }
                    } catch (JSONException e) {
                        Log.e("PrivateMsgAdapter", e.toString());
                    }
                    break;
                case PrivateMessage.TYPE_FACE: // 结构同图片消息
                case PrivateMessage.TYPE_PIC:
                    holder.picMsg.setVisibility(View.VISIBLE);
                    holder.tipTv.setVisibility(View.GONE);
                    holder.nameTv.setVisibility(View.VISIBLE);
                    holder.textContentCard.setVisibility(View.GONE);
                    holder.videoCard.setVisibility(View.GONE);
                    try {
                        String picUrl = msg.content.getString("url");
                        Glide.with(BiliTerminal.context)
                                .asDrawable()
                                .load(GlideUtil.url(picUrl))
                                .transition(GlideUtil.getTransitionOptions())
                                //聊天行缩略图按 256px 解码：SIZE_ORIGINAL 会按原图全尺寸解码（32 位内存红线）
                                .override(256)
                                .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                                .into(holder.picMsg);
                        holder.picMsg.setOnClickListener(view -> {
                            ArrayList<String> imageList = new ArrayList<>();
                            try {
                                imageList.add(msg.content.getString("url"));
                            } catch (JSONException e) {
                                Log.e("PrivateMsgAdapter", e.toString());
                            }
                            Intent intent = new Intent(context, ImageViewerActivity.class);
                            intent.putStringArrayListExtra("imageList", imageList);
                            context.startActivity(intent);
                        });
                    } catch (JSONException e) {
                        Log.e("PrivateMsgAdapter", e.toString());
                    }
                    break;
                case PrivateMessage.TYPE_VIDEO:
                    holder.videoCard.setVisibility(View.VISIBLE);
                    holder.nameTv.setVisibility(View.VISIBLE);
                    holder.picMsg.setVisibility(View.GONE);
                    holder.textContentCard.setVisibility(View.GONE);
                    holder.tipTv.setVisibility(View.GONE);
                    //封面默认可见：复用上一个无 thumb 被 GONE 的 holder 后封面会永久消失
                    holder.videoCover.setVisibility(View.VISIBLE);
                    long aid = msg.content.optLong("id", 0);
                    String cardBvid = msg.content.optString("bvid", "").trim();
                    int cardSource = msg.content.optInt("source", 0);

                    Glide.with(BiliTerminal.context)
                            .asDrawable()
                            .load(GlideUtil.url(msg.content.optString("thumb")))
                            .transition(GlideUtil.getTransitionOptions())
                            .format(DecodeFormat.PREFER_RGB_565)
                            .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                            .into(holder.videoCover);
                    if (!msg.content.has("thumb")) holder.videoCover.setVisibility(View.GONE);

                    //分享卡片（msg_type=7）带 source=5 或 bvid：老视频的 av 号也可能小于 10 亿，
                    //不能再用 aid 大小猜"视频/图文"，否则 av170001 会被当成 opus 打开
                    holder.videoCard.setOnClickListener(view -> CenterThreadPool.run(() -> {
                        if (cardSource == 5 || !TextUtils.isEmpty(cardBvid)) {
                            TerminalContext.getInstance().enterVideoDetailPage(context, aid, cardBvid, "video");
                        } else if (aid >= 1000000000L) {
                            TerminalContext.getInstance().enterVideoDetailPage(context, aid, "", "video");
                        } else if (aid > 0) {
                            TerminalContext.getInstance().enterOpusDetailPage(context, aid);
                        }
                    }));

                    holder.upNameTv.setText(msg.content.optString("author", ""));
                    holder.videoTitleTv.setText(msg.content.optString("title", ""));
                    break;
                case PrivateMessage.TYPE_SYSTEM:
                    holder.tipTv.setVisibility(View.VISIBLE);
                    holder.nameTv.setVisibility(View.GONE);
                    holder.picMsg.setVisibility(View.GONE);
                    holder.videoCard.setVisibility(View.GONE);
                    holder.textContentCard.setVisibility(View.GONE);
                    //content_array 可能为 null 或空：直接 get(0) 会 NPE/越界，崩掉整个私信列表
                    if (msg.content_array != null && msg.content_array.length() > 0
                            && msg.content_array.optJSONObject(0) != null) {
                        holder.tipTv.setText(msg.content_array.optJSONObject(0).optString("text", "系统消息"));
                    } else holder.tipTv.setText("系统消息");
                    break;
                default:
                    holder.textContentCard.setVisibility(View.VISIBLE);
                    holder.textContentTv.setText("暂时无法显示该消息");
                    holder.tipTv.setVisibility(View.GONE);
                    holder.picMsg.setVisibility(View.GONE);
                    holder.nameTv.setVisibility(View.VISIBLE);
                    holder.videoCard.setVisibility(View.GONE);
            }

            //长按气泡弹操作菜单：文本可复制；自己发的消息多一项「撤回」（2026-11-28 新增）。
            //图片/视频气泡也挂长按（仅自己的消息会出菜单）；已撤回消息在上方早退，不会走到这里
            //本轮修复：文本气泡的 TextView 挂了 LinkMovementMethod 会吞掉触摸，
            //父 CardView 收不到长按；把长按也直接挂到真正接收触摸的 TextView 上。
            holder.textContentTv.setOnLongClickListener(view -> {
                showMsgMenu(holder, msg);
                return true;
            });
            holder.textContentCard.setOnLongClickListener(view -> {
                showMsgMenu(holder, msg);
                return true;
            });
            holder.picMsg.setOnLongClickListener(view -> {
                showMsgMenu(holder, msg);
                return true;
            });
            holder.videoCard.setOnLongClickListener(view -> {
                showMsgMenu(holder, msg);
                return true;
            });
        } catch (Exception err) {
            Log.e(PrivateMessage.class.getName(), err.toString());
        }
    }

    /**
     * 该消息是否已被列表中的撤回事件（msg_type=5，content=被撤回消息的 msg_key）撤回。
     *
     * <p>用于「对方/其他端撤回」场景：原消息早已入列（msgStatus 仍为 0、内容可见），
     * 事件经 15s 轮询到达后靠本扫描在重绑时隐藏原内容。协议保证事件 seqno 大于原消息，
     * 事件在列表里则原消息必然也已入列，不会漏判。O(n) 扫描在 bind 期开销可忽略
     * （会话消息量 ≤ 拉取窗口 50 + 增量）。
     */
    private boolean isRetractedByEvent(PrivateMessage msg) {
        if (msg.msgId == 0) return false;
        for (PrivateMessage m : mPrivateMsgList) {
            if (m != null && m.type == PrivateMessage.TYPE_RETRACT && m.retractTargetKey == msg.msgId) {
                return true;
            }
        }
        return false;
    }

    /**
     * 长按消息的操作菜单（AdaptiveDialog 动作列表，圆屏适配由其内部处理）。
     *
     * <p>文本消息人人可复制（他人文本此前是长按直接进复制页，现统一收进菜单）；
     * 自己发的消息多一项「撤回」，已撤回的不重复提供。图片/视频消息只有自己的
     * 才出菜单（撤回），别人的没有任何可操作项、静默不弹。
     */
    private void showMsgMenu(ViewHolder holder, PrivateMessage msg) {
        int position = holder.getAdapterPosition();
        if (position == RecyclerView.NO_POSITION) return;
        if (selfUid == -1) selfUid = SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, -1);
        List<String> actions = new ArrayList<>(2);
        if (msg.type == PrivateMessage.TYPE_TEXT) actions.add("复制");
        if (msg.uid == selfUid && msg.msgStatus != 1) actions.add("撤回");
        if (actions.isEmpty()) return;
        //回调参数是 Builder 里那个 Dialog 本体，先 dismiss 再执行动作
        new AdaptiveDialog.Builder(context)
                .setTitle("消息操作")
                .setItems(actions.toArray(new String[0]), (dialog, which) -> {
                    dialog.dismiss();
                    if ("复制".equals(actions.get(which))) {
                        try {
                            Intent intent = new Intent(context, CopyTextActivity.class);
                            intent.putExtra("content", msg.content.getString("content"));
                            context.startActivity(intent);
                        } catch (Exception err) {
                            Log.e("PrivateMsgAdapter", err.toString());
                        }
                    } else if ("撤回".equals(actions.get(which))) {
                        retractMsg(msg, position);
                    }
                })
                .show();
    }

    /**
     * 撤回自己发的一条消息：gRPC SendMsg msg_type=5、content=目标 msgKey（参照 PiliPlus）。
     * 成功后本地把 msgStatus 置 1 并重绑该行（立即反馈），15s 定时刷新再以服务端状态兜底。
     */
    private void retractMsg(PrivateMessage msg, int position) {
        if (talkerUid <= 0 || msg.msgId <= 0) {
            MsgUtil.showMsg("撤回失败：消息信息不完整");
            return;
        }
        CenterThreadPool.run(() -> {
            ImGrpcApi.Result result = ImGrpcApi.retractMsg(
                    SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0),
                    talkerUid, msg.msgId);
            if (!(context instanceof Activity)) return;
            ((Activity) context).runOnUiThread(() -> {
                if (result.success) {
                    msg.msgStatus = 1;
                    notifyItemChanged(position);
                    MsgUtil.showMsg("已撤回");
                } else {
                    MsgUtil.showMsg("撤回失败：" + result.message);
                }
            });
        });
    }

    /**
     * 头部插入（加载更多历史消息），返回实际插入条数。
     * 返回条数供调用方恢复滚动位置：stackFromEnd 列表在头部插入后视口会跳走，
     * 需用 scrollToPositionWithOffset 把视口停回原处，才能继续向上翻历史。
     */
    public int addItem(ArrayList<PrivateMessage> list) {
        if (list == null || list.isEmpty())
            return 0;
        //头部插入去重（用户反馈 2026-11-07：发消息偶发连弹多条重复）：
        //翻页游标与服务端返回窗口在边界可能重叠，按 msgSeqno 过滤已存在的消息
        java.util.Set<Long> seen = new java.util.HashSet<>();
        for (PrivateMessage m : mPrivateMsgList) seen.add(keyOf(m));
        ArrayList<PrivateMessage> fresh = new ArrayList<>(list.size());
        for (PrivateMessage m : list) {
            if (m != null && seen.add(keyOf(m))) fresh.add(m);
        }
        if (fresh.isEmpty()) return 0;
        mPrivateMsgList.addAll(0, fresh);
        this.notifyItemRangeInserted(0, fresh.size());
        return fresh.size();
    }

    /**
     * 消息时间（用户反馈 2026-11-07：私信看不到发送时间）。
     *
     * <p>只在与上一条间隔超过 5 分钟时显示，连续对话不会每行都顶一行时间；
     * 第一行总是显示。
     */
    private void bindTime(ViewHolder holder, int position, PrivateMessage msg) {
        if (holder.timeTv == null) return;
        long ts = msg.timestamp;
        if (ts <= 0) {
            holder.timeTv.setVisibility(View.GONE);
            return;
        }
        long prev = 0;
        if (position > 0 && mPrivateMsgList.get(position - 1) != null) {
            prev = mPrivateMsgList.get(position - 1).timestamp;
        }
        boolean show = position == 0 || prev <= 0 || ts - prev >= 300;
        if (!show) {
            holder.timeTv.setVisibility(View.GONE);
            return;
        }
        holder.timeTv.setText(formatTime(ts));
        holder.timeTv.setVisibility(View.VISIBLE);
    }

    /** 今天 HH:mm / 昨天 HH:mm / 今年 MM-dd HH:mm / 更早 yyyy-MM-dd HH:mm */
    private static String formatTime(long seconds) {
        java.util.Calendar now = java.util.Calendar.getInstance();
        java.util.Calendar t = java.util.Calendar.getInstance();
        t.setTimeInMillis(seconds * 1000L);
        boolean sameYear = now.get(java.util.Calendar.YEAR) == t.get(java.util.Calendar.YEAR);
        String hm = String.format(java.util.Locale.CHINA, "%02d:%02d",
                t.get(java.util.Calendar.HOUR_OF_DAY), t.get(java.util.Calendar.MINUTE));
        if (sameYear && now.get(java.util.Calendar.DAY_OF_YEAR) == t.get(java.util.Calendar.DAY_OF_YEAR))
            return hm;
        if (sameYear) {
            java.util.Calendar yesterday = java.util.Calendar.getInstance();
            yesterday.add(java.util.Calendar.DAY_OF_YEAR, -1);
            if (yesterday.get(java.util.Calendar.DAY_OF_YEAR) == t.get(java.util.Calendar.DAY_OF_YEAR))
                return "昨天 " + hm;
            return String.format(java.util.Locale.CHINA, "%02d-%02d %s",
                    t.get(java.util.Calendar.MONTH) + 1, t.get(java.util.Calendar.DAY_OF_MONTH), hm);
        }
        return String.format(java.util.Locale.CHINA, "%04d-%02d-%02d %s",
                t.get(java.util.Calendar.YEAR), t.get(java.util.Calendar.MONTH) + 1,
                t.get(java.util.Calendar.DAY_OF_MONTH), hm);
    }

    /** 去重键：msgSeqno（每会话内唯一）；解析缺失为 0 时退回 msgId */
    public static long keyOf(PrivateMessage m) {
        return m.msgSeqno != 0 ? m.msgSeqno : m.msgId;
    }

    @Override
    public int getItemCount() {
        return mPrivateMsgList != null ? mPrivateMsgList.size() : 0;
    }
}
