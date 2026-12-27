package com.RobinNotBad.BiliClient.adapter.video;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.os.Looper;
import android.util.TypedValue;
import android.widget.TextView;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.util.Collections;

@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 33)
public class VideoCardCoverStyleTest {
    private static final String STYLE = SharedPreferencesUtil.QOOKIE_COVER_CARD_STYLE;
    private static final String ONLY_RECOMMEND = SharedPreferencesUtil.QOOKIE_COVER_ONLY_RECOMMEND;
    private static final String TITLE_SIZE = SharedPreferencesUtil.QOOKIE_COVER_TITLE_SIZE;
    private static final VideoCard CARD =
            new VideoCard("示例标题", "UP", "1 万观看", "", 1L, "BV1", "video");

    @Before
    @After
    public void resetPreferences() {
        ApplicationProvider.getApplicationContext();
        SharedPreferencesUtil.removeValue(com.RobinNotBad.BiliClient.util.RecommendationLayout.KEY);
        SharedPreferencesUtil.removeValue(STYLE);
        SharedPreferencesUtil.removeValue(ONLY_RECOMMEND);
        SharedPreferencesUtil.removeValue(TITLE_SIZE);
        flushPreferences();
    }

    private static void flushPreferences() {
        shadowOf(Looper.getMainLooper()).idle();
    }

    private static Context context() {
        return new ContextThemeWrapper(ApplicationProvider.getApplicationContext(), R.style.Theme_BiliClient);
    }

    @Test public void narrowCoverReclaimsIconWidthAndRestoresItWhenWidened() {
        android.widget.LinearLayout row = new android.widget.LinearLayout(context());
        row.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        // A detached row has no decor from which to inherit layout direction.
        row.setLayoutDirection(android.view.View.LAYOUT_DIRECTION_LTR);
        TextView views = new TextView(row.getContext());
        views.setText("1 万");
        row.addView(views, new android.widget.LinearLayout.LayoutParams(60,32));
        TextView author = new TextView(row.getContext());
        row.addView(author, new android.widget.LinearLayout.LayoutParams(0,32,1f));
        author.setLayoutDirection(android.view.View.LAYOUT_DIRECTION_LTR);
        author.setPadding(0,0,0,0);
        author.setTextSize(TypedValue.COMPLEX_UNIT_PX,20);
        author.setText("合成作者");
        author.setSingleLine();
        author.setEllipsize(android.text.TextUtils.TruncateAt.MARQUEE);
        author.setSelected(true);
        android.graphics.drawable.ColorDrawable icon = new android.graphics.drawable.ColorDrawable();
        icon.setBounds(0,0,22,22);
        author.setCompoundDrawablesRelative(icon,null,null,null);
        VideoCardHolder.fitAuthorIcon(author);
        for (int width : new int[]{41, 80, 41}) {
            // setCompoundDrawablesRelative requests layout from the first pass.
            // Measure the resolved physical padding after that pass as on device.
            for (int pass = 0; pass < 2; pass++) {
                row.measure(android.view.View.MeasureSpec.makeMeasureSpec(60 + width, android.view.View.MeasureSpec.EXACTLY),
                        android.view.View.MeasureSpec.makeMeasureSpec(32, android.view.View.MeasureSpec.EXACTLY));
                row.layout(0,0,60 + width,32);
            }
            assertEquals(width, author.getWidth());
            assertEquals(views.getRight(), author.getLeft());
            assertEquals(width == 41 ? null : icon, author.getCompoundDrawablesRelative()[0]);
            assertEquals(width == 41 ? 41 : 58, width - author.getCompoundPaddingLeft() - author.getCompoundPaddingRight());
            assertEquals("合成作者", author.getText().toString());
            assertEquals(android.text.TextUtils.TruncateAt.MARQUEE, author.getEllipsize());
        }
    }

    private static RecyclerView cardList(Context context) {
        RecyclerView list = new RecyclerView(context);
        list.setLayoutManager(new LinearLayoutManager(context));
        return list;
    }

    private static VideoCardAdapter adapter(Context context, boolean isRecommendationPage) {
        return new VideoCardAdapter(context, Collections.singletonList(CARD), isRecommendationPage);
    }

