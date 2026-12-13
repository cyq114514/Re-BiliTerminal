package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.util.Arrays;

@RunWith(RobolectricTestRunner.class)
public class EmoteUsageStoreTest {
    @Test public void recentNamesHandlesFirstOpenAndRanksByCount() {
        Context context = ApplicationProvider.getApplicationContext();
        SharedPreferences previous = SharedPreferencesUtil.sharedPreferences;
        SharedPreferences prefs = context.getSharedPreferences("emote-test", Context.MODE_PRIVATE);
        SharedPreferencesUtil.sharedPreferences = prefs;
        try {
            assertTrue(EmoteUsageStore.recentNames(24).isEmpty());
            EmoteUsageStore.recordUse("A");
            EmoteUsageStore.recordUse("B");
            EmoteUsageStore.recordUse("B");
            assertEquals(Arrays.asList("B", "A"), EmoteUsageStore.recentNames(24));
            assertEquals(Arrays.asList("B"), EmoteUsageStore.recentNames(1));
        } finally {
            prefs.edit().clear().commit();
            SharedPreferencesUtil.sharedPreferences = previous;
        }
    }
}
