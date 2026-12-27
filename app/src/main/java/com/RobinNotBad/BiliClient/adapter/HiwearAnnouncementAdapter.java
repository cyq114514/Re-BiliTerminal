package com.RobinNotBad.BiliClient.adapter;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;
import com.RobinNotBad.BiliClient.util.HiwearAuth;
import com.RobinNotBad.BiliClient.util.HiwearLikeStore;
import com.google.android.material.card.MaterialCardView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** HiWear 公告历史列表：展示标题、摘要、发布人/时间/状态，并标出未读公告。 */
public class HiwearAnnouncementAdapter extends RecyclerView.Adapter<HiwearAnnouncementAdapter.Holder> {

    public interface OnAnnouncementClickListener {
        void onAnnouncementClick(HiwearAnnouncement announcement);
    }

    private static final int PREVIEW_MAX_CHARS = 120;

    private final Context context;
    private final List<HiwearAnnouncement> list;
    private final OnAnnouncementClickListener listener;
    private Set<String> readKeys = Collections.emptySet();

    public HiwearAnnouncementAdapter(Context context, List<HiwearAnnouncement> list,
                                     OnAnnouncementClickListener listener) {
        this.context = context;
        this.list = list;
        this.listener = listener;
    }

    /** 更新已读快照，刷新未读标记。 */
    public void setReadKeys(Set<String> keys) {
        this.readKeys = keys == null ? Collections.<String>emptySet() : new HashSet<>(keys);
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(context).inflate(R.layout.cell_announcement_list, parent, false);
        return new Holder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        if (position < 0 || position >= list.size()) return;
        HiwearAnnouncement item = list.get(position);
        if (item == null) return;

        holder.name.setText(item.title == null || item.title.isEmpty() ? "公告" : item.title);
        holder.content.setText(preview(item.body));
        holder.info.setText(buildInfo(item));
        String attachmentText = buildAttachmentInfo(item);
        holder.attachmentInfo.setText(attachmentText);
        holder.attachmentInfo.setVisibility(attachmentText.isEmpty() ? View.GONE : View.VISIBLE);
        // 只有重要/次要公告展示未读；滚木公告不显示是否已读，也不计入未读数。
        boolean showUnread = com.RobinNotBad.BiliClient.util.HiwearAnnouncementManager
                .isBadgeEligible(item) && !readKeys.contains(item.readKey());
        holder.unread.setVisibility(showUnread ? View.VISIBLE : View.GONE);
        bindLikeInfo(holder, item);
        // 列表行异步绑定，需显式让强调色跟随自定义主题（未读标签等）。
        com.RobinNotBad.BiliClient.ui.theme.ThemeApplier.apply(holder.itemView);
        holder.cardView.setOnClickListener(view -> {
            if (listener != null) listener.onAnnouncementClick(item);
        });
    }

    @Override
    public int getItemCount() {
        return list == null ? 0 : list.size();
    }

    /** 点赞数：弹窗/详情页刚点过的赞优先用内存里的最新状态（列表不会因为点赞重拉）。 */
    private static void bindLikeInfo(Holder holder, HiwearAnnouncement item) {
        int count = HiwearLikeStore.likeCount(item.postId, item.likeCount);
        // 点赞是账号态：退出登录后即使列表是登录期间拉的，也不能继续显示「已赞」
        boolean liked = HiwearAuth.isLoggedIn() && HiwearLikeStore.isLiked(item.postId, item.isLiked);
        if (count <= 0 && !liked) {
            holder.likeInfo.setVisibility(View.GONE);
            return;
        }
        holder.likeInfo.setText((liked ? "已赞 " : "点赞 ") + count);
        holder.likeInfo.setVisibility(View.VISIBLE);
    }

    private static String preview(String body) {
        if (body == null) return "";
        String text = body.replace("\r", "").replace('\n', ' ').trim();
        while (text.contains("  ")) text = text.replace("  ", " ");
        if (text.length() <= PREVIEW_MAX_CHARS) return text;
        return text.substring(0, PREVIEW_MAX_CHARS) + "…";
    }

    private static String buildAttachmentInfo(HiwearAnnouncement item) {
        if (item == null || item.attachments == null || item.attachments.isEmpty()) return "";
        StringBuilder sb = new StringBuilder("附件：");
        int shown = 0;
        for (HiwearAnnouncement.Attachment attachment : item.attachments) {
            if (attachment == null) continue;
            if (shown > 0) sb.append("、");
            String size = attachment.displaySize();
            sb.append(attachment.displayName());
            if (!size.isEmpty()) sb.append("（").append(size).append("）");
            shown++;
            if (shown >= 2) break;
        }
        if (item.attachments.size() > shown) sb.append(" 等 ").append(item.attachments.size()).append(" 个");
        return sb.toString();
    }

    private static String buildInfo(HiwearAnnouncement item) {
        List<String> parts = new ArrayList<>();
        String author = item.displayAuthor();
        if (!author.isEmpty()) parts.add(author);
        String time = item.publishTime == null ? "" : item.publishTime.trim();
        if (time.isEmpty() && item.timestamp > 0) {
            time = new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(new Date(item.timestamp));
        }
        if (!time.isEmpty()) parts.add(time);
        if (item.type != null && !item.type.trim().isEmpty()) parts.add(item.type.trim());
        if (item.status != null && !item.status.trim().isEmpty()) parts.add(item.status.trim());
        StringBuilder sb = new StringBuilder();
        for (String part : parts) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(part);
        }
        return sb.toString();
    }

    public static class Holder extends RecyclerView.ViewHolder {
        final TextView name;
        final TextView content;
        final TextView info;
        final TextView attachmentInfo;
        final TextView likeInfo;
        final TextView unread;
        final MaterialCardView cardView;

        public Holder(@NonNull View itemView) {
            super(itemView);
            cardView = itemView.findViewById(R.id.cardView);
            name = itemView.findViewById(R.id.name);
            content = itemView.findViewById(R.id.content);
            info = itemView.findViewById(R.id.info);
            attachmentInfo = itemView.findViewById(R.id.attachment_info);
            likeInfo = itemView.findViewById(R.id.like_info);
            unread = itemView.findViewById(R.id.unread_tag);
        }
    }
}
