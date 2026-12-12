package com.RobinNotBad.BiliClient.ui.player;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.json.JSONException;
import org.json.JSONObject;

/** Coordinates are fractions of the available travel, not screen pixels. */
public final class PlayerLayout {
    public static final int[] IDS = {
            R.id.button_seek_back, R.id.text_speed, R.id.button_seek_forward,
            R.id.danmaku_btn, R.id.rotate_btn, R.id.menu_btn,
            R.id.button_quality, R.id.button_sound_cut, R.id.button_video,
            R.id.button_sound_add, R.id.button_page_selector
    };
    public static final String[] NAMES = {"快退", "倍速", "快进", "弹幕", "旋转", "更多",
            "清晰度", "音量减", "播放", "音量加", "分 P"};
    public static final int[] ICONS = {R.drawable.arrow_back, R.drawable.icon_speed_qookie,
            R.drawable.arrow_forward, R.drawable.icon_danmaku_toggle, R.drawable.icon_rotate,
            R.drawable.icon_more_square, R.drawable.icon_menu, R.drawable.icon_sound_cut,
            R.drawable.player_icon_play, R.drawable.icon_sound_add, R.drawable.icon_folder};
    private static final String[] KEYS = {"back", "speed", "forward", "danmaku", "rotate", "more",
            "quality", "quieter", "play", "louder", "pages"};
    public final float[] x = {0,0,0,1,1,1,0,.25f,.5f,.75f,1};
    public final float[] y = {0,1/3f,2/3f,0,1/3f,2/3f,1,1,1,1,1};
    public final boolean[] hidden = new boolean[IDS.length];
    public int size = 38, opacity = 100;

    public static String profile(boolean legacy, boolean round, boolean landscape) {
        return (legacy ? "legacy_" : "modern_") + (round ? "round" : landscape ? "wide" : "tall");
    }

    public static boolean canHide(int i) {
        return IDS[i] != R.id.button_video && IDS[i] != R.id.menu_btn;
    }

    // Adjacent buttons must separate on at least one axis. For normalized distance u,
    // u * (width - diameter) >= diameter. Re-evaluate after rotation and multi-window changes.
    public int diameter(int width, int height, float density) {
        int d = Math.min(Math.round(size * density), Math.min(width / 5, height / 4));
        for (int i = 0; i < IDS.length; i++) {
            for (int j = 0; j < i; j++) {
                float dx = Math.abs(x[i] - x[j]), dy = Math.abs(y[i] - y[j]);
                d = Math.min(d, (int) Math.max(width * dx / (1 + dx), height * dy / (1 + dy)));
            }
        }
        return Math.max(1, d);
    }

    public boolean valid() {
        if (size < 24 || size > 56 || opacity < 30 || opacity > 100) return false;
        for (int i = 0; i < IDS.length; i++) {
            if (!(x[i] >= 0 && x[i] <= 1 && y[i] >= 0 && y[i] <= 1)) return false;
            if (hidden[i] && !canHide(i)) return false;
            for (int j = 0; j < i; j++) {
                if (Math.abs(x[i] - x[j]) < .08f && Math.abs(y[i] - y[j]) < .08f) return false;
            }
        }
        return true;
    }

    public void swap(int i, int j) {
        float a = x[i], b = y[i];
        x[i] = x[j]; y[i] = y[j];
        x[j] = a; y[j] = b;
    }

    public JSONObject encode() throws JSONException {
        JSONObject json = new JSONObject().put("version", 1).put("size", size).put("opacity", opacity);
        for (int i = 0; i < IDS.length; i++) {
            json.put(KEYS[i], new JSONObject().put("x", x[i]).put("y", y[i]).put("hidden", hidden[i]));
        }
        return json;
    }

    public static PlayerLayout decode(JSONObject json) {
        if (json == null || json.optInt("version") != 1) return null;
        try {
            PlayerLayout layout = new PlayerLayout();
            layout.size = json.getInt("size");
            layout.opacity = json.getInt("opacity");
            for (int i = 0; i < IDS.length; i++) {
                JSONObject button = json.getJSONObject(KEYS[i]);
                layout.x[i] = (float) button.getDouble("x");
                layout.y[i] = (float) button.getDouble("y");
                layout.hidden[i] = button.getBoolean("hidden");
            }
            return layout.valid() ? layout : null;
        } catch (JSONException invalid) {
            return null;
        }
    }

    private static JSONObject profiles() {
        try {
            return new JSONObject(SharedPreferencesUtil.getString(SharedPreferencesUtil.PLAYER_LAYOUTS, "{}"));
        } catch (JSONException invalid) {
            return new JSONObject();
        }
    }

    public static PlayerLayout read(String profile) {
        return decode(profiles().optJSONObject(profile));
    }

    public static void save(String profile, PlayerLayout layout) throws JSONException {
        JSONObject all = profiles();
        if (layout == null) all.remove(profile);
        else {
            if (!layout.valid()) throw new JSONException("Invalid button layout");
            all.put(profile, layout.encode());
        }
        SharedPreferencesUtil.putString(SharedPreferencesUtil.PLAYER_LAYOUTS, all.toString());
    }
}
