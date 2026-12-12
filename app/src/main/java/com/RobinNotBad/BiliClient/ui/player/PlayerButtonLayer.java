package com.RobinNotBad.BiliClient.ui.player;

import android.graphics.Rect;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.util.RoundGeometry;

/** Moves the actual controls, so all playback, long-press and accessibility handlers survive. */
public final class PlayerButtonLayer extends FrameLayout {
    private final RelativeLayout host;
    private final PlayerLayout config;
    private final View quickMenu;
    private final LinearLayout.LayoutParams menuParams;
    private final float originalTranslation;
    private final Original[] originals = new Original[PlayerLayout.IDS.length];

    private static final class Original {
        final View view;
        final ViewGroup parent;
        final ViewGroup.LayoutParams params;
        final int index;
        final Rect padding;
        final float textSize;

        Original(View v) {
            view = v;
            parent = (ViewGroup) v.getParent();
            params = v.getLayoutParams();
            index = parent.indexOfChild(v);
            padding = new Rect(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(), v.getPaddingBottom());
            textSize = v instanceof TextView ? ((TextView) v).getTextSize() : 0;
            parent.removeView(v);
        }

        void restore() {
            ((ViewGroup) view.getParent()).removeView(view);
            view.setPadding(padding.left, padding.top, padding.right, padding.bottom);
            if (view instanceof TextView) ((TextView) view).setTextSize(TypedValue.COMPLEX_UNIT_PX, textSize);
            parent.addView(view, index, params);
        }
    }

    public PlayerButtonLayer(RelativeLayout host, PlayerLayout config, boolean legacy, boolean round) {
        super(host.getContext());
        this.host = host;
        this.config = config;
        int gap = Math.round(4 * getResources().getDisplayMetrics().density);
        int inset = round ? RoundGeometry.inscribedInsetPx(Math.min(getResources().getDisplayMetrics().widthPixels,
                getResources().getDisplayMetrics().heightPixels)) : gap;
        setPadding(inset, gap, inset, gap);
        for (int i = 0; i < originals.length; i++) {
            View view = host.findViewById(PlayerLayout.IDS[i]);
            originals[i] = new Original(view);
            // The wrapper owns the user preference; the player still controls individual availability.
            FrameLayout cell = new FrameLayout(getContext());
            cell.setVisibility(config.hidden[i] ? GONE : VISIBLE);
            cell.addView(view, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
            addView(cell);
        }
        // Keep the expanded menu on the opposite edge so it cannot cover its own toggle.
        quickMenu = host.findViewById(R.id.right_second);
        menuParams = (LinearLayout.LayoutParams) quickMenu.getLayoutParams();
        LinearLayout.LayoutParams popup = new LinearLayout.LayoutParams(menuParams.width, menuParams.height);
        popup.gravity = config.y[5] >= .5f ? Gravity.TOP : Gravity.BOTTOM;
        quickMenu.setLayoutParams(popup);
        View column = host.findViewById(R.id.right_control);
        originalTranslation = column.getTranslationY();
        column.setTranslationY(0);
        host.findViewById(R.id.bottom_buttons).setVisibility(GONE);
        RelativeLayout.LayoutParams lp = new RelativeLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT);
        lp.addRule(RelativeLayout.BELOW, R.id.top);
        lp.addRule(RelativeLayout.ABOVE, legacy ? R.id.text_progress : R.id.bottom_text_bar);
        // The expandable quick menu and all popups must stay above the custom buttons.
        host.addView(this, host.indexOfChild(host.findViewById(R.id.right_control)), lp);
        setAlpha(config.opacity / 100f);
    }

    public void restore() {
        // Removing siblings shifts their indices. Undo the exact sequence in reverse.
        for (int i = originals.length - 1; i >= 0; i--) originals[i].restore();
        menuParams.width = quickMenu.getLayoutParams().width;
        quickMenu.setLayoutParams(menuParams);
        host.findViewById(R.id.right_control).setTranslationY(originalTranslation);
        host.findViewById(R.id.bottom_buttons).setVisibility(VISIBLE);
        host.removeView(this);
    }

    private int diameter;
    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec), height = MeasureSpec.getSize(heightSpec);
        setMeasuredDimension(width, height);
        int d = config.diameter(width - getPaddingLeft() - getPaddingRight(),
                height - getPaddingTop() - getPaddingBottom(), getResources().getDisplayMetrics().density);
        int exact = MeasureSpec.makeMeasureSpec(d, MeasureSpec.EXACTLY);
        for (int i = 0; i < originals.length; i++) {
            View v = originals[i].view;
            if (d != diameter) {
                if (v instanceof TextView) {
                    v.setPadding(0, 0, 0, 0);
                    ((TextView) v).setTextSize(TypedValue.COMPLEX_UNIT_PX, Math.min(originals[i].textSize, d * .34f));
                } else {
                    int pad = d / 5;
                    v.setPadding(pad, pad, pad, pad);
                }
            }
            getChildAt(i).measure(exact, exact);
        }
        diameter = d;
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int w = getWidth() - getPaddingLeft() - getPaddingRight() - diameter;
        int h = getHeight() - getPaddingTop() - getPaddingBottom() - diameter;
        for (int i = 0; i < originals.length; i++) {
            int x = getPaddingLeft() + Math.round(config.x[i] * w);
            int y = getPaddingTop() + Math.round(config.y[i] * h);
            getChildAt(i).layout(x, y, x + diameter, y + diameter);
        }
    }
}
