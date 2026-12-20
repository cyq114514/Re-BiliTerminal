package com.RobinNotBad.BiliClient.util;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * 留白 tips 的文案来源与轮换（测35）：文字取自回声洞 {@code R.array.eggs}，
 * 每次随机轮换、优先展示未看过的（回声洞已读条数 egg_seen_count 之前的算看过）。
 *
 * <p>纯逻辑集中在此，不依赖 Android/View，供 JVM 单测钉死「优先未读 / 看完后循环 /
 * 同批不重复 / 摘要取首行」四条规则；Activity 侧只负责读字符串数组与 SP 并调用。
 */
public final class EchoTipsPicker {

    private EchoTipsPicker() { }

    /**
     * 从 eggs 里挑 count 条下标：优先未看过（下标 &gt;= seenCount），不足再看全部随机补足；
     * 同一批内不重复；随机源由调用方传入（便于单测确定性）。
     *
     * @param eggCount  文案总数，&lt;=0 返回空数组
     * @param seenCount 已看过的条数（回声洞 egg_seen_count），会夹到 [0, eggCount]
     * @param random    随机源
     * @param count     要挑几条
     * @return 互不相同、落在 [0, eggCount) 的下标数组
     */
    public static int[] pickIndices(int eggCount, int seenCount, Random random, int count) {
        if (eggCount <= 0 || count <= 0) return new int[0];
        count = Math.min(count, eggCount);
        int seen = Math.max(0, Math.min(seenCount, eggCount));

        List<Integer> pool = new ArrayList<>(eggCount);
        //先放未看过的，随机打乱后优先取
        List<Integer> unseen = new ArrayList<>();
        for (int i = seen; i < eggCount; i++) unseen.add(i);
        shuffle(unseen, random);
        pool.addAll(unseen);
        //不足再把看过的加进来（同样打乱），保证看完后仍能随机轮换
        List<Integer> seenList = new ArrayList<>();
        for (int i = 0; i < seen; i++) seenList.add(i);
        shuffle(seenList, random);
        pool.addAll(seenList);

        int[] out = new int[count];
        for (int i = 0; i < count; i++) out[i] = pool.get(i);
        return out;
    }

    private static void shuffle(List<Integer> list, Random random) {
        for (int i = list.size() - 1; i > 0; i--) {
            int j = random.nextInt(i + 1);
            Integer tmp = list.get(i);
            list.set(i, list.get(j));
            list.set(j, tmp);
        }
    }

    /**
     * 留白 tips 的轮换挑法（用户反馈「tips 反复就出现那几条」）：在 {@link #pickIndices} 的
     * 「优先未看过」基础上，再排除 {@code shownIndices} 里最近展示过的下标。
     *
     * <p>为什么需要它：egg_seen_count 只在回声洞页手动翻页时才推进，tips 展示不会推进它，
     * 于是每次进页面 seenCount 不变、随机范围一样，用户总看到那几条。这里由调用方把每次
     * 展示的下标持久化，传入后优先避开，实现真正轮换。
     *
     * <p>挑选优先级：①未看过且未展示过 → ②未看过（①不足）→ ③全部里未展示过 → ④全部兜底。
     * 同批内不重复；返回的数组即本次选中下标，调用方应并入 shownIndices 持久化。
     *
     * @param eggCount     文案总数
     * @param seenCount    已看过条数（egg_seen_count），夹到 [0, eggCount]
     * @param shownIndices 最近已展示过的下标（可为 null）
     * @param random       随机源
     * @param count        要挑几条
     */
    public static int[] pickIndicesRotating(int eggCount, int seenCount, int[] shownIndices,
                                            Random random, int count) {
        if (eggCount <= 0 || count <= 0) return new int[0];
        count = Math.min(count, eggCount);
        int seen = Math.max(0, Math.min(seenCount, eggCount));
        java.util.Set<Integer> shown = new java.util.HashSet<>();
        if (shownIndices != null) {
            for (int idx : shownIndices) if (idx >= 0 && idx < eggCount) shown.add(idx);
        }

        //四个候选层，按优先级依次补入 picked，直到 count 条。
        List<Integer> picked = new ArrayList<>(count);
        java.util.Set<Integer> used = new java.util.HashSet<>();
        //①未看过且未展示过
        addPick(picked, used, buildPool(seen, eggCount, shown), random, count);
        //②未看过（允许展示过）
        addPick(picked, used, buildPool(seen, eggCount, null), random, count);
        //③全部里未展示过
        addPick(picked, used, buildPool(0, eggCount, shown), random, count);
        //④全部兜底
        addPick(picked, used, buildPool(0, eggCount, null), random, count);

        int[] out = new int[picked.size()];
        for (int i = 0; i < out.length; i++) out[i] = picked.get(i);
        return out;
    }

    /** A repeat becomes newest; simply adding to a LinkedHashSet keeps its old position. */
    public static String updateShownHistory(int[] previous, int[] picked) {
        java.util.LinkedHashSet<Integer> history = new java.util.LinkedHashSet<>();
        for (int idx : previous) history.add(idx);
        for (int idx : picked) {
            history.remove(idx);
            history.add(idx);
        }
        while (history.size() > 8) history.remove(history.iterator().next());
        StringBuilder out = new StringBuilder();
        for (int idx : history) {
            if (out.length() > 0) out.append(',');
            out.append(idx);
        }
        return out.toString();
    }

    /** 构造 [from, eggCount) 的有序下标池，可排除 exclude 中的下标；打乱由 addPick 统一做。 */
    private static List<Integer> buildPool(int from, int eggCount, java.util.Set<Integer> exclude) {
        List<Integer> pool = new ArrayList<>();
        for (int i = from; i < eggCount; i++) {
            if (exclude != null && exclude.contains(i)) continue;
            pool.add(i);
        }
        return pool;
    }

    /** 从池里补入尚未选中的下标，打乱后取到 count 满。 */
    private static void addPick(List<Integer> picked, java.util.Set<Integer> used,
                                List<Integer> pool, Random random, int count) {
        if (picked.size() >= count || pool.isEmpty()) return;
        shuffle(pool, random);
        for (int idx : pool) {
            if (picked.size() >= count) break;
            if (used.add(idx)) picked.add(idx);
        }
    }

    /**
     * 回声洞文案很长（多段、换行、投稿署名），留白区只画得下一行：取第一段有效文本作摘要。
     * 跳过空行与以 #、* 开头的署名/注释行；正文里换行前的最长一行即摘要。
     *
     * @param egg 回声洞原文，null/空返回空串
     * @return 单行摘要
     */
    public static String tipLine(String egg) {
        if (egg == null || egg.isEmpty()) return "";
        String[] lines = egg.split("\n");
        String first = "";
        for (String line : lines) {
            String t = line == null ? "" : line.trim();
            if (t.isEmpty()) continue;
            if (t.startsWith("#") || t.startsWith("*")) continue;
            first = t;
            break;
        }
        //整条都是署名/注释时，退而取第一条非空行，避免 tips 空白
        if (first.isEmpty()) {
            for (String line : lines) {
                String t = line == null ? "" : line.trim();
                if (!t.isEmpty()) { first = t; break; }
            }
        }
        return first;
    }
}
