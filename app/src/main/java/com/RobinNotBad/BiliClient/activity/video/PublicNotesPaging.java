package com.RobinNotBad.BiliClient.activity.video;

import com.RobinNotBad.BiliClient.api.PublicVideoNotes;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Main-thread list state. Failed pages stay retryable; duplicates never decide pagination. */
final class PublicNotesPaging {
    private static final int AUTO_SKIP_LIMIT = 3;
    private final List<PublicVideoNotes.Entry> entries = new ArrayList<>();
    private final Set<Long> seen = new HashSet<>();
    private int nextPage = 1;
    private boolean retry;
    private int remainingEmptyHops;

    List<PublicVideoNotes.Entry> entries() { return entries; }
    int nextPage() { return nextPage; }
    boolean retry() { return retry; }

    void startBatch() { remainingEmptyHops = AUTO_SKIP_LIMIT - 1; }

    void failed(int page) {
        nextPage = page;
        retry = true;
    }

    /** Returns true when the caller can advance again without scrolling or tapping. */
    boolean accept(int page, PublicVideoNotes.Page value) {
        if (page == 1 || value.disabled) {
            entries.clear();
            seen.clear();
        }
        int before = entries.size();
        for (PublicVideoNotes.Entry item : value.entries) {
            if (seen.add(item.cvid)) entries.add(item);
        }
        retry = false;
        nextPage = value.hasMore && !value.disabled ? page + 1 : 0;
        return nextPage > 0 && entries.size() == before && remainingEmptyHops-- > 0;
    }
}
