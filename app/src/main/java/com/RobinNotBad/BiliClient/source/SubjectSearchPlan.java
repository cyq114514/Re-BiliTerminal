package com.RobinNotBad.BiliClient.source;

import com.RobinNotBad.BiliClient.source.model.SourceException;
import com.RobinNotBad.BiliClient.source.model.SourceSubject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** One catalog selection, evaluated independently for each configured provider. */
public final class SubjectSearchPlan {
    public enum Outcome { MATCH, EMPTY, CANCELLED }
    interface Provider {
        List<SourceSubject> cached(String keyword);
        List<SourceSubject> fetch(String keyword) throws SourceException;
        boolean cancelled();
    }
    static final class Result {
        final Outcome outcome;
        final List<SourceSubject> subjects;
        final boolean fetched;
        Result(Outcome outcome, List<SourceSubject> subjects, boolean fetched) {
            this.outcome = outcome; this.subjects = subjects; this.fetched = fetched;
        }
    }
    private final List<String> keys = new ArrayList<>(2);
    private final boolean filter;
    private final String primary, original;

    private SubjectSearchPlan(String requested, String title, String original, boolean tryAlias, boolean filter) {
        this.primary = norm(title); this.original = norm(original); this.filter = filter;
        String first = requested == null ? "" : requested.trim();
        if (!first.isEmpty()) keys.add(first);
        String alias = original == null ? "" : original.trim();
        if (tryAlias && !alias.isEmpty() && !alias.equalsIgnoreCase(first)) keys.add(alias);
    }

    public static SubjectSearchPlan keyword(String query) {
        return new SubjectSearchPlan(query, query, "", false, false);
    }
    public static SubjectSearchPlan catalog(String requested, String title, String original, boolean tryAlias) {
        return new SubjectSearchPlan(requested, title, original, tryAlias, true);
    }
    boolean isEmpty() { return keys.isEmpty(); }

    Result run(Provider provider) throws SourceException {
        List<String> misses = new ArrayList<>(keys.size());
        for (String key : keys) {
            if (provider.cancelled()) return cancelled();
            List<SourceSubject> cached = provider.cached(key);
            if (cached == null) { misses.add(key); continue; }
            List<SourceSubject> rows = relevant(cached, key);
            if (!rows.isEmpty()) return new Result(Outcome.MATCH, rows, false);
        }
        boolean fetched = false;
        for (String key : misses) {
            if (provider.cancelled()) return cancelled();
            // No alias retry on a transport, access, rate-limit or rule error.
            List<SourceSubject> response = provider.fetch(key);
            fetched = true;
            if (provider.cancelled()) return cancelled();
            List<SourceSubject> rows = relevant(response, key);
            if (!rows.isEmpty()) return new Result(Outcome.MATCH, rows, true);
        }
        return new Result(Outcome.EMPTY, Collections.<SourceSubject>emptyList(), fetched);
    }

    private Result cancelled() { return new Result(Outcome.CANCELLED, Collections.<SourceSubject>emptyList(), false); }
    private List<SourceSubject> relevant(List<SourceSubject> all, String key) {
        if (all == null || all.isEmpty()) return Collections.emptyList();
        if (!filter) return all;
        List<SourceSubject> rows = new ArrayList<>();
        String query = norm(key);
        for (SourceSubject row : all) {
            if (row == null) continue;
            String name = norm(row.title);
            if (differentSeason(primary,name) || differentSeason(original,name)) continue;
            if (matchesNormalized(query,name) || matchesNormalized(primary,name) || matchesNormalized(original,name))
                rows.add(row);
        }
        return rows;
    }
    public static String norm(String raw) {
        if (raw == null) return "";
        String value = raw.replaceAll("[\\s\\p{Punct}，。、！？：；…—“”‘’《》〈〉【】（）「」『』·～]", "").toLowerCase(Locale.ROOT);
        return value.length() > 64 ? value.substring(0,64) : value;
    }
    public static boolean matches(String query, String candidate) {
        return matchesNormalized(norm(query), norm(candidate));
    }
    private static boolean matchesNormalized(String q, String c) {
        if (q.isEmpty() || c.isEmpty() || differentSeason(q,c)) return false;
        return c.contains(q) || (c.length() > 1 && q.contains(c)) || longest(q, c) >= Math.min(3, q.length());
    }
    // Only reject an explicit disagreement; an unlabelled season remains manually selectable.
    private static final java.util.regex.Pattern SEASON = java.util.regex.Pattern.compile(
            "(?:season|s)([0-9]{1,2})(?![0-9])|第([0-9一二三四五六七八九十两]{1,3})[季期]");
    private static int season(String name) {
        java.util.regex.Matcher m = SEASON.matcher(name);
        if (!m.find()) return 0;
        String n = m.group(1) == null ? m.group(2) : m.group(1);
        try { return Integer.parseInt(n); } catch (NumberFormatException ignored) {}
        n = n.replace('两','二');
        final String digits = "零一二三四五六七八九";
        int t = n.indexOf('十');
        if (t < 0) return n.length()==1 ? Math.max(0,digits.indexOf(n)) : 0;
        int tens = t==0 ? 1 : digits.indexOf(n.substring(0,t));
        int ones = t==n.length()-1 ? 0 : digits.indexOf(n.substring(t+1));
        return tens>0 && ones>=0 ? tens*10+ones : 0;
    }
    private static boolean differentSeason(String a,String b) {
        int x=season(a), y=season(b); return x>0 && y>0 && x!=y;
    }
    public static int longest(String a, String b) {
        int[] row = new int[b.length()+1]; int best = 0;
        for (int i=0; i<a.length(); i++)
            for (int j=b.length(); j>0; j--) {
                row[j] = a.charAt(i) == b.charAt(j-1) ? row[j-1]+1 : 0;
                best = Math.max(best,row[j]);
            }
        return best;
    }
}
