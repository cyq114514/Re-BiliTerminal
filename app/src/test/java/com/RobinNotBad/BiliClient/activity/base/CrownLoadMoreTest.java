package com.RobinNotBad.BiliClient.activity.base;

import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ScrollView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.RotaryScrollHelper;
import com.RobinNotBad.BiliClient.ui.widget.QookieQuickPanelView;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

/** Regression from PR #258, expanded to prove which actual page owns each crown event. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class CrownLoadMoreTest {
    private ActivityController<ProbeListActivity> controller;
    private ProbeListActivity activity;
    private SharedPreferences prefs;
    private Map<String, ?> previous;
    private final List<Integer> requests = new ArrayList<>();
    private static final String ROTARY = "ui_rotatory_enable";

    public static class ProbeListActivity extends RefreshListActivity {
        View scope;

        @Override
        protected void onCreate(Bundle savedInstanceState) {
            setTheme(R.style.Theme_BiliClient);
            super.onCreate(savedInstanceState);
        }

        @Override
        protected View rotaryScrollScope() {
            return scope;
        }
    }

    @Before
    public void setUp() {
        prefs = SharedPreferencesUtil.getSharedPreferences();
        previous = prefs.getAll();
        prefs.edit().putBoolean(ROTARY, true)
                .remove(SharedPreferencesUtil.QOOKIE_QUICK_ACTIONS).commit();
        controller = Robolectric.buildActivity(ProbeListActivity.class).create().start().resume().visible();
        activity = controller.get();
    }

    @After
    public void tearDown() {
        if (controller != null) controller.pause().stop().destroy();
        SharedPreferences.Editor restore = prefs.edit();
        if (previous.containsKey(ROTARY)) restore.putBoolean(ROTARY, (Boolean) previous.get(ROTARY));
        else restore.remove(ROTARY);
        String key = SharedPreferencesUtil.QOOKIE_QUICK_ACTIONS;
        if (previous.containsKey(key)) restore.putString(key, (String) previous.get(key));
        else restore.remove(key);
        restore.commit();
    }

    private static final class FixedAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        private final int count;

        FixedAdapter(int count) {
            this.count = count;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View item = new View(parent.getContext());
            item.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 200));
            return new RecyclerView.ViewHolder(item) {};
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {}

        @Override
        public int getItemCount() {
            return count;
        }
    }

    private void layout() {
        View decor = activity.getWindow().getDecorView();
        decor.measure(View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY));
        decor.layout(0, 0, 400, 600);
        RecyclerView list = activity.recyclerView;
        list.measure(View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY));
        list.layout(0, 0, 400, 400);
    }

    private FrameLayout contentHost() {
        // AppCompat's content parent is part of the real window focus tree.
        return activity.findViewById(android.R.id.content);
    }

    private View dispatchRoot() {
        // Same root as BaseActivity when there is no narrower page scope.
        return activity.getWindow().getDecorView().getRootView();
    }

    private ScrollView attachSecondScrollOwner() {
        FrameLayout host = contentHost();
        ScrollView container = new ScrollView(activity);
        View child = new View(activity);
        child.setFocusableInTouchMode(true);
        // ScrollView measures its child with an unspecified height; a plain View
        // with only a large LayoutParams would measure at zero under Robolectric.
        child.setMinimumHeight(1000);
        container.addView(child, new FrameLayout.LayoutParams(100, 1000));
        host.addView(container, new FrameLayout.LayoutParams(100, 200));
        layout();
        container.measure(View.MeasureSpec.makeMeasureSpec(100, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY));
        container.layout(0, 0, 100, 200);
        assertEquals("native scroll viewport height", 200, container.getHeight());
        assertTrue("native scroll content taller than viewport", child.getHeight() > container.getHeight());
        assertTrue(child.requestFocus());
        container.scrollTo(0, 0);
        assertSame(child, container.findFocus());
        assertSame("former owner must actually have window root focus", child, dispatchRoot().findFocus());
        assertTrue("fixture's former target really can scroll down", container.canScrollVertically(1));
        return container;
    }

    private void fillAtBottom(int count, boolean loading) {
        activity.recyclerView.setAdapter(new FixedAdapter(count));
        if (!loading) activity.setRefreshing(false);
        layout();
        RecyclerView list = activity.recyclerView;
        for (int i = 0; i < 100 && list.canScrollVertically(1); i++) list.scrollBy(0, 2000);
        layout();
        assertTrue("real attached/visible list", list.isShown() && list.isAttachedToWindow());
        assertFalse("fixture must be at the list edge", list.canScrollVertically(1));
        assertFalse("fixture must be laid out", list.hasPendingAdapterUpdates());
        assertFalse("fixture must be laid out", list.isLayoutRequested());
        activity.setOnLoadMoreListener(requests::add);
    }

    private static MotionEvent crownEvent(float axis) {
        MotionEvent.PointerProperties props = new MotionEvent.PointerProperties();
        props.id = 0;
        props.toolType = MotionEvent.TOOL_TYPE_UNKNOWN;
        MotionEvent.PointerCoords coords = new MotionEvent.PointerCoords();
        coords.setAxisValue(MotionEvent.AXIS_SCROLL, axis);
        long now = android.os.SystemClock.uptimeMillis();
        return MotionEvent.obtain(now, now, MotionEvent.ACTION_SCROLL, 1,
                new MotionEvent.PointerProperties[]{props}, new MotionEvent.PointerCoords[]{coords},
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_ROTARY_ENCODER, 0);
    }

    private boolean crown(float axis) {
        MotionEvent event = crownEvent(axis);
        try {
            return activity.dispatchGenericMotionEvent(event);
        } finally {
            event.recycle();
        }
    }

    /** Generate a real axis value for a measured physical pixel fraction on this density. */
    private boolean crownPixels(float pixels) {
        MotionEvent sample = crownEvent(-1f);
        float perAxis;
        try {
            perAxis = RotaryScrollHelper.rotaryDeltaPx(sample, activity,
                    RotaryScrollHelper.userScrollMultiplier());
        } finally {
            sample.recycle();
        }
        assertTrue(perAxis > 0f);
        MotionEvent pulse = crownEvent(-pixels / perAxis);
        try {
            assertEquals(pixels, RotaryScrollHelper.rotaryDeltaPx(pulse, activity,
                    RotaryScrollHelper.userScrollMultiplier()), .0001f);
            return activity.dispatchGenericMotionEvent(pulse);
        } finally {
            pulse.recycle();
        }
    }

    @Test
    public void aFormerScrollOwnerCannotCarryFractionIntoPagination() {
        fillAtBottom(0, false);
        ScrollView former = attachSecondScrollOwner();
        int offset = former.getScrollY();
        assertTrue(crownPixels(.49f));
        assertEquals("first owner receives no whole pixel", offset, former.getScrollY());
        assertSame("former owner still focused after its fraction",
                former.getChildAt(0), dispatchRoot().findFocus());
        assertTrue(requests.isEmpty());

        contentHost().removeView(former);
        layout();
        View title = activity.findViewById(R.id.pageName);
        title.setFocusableInTouchMode(true);
        assertTrue(title.requestFocus());
        assertSame("actual root focus returned to the primary page", title, dispatchRoot().findFocus());
        assertTrue(crownPixels(.02f));
        assertEquals("former .49 must not complete a pixel for this list", 1, activity.page);
        assertTrue(requests.isEmpty());
        assertTrue(crownPixels(.49f));
        assertEquals("same list's own .02 + .49 completes a forward pixel",
                Arrays.asList(2), requests);
    }

    @Test
    public void crownAtBottomTriggersOneActualNextPageEvenWithoutScrollCallback() {
        fillAtBottom(30, false);
        assertTrue(crown(-1f));
        assertEquals(Arrays.asList(2), requests);
        assertEquals(2, activity.page);
        crown(-2f);
        assertEquals(Arrays.asList(2), requests);
    }

    @Test
    public void firstPageSpinnerAndSubpixelCrownDoNotStartAnotherPage() {
        fillAtBottom(0, true);
        // Initial subclasses such as FavouriteOpusListActivity do not set fullRefreshing.
        assertTrue(activity.swipeRefreshLayout.isRefreshing());
        assertTrue(crown(-1f));
        assertEquals(1, activity.page);
        assertTrue(requests.isEmpty());

        activity.setRefreshing(false);
        layout();
        assertTrue(crown(1f));
        assertTrue(crown(-0.00001f));
        assertEquals(1, activity.page);
        assertTrue(requests.isEmpty());

        assertTrue(crown(-1f));
        assertEquals(Arrays.asList(2), requests);
    }

    @Test
    public void quickPanelOwnsCrownAndDoesNotPageBehindIt() throws Exception {
        fillAtBottom(0, false);
        activity.showQuickPanelFromKeyBinding();
        Field field = BaseActivity.class.getDeclaredField("quickPanel");
        field.setAccessible(true);
        QookieQuickPanelView panel = (QookieQuickPanelView) field.get(activity);
        assertNotNull(panel);
        assertTrue(panel.isShowing());
        assertTrue(crown(1f)); // Move to the second real panel slot.
        Field scroll = QookieQuickPanelView.class.getDeclaredField("scroll");
        scroll.setAccessible(true);
        float before = scroll.getFloat(panel);
        assertTrue(before > 0);
        assertTrue(crown(-1f));
        assertTrue("the visible panel actually scrolled", scroll.getFloat(panel) < before);
        assertEquals(1, activity.page);
        assertTrue(requests.isEmpty());
        // At the panel boundary the base may still scroll the page, but must not
        // synthesize a new pagination request while the overlay remains open.
        crown(-1f);
        assertTrue(requests.isEmpty());
        activity.onBackPressed();
        assertFalse(panel.isShowing());
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
                .idleFor(500, java.util.concurrent.TimeUnit.MILLISECONDS);
        layout();
        assertTrue(crown(-1f));
        assertEquals(Arrays.asList(2), requests);
    }

    @Test
    public void disabledCrownWithQuickPanelOpenCannotMovePanelOrFormerOwner() throws Exception {
        fillAtBottom(0, false);
        ScrollView former = attachSecondScrollOwner();
        activity.showQuickPanelFromKeyBinding();
        Field field = BaseActivity.class.getDeclaredField("quickPanel");
        field.setAccessible(true);
        QookieQuickPanelView panel = (QookieQuickPanelView) field.get(activity);
        assertNotNull(panel);
        assertTrue(panel.isShowing());
        Field scroll = QookieQuickPanelView.class.getDeclaredField("scroll");
        scroll.setAccessible(true);
        float initial = scroll.getFloat(panel);
        int behind = former.getScrollY();
        prefs.edit().putBoolean(ROTARY, false).commit();
        assertTrue("open panel owns disabled crown input", crown(1f));
        assertTrue("reverse input must not fall through", crown(-1f));
        assertEquals(initial, scroll.getFloat(panel), 0f);
        assertEquals(behind, former.getScrollY());
        assertTrue(requests.isEmpty());
        prefs.edit().putBoolean(ROTARY, true).commit();
        assertTrue(crown(1f));
        assertTrue("reenabling really permits the original panel movement", scroll.getFloat(panel) > initial);
        assertEquals(behind, former.getScrollY());
    }

    @Test
    public void otherScrollableTargetAndItsTerminalEdgeNeverPageTheList() {
        fillAtBottom(0, false);
        ScrollView unrelated = attachSecondScrollOwner();
        assertTrue(crown(-1f));
        assertTrue("actual other target moved", unrelated.getScrollY() > 0);
        assertTrue(requests.isEmpty());
        unrelated.scrollTo(0, 1000);
        assertFalse(unrelated.canScrollVertically(1));
        crown(-1f);
        assertEquals(1, activity.page);
        assertTrue(requests.isEmpty());
        activity.scope = unrelated;
        crown(-1f);
        assertTrue("an unrelated scope cannot select the list", requests.isEmpty());
    }

    @Test
    public void multilineEditorAndDisabledCrownNeverPageTheList() {
        fillAtBottom(0, false);
        FrameLayout host = contentHost();
        EditText editor = new EditText(activity);
        editor.setSingleLine(false);
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 40; i++) text.append("offline editor ").append(i).append('\n');
        editor.setText(text);
        host.addView(editor, new FrameLayout.LayoutParams(100, 100));
        layout();
        editor.measure(View.MeasureSpec.makeMeasureSpec(100, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(100, View.MeasureSpec.EXACTLY));
        editor.layout(0, 0, 100, 100);
        assertNotNull(editor.getLayout());
        assertTrue("real multiline layout exceeds viewport", editor.getLayout().getHeight() > editor.getHeight());
        assertTrue(editor.requestFocus());
        editor.setSelection(0);
        editor.scrollTo(0, 0);
        assertSame("editor actually owns root focus before dispatch", editor, dispatchRoot().findFocus());
        assertTrue(crown(-1f));
        assertTrue("editor retains focus", editor.isFocused());
        assertSame("editor retains the root focus used by production", editor, dispatchRoot().findFocus());
        assertTrue("crown moved editor", editor.getScrollY() > 0);
        assertTrue(requests.isEmpty());
        host.removeView(editor);
        layout();
        prefs.edit().putBoolean(ROTARY, false).commit();
        crown(-1f);
        assertEquals(1, activity.page);
        assertTrue(requests.isEmpty());
    }
}
