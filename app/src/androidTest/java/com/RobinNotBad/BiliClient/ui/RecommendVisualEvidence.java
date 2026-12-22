package com.RobinNotBad.BiliClient.ui;

import android.app.Instrumentation;
import android.graphics.Bitmap;
import android.graphics.Point;
import android.graphics.Rect;
import android.os.Build;
import android.os.SystemClock;
import android.util.Base64;
import android.util.Base64OutputStream;
import android.util.DisplayMetrics;
import android.util.Xml;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.widget.TextView;

import androidx.recyclerview.widget.GridLayoutManager;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.video.RecommendActivity;
import com.RobinNotBad.BiliClient.util.ScreenProfile;
import junit.framework.TestCase;
import junit.framework.TestResult;
import org.json.JSONObject;
import org.xmlpull.v1.XmlSerializer;

import java.io.File;
import java.io.FileOutputStream;
import java.util.Locale;

/** Single named JUnit case in the existing custom instrumentation. No host-invented testcase. */
public final class RecommendVisualEvidence extends TestCase {
    private final Instrumentation inst;
    private final RecommendActivity feed;
    private final File dir;
    private final boolean round;

    private RecommendVisualEvidence(Instrumentation inst, RecommendActivity feed, File dir) {
        super("tapFirstTileOpensExpectedDetailAndReturn");
        this.inst = inst;
        this.feed = feed;
        this.dir = dir;
        this.round = ScreenProfile.isRoundScreen(feed.getResources().getConfiguration());
    }

    static void collect(Instrumentation inst, RecommendActivity feed) throws Exception {
        File dir = new File(feed.getFilesDir(), "recommend-proof-v1");
        if (!dir.mkdir()) throw new AssertionError("require fresh private proof directory");
        RecommendVisualEvidence test = new RecommendVisualEvidence(inst, feed, dir);
        final TestResult actual = test.run(); // JUnit dispatches getName() on this class
        if (actual.runCount() != 1) throw new AssertionError("case was not executed");
        try (FileOutputStream out = new FileOutputStream(new File(dir, "results.xml"))) {
            XmlSerializer xml = Xml.newSerializer();
            xml.setOutput(out, "UTF-8"); xml.startDocument("UTF-8", true);
            xml.startTag(null, "testsuite").attribute(null,"name",test.getClass().getName())
                    .attribute(null,"tests",Integer.toString(actual.runCount()))
                    .attribute(null,"errors",Integer.toString(actual.errorCount()))
                    .attribute(null,"failures",Integer.toString(actual.failureCount())).attribute(null,"skipped","0");
            xml.startTag(null,"testcase").attribute(null,"classname",test.getClass().getName())
                    .attribute(null,"name",test.getName());
            // Never put URLs, logcat or arbitrary exception messages in evidence.
            if (!actual.wasSuccessful()) {
                String kind = actual.errorCount() != 0 ? "error" : "failure";
                xml.startTag(null,kind).text("coordinate, destination or capture assertion failed").endTag(null,kind);
            }
            xml.endTag(null,"testcase"); xml.endTag(null,"testsuite"); xml.endDocument();
        }
        if (!actual.wasSuccessful()) {
            Throwable cause = (actual.errorCount() != 0 ? actual.errors() : actual.failures()).nextElement().thrownException();
            throw new AssertionError("real recommendation input/capture case failed", cause);
        }
    }

