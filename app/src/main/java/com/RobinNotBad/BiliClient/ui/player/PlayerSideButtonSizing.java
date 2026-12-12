package com.RobinNotBad.BiliClient.ui.player;

import android.view.View;

import java.util.ArrayList;
import java.util.List;

/** Applies size caps without changing the parent layout or the centers of the touch targets. */
public final class PlayerSideButtonSizing {
    private final List<Binding> bindings = new ArrayList<>();

    public PlayerSideButtonSizing(View host, PlayerLayout profile, boolean customLayer) {
        float density = host.getResources().getDisplayMetrics().density;
        for (int i = 0; i < PlayerLayout.SIDE_BUTTON_COUNT; i++) {
            int dp = profile.sizeLimit(i, customLayer);
            if (dp == 0) continue;
            View button = host.findViewById(PlayerLayout.IDS[i]);
            if (button != null) bindings.add(new Binding(button, Math.max(1, Math.round(dp * density))));
        }
    }

    public void restore() {
        for (Binding binding : bindings) binding.restore();
        bindings.clear();
    }

    private static final class Binding implements View.OnLayoutChangeListener {
        private final View button;
        private final int limit;
        private final float originalX, originalY;

        Binding(View button, int limit) {
            this.button = button;
            this.limit = limit;
            originalX = button.getScaleX();
            originalY = button.getScaleY();
            button.addOnLayoutChangeListener(this);
            update();
        }

        private void update() {
            int available = Math.min(button.getWidth(), button.getHeight());
            float scale = available > limit ? (float) limit / available : 1f;
            button.setScaleX(originalX * scale);
            button.setScaleY(originalY * scale);
        }

        @Override public void onLayoutChange(View view, int l, int t, int r, int b,
                int oldL, int oldT, int oldR, int oldB) {
            update();
        }

        void restore() {
            button.removeOnLayoutChangeListener(this);
            button.setScaleX(originalX);
            button.setScaleY(originalY);
        }
    }
}
