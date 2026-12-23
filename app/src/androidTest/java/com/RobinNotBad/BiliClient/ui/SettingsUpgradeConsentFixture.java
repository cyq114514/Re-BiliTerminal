package com.RobinNotBad.BiliClient.ui;

import java.util.LinkedHashMap;
import java.util.Map;

/** Settings upgrade test only. These are the stored values for a previously declined user,
 * not a substitute for testing either version's interactive consent or defaults. */
final class SettingsUpgradeConsentFixture {
    private SettingsUpgradeConsentFixture() {}

    static Map<String, Boolean> declined() {
        Map<String, Boolean> values = new LinkedHashMap<String, Boolean>();
        // Baseline 96639cf3: CrashReportUtil.decide(false) and usage statistics off.
        values.put("crash_report_opt_in", false);
        values.put("crash_report_opt_in_asked", true);
        values.put("usage_stats_opt_in", false);
        // The candidate's independent keys must also stay disabled on the offline device.
        values.put("crash_report_enabled_v2", false);
        values.put("crash_report_notice_v2", true);
        values.put("usage_stats_enabled_v2", false);
        return values;
    }

    static boolean isExplicitlyDeclined(Map<String, ?> actual) {
        for (Map.Entry<String, Boolean> entry : declined().entrySet()) {
            if (!entry.getValue().equals(actual.get(entry.getKey()))) return false;
        }
        return true;
    }
}
