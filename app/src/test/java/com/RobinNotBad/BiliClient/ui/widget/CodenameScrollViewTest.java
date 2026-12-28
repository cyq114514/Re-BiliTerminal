package com.RobinNotBad.BiliClient.ui.widget;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;
import android.graphics.Rect;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * The API21 product fixture already observed a 56px single-line Layout with
 * measuredH=viewH=0. These controlled framework measure/layouts exercise the
 * pre-N erroneous fill predicate versus the local fix on the available JVM SDK.
 * They are not a claim of Android 5 emulator execution: the original real legacy
 * device contract continues to check the actual entry, title, UI and screenshots.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class CodenameScrollViewTest {
    private static final int WIDTH = 304;
    private static final int HEIGHT = 600;
    private static final int EDGE = 200;

    /** Models only the pre-24 platform's bad second-measure comparison. */
    private static final class IncorrectLegacyFill extends ScrollView {
        IncorrectLegacyFill(Context context) {
            super(context);
            setFillViewport(false);
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            super.onMeasure(widthSpec, heightSpec);
            View child = getChildAt(0);
            // Android 5 first compares with the whole view, then subtracts
            // its padding when imposing the height on the scrollable content.
            if (child.getMeasuredHeight() < getMeasuredHeight()) {
                child.measure(View.MeasureSpec.makeMeasureSpec(getMeasuredWidth(), View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(getMeasuredHeight() - getPaddingTop() - getPaddingBottom(),
                                View.MeasureSpec.EXACTLY));
            }
        }
    }

    private static final class Contents {
        final ScrollView scroll;
        final LinearLayout column;
        final LinearLayout card;
        final TextView title;
        final FrameLayout.LayoutParams columnParams;

        Contents(ScrollView scroll, int illustrationHeight, int edge, int topMargin, int bottomMargin) {
            this.scroll = scroll;
            Context context = scroll.getContext();
            scroll.setPadding(0, edge, 0, edge);
            column = new LinearLayout(context);
            column.setOrientation(LinearLayout.VERTICAL);
            column.setGravity(Gravity.CENTER_VERTICAL);
            columnParams = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            columnParams.topMargin = topMargin;
            columnParams.bottomMargin = bottomMargin;
            scroll.addView(column, columnParams);
            card = new LinearLayout(context);
            card.setOrientation(LinearLayout.VERTICAL);
            column.addView(card, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            View illustration = new View(context);
            card.addView(illustration, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    illustrationHeight));
            title = new TextView(context);
            title.setText("Clannad");
            title.setTextSize(TypedValue.COMPLEX_UNIT_PX, 41f); // recorded failure, fixture only
            title.setLetterSpacing(.18f);
            title.setMaxLines(1);
            card.addView(title, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        void measureAndLayout() {
            scroll.measure(View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(HEIGHT, View.MeasureSpec.EXACTLY));
            scroll.layout(0, 0, WIDTH, HEIGHT);
        }

        void assertCompleteTitle() {
            assertEquals(1, title.getLayout().getLineCount());
            assertEquals(0, title.getLayout().getEllipsisCount(0));
            assertTrue("actual title measured height positive", title.getMeasuredHeight() > 0);
            assertTrue("full actual glyph layout inside measured title",
                    title.getLayout().getHeight() <= title.getHeight() + 1);
        }

        int innerHeight() {
            return Math.max(0, scroll.getMeasuredHeight() - scroll.getPaddingTop()
                    - scroll.getPaddingBottom() - columnParams.topMargin - columnParams.bottomMargin);
        }
    }

    private static CodenameScrollView compat() {
        CodenameScrollView scroll = new CodenameScrollView(ApplicationProvider.getApplicationContext());
        scroll.setFillViewport(true);
        scroll.enableSafeLegacyFill();
        return scroll;
    }

    @Test
    public void oldPredicateCrushesActualTitleButSafeFillRetainsLongContent() {
        final int illustration = 228;
        Context context = ApplicationProvider.getApplicationContext();
        Contents old = new Contents(new IncorrectLegacyFill(context), illustration, EDGE, 0, 0);
        old.measureAndLayout();
        assertEquals("the old native comparison imposes the smaller padded height", old.innerHeight(),
                old.column.getMeasuredHeight());
        assertEquals("old cap consumed by previous illustration", 0, old.title.getMeasuredHeight());
        assertEquals("zero view height alongside a real line", 0, old.title.getHeight());
        assertEquals(1, old.title.getLayout().getLineCount());
        assertTrue(old.title.getLayout().getHeight() > old.title.getHeight() + 1);
        old.scroll.scrollBy(0, HEIGHT);
        assertEquals("old crushed content cannot reach its title by scrolling", 0, old.scroll.getScrollY());

        Contents corrected = new Contents(compat(), illustration, EDGE, 0, 0);
        corrected.measureAndLayout();
        corrected.assertCompleteTitle();
        assertTrue("do not shrink a natural long child to the padded viewport",
                corrected.column.getMeasuredHeight() > corrected.innerHeight());
        assertTrue(corrected.column.getMeasuredHeight() < corrected.scroll.getMeasuredHeight());
        assertEquals(EDGE, corrected.scroll.getPaddingTop());
        assertEquals(EDGE, corrected.scroll.getPaddingBottom());
        // ScrollView's public canScrollVertically uses child.bottom versus the
        // whole view extent (including padding), unlike its actual scrollTo
        // clamp. Drive the same synchronous scrollBy path as RotaryScrollView.
        int max = corrected.column.getHeight() - corrected.innerHeight();
        assertTrue("long content has positive actual scroll range", max > 1);
        assertEquals(0, corrected.scroll.getScrollY());

        int middle = max / 2;
        corrected.scroll.scrollBy(0, middle);
        assertEquals("actual content scrolls partway", middle, corrected.scroll.getScrollY());
        corrected.scroll.scrollBy(0, HEIGHT);
        assertEquals("corrected content scrolls to the padded bottom", max, corrected.scroll.getScrollY());

        Rect titleRect = new Rect();
        corrected.title.getDrawingRect(titleRect);
        corrected.scroll.offsetDescendantRectToMyCoords(corrected.title, titleRect);
        titleRect.offset(0, -corrected.scroll.getScrollY());
        assertTrue("scrolling reveals the complete real title inside the padded viewport",
                titleRect.height() > 0
                        && titleRect.top >= corrected.scroll.getPaddingTop()
                        && titleRect.bottom <= corrected.scroll.getHeight() - corrected.scroll.getPaddingBottom());

        corrected.scroll.scrollBy(0, -HEIGHT);
        assertEquals("actual content scrolls back to the beginning", 0, corrected.scroll.getScrollY());
    }

    @Test
    public void genuinelyShortContentFillsInnerHeightAndCentersWithoutIgnoringMargins() {
        Contents contents = new Contents(compat(), 32, EDGE, 8, 12);
        contents.measureAndLayout();
        contents.assertCompleteTitle();
        assertEquals(180, contents.innerHeight());
        assertEquals(contents.innerHeight(), contents.column.getMeasuredHeight());
        assertTrue(contents.card.getMeasuredHeight() < contents.column.getMeasuredHeight());
        int top = contents.card.getTop();
        int bottom = contents.column.getHeight() - contents.card.getBottom();
        assertTrue("short content still centers in its inner viewport", top > 0 && Math.abs(top - bottom) <= 1);
        assertFalse("short content has no artificial scroll range", contents.scroll.canScrollVertically(1));
        contents.scroll.scrollBy(0, HEIGHT);
        assertEquals("actual short content does not move", 0, contents.scroll.getScrollY());
    }

    @Test
    public void zeroInnerHeightNeverForcesNaturalContentToZero() {
        Contents contents = new Contents(compat(), 32, HEIGHT / 2, 0, 0);
        contents.measureAndLayout();
        assertEquals(0, contents.innerHeight());
        assertTrue(contents.column.getMeasuredHeight() > 0);
        contents.assertCompleteTitle();
    }

    @Test
    public void nativeFillViewportRemainsTheDefaultWithoutExplicitOptIn() {
        CodenameScrollView nativeScroll = new CodenameScrollView(ApplicationProvider.getApplicationContext());
        nativeScroll.setFillViewport(true);
        Contents contents = new Contents(nativeScroll, 32, EDGE, 0, 0);
        contents.measureAndLayout();
        assertTrue(nativeScroll.isFillViewport());
        contents.assertCompleteTitle();
        assertEquals(contents.innerHeight(), contents.column.getMeasuredHeight());
    }
}
