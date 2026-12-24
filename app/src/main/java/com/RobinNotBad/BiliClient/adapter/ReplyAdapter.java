package com.RobinNotBad.BiliClient.adapter;

import static com.RobinNotBad.BiliClient.util.StringUtil.toWan;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.graphics.Color;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.RelativeSizeSpan;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import android.graphics.drawable.Drawable;
import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.drawable.DrawableCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.CopyTextActivity;
import com.RobinNotBad.BiliClient.activity.ImageViewerActivity;
import com.RobinNotBad.BiliClient.activity.reply.ReplyInfoActivity;
import com.RobinNotBad.BiliClient.activity.reply.WriteReplyActivity;
import com.RobinNotBad.BiliClient.activity.user.info.UserInfoActivity;
import com.RobinNotBad.BiliClient.api.PlayerApi;
import com.RobinNotBad.BiliClient.api.ReplyApi;
import com.RobinNotBad.BiliClient.api.VideoInfoApi;
import com.RobinNotBad.BiliClient.listener.OnItemClickListener;
import com.RobinNotBad.BiliClient.model.PlayerData;
import com.RobinNotBad.BiliClient.model.Reply;
import com.RobinNotBad.BiliClient.model.ReplyReaction;
import com.RobinNotBad.BiliClient.model.UserInfo;
import com.RobinNotBad.BiliClient.model.VideoInfo;
import com.RobinNotBad.BiliClient.ui.theme.ThemeApplier;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
import com.RobinNotBad.BiliClient.ui.widget.RadiusBackgroundSpan;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.GlideUtil;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.ReplyTimestampLinker;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.StringUtil;
import com.bumptech.glide.Glide;
import com.bumptech.glide.load.DecodeFormat;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.request.RequestOptions;
import com.google.android.material.button.MaterialButton;

import org.json.JSONException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;

//评论Adapter
//2023-07-22

