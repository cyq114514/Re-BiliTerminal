package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

/** qookie 右缘快捷面板动作注册表单测（测37）。 */
public class QookieQuickActionsTest {

    @Test
    public void builtinsAndPagesAreValid() {
        for (String a : QookieQuickActions.BUILTIN_ACTIONS)
            assertTrue(a, QookieQuickActions.isValid(a));
        for (String key : QookieQuickActions.PAGE_KEYS)
            assertTrue(QookieQuickActions.isValid(QookieQuickActions.PAGE_PREFIX + key));
        assertEquals(5 + 19, QookieQuickActions.ALL_ACTIONS.size());
        assertTrue(QookieQuickActions.isValid("page:music"));
        assertTrue(QookieQuickActions.isValid("page:announcement"));
    }

    @Test
    public void onlyMenuDismissesPanelOnClick() {
        assertTrue(QookieQuickActions.shouldDismissOnClick(QookieQuickActions.ACT_MENU));
        assertFalse(QookieQuickActions.shouldDismissOnClick(QookieQuickActions.ACT_BACK));
        assertFalse(QookieQuickActions.shouldDismissOnClick(QookieQuickActions.ACT_REFRESH));
        assertFalse(QookieQuickActions.shouldDismissOnClick(QookieQuickActions.ACT_TOP));
        assertFalse(QookieQuickActions.shouldDismissOnClick(QookieQuickActions.ACT_CLOSE));
        assertFalse(QookieQuickActions.shouldDismissOnClick("page:recommend"));
    }

    @Test
    public void parseFiltersDedupsAndKeepsOrder() {
        List<String> ids = QookieQuickActions.parseConfig(
                "menu,back,page:recommend,bogus,back,page:settings,");
        assertEquals(Arrays.asList("menu", "back", "page:recommend", "page:settings"), ids);
    }

    @Test
    public void emptyConfigFallsBackToDefault() {
        assertEquals(Arrays.asList(QookieQuickActions.DEFAULT_ACTIONS),
                QookieQuickActions.parseConfig(""));
        assertEquals(Arrays.asList(QookieQuickActions.DEFAULT_ACTIONS),
                QookieQuickActions.parseConfig("bogus,also-bogus"));
    }

    @Test
    public void pageKeyExtraction() {
        assertEquals("recommend", QookieQuickActions.pageKeyOf("page:recommend"));
        assertNull(QookieQuickActions.pageKeyOf("menu"));
        assertNull(QookieQuickActions.pageKeyOf("page:nope"));
        assertTrue(QookieQuickActions.isPageAction("page:dynamic"));
        assertFalse(QookieQuickActions.isPageAction("page:nope"));
    }

    @Test
    public void serializeRoundTrips() {
        List<String> ids = Arrays.asList("menu", "page:message", "close");
        String s = QookieQuickActions.serialize(ids);
        assertEquals("menu,page:message,close", s);
        assertEquals(ids, QookieQuickActions.parseConfig(s));
    }
}
