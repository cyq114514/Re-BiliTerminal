package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.model.VersionCodename;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * 版本代号匹配规则回归。匹配逻辑是纯函数：先用一张合成表钉住边界，
 * 再对真实登记表（Vinland ↔ 1.6.x）做冒烟，防止以后加代号时把规则改坏。
 */
public class VersionCodenamesTest {

    private static final VersionCodename.Palette PALETTE = new VersionCodename.Palette(
            R.color.codename_001_page, R.color.codename_001_card, R.color.codename_001_title,
            R.color.codename_001_secondary, R.color.codename_001_message,
            R.color.codename_001_divider, R.color.codename_001_footer, R.color.codename_001_theme);

    private static VersionCodename entry(int number, String name, int major, int minor) {
        return new VersionCodename(number, name, major, minor,
                R.string.codename_001_title, R.string.codename_001_name_zh,
                R.string.codename_001_message, 0, VersionCodename.ILLUSTRATION_VINLAND_SEA, PALETTE);
    }

    private static final List<VersionCodename> TABLE = Arrays.asList(
            entry(1, "Vinland", 1, 6), entry(2, "Next", 1, 7));

    @Test
    public void wholePatchCycleSharesOneCodename() {
        String[] versions = {"1.6.0", "1.6.3", "1.6.12", "1.6.0-BETA1", "1.6.0fix"};
        for (String version : versions) {
            assertEquals(version, "Vinland", VersionCodenames.resolve(TABLE, version, false).name);
        }
        assertEquals("下一个周期换成下一个代号", "Next", VersionCodenames.resolve(TABLE, "1.7.0", false).name);
    }

    @Test
    public void unregisteredVersionHasNoCodename() {
        assertNull("1.5.2 没有登记代号", VersionCodenames.resolve(TABLE, "1.5.2", false));
        assertNull("2.0.0 没有登记代号", VersionCodenames.resolve(TABLE, "2.0.0", false));
        assertNull("不存在的周期", VersionCodenames.resolve(TABLE, "1.8.0", false));
    }

    @Test
    public void prefixLookalikeIsADifferentCycle() {
        //按数值比较 major.minor，不是字符串前缀：1.60 不是 1.6
        assertNull(VersionCodenames.resolve(TABLE, "1.60.0", false));
        assertNull(VersionCodenames.resolve(TABLE, "11.6.0", false));
        assertNull(VersionCodenames.resolve(TABLE, "0.6.0", false));
    }

    @Test
    public void unparsableVersionHasNoCodename() {
        String[] versions = {null, "", "v1.6.0", "beta", "1", "1.x.0", ".6.0", "一.六.零"};
        for (String version : versions) {
            assertNull("版本名 " + version, VersionCodenames.resolve(TABLE, version, false));
        }
    }

    @Test
    public void developerPreviewFallsBackToLatestButNeverOverridesMatch() {
        assertEquals("版本号还没走到时预览最新一条", "Next", VersionCodenames.resolve(TABLE, "1.5.2", true).name);
        assertEquals("预览取编号最大的，不是表里最后一条", "Next",
                VersionCodenames.resolve(Arrays.asList(entry(2, "Next", 1, 7), entry(1, "Vinland", 1, 6)),
                        "1.5.2", true).name);
        assertEquals("已有代号时预览不改动结果", "Vinland", VersionCodenames.resolve(TABLE, "1.6.4", true).name);
    }

    @Test
    public void brokenEntriesAreSkipped() {
        VersionCodename noTitle = new VersionCodename(1, "Broken", 1, 6,
                0, R.string.codename_001_name_zh, R.string.codename_001_message, 0,
                VersionCodename.ILLUSTRATION_VINLAND_SEA, PALETTE);
        VersionCodename noPalette = new VersionCodename(2, "Broken", 1, 6,
                R.string.codename_001_title, R.string.codename_001_name_zh,
                R.string.codename_001_message, 0, VersionCodename.ILLUSTRATION_VINLAND_SEA, null);
        VersionCodename badNumber = entry(0, "Broken", 1, 6);
        VersionCodename noName = entry(3, "", 1, 6);
        List<VersionCodename> broken = Arrays.asList(noTitle, noPalette, badNumber, noName, null);

        assertNull("残缺条目不应被匹配", VersionCodenames.resolve(broken, "1.6.0", false));
        assertNull("残缺条目不应被预览", VersionCodenames.resolve(broken, "1.5.2", true));
        assertNull("空表", VersionCodenames.resolve(Collections.<VersionCodename>emptyList(), "1.6.0", true));
    }

