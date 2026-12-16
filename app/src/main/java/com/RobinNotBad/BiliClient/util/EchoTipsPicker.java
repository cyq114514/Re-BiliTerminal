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