    // A 24 app-dp square must be entirely within the tile and round glass; pick
    // its center, not a point in the invisible corner or underneath the next row.
    private Point point(int side) {
        Point[] found = {null};
        inst.runOnMainSync(() -> {
            if (!feed.hasWindowFocus() || !(feed.recyclerView.getLayoutManager() instanceof GridLayoutManager)
                    || ((GridLayoutManager)feed.recyclerView.getLayoutManager()).getSpanCount() != 2) return;
            View tile = feed.recyclerView.getLayoutManager().findViewByPosition(0);
            if (tile == null || !tile.isShown() || !tile.isClickable()) return;
            TextView title = tile.findViewById(R.id.text_title);
            if (title == null || !"推荐视频 0：这是一条较长的测试标题".contentEquals(title.getText())) return;
            View snack = feed.findViewById(com.google.android.material.R.id.snackbar_text);
            if (snack != null && snack.isShown()) return;
            Rect b = new Rect();
            // getGlobalVisibleRect() is root-relative, but input coordinates are display-relative.
            View root = tile.getRootView();
            int[] origin = new int[2]; root.getLocationOnScreen(origin);
            if (!tile.getGlobalVisibleRect(b)) return;
            b.offset(origin[0],origin[1]);
            if (!b.intersect(0,0,240,240)) return;
            for (int y=b.top; y+side<=b.bottom; y+=2) for (int x=b.left; x+side<=b.right; x+=2) {
                int dx=Math.max(Math.abs(120-x), Math.abs(120-x-side));
                int dy=Math.max(Math.abs(120-y), Math.abs(120-y-side));
                if (!round || dx*dx+dy*dy<=116*116) { found[0]=new Point(x+side/2,y+side/2); return; }
            }
        });
        return found[0];
    }

    private void touch(Point p) {
        long down = SystemClock.uptimeMillis();
        for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
            MotionEvent e = MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,p.x,p.y,0);
            e.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            try { assertTrue("coordinate injection rejected", inst.getUiAutomation().injectInputEvent(e,true)); }
            finally { e.recycle(); }
        }
    }

    public void tapFirstTileOpensExpectedDetailAndReturn() throws Exception {
        assertTrue(round == (Build.VERSION.SDK_INT == 30));
        assertTrue(round || Build.VERSION.SDK_INT == 19);
        assertEquals(round, ScreenProfile.isRoundUi(feed));
        DisplayMetrics actualDisplay = new DisplayMetrics();
        feed.getWindowManager().getDefaultDisplay().getRealMetrics(actualDisplay);
        int appDpi = feed.getResources().getDisplayMetrics().densityDpi;
        assertEquals(160,actualDisplay.densityDpi);
        assertEquals(240,actualDisplay.widthPixels); assertEquals(240,actualDisplay.heightPixels);
        assertEquals(288,appDpi);
        int side = Math.round(24f*appDpi/160f);
        final Point input = point(side); assertNotNull("no safe first-tile target",input);
        new RecommendDetailStability(inst).check(feed,round,() -> touch(input));
        long until=SystemClock.uptimeMillis()+10000;
        Point restored;
        do { inst.waitForIdleSync(); restored=point(side); if (input.equals(restored)) break; SystemClock.sleep(75); }
        while (SystemClock.uptimeMillis() < until);
        assertEquals("return did not restore original focused recommendation tile",input,restored);
        // Consecutive pre/post focus-and-position samples bracket the actual compositor frame.
        SystemClock.sleep(250);
        assertEquals(input,point(side));
        Bitmap frame=inst.getUiAutomation().takeScreenshot();
        assertNotNull(frame);
        try {
            assertEquals(240,frame.getWidth()); assertEquals(240,frame.getHeight());
            try (Base64OutputStream out = new Base64OutputStream(new FileOutputStream(new File(dir,"grid.png.b64")),Base64.NO_WRAP)) {
                assertTrue(frame.compress(Bitmap.CompressFormat.PNG,100,out));
            }
        } finally { frame.recycle(); }
        assertEquals(input,point(side));
        Locale locale = feed.getResources().getConfiguration().locale;
        JSONObject device = new JSONObject().put("api",Build.VERSION.SDK_INT).put("abi",Build.CPU_ABI)
                .put("profile",Build.DEVICE).put("shape",round ? "native-round":"square")
                .put("width",actualDisplay.widthPixels).put("height",actualDisplay.heightPixels).put("dpi",actualDisplay.densityDpi)
                .put("ui_scale",Math.round(100f*appDpi/actualDisplay.densityDpi))
                .put("font_scale",Math.round(100f*feed.getResources().getConfiguration().fontScale))
                .put("locale",locale.toString()).put("system_image",Build.FINGERPRINT)
                .put("fixture","recommend-grid-two-offline-v1");
        try (FileOutputStream out=new FileOutputStream(new File(dir,"device.json"))) {
            out.write(device.toString().getBytes("UTF-8"));
        }
    }
}
