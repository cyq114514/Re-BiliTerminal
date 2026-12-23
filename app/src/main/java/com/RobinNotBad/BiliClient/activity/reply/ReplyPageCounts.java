package com.RobinNotBad.BiliClient.activity.reply;

import com.RobinNotBad.BiliClient.model.Reply;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Only successful natural pages, before display dedup or local optimistic insertion. */
final class ReplyPageCounts {
    private final Set<Long> roots = new HashSet<>(), previews = new HashSet<>();
    private long total = -1;

    synchronized void record(long platformTotal, List<Reply> returned) {
        if (platformTotal >= 0) total = platformTotal;
        for (Reply root : returned) {
            if (root == null || root.rpid <= 0) continue;
            roots.add(root.rpid);
            if (root.childMsgList == null) continue;
            for (Reply child : root.childMsgList) {
                if (child != null && child.rpid > 0 && child.rpid != root.rpid) previews.add(child.rpid);
            }
        }
    }

    synchronized long reportedTotal() { return total; }
    synchronized int rootCount() { return roots.size(); }
    synchronized int previewCount() { return previews.size(); }

}
