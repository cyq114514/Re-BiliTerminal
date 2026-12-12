package com.RobinNotBad.BiliClient.activity.settings;

/** Direct entry from the dial settings, independent of the active playback style. */
public final class QookieLayoutEditorActivity extends PlayerLayoutEditorActivity {
    @Override protected int initialProfile() { return DIAL; }
}