    @Test
    public void firstRegisteredEntryWinsForDuplicatedCycle() {
        List<VersionCodename> duplicated = Arrays.asList(entry(1, "Vinland", 1, 6), entry(2, "Clone", 1, 6));
        assertEquals("Vinland", VersionCodenames.resolve(duplicated, "1.6.0", false).name);
    }

    @Test
    public void parseCycleReadsLeadingMajorAndMinor() {
        assertArrayEquals(new int[]{1, 6}, VersionCodenames.parseCycle("1.6.0"));
        assertArrayEquals(new int[]{1, 6}, VersionCodenames.parseCycle(" 1.6.3-BETA2"));
        assertArrayEquals(new int[]{12, 34}, VersionCodenames.parseCycle("12.34.56"));
        assertArrayEquals("只读前两段，后面的补丁号多大都不关心", new int[]{1, 6},
                VersionCodenames.parseCycle("1.6.99999999999999999999"));
        assertNull(VersionCodenames.parseCycle(null));
        assertNull("周期数字溢出时按解析失败处理", VersionCodenames.parseCycle("99999999999999999999.6.0"));
    }

    @Test
    public void realRegistryBindsVinlandTo16x() {
        VersionCodename vinland = VersionCodenames.forVersion("1.6.0", false);
        assertNotNull(vinland);
        assertEquals("Vinland", vinland.name);
        assertEquals(1, vinland.number);
        assertEquals(1, vinland.cycleMajor);
        assertEquals(6, vinland.cycleMinor);
        assertEquals("Vinland", VersionCodenames.forVersion("1.6.7-BETA2", false).name);

        assertNull("1.5.x 不应有代号", VersionCodenames.forVersion("1.5.2", false));
        assertNull("版本名读不到时不崩溃", VersionCodenames.forVersion(null, false));
        assertEquals("开发者模式可以提前预览", "Vinland", VersionCodenames.forVersion("1.5.2", true).name);
    }

    @Test
    public void clannadBindsOnlyToItsCycleOrExplicitDebugPreview() {
        for (String version : Arrays.asList("1.7.0", "1.7.9", "1.7.0-BETA1")) {
            assertEquals("Clannad", VersionCodenames.forVersion(version, false).name);
            assertEquals("Clannad", VersionCodenames.forEntry(version, false, false).name);
            assertEquals(2, VersionCodenames.forEntry(version, true, true).number);
            assertEquals(true, VersionCodenames.canOpen(2, version, false, false));
            assertEquals(false, VersionCodenames.isClannadPreview(version, true, true));
        }
        for (String version : Arrays.asList("1.6.0", "1.6.1", "1.6.7-BETA1")) {
            assertEquals("Vinland", VersionCodenames.forEntry(version, false, true).name);
            assertEquals("Vinland", VersionCodenames.forEntry(version, true, false).name);
            assertEquals("Vinland", VersionCodenames.forVersion(version, true).name);
            assertEquals("Clannad", VersionCodenames.forEntry(version, true, true).name);
            assertEquals(true, VersionCodenames.isClannadPreview(version, true, true));
            assertEquals(true, VersionCodenames.canOpen(2, version, true, true));
            assertEquals(false, VersionCodenames.canOpen(2, version, true, false));
            assertEquals(false, VersionCodenames.canOpen(2, version, false, true));
        }
        for (String version : Arrays.asList(null, "", "1.5.2", "1.60.0", "1.8.0", "1.70.0")) {
            assertEquals(false, VersionCodenames.isClannadPreview(version, true, true));
            assertEquals(false, VersionCodenames.canOpen(2, version, true, true));
        }
        assertEquals("Vinland historical preview remains available", "Vinland",
                VersionCodenames.forEntry("1.5.2", true, true).name);
    }

    @Test
    public void realRegistryLooksUpByNumber() {
        assertEquals(1, VersionCodenames.byNumber(1).number);
        assertNull(VersionCodenames.byNumber(0));
        assertEquals(2, VersionCodenames.byNumber(2).number);
        assertNull(VersionCodenames.byNumber(3));
        assertNull(VersionCodenames.byNumber(-1));
    }
}
