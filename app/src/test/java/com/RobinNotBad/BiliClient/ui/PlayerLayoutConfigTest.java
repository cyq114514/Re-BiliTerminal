package com.RobinNotBad.BiliClient.ui;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.ui.player.PlayerLayout;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class)
public class PlayerLayoutConfigTest {
    @Test public void profilesAreIndependentAndResetRemovesOnlyOne() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        SharedPreferences old = SharedPreferencesUtil.sharedPreferences;
        SharedPreferencesUtil.sharedPreferences = context.getSharedPreferences("layout-test", 0);
        try {
            String wide = PlayerLayout.profile(false, false, true);
            String tall = PlayerLayout.profile(false, false, false);
            String round = PlayerLayout.profile(true, true, false);
            assertEquals(round, PlayerLayout.profile(true, true, true));
            assertNotEquals(round, PlayerLayout.profile(false, true, true));
            PlayerLayout draft = new PlayerLayout();
            draft.swap(0, 8);
            draft.hidden[1] = true;
            draft.opacity = 70;
            PlayerLayout.save(wide, draft);
            PlayerLayout.save(round, new PlayerLayout());
            assertNull(PlayerLayout.read(tall));
            assertEquals(draft.encode().toString(), PlayerLayout.read(wide).encode().toString());
            PlayerLayout.save(round, null);
            assertNull(PlayerLayout.read(round));
            assertTrue(PlayerLayout.read(wide).hidden[1]);
            SharedPreferencesUtil.putString(SharedPreferencesUtil.PLAYER_LAYOUTS, "bad");
            assertNull(PlayerLayout.read(wide));
        } finally {
            SharedPreferencesUtil.sharedPreferences = old;
        }
    }

    @Test public void rejectsUnsafeOrIncompleteLayouts() throws Exception {
        PlayerLayout draft = new PlayerLayout();
        assertNull(PlayerLayout.decode(new JSONObject()));
        assertNull(PlayerLayout.decode(draft.encode().put("version", 2)));
        assertNull(PlayerLayout.decode(draft.encode().put("opacity", 0)));
        assertNull(PlayerLayout.decode(draft.encode().put("size", 500)));
        for (int protectedButton : new int[]{5, 8}) {
            draft.hidden[protectedButton] = true;
            assertFalse(draft.valid());
            draft.hidden[protectedButton] = false;
        }
        draft.x[1] = Float.NaN;
        assertFalse(draft.valid());
        draft.x[1] = draft.x[0];
        draft.y[1] = draft.y[0];
        assertFalse(draft.valid());
    }

    @Test public void sizeOnlyProfilesKeepNativeLayoutAndPersistPerButtonLimits() throws Exception {
        PlayerLayout draft = new PlayerLayout();
        draft.size = 24; // Existing v1 backup from the old global size menu.
        PlayerLayout old = PlayerLayout.decode(draft.encode());
        assertFalse(old.needsCustomLayer());
        assertEquals(24, old.sizeLimit(0, false));
        assertEquals(0, old.sizeLimit(8, false));

        draft.sideSize[0] = 16;
        PlayerLayout saved = PlayerLayout.decode(draft.encode());
        assertFalse(saved.needsCustomLayer());
        assertEquals(16, saved.sizeLimit(0, false));
        assertEquals(24, saved.sizeLimit(1, false));
        saved.swap(0, 1);
        assertTrue(saved.needsCustomLayer());
        assertEquals(16, saved.sizeLimit(0, true));
        assertEquals(0, saved.sizeLimit(1, true));
        saved.sideSize[0] = 1;
        assertNull(PlayerLayout.decode(saved.encode()));
    }

    @Test public void freePositionsStaySeparatedAcrossAspectRatios() {
        PlayerLayout layout = new PlayerLayout();
        layout.x[1] = .43f;
        layout.y[1] = .41f;
        assertTrue(layout.valid());
        for (int w : new int[]{136, 240, 384, 720, 1920}) {
            for (int h : new int[]{96, 384, 720, 1920}) {
                int d = layout.diameter(w, h, 2);
                for (int i = 0; i < layout.x.length; i++) {
                    for (int j = 0; j < i; j++) {
                        int dx = Math.abs(Math.round(layout.x[i] * (w - d)) - Math.round(layout.x[j] * (w - d)));
                        int dy = Math.abs(Math.round(layout.y[i] * (h - d)) - Math.round(layout.y[j] * (h - d)));
                        assertTrue(dx >= d || dy >= d);
                    }
                }
            }
        }
    }
}
