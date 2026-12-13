package com.RobinNotBad.BiliClient.activity.video;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Maps requested media IDs onto the latest page list in server order. */
final class CachePageSubset {
    static final String EXTRA_CIDS = "cache_subset_cids";
    final List<String> titles = new ArrayList<>();
    final List<Long> cids = new ArrayList<>();
    int firstPage = -1;

    private CachePageSubset() {}

    static CachePageSubset select(List<String> titles, List<Long> cids, long[] requested) {
        CachePageSubset subset = new CachePageSubset();
        if (titles == null || cids == null || requested == null) return subset;
        Set<Long> pending = new HashSet<>();
        for (long cid : requested) if (cid > 0) pending.add(cid);
        for (int i = 0, size = Math.min(titles.size(), cids.size()); i < size && !pending.isEmpty(); i++) {
            Long cid = cids.get(i);
            if (titles.get(i) == null || !pending.remove(cid)) continue;
            if (subset.firstPage < 0) subset.firstPage = i;
            subset.titles.add(titles.get(i));
            subset.cids.add(cid);
        }
        return subset;
    }

    static int firstPage(List<String> titles, List<Long> cids, long[] requested) {
        return select(titles, cids, requested).firstPage;
    }
}