@SuppressLint("ClickableViewAccessibility")
public class ReplyAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    //点赞图标静态缓存：矢量图无 per-view 状态，共享实例安全（此前每行 bind getDrawable）
    private static Drawable likeIconOn;
    private static Drawable likeIconOff;

    private static Drawable getLikeIcon(Context context, boolean on) {
        if (likeIconOn == null) {
            likeIconOn = ContextCompat.getDrawable(context, R.drawable.icon_reply_like1);
            likeIconOff = ContextCompat.getDrawable(context, R.drawable.icon_reply_like0);
        }
        if (!on) return likeIconOff;
        //激活态图标矢量 fill 是白色，主题强调色在运行时套（缓存的是原始 drawable，
        //每次返回一个独立 tinted 副本，换主题后不会残留旧色）
        Drawable tinted = DrawableCompat.wrap(likeIconOn.getConstantState().newDrawable().mutate());
        DrawableCompat.setTint(tinted, ThemeManager.getPrimary());
        return tinted;
    }

    public boolean isDetail = false;
    public boolean isManager = false;
    public long count = -1;
    private long reportedTotal = -1;
    private int loadedRoots = -1, loadedPreviews = -1;

    public void setLoadedCounts(long total, int roots, int previews) {
        if (reportedTotal == total && loadedRoots == roots && loadedPreviews == previews) return;
        reportedTotal = total;
        loadedRoots = roots;
        loadedPreviews = previews;
        notifyItemChanged(0);
    }
    /**
     * 从消息跳转进来时要高亮的子评论 rpid（-1 表示无）。
     *
     * <p>为什么要单独标出来：B 站 {@code reply/main} 收到子评论 rpid 作为 seek_rpid 时，
     * 会把它排在主评论预览的第一位，但列表长得一模一样，用户仍要自己找。
     */
    public long seekChildRpid = -1;
    final Context context;
    final ArrayList<Reply> replyList;
    final long oid;
    final long up_mid;
    final long root;
    final int type;
    public int sort;
    public final int replyType;
    OnItemClickListener listener;
    private final HashSet<Long> pendingReactionIds = new HashSet<>();

    public ReplyAdapter(Context context, ArrayList<Reply> replyList, long oid, long root, int type, int sort,
                        long up_mid) {
        this.context = context;
        this.replyList = replyList;
        this.oid = oid;
        this.root = root;
        this.type = type;
        this.sort = sort;
        this.replyType = type;
        this.up_mid = up_mid;
    }

    public void setOnSortSwitchListener(OnItemClickListener listener) {
        this.listener = listener;
    }

    /**
     * 找 adapterPos 这层楼里 rpid 对应的子评论 View，供调用方做像素级滚动定位。
     *
     * <p>子评论渲染在一层 LinearLayout 里、不是独立 item，所以只能拿到 View 再按坐标滚，
     * 用 {@code scrollToPosition} 是定位不到具体哪一行的。
     *
     * @return 找不到（还没 bind、或这条子评论不在预览里）返回 null
     */
    public View findChildRow(RecyclerView recyclerView, int adapterPos, long rpid) {
        if (recyclerView == null || rpid <= 0) return null;
        RecyclerView.ViewHolder vh = recyclerView.findViewHolderForAdapterPosition(adapterPos);
        if (!(vh instanceof ReplyHolder)) return null;
        LinearLayout container = ((ReplyHolder) vh).childReplies;
        if (container == null) return null;
        for (int i = 0; i < container.getChildCount(); i++) {
            View row = container.getChildAt(i);
            if (row.getVisibility() != View.VISIBLE) continue;
            Object tag = row.getTag(R.id.tag_child_rpid);
            if (tag instanceof Long && (Long) tag == rpid) return row;
        }
        return null;
    }

    /**
     * 目标子评论高亮：底色 1 秒渐隐（参照 PiliPlus 的 colorAnimController）。
     *
     * <p>必须先取消旧动画：holder 会复用，上一行的渐隐还在跑时会把刚绑定到这行的
     * 别的内容也染上色。
     *
     * <p>用 ValueAnimator + ArgbEvaluator 而不是 {@code ObjectAnimator.ofArgb}：后者是 API 21
     * 才有的静态方法，本项目 minSdk 19 且没开 desugaring，Android 4.4/5.0 上会在 onBindViewHolder
     * 里抛 NoSuchMethodError（线上 MiKidsWatch 4.4.4 已复现 3 次，滚到目标子评论必崩）。
     * ValueAnimator 与 ArgbEvaluator 都是 API 11，全版本一份实现，不再分叉。
     *
     * <p><b>必须用 {@code ofObject} 而不是 {@code ofFloat} + setEvaluator</b>：
     * {@link ArgbEvaluator#evaluate(float, Object, Object)} 会把起止值强转成 {@link Integer}；
     * 若用 ofFloat，传给它的起止值是 Float，首帧就抛
     * {@code ClassCastException: Float cannot be cast to Integer}（2026-11-28 线上崩溃）。
     */
    private void bindSeekHighlight(TextView textView, boolean highlight) {
        ValueAnimator running = (ValueAnimator) textView.getTag(R.id.tag_color_anim);
        if (running != null) {
            running.cancel();
            textView.setTag(R.id.tag_color_anim, null);
        }
        if (!highlight) {
            textView.setBackgroundColor(Color.TRANSPARENT);
            return;
        }
        final int fromColor = (ThemeManager.getPrimary() & 0x00FFFFFF) | 0x66000000;
        final int toColor = ThemeManager.getPrimary() & 0x00FFFFFF;
        ValueAnimator anim = ValueAnimator.ofObject(new ArgbEvaluator(), fromColor, toColor);
        anim.setDuration(1000);
        anim.addUpdateListener(a ->
                textView.setBackgroundColor((Integer) a.getAnimatedValue()));
        textView.setTag(R.id.tag_color_anim, anim);
        anim.start();
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        if (viewType == 0) {
            View view = LayoutInflater.from(this.context).inflate(R.layout.cell_reply_action, parent, false);
            return new WriteReply(view);
        } else {
            View view = LayoutInflater.from(this.context).inflate(R.layout.cell_reply_list, parent, false);
            //行内强调色（UP主标识/展开箭头）跟随主题色；主题变化需重进页面，按 holder 创建时应用一次
            ThemeApplier.apply(view);
            return new ReplyHolder(view);
        }
    }

    @SuppressLint("SetTextI18n")
    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, @SuppressLint("RecyclerView") int position) {
        if (holder instanceof WriteReply) {
            WriteReply writeReply = (WriteReply) holder;
            writeReply.write_reply.setOnClickListener(view -> {
                Intent intent = new Intent();
                intent.setClass(context, WriteReplyActivity.class);
                intent.putExtra("oid", oid);
                intent.putExtra("rpid", root);
                intent.putExtra("parent", root);
                intent.putExtra("parentSender", "");
                intent.putExtra("replyType", replyType);
                context.startActivity(intent);
            });
            String[] sorts = {"时间排序", "热度排序", "时间排序", "热度排序"};
            TextView label = writeReply.count_label;
            label.setOnClickListener(null);
            label.setClickable(false);
            label.setFocusable(false);
            if (isDetail) {
                // 评论详情页也显示排序按钮；楼中楼接口没有 sort 参数，排序由页面本地做
                writeReply.sort.setVisibility(View.VISIBLE);
                writeReply.count_label.setVisibility(View.GONE);
            } else {
                label.setVisibility(View.VISIBLE);
                label.setText(count >= 0 ? "共" + count + "条评论" : context.getString(R.string.reply_count_unknown));
                if (loadedRoots >= 0 && loadedPreviews >= 0 && SharedPreferencesUtil.getBoolean(
                        SharedPreferencesUtil.FOLDED_REPLY_HINT, false)) {
                    String totals = reportedTotal >= 0 ? "共" + reportedTotal + "条评论"
                            : context.getString(R.string.reply_count_unknown);
                    String counts = context.getString(R.string.reply_loaded_counts, loadedRoots, loadedPreviews);
                    label.setText(totals + "\n" + counts + " · " + context.getString(R.string.reply_count_details));
                    label.setFocusable(true);
                    label.setOnClickListener(v -> MsgUtil.showDialogWithWhy(context,
                            context.getString(R.string.folded_reply_hint_title), totals + "\n" + counts,
                            context.getString(R.string.folded_reply_hint_reason)));
                }
            }
            writeReply.sort.setText(sorts[Math.max(Math.min(sort, sorts.length - 1), 0)]);
            writeReply.sort.setOnClickListener(view -> {
                if (this.listener != null)
                    listener.onItemClick(0);
                writeReply.sort.setText(sorts[Math.max(Math.min(sort, sorts.length - 1), 0)]);
            });
        }
        if (holder instanceof ReplyHolder) {
            int realPosition;
            if (isDetail) {
                realPosition = position != 0 ? position - 1 : 0;
            } else {
                realPosition = position - 1;
            }
            if (realPosition < 0 || realPosition >= replyList.size())
                return;

            ReplyHolder replyHolder = (ReplyHolder) holder;
            Reply reply = replyList.get(realPosition);
            replyHolder.boundReply = reply;
            if (reply == null || reply.sender == null) {
                replyHolder.boundReply = null;
                return;
            }

            if (!GlideUtil.url(reply.sender.avatar).equals(replyHolder.lastAvatarUrl)) {
                replyHolder.lastAvatarUrl = GlideUtil.url(reply.sender.avatar);
                Glide.with(BiliTerminal.context).asDrawable().load(GlideUtil.url(reply.sender.avatar))
                        .transition(GlideUtil.getTransitionOptions())
                        .placeholder(R.mipmap.akari)
                        .apply(RequestOptions.circleCropTransform())
                        .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                        .into(replyHolder.replyAvatar);
            }

            UserInfo sender = reply.sender;
            SpannableStringBuilder name_str = new SpannableStringBuilder();

            // 大会员红字（无红名或关闭开关时要恢复默认色，否则复用后普通用户名残留粉色）
            if (!TextUtils.isEmpty(sender.vip_nickname_color)
                    && !SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.NO_VIP_COLOR, false))
                replyHolder.userName.setTextColor(StringUtil.parseVipColor(sender.vip_nickname_color));
            else
                replyHolder.userName.setTextColor(replyHolder.defaultNameColor);

            // up主标识
            if (sender.mid == up_mid) {
                name_str.append(" UP ");
                name_str.append(reply.sender.name);
                name_str.setSpan(
                        new RadiusBackgroundSpan(2, (int) context.getResources().getDimension(R.dimen.round_small),
                                Color.WHITE, Color.rgb(207, 75, 95)),
                        0, 4, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                name_str.setSpan(new RelativeSizeSpan(0.8f), 0, 4, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else
                name_str.append(sender.name);
            int last_length = name_str.length();
            name_str.append(" ").append(String.valueOf(sender.level));
            if (sender.is_senior_member == 1)
                name_str.append("+");
            name_str.setSpan(StringUtil.getLevelBadge(context, sender), last_length + 1, name_str.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);

            // 等级
            if (!TextUtils.isEmpty(sender.medal_name)) {
                last_length = name_str.length();
                name_str.append("  ").append(sender.medal_name).append("Lv").append(String.valueOf(sender.medal_level))
                        .append(" ");
                name_str.setSpan(
                        new RadiusBackgroundSpan(2, (int) context.getResources().getDimension(R.dimen.round_small),
                                Color.WHITE, Color.argb(140, 158, 186, 232)),
                        last_length + 1, name_str.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                name_str.setSpan(new RelativeSizeSpan(0.8f), last_length + 1, name_str.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }

            replyHolder.userName.setText(name_str);

            if (SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.REPLY_MARQUEE_NAME, true)) {
                replyHolder.userName.setSingleLine(true);
                replyHolder.userName.setMaxLines(1);
            } else {
                replyHolder.userName.setSingleLine(false);
                replyHolder.userName.setMaxLines(3);
            }

            //评论时间戳（1.4.5）：视频评论里高亮并可点，点一下跳到对应播放位置；
        //文章/动态评论只高亮（没有"跳到视频位置"的语义）
        if (SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.REFIX_REPLY_TIMESTAMP_LINK, true)) {
            final boolean videoReply = replyType == ReplyApi.REPLY_TYPE_VIDEO && oid > 0;
            CharSequence linked = ReplyTimestampLinker.apply(reply.message,
                    videoReply ? seconds -> jumpToReplyTimestamp(seconds) : null);
            replyHolder.message.setText(linked);
            replyHolder.message.setMovementMethod(videoReply
                    ? android.text.method.LinkMovementMethod.getInstance() : null);
        } else {
            replyHolder.message.setText(reply.message);
        }
            //长按评论：开关开启时弹操作菜单（并在菜单「复制」里呼出复制页），关闭时保留旧的长按复制。
            //holder 会复用，上一行绑定挂过的监听不会自动消失；必须先清干净再按当前开关挂，
            //否则「关掉菜单 + copy_enable=false」时 StringUtil.setCopy 直接 return，旧菜单监听残留，
            //复用后长按仍弹菜单（审核 #2）。
            replyHolder.message.setOnLongClickListener(null);
            if (SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.REPLY_LONG_CLICK_MENU, false)) {
                replyHolder.message.setOnLongClickListener(
                        view -> showReplyActionMenu(replyHolder, reply));
            } else {
                StringUtil.setCopy(replyHolder.message);
            }
            replyHolder.message.setOnTouchListener(StringUtil.CLICKABLE_SPAN_TOUCH_LISTENER);

            renderReaction(replyHolder, reply);

            if (reply.childCount != 0 && !(realPosition == 0 && isDetail)) {
                replyHolder.childReplyCard.setVisibility(View.VISIBLE);

                if (reply.upReplied)
                    replyHolder.childCount.setText("UP主在内 共" + reply.childCount + "条回复");
                else
                    replyHolder.childCount.setText("共" + reply.childCount + "条回复");

                if (reply.childMsgList != null && replyHolder.childReplies != null) {
                    int childCount = reply.childMsgList.size();
                    int existingViewCount = replyHolder.childReplies.getChildCount();

                    for (int i = 0; i < childCount; i++) {
                        Reply child = reply.childMsgList.get(i);
                        if (child == null || child.sender == null)
                            continue;

                        SpannableStringBuilder childMsg = new SpannableStringBuilder();
                        if (child.sender.mid == up_mid) {
                            childMsg.append(" UP ");
                            childMsg.append(child.sender.name);
                            childMsg.setSpan(new RadiusBackgroundSpan(2,
                                    (int) context.getResources().getDimension(R.dimen.round_small), Color.WHITE,
                                    Color.rgb(207, 75, 95)), 0, 4, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                            childMsg.setSpan(new RelativeSizeSpan(0.8f), 0, 4, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                        } else
                            childMsg.append(child.sender.name);

                        childMsg.append("：").append(child.message);

                        TextView textView;
                        if (i < existingViewCount) {
                            textView = (TextView) replyHolder.childReplies.getChildAt(i);
                            textView.setVisibility(View.VISIBLE);
                        } else {
                            @SuppressLint("InflateParams")
                            TextView newTextView = (TextView) LayoutInflater.from(context)
                                    .inflate(R.layout.cell_reply_child, null);
                            replyHolder.childReplies.addView(newTextView);
                            textView = newTextView;
                        }
                        textView.setText(childMsg);
                        //把 rpid 挂在行上，供 scrollToChildRow 精确定位到某一行
                        textView.setTag(R.id.tag_child_rpid, child.rpid);
                        //目标子评论（消息跳转进来那条）：1 秒底色渐隐，参照 PiliPlus 的 colorAnim
                        bindSeekHighlight(textView, child.rpid == seekChildRpid && seekChildRpid > 0);
                    }

                    for (int i = childCount; i < existingViewCount; i++) {
                        replyHolder.childReplies.getChildAt(i).setVisibility(View.GONE);
                    }
                } else if (replyHolder.childReplies != null) {
                    //childMsgList 为 null（未预取楼中楼）时不能留着上一次 bind 的子视图，
                    //否则会显示别人的楼中楼内容
                    for (int i = 0; i < replyHolder.childReplies.getChildCount(); i++) {
                        replyHolder.childReplies.getChildAt(i).setVisibility(View.GONE);
                    }
                }
            } else
                replyHolder.childReplyCard.setVisibility(View.GONE);

            if (reply.upLiked)
                replyHolder.upLiked.setVisibility(View.VISIBLE);
            else
                replyHolder.upLiked.setVisibility(View.GONE);

            replyHolder.pubDate.setText(reply.pubTime);

            if (reply.pictureList != null && !reply.pictureList.isEmpty()) {
                replyHolder.imageCard.setVisibility(View.VISIBLE);
                replyHolder.imageCount.setVisibility(View.VISIBLE);

                String firstImageUrl = GlideUtil.url(reply.pictureList.get(0));
                if (!firstImageUrl.equals(replyHolder.lastImageUrl)) {
                    replyHolder.lastImageUrl = firstImageUrl;
                    if (firstImageUrl.endsWith(".gif")) {
                        //GIF 配图缩略图只解码首帧：动画逐帧重绘在列表里太贵（点开看图页仍是动图）
                        Glide.with(BiliTerminal.context).asBitmap().load(firstImageUrl)
                                .placeholder(R.mipmap.placeholder)
                                .format(DecodeFormat.PREFER_RGB_565)
                                .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                                .into(replyHolder.imageCard);
                    } else {
                        Glide.with(BiliTerminal.context).asDrawable().load(firstImageUrl)
                                .transition(GlideUtil.getTransitionOptions())
                                .placeholder(R.mipmap.placeholder)
                                .format(DecodeFormat.PREFER_RGB_565)
                                .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                                .into(replyHolder.imageCard);
                    }
                }

                replyHolder.imageCount.setText("共" + reply.pictureList.size() + "张图片");
                replyHolder.imageCard.setOnClickListener(view -> {
                    Intent intent = new Intent();
                    intent.setClass(context, ImageViewerActivity.class);
                    intent.putExtra("imageList", reply.pictureList);
                    context.startActivity(intent);
                });
            } else {
                replyHolder.imageCount.setVisibility(View.GONE);
                replyHolder.imageCard.setVisibility(View.GONE);
            }

            replyHolder.childReplyCard.setOnClickListener(view -> startReplyInfoActivity(reply));
            if (!isDetail) {
                replyHolder.itemView.setOnClickListener((view) -> startReplyInfoActivity(reply));
                replyHolder.message.setOnClickListener((view) -> startReplyInfoActivity(reply));
            }

            replyHolder.replyAvatar.setOnClickListener(view -> {
                Intent intent = new Intent();
                intent.setClass(context, UserInfoActivity.class);
                intent.putExtra("mid", reply.sender.mid);
                context.startActivity(intent);
            });

            replyHolder.likeCount.setOnClickListener(view -> submitReaction(replyHolder, reply, ReplyReaction.LIKE));
            replyHolder.dislikeBtn.setOnClickListener(supportsDislike()
                    ? view -> submitReaction(replyHolder, reply, ReplyReaction.DISLIKE) : null);

            // 删除按钮
            if (isManager || reply.sender.mid == SharedPreferencesUtil.getLong("mid", 0)) {
                View.OnClickListener onDeleteClick = view -> MsgUtil.showMsg("长按删除");
                replyHolder.item_reply_delete.setOnClickListener(onDeleteClick);
                View.OnLongClickListener onDeleteLongClick = new View.OnLongClickListener() {
                    private int longClickPosition = -1;
                    private long longClickTime = -1;

                    @Override
                    public boolean onLongClick(View view) {
                        long currentTime = System.currentTimeMillis();
                        if (longClickPosition == realPosition && currentTime - longClickTime < 6000) {
                            //两次长按都命中后，才走真正的删除（与菜单「删除」共用同一段执行逻辑）
                            longClickPosition = -1;
                            performDeleteReply(reply.rpid);
                        } else {
                            longClickPosition = realPosition;
                            longClickTime = currentTime;
                            MsgUtil.showMsg("再次长按删除");
                        }
                        return true;
                    }
                };
                replyHolder.item_reply_delete.setOnLongClickListener(onDeleteLongClick);
                replyHolder.item_reply_delete.setVisibility(View.VISIBLE);
            } else
                replyHolder.item_reply_delete.setVisibility(View.GONE);

            // 置顶按钮：只有评论区管理员（UP 主/合作稿 staff）可见，且只能对一级评论操作
            //（服务端对子评论回 12030，这里就不给入口）。最终权限以服务端判定为准。
            if (isManager && reply.parent == 0) {
                replyHolder.item_reply_top.setText(reply.isTop ? "取消置顶" : "置顶");
                replyHolder.item_reply_top.setOnClickListener(view -> {
                    boolean top = !reply.isTop;
                    new AdaptiveDialog.Builder(context)
                            .setTitle(top ? "置顶评论" : "取消置顶")
                            .setMessage(top ? "确定将这条评论置顶吗？每个评论区只有一个置顶位。"
                                    : "确定取消这条评论的置顶吗？")
                            .setPositiveButton(top ? "置顶" : "取消置顶", (dialog, which) -> setReplyTop(reply, top))
                            .setNegativeButton("取消", null)
                            .show();
                });
                replyHolder.item_reply_top.setVisibility(View.VISIBLE);
            } else
                replyHolder.item_reply_top.setVisibility(View.GONE);

            // 回复按钮
            replyHolder.replyBtn.setOnClickListener(view -> {
                boolean noParent = isDetail && realPosition == 0;
                Intent intent = new Intent();
                intent.setClass(context, WriteReplyActivity.class);
                intent.putExtra("oid", oid);
                intent.putExtra("rpid", isDetail ? root : reply.rpid);
                intent.putExtra("parent", noParent ? root : reply.rpid);
                intent.putExtra("replyType", replyType);
                intent.putExtra("pos", realPosition);
                if (root != 0 && !noParent)
                    intent.putExtra("parentSender", reply.sender.name);
                else
                    intent.putExtra("parentSender", "");
                context.startActivity(intent);
            });

            //「长按评论弹操作菜单」开启时隐藏评论旁的操作按钮（踩/删除/置顶/回复），
            //但保留点赞按钮——点赞数要能看到，且菜单里也留着点赞项。监听器仍保留，菜单用
            //performClick 复用它们。关闭时 delete/top 由上面各自的权限分支恢复，
            //dislike/reply 走下方 else 显式恢复（holder 复用不重新 inflate，布局默认值靠不住）。
            if (SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.REPLY_LONG_CLICK_MENU, false)) {
                replyHolder.dislikeBtn.setVisibility(View.GONE);
                replyHolder.item_reply_delete.setVisibility(View.GONE);
                replyHolder.item_reply_top.setVisibility(View.GONE);
                replyHolder.replyBtn.setVisibility(View.GONE);
            } else {
                replyHolder.dislikeBtn.setVisibility(supportsDislike() ? View.VISIBLE : View.GONE);
                replyHolder.replyBtn.setVisibility(View.VISIBLE);
            }
        }
    }

    private boolean supportsDislike() {
        return replyType == ReplyApi.REPLY_TYPE_VIDEO && oid > 0;
    }

    private void renderReaction(ReplyHolder holder, Reply reply) {
        boolean pending = pendingReactionIds.contains(reply.rpid);
        holder.likeCount.setEnabled(!pending);
        holder.dislikeBtn.setEnabled(!pending && supportsDislike());
        holder.likeCount.setText(toWan(reply.likeCount));
        holder.likeCount.setTextColor(reply.liked ? ThemeManager.getPrimary() : Color.WHITE);
        holder.likeCount.setCompoundDrawablesWithIntrinsicBounds(
                getLikeIcon(context, reply.liked), null, null, null);
        holder.dislikeBtn.setSelected(reply.disliked);
        holder.dislikeBtn.setContentDescription(reply.disliked ? "取消点踩" : "点踩");
        if (reply.disliked) holder.dislikeBtn.setColorFilter(ThemeManager.getPrimary());
        else holder.dislikeBtn.clearColorFilter();
    }

    /** Both the visible buttons and the long-press menu use the same guarded action. */
    private void submitReaction(ReplyHolder holder, Reply reply, ReplyReaction button) {
        if (holder.boundReply != reply || !(context instanceof Activity) || oid <= 0 || reply.rpid <= 0
                || (button == ReplyReaction.DISLIKE && !supportsDislike())) return;
        Activity activity = (Activity) context;
        long mid = NetWorkUtil.getLoginMid();
        long generation = NetWorkUtil.getAccountGeneration();
        if (!NetWorkUtil.isCurrentReadAccount(mid, generation)) {
            MsgUtil.showMsg("还没有登录喵~");
            return;
        }
        long rpid = reply.rpid;
        if (!pendingReactionIds.add(rpid)) return;
        int action = ReplyReaction.fromFlags(reply.liked, reply.disliked).actionFor(button);
        String label = (action == 0 ? "取消" : "") + (button == ReplyReaction.DISLIKE ? "点踩" : "点赞");
        renderReaction(holder, reply);
        CenterThreadPool.run(() -> {
            int code;
            try {
                code = ReplyApi.reactToReply(oid, rpid, replyType, button, action, mid, generation);
            } catch (IOException | JSONException | IllegalArgumentException ignored) {
                code = -1;
            }
            final int result = code;
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) {
                    pendingReactionIds.remove(rpid);
                    return;
                }
                boolean sameAccount = NetWorkUtil.isCurrentReadAccount(mid, generation);
                onReactionResult(rpid, button, action, result == 0, sameAccount);
                if (sameAccount) MsgUtil.showMsg(label + (result == 0 ? "成功" : "失败"));
            });
        });
    }

    // A refresh can replace Reply objects while the request is in flight. Resolve by ID on the UI thread.
    void onReactionResult(long rpid, ReplyReaction button, int action, boolean success, boolean sameAccount) {
        pendingReactionIds.remove(rpid);
        for (int index = 0; index < replyList.size(); index++) {
            Reply row = replyList.get(index);
            if (row == null || row.rpid != rpid) continue;
            if (success && sameAccount) {
                ReplyReaction before = ReplyReaction.fromFlags(row.liked, row.disliked);
                ReplyReaction after = before.afterSuccess(button, action);
                // If the refresh already saw the result, before == after and the count is unchanged.
                row.likeCount = before.likeCountAfter(after, row.likeCount);
                row.liked = after == ReplyReaction.LIKE;
                row.disliked = after == ReplyReaction.DISLIKE;
            }
            notifyItemChanged(isDetail && index == 0 ? 0 : index + 1);
            return;
        }
    }

    /**
     * 长按评论弹出的操作菜单（「长按评论弹操作菜单」开关开启时使用）。
     *
     * <p>删除/置顶走各自的确认对话框后再调用经过验证的执行逻辑
     * （赞/踩复用同一个请求和界面状态更新入口；
     * 删除复用 {@link #performDeleteReply}，置顶复用 {@link #setReplyTop}），
     * 避免复制一份逻辑产生行为漂移。菜单在用户运行时点击时才弹，此时 onBind 已执行完。
     *
     * <p>「复制」特意打开 {@link CopyTextActivity}（本应用自带的文字复制页）而非调用系统文本选择，
     * 因为长按事件已被本菜单拦截，这样既保留原复制入口又不与菜单抢长按手势。
     */
    private boolean showReplyActionMenu(ReplyHolder holder, Reply reply) {
        final ArrayList<String> actions = new ArrayList<>();
        actions.add("复制");
        actions.add("回复");
        actions.add(reply.liked ? "取消点赞" : "点赞");
        if (supportsDislike()) actions.add(reply.disliked ? "取消点踩" : "点踩");
        final boolean canDelete = isManager || reply.sender.mid == SharedPreferencesUtil.getLong("mid", 0);
        if (canDelete) actions.add("删除");
        final boolean canTop = isManager && reply.parent == 0;
        if (canTop) actions.add(reply.isTop ? "取消置顶" : "置顶");

        new AdaptiveDialog.Builder(context)
                .setTitle("评论操作")
                .setItems(actions.toArray(new String[0]), (dialog, which) -> {
                    String action = actions.get(which);
                    if (action.equals("复制")) {
                        Intent intent = new Intent(context, CopyTextActivity.class);
                        //reply.message 是 CharSequence（时间戳高亮后是 Spannable），直接 putExtra
                        //塞不进去，复制页拿到 null 会 finish()，表现为「点了复制没反应」。必须转 String。
                        intent.putExtra("content", String.valueOf(reply.message));
                        context.startActivity(intent);
                    } else if (action.equals("回复")) {
                        holder.replyBtn.performClick();
                    } else if (action.equals("点赞") || action.equals("取消点赞")) {
                        submitReaction(holder, reply, ReplyReaction.LIKE);
                    } else if (action.equals("点踩") || action.equals("取消点踩")) {
                        submitReaction(holder, reply, ReplyReaction.DISLIKE);
                    } else if (action.equals("删除")) {
                        //必须先弹确认框，确认后才删。此前连调两次 performLongClick 去命中
                        //「二次长按」窗口，等于点一次菜单就删，绕过了防误触。置顶按钮本来就带
                        //确认框，所以置顶走 performClick 复用即可；删除这里单独补确认。
                        new AdaptiveDialog.Builder(context)
                                .setTitle("删除评论")
                                .setMessage("确定删除这条评论吗？删除后不可恢复。")
                                .setPositiveButton("删除", (d, w) -> performDeleteReply(reply.rpid))
                                .setNegativeButton("取消", null)
                                .show();
                    } else if (action.equals("置顶") || action.equals("取消置顶")) {
                        holder.item_reply_top.performClick();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
        return true;
    }

    /**
     * 删除评论的真正的执行逻辑：发删除请求、成功后从列表移除并刷新、错误码映射。
     * 由「二次长按确认」与「菜单删除对话框确认」两条路径共用，避免两份逻辑漂移。
     * 调用方必须先各自完成防误触确认（长按两次 / 对话框点确定），本方法不再做确认。
     */
    private void performDeleteReply(long rpid) {
        CenterThreadPool.run(() -> {
            try {
                int result = ReplyApi.deleteReply(oid, rpid, replyType);
                if (result == 0) {
                    ((Activity) context).runOnUiThread(() -> {
                        removeDeletedReply(rpid);
                        MsgUtil.showMsg("删除成功~");
                    });
                } else {
                    String msg = "操作失败：" + result;
                    switch (result) {
                        case -404:
                            msg = "没有这条评论！";
                            break;
                        case -403:
                            msg = "权限不足！";
                            break;
                    }
                    String finalMsg = msg;
                    ((Activity) context).runOnUiThread(() -> MsgUtil.showMsg(finalMsg));
                }
            } catch (Exception e) {
                ((Activity) context).runOnUiThread(() -> MsgUtil.err(e));
            }
        });
    }

    void removeDeletedReply(long rpid) {
        //请求期间列表可能重排，回到主线程后按评论 ID 查找当前位置。
        for (int index = 0; index < replyList.size(); index++) {
            Reply item = replyList.get(index);
            if (item == null || item.rpid != rpid) continue;
            if (isDetail && index == 0) {
                ((Activity) context).finish();
                return;
            }
            replyList.remove(index);
            int position = index + 1;
            notifyItemRemoved(position);
            notifyItemRangeChanged(position, getItemCount() - position);
            return;
        }
    }

    @Override
    public void onViewRecycled(@NonNull RecyclerView.ViewHolder holder) {
        if (holder instanceof ReplyHolder) {
            ReplyHolder replyHolder = (ReplyHolder) holder;
            replyHolder.lastAvatarUrl = null;
            replyHolder.lastImageUrl = null;
        }
        super.onViewRecycled(holder);
    }

    /**
     * 点评论里的时间戳跳到视频对应位置（1.4.5）。
     *
     * <p>评论区只知道 oid（=aid），没有现成的 PlayerData，所以先拉一次视频信息再起播；
     * 这次请求发生在用户明确点击之后，失败也只影响这一次跳转。
     */
    private void jumpToReplyTimestamp(final int seconds) {
        if (seconds < 0) return;
        MsgUtil.showMsg("正在打开视频对应位置…");
        CenterThreadPool.run(() -> {
            try {
                VideoInfo info = VideoInfoApi.getVideoInfo(oid);
                //已知限制（审查 P2）：B站评论按 aid 拉取，评论对象不携带「属于哪个分P」，
                //评论区也不持有用户当前观看的分P，因此这里固定跳 P1。要按评论真实分P跳转
                //需服务端提供归属字段（当前 API 无），强行透传本地分P也只是猜测、并会侵入
                //播放页→评论页的调用链；故保留 P1 口径并在 PR 中向维护者说明，不做伪精确实现。
                PlayerData data = info.toPlayerData(0);
                //用强制进度字段而非 progress：playurl 响应会用 last_play_time 覆盖 progress，
                //forceProgressMs 会在 PlayerApi 的每个覆盖点被保留下来
                data.forceProgressMs = seconds * 1000;
                data.progress = data.forceProgressMs;
                data.progressHint = "已跳转到评论时间点 " + StringUtil.toTime(seconds);
                PlayerApi.getVideo(data, false);
                PlayerApi.startGettingUrl(data);
            } catch (Exception e) {
                MsgUtil.err(e);
            }
        });
    }

    /**
     * 置顶/取消置顶评论。
     *
     * <p>成功后的本地同步有两步，缺一不可：
     * ① 服务端一个评论区只有一个置顶位（再置顶别的会回 12029），而 {@link Reply#isTop} 是逐条布尔，
     *    所以置顶成功必须先把其它条目的标记清掉，否则列表会同时出现两条「[置顶]」；
     * ② 「[置顶]」前缀是构造 Reply 时拼进 message 的，只改布尔值界面不会变，
     *    统一走 {@link Reply#setTopFlag(boolean)} 增删前缀后再 notify。
     */
    private void setReplyTop(Reply reply, boolean top) {
        CenterThreadPool.run(() -> {
            try {
                int code = ReplyApi.setReplyTop(oid, reply.rpid, replyType, top);
                ((Activity) context).runOnUiThread(() -> {
                    if (code == 0) {
                        if (top) Reply.clearTopFlags(replyList);
                        reply.setTopFlag(top);
                        notifyDataSetChanged();
                        MsgUtil.showMsg(top ? "置顶成功~" : "已取消置顶~");
                    } else {
                        String msg = ReplyApi.topActionErrorMsg(code);
                        MsgUtil.showMsg(msg.isEmpty() ? "操作失败：" + code : msg);
                    }
                });
            } catch (Exception e) {
                ((Activity) context).runOnUiThread(() -> MsgUtil.err(e));
            }
        });
    }

    public void startReplyInfoActivity(Reply reply) {
        if (reply == null)
            return;
        long rpid = reply.rpid;
        long oid = reply.oid;
        Intent intent = new Intent();
        intent.setClass(context, ReplyInfoActivity.class);
        intent.putExtra("rpid", rpid);
        intent.putExtra("oid", oid);
        intent.putExtra("type", replyType);
        intent.putExtra("up_mid", up_mid);
        intent.putExtra("is_manager", isManager);
        context.startActivity(intent);
    }

    @Override
    public int getItemCount() {
        return replyList != null ? replyList.size() + 1 : 1;
    }

    @Override
    public int getItemViewType(int position) {
        if (isDetail && position == 1) {
            return 0;
        } else if (!isDetail && position == 0) {
            return 0;
        }
        return 1;
    }

    public static class ReplyHolder extends RecyclerView.ViewHolder {
        final ImageView replyAvatar;
        final ImageView dislikeBtn;
        Reply boundReply;
        final LinearLayout childReplies;
        final TextView message;
        final TextView userName;
        final TextView pubDate;
        final TextView childCount;
        final TextView likeCount;
        final TextView replyBtn;
        final TextView upLiked;
        final TextView imageCount;
        final TextView item_reply_delete;
        final TextView item_reply_top;
        final LinearLayout childReplyCard;
        final ImageView imageCard;
        String lastAvatarUrl;
        String lastImageUrl;
        /**布局的默认用户名颜色（构造时捕获）：大会员红名恢复分支要用，跨主题/布局都正确*/
        final int defaultNameColor;

        public ReplyHolder(@NonNull View itemView) {
            super(itemView);

            replyAvatar = itemView.findViewById(R.id.replyAvatar);
            dislikeBtn = itemView.findViewById(R.id.dislikeBtn);
            childReplies = itemView.findViewById(R.id.repliesList);
            message = itemView.findViewById(R.id.replyText);
            userName = itemView.findViewById(R.id.replyUsername);
            pubDate = itemView.findViewById(R.id.replyPubDate);
            childCount = itemView.findViewById(R.id.repliesControl);
            likeCount = itemView.findViewById(R.id.likes);
            replyBtn = itemView.findViewById(R.id.replyBtn);
            upLiked = itemView.findViewById(R.id.upLiked);
            childReplyCard = itemView.findViewById(R.id.repliesCard);
            imageCount = itemView.findViewById(R.id.imageCount);
            imageCard = itemView.findViewById(R.id.imageCard);
            item_reply_delete = itemView.findViewById(R.id.item_reply_delete);
            item_reply_top = itemView.findViewById(R.id.item_reply_top);
            defaultNameColor = userName.getTextColors().getDefaultColor();
        }
    }

    public static class WriteReply extends RecyclerView.ViewHolder {
        final MaterialButton write_reply;
        final MaterialButton sort;
        final TextView count_label;

        public WriteReply(@NonNull View itemView) {
            super(itemView);

            write_reply = itemView.findViewById(R.id.write_reply);
            sort = itemView.findViewById(R.id.sort);
            count_label = itemView.findViewById(R.id.count_label);
        }
    }
}