    @Test
    public void layoutOverridesOnlyRecommendationsAndInvalidChoicePreservesLegacyStyle() {
        String key = com.RobinNotBad.BiliClient.util.RecommendationLayout.KEY;
        Context ctx = context();
        RecyclerView list = cardList(ctx);
        SharedPreferencesUtil.putInt(key, 2);
        VideoCardAdapter rec = adapter(ctx, true);
        list.setAdapter(rec);
        flushPreferences();
        assertEquals(2, rec.getItemViewType(0));
        VideoCardHolder tile = rec.onCreateViewHolder(list, 2);
        rec.onBindViewHolder(tile, 0);
        assertNotNull(tile.itemView.findViewById(R.id.grid_cover_frame));
        assertEquals(0, adapter(ctx, false).getItemViewType(0));
        SharedPreferencesUtil.putInt(key, 1);
        flushPreferences();
        assertEquals(1, rec.getItemViewType(0));
        SharedPreferencesUtil.sharedPreferences.edit().putInt(key, 87).commit();
        flushPreferences();
        assertEquals(0, rec.getItemViewType(0));
        SharedPreferencesUtil.putBoolean(STYLE, true);
        flushPreferences();
        assertEquals(1, rec.getItemViewType(0));
        assertEquals(87, SharedPreferencesUtil.sharedPreferences.getInt(key, -1));
        list.setAdapter(null);
    }

    @Test
    public void coverStyleIsOptInAndOnlyEnabledOnTheRequestedPages() {
        Context context = context();
        RecyclerView list = cardList(context);
        VideoCardAdapter normal = adapter(context, false);
        assertEquals(0, normal.getItemViewType(0));
        assertNull(normal.onCreateViewHolder(list, 0).itemView.findViewById(R.id.cover_shade));

        SharedPreferencesUtil.putBoolean(STYLE, true);
        assertEquals(1, adapter(context, false).getItemViewType(0));

        SharedPreferencesUtil.putBoolean(ONLY_RECOMMEND, true);
        assertEquals(0, adapter(context, false).getItemViewType(0));
        assertEquals(1, adapter(context, true).getItemViewType(0));
    }

    @Test
    public void preferenceChangesInvalidateExistingRecyclerAndNewStyleImmediatelyApplies() {
        Context context = context();
        RecyclerView list = cardList(context);
        VideoCardAdapter adapter = adapter(context, false);
        int[] notifications = {0};
        RecyclerView.AdapterDataObserver observer = new RecyclerView.AdapterDataObserver() {
            @Override public void onChanged() { notifications[0]++; }
        };
        adapter.registerAdapterDataObserver(observer);
        list.setAdapter(adapter);
        flushPreferences();
        assertEquals(0, notifications[0]);

        SharedPreferencesUtil.putBoolean(STYLE, true);
        SharedPreferencesUtil.putInt(TITLE_SIZE, 21);
        flushPreferences();
        assertEquals(1, notifications[0]);
        assertEquals(1, adapter.getItemViewType(0));
        VideoCardHolder holder = adapter.onCreateViewHolder(list, adapter.getItemViewType(0));
        assertNotNull(holder.itemView.findViewById(R.id.cover_shade));
        adapter.setHighlightKeyword("示例");
        adapter.onBindViewHolder(holder, 0);
        assertTitleSp(context, holder, 21);

        SharedPreferencesUtil.putInt(TITLE_SIZE, 42);
        flushPreferences();
        assertEquals(2, notifications[0]);
        adapter.onBindViewHolder(holder, 0);
        assertTitleSp(context, holder, 24);

        SharedPreferencesUtil.putBoolean(ONLY_RECOMMEND, true);
        flushPreferences();
        assertEquals(3, notifications[0]);
        assertEquals(0, adapter.getItemViewType(0));

        list.setAdapter(null);
        SharedPreferencesUtil.putBoolean(ONLY_RECOMMEND, false);
        flushPreferences();
        assertEquals(3, notifications[0]);
        list.setAdapter(adapter);
        flushPreferences();
        assertEquals(4, notifications[0]);
        assertEquals(1, adapter.getItemViewType(0));
        list.setAdapter(null);
        adapter.unregisterAdapterDataObserver(observer);
    }

    private static void assertTitleSp(Context context, VideoCardHolder holder, int sp) {
        TextView title = holder.itemView.findViewById(R.id.text_title);
        float expected = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp,
                context.getResources().getDisplayMetrics());
        assertEquals(expected, title.getTextSize(), 0.6f);
    }
}
