package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.RobinNotBad.BiliClient.BuildConfig;
import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;

import org.junit.Test;


/** 公告「适用版本」匹配口径：空范围全版本、精确/区间/比较符/多范围，无法识别的非空范围不展示。 */
public class HiwearAnnouncementScopeTest {

    @Test
    public void blankAndAllScopesMatchEveryVersion() {
        for (String scope : new String[]{null, "", "   ", "全部版本", "所有版本", "全版本", "任意版本",
                "不限版本", "不限", "全平台", "全部平台", "所有平台", "通用", "全部", "所有", "全", "*"}) {
            assertTrue("scope=" + scope, HiwearAnnouncementScope.matches(scope, "1.6.1"));
            assertTrue("scope=" + scope, HiwearAnnouncementScope.matches(scope, "0.0.1"));
            assertTrue("scope=" + scope, HiwearAnnouncementScope.matches(scope, "1.6.1-BETA27"));
        }
    }

    @Test
    public void exactVersionMatchesOnlyThatVersion() {
        assertTrue(HiwearAnnouncementScope.matches("1.6.1", "1.6.1"));
        assertTrue(HiwearAnnouncementScope.matches("v1.6.1", "1.6.1"));
        assertFalse(HiwearAnnouncementScope.matches("1.6.1", "1.6.2"));
        assertFalse(HiwearAnnouncementScope.matches("1.6.1", "1.6.0"));
    }

    @Test
    public void rangeAndComparisonScopesFollowSemanticOrdering() {
        for (String scope : new String[]{
                "1.5.0以上", "1.5.0及以上", "1.5.0及以后", "1.5.0以后", "1.5.0起", "1.5.0+",
                ">=1.5.0", "≥1.5.0", "大于等于1.5.0版本"}) {
            assertTrue(scope, HiwearAnnouncementScope.matches(scope, "1.6.1"));
            assertTrue(scope, HiwearAnnouncementScope.matches(scope, "1.5.0"));
            assertFalse(scope, HiwearAnnouncementScope.matches(scope, "1.4.9"));
        }
        for (String scope : new String[]{
                "1.6.1以下", "1.6.1及以下", "1.6.1以内", "<=1.6.1", "≤1.6.1", "小于等于1.6.1"}) {
            assertTrue(scope, HiwearAnnouncementScope.matches(scope, "1.5.0"));
            assertTrue(scope, HiwearAnnouncementScope.matches(scope, "1.6.1"));
            assertFalse(scope, HiwearAnnouncementScope.matches(scope, "1.6.2"));
        }
        // 严格大于/小于不含端点
        assertTrue(HiwearAnnouncementScope.matches("大于1.5.0", "1.5.1"));
        assertFalse(HiwearAnnouncementScope.matches("大于1.5.0", "1.5.0"));
        assertTrue(HiwearAnnouncementScope.matches(">1.5.0", "1.5.1"));
        assertFalse(HiwearAnnouncementScope.matches(">1.5.0", "1.5.0"));
        assertTrue(HiwearAnnouncementScope.matches("小于1.6.1", "1.6.0"));
        assertFalse(HiwearAnnouncementScope.matches("小于1.6.1", "1.6.1"));
        assertTrue(HiwearAnnouncementScope.matches("<1.6.1", "1.6.0"));
        assertFalse(HiwearAnnouncementScope.matches("<1.6.1", "1.6.1"));
        // 数字感知排序：1.6.1 < 1.10.0
        assertTrue(HiwearAnnouncementScope.matches("1.6.1以上", "1.10.0"));
        // 修复版后缀沿用 VersionNameUtil 排序：1.6.1 < 1.6.1-fix < 1.6.2
        assertTrue(HiwearAnnouncementScope.matches("1.6.1以上", "1.6.1-fix"));
        assertFalse(HiwearAnnouncementScope.matches("1.6.2以上", "1.6.1-fix"));
    }

    @Test
    public void closedRangesSupportCommonSeparatorsAndBrackets() {
        for (String scope : new String[]{
                "1.5.0~1.6.1", "1.5.0到1.6.1", "1.5.0至1.6.1", "1.5.0～1.6.1",
                "1.5.0—1.6.1", "1.5.0–1.6.1", "1.5.0-1.6.1", "[1.5.0,1.6.1]"}) {
            assertTrue(scope, HiwearAnnouncementScope.matches(scope, "1.5.0"));
            assertTrue(scope, HiwearAnnouncementScope.matches(scope, "1.5.8"));
            assertTrue(scope, HiwearAnnouncementScope.matches(scope, "1.6.1"));
            assertFalse(scope, HiwearAnnouncementScope.matches(scope, "1.4.9"));
            assertFalse(scope, HiwearAnnouncementScope.matches(scope, "1.6.2"));
        }
    }

    @Test
    public void commaSeparatedAlternativesAreAnyOf() {
        assertTrue(HiwearAnnouncementScope.matches("1.4.0, 1.6.1", "1.6.1"));
        assertTrue(HiwearAnnouncementScope.matches("1.4.0，1.6.1", "1.4.0"));
        assertTrue(HiwearAnnouncementScope.matches("1.4.0;1.5.0以上", "1.5.5"));
        assertFalse(HiwearAnnouncementScope.matches("1.4.0, 1.6.1", "1.5.5"));
    }

