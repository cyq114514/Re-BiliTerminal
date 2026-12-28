package com.RobinNotBad.BiliClient.util;

import androidx.annotation.Nullable;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.model.VersionCodename;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 版本代号登记表：按「版本名 → 代号」做一次只读查表，与版本管理逻辑完全解耦。
 *
 * <p>规则：
 * <ul>
 *   <li>版本名开头的 major.minor 就是版本周期，同一周期的全部补丁版本沿用同一代号
 *       （1.6.0、1.6.3、1.6.0-BETA1 都归 1.6）；解析不出周期的版本名按没有代号处理；</li>
 *   <li>当前版本没有登记代号时返回 null，关于页据此隐藏入口；</li>
 *   <li>旧周期的开发者回退保留 001；002 的提前预览必须同时符合 Debug、1.6.x 和既有开发者模式。</li>
 *   <li>登记表读不出来或条目残缺时静默跳过：最多是入口不显示，不能连累关于页。</li>
 * </ul>
 */
public final class VersionCodenames {

    private static final Pattern CYCLE = Pattern.compile("^\\s*(\\d+)\\.(\\d+)");

    public static final int CLANNAD_NUMBER = 2;

    /** 登记表，按编号升序。新增代号：这里加一行，并在 values/codename.xml 与 CODENAMES.md 登记 */
    private static final List<VersionCodename> TABLE = Collections.unmodifiableList(Arrays.asList(
            new VersionCodename(1, "Vinland", 1, 6,
                    R.string.codename_001_title, R.string.codename_001_name_zh,
                    R.string.codename_001_message, R.string.codename_001_inspiration,
                    VersionCodename.ILLUSTRATION_VINLAND_SEA,
                    new VersionCodename.Palette(
                            R.color.codename_001_page, R.color.codename_001_card,
                            R.color.codename_001_title, R.color.codename_001_secondary,
                            R.color.codename_001_message, R.color.codename_001_divider,
                            R.color.codename_001_footer, R.color.codename_001_theme)),
            new VersionCodename(CLANNAD_NUMBER, "Clannad", 1, 7,
                    R.string.codename_002_title, R.string.codename_002_subtitle,
                    R.string.codename_002_message, R.string.codename_002_inspiration,
                    VersionCodename.ILLUSTRATION_CLANNAD_FAMILY,
                    new VersionCodename.Palette(
                            R.color.codename_002_page, R.color.codename_002_card,
                            R.color.codename_002_title, R.color.codename_002_secondary,
                            R.color.codename_002_message, R.color.codename_002_divider,
                            R.color.codename_002_footer, R.color.codename_002_sakura))
    ));

    private VersionCodenames() {
    }

    /** 当前版本名对应的代号；没有登记（或登记表读不出来）返回 null，调用方据此隐藏入口。 */
    @Nullable
    public static VersionCodename forVersion(String versionName, boolean previewLatest) {
        try {
            VersionCodename matched = resolve(TABLE, versionName, false);
            // 002 尚属下一周期：旧开发者回退仍保留 001，不让 Release 预览未来的代号。
            return matched != null ? matched : (previewLatest ? byNumber(1) : null);
        } catch (Throwable t) {
            //代号只是彩蛋：读不出来就当没有
            return null;
        }
    }

    /**
     * 同一关于页卡片的显式开发预览。只有 Debug + 已有开发者模式 + 1.6.x
     * 才预览下一周期；正式 1.7.x 自然命中，不需要任何开发开关或额外入口。
     */
    @Nullable
    public static VersionCodename forEntry(String versionName, boolean developer, boolean debugBuild) {
        return isClannadPreview(versionName, developer, debugBuild)
                ? byNumber(CLANNAD_NUMBER) : forVersion(versionName, developer);
    }

    public static boolean isClannadPreview(String versionName, boolean developer, boolean debugBuild) {
        int[] cycle = parseCycle(versionName);
        return developer && debugBuild && cycle != null && cycle[0] == 1 && cycle[1] == 6;
    }

    /** 页面入口也核验周期，不能凭 Intent 编号让正式 1.6.x 展示还未发布的彩蛋。 */
    public static boolean canOpen(int number, String versionName, boolean developer, boolean debugBuild) {
        if (number != CLANNAD_NUMBER) return byNumber(number) != null;
        VersionCodename entry = forEntry(versionName, developer, debugBuild);
        return entry != null && entry.number == CLANNAD_NUMBER;
    }

    /** 按编号取代号（代号页用）；编号不存在或条目残缺返回 null。 */
    @Nullable
    public static VersionCodename byNumber(int number) {
        try {
            for (int i = 0; i < TABLE.size(); i++) {
                VersionCodename codename = TABLE.get(i);
                if (codename.number == number) return isUsable(codename) ? codename : null;
            }
        } catch (Throwable ignored) {
            //同上：读不出来就当没有
        }
        return null;
    }

    /** 纯匹配逻辑（不碰 Android 框架），供单元测试直接断言。 */
    static VersionCodename resolve(List<VersionCodename> table, String versionName, boolean previewLatest) {
        int[] cycle = parseCycle(versionName);
        VersionCodename matched = null;
        VersionCodename latest = null;
        for (int i = 0; i < table.size(); i++) {
            VersionCodename codename = table.get(i);
            if (!isUsable(codename)) continue;
            if (latest == null || codename.number > latest.number) latest = codename;
            if (matched == null && cycle != null
                    && codename.cycleMajor == cycle[0] && codename.cycleMinor == cycle[1]) {
                matched = codename;
            }
        }
        return matched != null ? matched : (previewLatest ? latest : null);
    }

    /** 条目是否完整：残缺的条目直接跳过，最多是入口不显示。 */
    static boolean isUsable(VersionCodename codename) {
        if (codename == null || codename.number <= 0 || codename.name == null || codename.name.isEmpty()) {
            return false;
        }
        if (codename.titleRes == 0 || codename.nameZhRes == 0 || codename.messageRes == 0) return false;
        VersionCodename.Palette palette = codename.palette;
        return palette != null && palette.page != 0 && palette.card != 0 && palette.title != 0
                && palette.secondary != 0 && palette.message != 0 && palette.divider != 0
                && palette.footer != 0 && palette.theme != 0;
    }

    /** 版本名开头的 major.minor；解析不出来返回 null。 */
    @Nullable
    static int[] parseCycle(String versionName) {
        if (versionName == null) return null;
        Matcher matcher = CYCLE.matcher(versionName);
        if (!matcher.find()) return null;
        try {
            return new int[]{Integer.parseInt(matcher.group(1)), Integer.parseInt(matcher.group(2))};
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