    @Test
    public void unrecognizedNonEmptyScopeHidesAnnouncement() {
        for (String scope : new String[]{"未知", "1.5.0~", "1.5.0~未知", "约1.5", "1.5.0-foo"}) {
            assertFalse(scope, HiwearAnnouncementScope.matches(scope, "1.6.1"));
            assertFalse(scope, HiwearAnnouncementScope.matches(scope, "1.5.0"));
        }
    }

    @Test
    public void installedScopeUsesBuildVersion() {
        HiwearAnnouncement matching = announcement("1", "全部版本");
        HiwearAnnouncement exact = announcement("2", BuildConfig.VERSION_NAME);
        HiwearAnnouncement tooNew = announcement("3", "999.0.0以上");
        assertFalse(HiwearAnnouncementScope.matchesInstalledVersion(tooNew));
        assertTrue(HiwearAnnouncementScope.matchesInstalledVersion(matching));
        assertTrue(HiwearAnnouncementScope.matchesInstalledVersion(exact));
    }

    @Test public void malformedTermsCannotExpandAudience() {
        for (String s : new String[]{"全 版本","全版本以上","全版本x","1.6.1,garbage","[1,2","1,2]",
                "1.6.1,", "9~2,1.6.1", "1. 6.1","1.6.1;（（1.0,2.0））",
                ">=99999999999999999999999999","1,1,1,1,1,1,1,1,1,1,1,1,1,1,1,1,1",
                new String(new char[257]).replace((char)0,'1')}) {
            assertFalse(s, HiwearAnnouncementScope.matches(s,"1.6.1"));
        }
        assertFalse(HiwearAnnouncementScope.matches("(1.6.1,2]", "1.6.1"));
        assertTrue(HiwearAnnouncementScope.matches("1.2;[1.6.1,2)", "1.6.1"));
        assertFalse(HiwearAnnouncementScope.matches("[1.6.1,2)", "2"));
        assertTrue(HiwearAnnouncementScope.matches("1.6.1-BETA3 至 1.6.1", "1.6.1-BETA4"));
    }

    private static HiwearAnnouncement announcement(String number, String scope) {
        HiwearAnnouncement a = new HiwearAnnouncement();
        a.number = number;
        a.scope = scope;
        a.title = "测试";
        a.body = "正文";
        a.formatValid = true;
        return a;
    }

    @Test public void malformedRestrictionCannotBecomeAnUnrestrictedLegacyPost() {
        String body = "【公告】测试\n公告类型：重要公告\n正文\n公告编号：X\n";
        assertTrue(HiwearAnnouncementParser.parse(6087, "", body, 1).formatValid);
        for (String prefix : new String[]{"【适用版本】", "适用版本："}) {
            assertFalse(HiwearAnnouncementParser.parse(6087, "", body + prefix, 1).formatValid);
            for (String pad : new String[]{"\u3000", "\u00a0", "&#x2002;"}) {
                HiwearAnnouncement restricted = HiwearAnnouncementParser.parse(6087, "",
                        body + pad + prefix + pad + "99.0.0及以上", 1);
                assertTrue(restricted.formatValid);
                assertFalse(HiwearAnnouncementScope.matchesInstalledVersion(restricted));
                assertFalse(HiwearAnnouncementParser.parse(6087, "", body + prefix + pad, 1).formatValid);
            }
            for (String sep : new String[]{"\u2028", "\u2029", "\u0085", "&#x2028;", "&#133;", "&#13;"}) {
                HiwearAnnouncement item = HiwearAnnouncementParser.parse(6087, "",
                        body + "[b]" + prefix + "[/b]1.6.2" + sep + "及以上", 1);
                assertFalse(item.formatValid);
                assertFalse(item.eligible("重要公告"));
            }
        }
    }
    @Test public void hiddenFormattingCannotConcealRestrictionHeadersOrChangeOrdinaryProse() {
        String body = "【公告】测试\n公告类型：重要公告\n正文\n公告编号：X\n";
        for (String hidden : new String[]{"\uFEFF", "\u200B", "\u2060", "&#8203;", "\uD834\uDD73"}) {
            for (String header : new String[]{hidden + "【适用版本】", "【适用版本" + hidden + "】",
                    "适用" + hidden + "版本：", hidden + "适用版本："}) {
                HiwearAnnouncement item = HiwearAnnouncementParser.parse(6087, "",
                        body + header + "1.6.2及以上", 1);
                assertFalse(item.formatValid);
                assertFalse(item.eligible("重要公告"));
            }
        }
        String prose = "【适用版本说明】请参阅\u200B【适用版本】说明";
        HiwearAnnouncement ordinary = HiwearAnnouncementParser.parse(6087, "", body + prose, 1);
        assertTrue(ordinary.formatValid);
        assertTrue(ordinary.body.contains(prose));
    }
}
