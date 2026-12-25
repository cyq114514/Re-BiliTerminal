package com.RobinNotBad.BiliClient.ui;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.os.Build;
import android.os.SystemClock;
import android.text.Layout;
import android.util.Base64;
import android.util.Base64OutputStream;
import android.util.DisplayMetrics;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Actual compositor acceptance, not an offscreen rendering. The Layout ink mask is
 * only an ephemeral reference to correlate each real glyph and its blank pixels in
 * actual screenshots. The original untouched screenshot is the only saved evidence. */
final class LegacyRotaryGlyphEvidence {
    private static final String[] LABELS = {"详情（视频 / 动态 / 图文）", "评论（详情评论区 / 回复）", "通用（其余滚动 / 影音操作）"};
    private final Instrumentation runner;
    private final Context target;

    LegacyRotaryGlyphEvidence(Instrumentation runner) {
        this.runner = runner;
        target = runner.getTargetContext();
    }

    static String label(int tier) { return LABELS[tier]; }

    static final class Hit {
        final Geometry geometry;
        final int glyphs, correlation, ink, blank, titleCorr, width, height;
        final String pngSha;
        Hit(Geometry geometry, Score score, Bitmap actual, String pngSha) {
            this.geometry = geometry; glyphs = score.glyphs;
            correlation = score.correlation; ink = score.ink; blank = score.blank; titleCorr = score.titleCorr;
            width = actual.getWidth(); height = actual.getHeight(); this.pngSha = pngSha;
        }
        String frame() { return width + "x" + height; }
        String receipt(String part) {
            return part + "Glyphs=" + glyphs + " " + part + "Frames=2 " + part + "Corr=" + correlation
                    + " " + part + "Ink=" + ink + " " + part + "Blank=" + blank
                    + " " + part + "TitleCorr=" + titleCorr + " " + part + "Frame=" + frame()
                    + " " + part + "Sha=" + pngSha;
        }
    }

    /** Physically scroll the genuine container until every glyph is inside its
     * transformed clip and the physical display. Then require two consecutive
     * screenshots whose actual ink matches the same exact owned widget. */
    Hit capture(Activity screen, int inputId, boolean label, String expected, String file) throws Exception {
        long deadline = SystemClock.uptimeMillis() + 18000;
        Geometry previous = null;
        Score previousScore = null;
        Bitmap lastDiagnostic = null;
        String diagnostic = "no actual layout";
        int gestures = 0, stagnant = 0;
        String scrollTrace = "";
        try {
            do {
                Geometry current = measure(screen, inputId, label, expected, true);
                if (current == null) {
                    previous = null; previousScore = null;
                    SystemClock.sleep(100);
                    continue;
                }
                if (current.cells == null) {
                    previous = null; previousScore = null;
                    diagnostic = current.reason + " delta=" + current.delta + " clip=" + current.clip
                            + " viewport=" + current.viewport + " alpha=" + current.alpha;
                    if (current.delta != 0 && current.alpha >= .95f && gestures < 32 && current.viewport != null) {
                        DragProof move = drag(current, stagnant);
                        if (move.sent) {
                            gestures++;
                            stagnant = move.advanced ? 0 : stagnant + 1;
                            scrollTrace = move.describe() + " stagnant=" + stagnant;
                        } else { stagnant++; scrollTrace = move.describe(); SystemClock.sleep(100); }
                    } else SystemClock.sleep(100);
                    continue;
                }
                runner.waitForIdleSync();
                Bitmap actual = runner.getUiAutomation().takeScreenshot();
                if (actual == null) { previous = null; previousScore = null; SystemClock.sleep(80); continue; }
                Geometry after = measure(screen, inputId, label, expected, false);
                boolean same = current.same(after) && current.displayW == actual.getWidth()
                        && current.displayH == actual.getHeight();
                Score score = same ? compare(actual, current) : null;
                if (score != null && score.pass) {
                    Score title = compare(actual, current.header);
                    score.pass = title.pass;
                    score.titleCorr = title.correlation;
                    if (!title.pass) score.reason = "actual appearance page title mismatch: " + title.reason;
                }
                boolean stable = score != null && score.pass && current.same(previous) && previousScore != null;
                if (stable) {
                    try {
                        check(Build.VERSION.SDK_INT != 19 || (actual.getWidth() == 240 && actual.getHeight() == 240),
                                "API19 compositor is not physically 240x240");
                        String pngSha = save(actual, file);
                        score.correlation = Math.min(score.correlation, previousScore.correlation);
                        score.ink = Math.min(score.ink, previousScore.ink);
                        score.blank = Math.min(score.blank, previousScore.blank);
                        score.titleCorr = Math.min(score.titleCorr, previousScore.titleCorr);
                        return new Hit(current, score, actual, pngSha);
                    } finally { actual.recycle(); }
                }
                diagnostic = same && score != null ? score.reason : "owner or physical geometry changed during screenshot";
                previous = same && score != null && score.pass ? current : null;
                previousScore = previous == null ? null : score;
                if (lastDiagnostic != null) lastDiagnostic.recycle();
                lastDiagnostic = actual;
                SystemClock.sleep(80);
            } while (SystemClock.uptimeMillis() < deadline);
            AssertionError error = new AssertionError("actual owned rotary glyph frame not established: " + file
                    + " scrollGestures=" + gestures + " " + diagnostic + " lastPhysicalScroll=" + scrollTrace);
            // Failure evidence is diagnostic only. Even if geometry never became
            // admissible, retain a genuine compositor frame rather than a View render.
            if (lastDiagnostic == null) {
                try { lastDiagnostic = runner.getUiAutomation().takeScreenshot(); }
                catch (Throwable t) { error.addSuppressed(t); }
            }
            if (lastDiagnostic != null) {
                try { save(lastDiagnostic, file + "-unreachable"); }
                catch (Throwable t) { error.addSuppressed(t); }
            }
            throw error;
        } finally { if (lastDiagnostic != null) lastDiagnostic.recycle(); }
    }

    Rect revalidateEditor(Activity screen, int inputId, String expected, Hit hit) {
        Geometry fresh = measure(screen, inputId, false, expected, false);
        check(hit.geometry.same(fresh) && fresh.text == fresh.input && fresh.clip != null
                        && fresh.clip.width() >= 20 && fresh.clip.height() >= 18
                        && fresh.safe(fresh.clip.centerX(), fresh.clip.centerY()),
                "actual editor identity/geometry changed before touch");
        return new Rect(fresh.clip);
    }

    private Geometry measure(final Activity screen, final int inputId, final boolean isLabel,
                             final String expected, final boolean reference) {
        final Geometry[] result = new Geometry[1];
        final Throwable[] error = new Throwable[1];
        runner.runOnMainSync(new Runnable() {
            @Override public void run() {
                try { result[0] = Geometry.read(screen, inputId, isLabel, expected, reference); }
                catch (Throwable t) { error[0] = t; }
            }
        });
        if (error[0] != null) throw new AssertionError(error[0]);
        return result[0];
    }

    private static final class DragProof {
        boolean sent, advanced;
        int before, after, x, y0, y1;
        String reason = "no safe non-editor origin";
        String describe() { return "sent=" + sent + " advanced=" + advanced + " scrollY=" + before + "->" + after
                + " stroke=" + x + "," + y0 + "->" + y1 + " " + reason; }
    }

    private DragProof drag(final Geometry g, final int stagnant) {
        final DragProof proof = new DragProof();
        final Rect r = g.viewport;
        if (r == null || r.height() < 42) return proof;
        final ScrollView[] owned = new ScrollView[1];
        runner.runOnMainSync(new Runnable() {
            @Override public void run() {
                if (!g.owner.hasWindowFocus() || g.owner.isFinishing()) return;
                View view = g.owner.findViewById(g.owner.getResources().getIdentifier("scrollView", "id", g.owner.getPackageName()));
                if (!(view instanceof ScrollView)) return;
                ScrollView port = (ScrollView) view;
                Rect now = visible(port);
                if (now == null || !now.intersect(0, 0, g.displayW, g.displayH) || !now.equals(r)) return;
                proof.before = port.getScrollY();
                int sign = Integer.signum(g.delta);
                // Start on actual non-editable content, never inside an EditText
                // whose touch selection can disallow parent interception on API19.
                List<Rect> editors = new ArrayList<>();
                collectEditors(port, editors);
                int[] starts = {65, 75, 55, 85, 45};
                int[] columns = {50, 30, 70};
                for (int attempt = 0; attempt < starts.length * columns.length; attempt++) {
                    int variant = (attempt + stagnant) % (starts.length * columns.length);
                    int percent = starts[variant % starts.length];
                    int y0 = r.top + r.height() * (sign > 0 ? percent : 100 - percent) / 100;
                    int x = r.left + r.width() * columns[variant / starts.length] / 100;
                    if (!g.safe(x, y0) || touchesEditor(editors, x, y0)) continue;
                    int available = sign > 0 ? y0 - r.top - 2 : r.bottom - 2 - y0;
                    int amount = Math.min(available, Math.min(r.height() * 3 / 4,
                            Math.max(g.slop + 8, Math.abs(g.delta) + g.slop + 4)));
                    while (amount > g.slop + 2 && !g.safe(x, y0 - sign * amount)) amount--;
                    if (amount <= g.slop + 2) continue;
                    proof.x = x; proof.y0 = y0; proof.y1 = y0 - sign * amount;
                    owned[0] = port; return;
                }
            }
        });
        if (owned[0] == null) return proof;
        long down = SystemClock.uptimeMillis();
        send(down, MotionEvent.ACTION_DOWN, proof.x, proof.y0);
        for (int i = 1; i <= 8; i++) {
            send(down, MotionEvent.ACTION_MOVE, proof.x, proof.y0 + (proof.y1 - proof.y0) * i / 8f);
            SystemClock.sleep(18);
        }
        SystemClock.sleep(65);
        send(down, MotionEvent.ACTION_MOVE, proof.x, proof.y1);
        send(down, MotionEvent.ACTION_UP, proof.x, proof.y1);
        runner.waitForIdleSync();
        SystemClock.sleep(90);
        runner.runOnMainSync(new Runnable() {
            @Override public void run() {
                proof.after = owned[0].getScrollY();
                proof.advanced = g.owner.hasWindowFocus() && !g.owner.isFinishing()
                        && Integer.signum(proof.after - proof.before) == Integer.signum(g.delta);
            }
        });
        proof.sent = true;
        proof.reason = proof.advanced ? "actual parent scroll moved" : "actual parent scroll did not advance";
        return proof;
    }

    private static void collectEditors(View v, List<Rect> out) {
        if (v instanceof EditText) { Rect r = visible(v); if (r != null) out.add(r); }
        if (v instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) v;
            for (int i = 0; i < group.getChildCount(); i++) collectEditors(group.getChildAt(i), out);
        }
    }
    private static boolean touchesEditor(List<Rect> editors, int x, int y) {
        for (Rect r : editors) if (r.contains(x, y)) return true;
        return false;
    }

    private void send(long down, int action, float x, float y) {
        MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0);
        event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try { runner.sendPointerSync(event); } finally { event.recycle(); }
    }

    String save(Bitmap actual, String name) throws Exception {
        File dir = new File(target.getFilesDir(), "rotary-sensitivity");
        check(dir.isDirectory() || dir.mkdir(), "private actual screenshot directory");
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        try (DigestOutputStream png = new DigestOutputStream(new Base64OutputStream(
                new FileOutputStream(new File(dir, name + ".png.b64")), Base64.NO_WRAP), sha)) {
            // Bind the receipt to the original screenshot PNG bytes, before
            // base64 transport. No altered or older PNG can satisfy this receipt.
            check(actual.compress(Bitmap.CompressFormat.PNG, 100, png), "actual screenshot encoding failed");
        }
        StringBuilder hex = new StringBuilder(64);
        for (byte b : sha.digest()) {
            hex.append(Character.forDigit((b >>> 4) & 15, 16));
            hex.append(Character.forDigit(b & 15, 16));
        }
        return hex.toString();
    }

    private static final class Geometry {
        final Activity owner;
        final EditText input;
        final TextView text;
        final Rect clip, viewport;
        final int displayW, displayH, slop, width, height, dx, dy, targetColor, delta;
        final float[] origin, xBasis, yBasis;
        final float alpha;
        final boolean round;
        final String content;
        String reason;
        List<Cell> cells;
        Geometry header;

        Geometry(Activity owner, EditText input, TextView text, Rect clip, Rect viewport,
                 DisplayMetrics dm, float[] origin, float[] xBasis, float[] yBasis,
                 float alpha, boolean round, int dx, int dy, int delta) {
            this.owner = owner; this.input = input; this.text = text; this.clip = clip; this.viewport = viewport;
            displayW = dm.widthPixels; displayH = dm.heightPixels;
            slop = ViewConfiguration.get(owner).getScaledTouchSlop();
            width = text.getWidth(); height = text.getHeight(); targetColor = luminance(text.getCurrentTextColor());
            content = text.getText().toString(); this.origin = origin; this.xBasis = xBasis; this.yBasis = yBasis;
            this.alpha = alpha; this.round = round; this.dx = dx; this.dy = dy; this.delta = delta;
        }

        static Geometry read(Activity owner, int inputId, boolean readLabel, String expected, boolean reference) {
            if (!owner.hasWindowFocus() || owner.isFinishing()) return null;
            EditText input = (EditText) owner.findViewById(inputId);
            if (input == null || !(input.getParent() instanceof ViewGroup)) return null;
            TextView text = readLabel ? (TextView) ((ViewGroup) input.getParent()).getChildAt(0) : input;
            View port = owner.findViewById(owner.getResources().getIdentifier("scrollView", "id", owner.getPackageName()));
            if (port == null || text.getWidth() <= 0 || text.getHeight() <= 0 || port.isLayoutRequested()
                    || !text.isShown() || !expected.contentEquals(text.getText())) return null;
            Layout layout = text.getLayout();
            if (layout == null || layout.getLineCount() == 0) return null;
            check(layout.getLineEnd(layout.getLineCount() - 1) == text.length(), "incomplete actual rotary glyph layout");
            for (int i = 0; i < layout.getLineCount(); i++) check(layout.getEllipsisCount(i) == 0, "ellipsized rotary glyph");
            Rect viewport = visible(port), clip = visible(text);
            DisplayMetrics dm = new DisplayMetrics();
            owner.getWindowManager().getDefaultDisplay().getRealMetrics(dm);
            if (viewport == null || !viewport.intersect(0, 0, dm.widthPixels, dm.heightPixels)) return null;
            if (clip == null || !clip.intersect(viewport)) clip = null;
            float[] origin = screenPoint(text, 0, 0), xBasis = screenPoint(text, 1, 0), yBasis = screenPoint(text, 0, 1);
            float alpha = 1f;
            for (View v = text; v != null; v = v.getParent() instanceof View ? (View) v.getParent() : null) alpha *= v.getAlpha();
            int dx = text.getCompoundPaddingLeft() - text.getScrollX(), dy = text.getTotalPaddingTop() - text.getScrollY();
            float up = screenPoint(text, text.getWidth() / 2f, dy + layout.getLineTop(0))[1];
            float down = screenPoint(text, text.getWidth() / 2f, dy + layout.getLineBottom(layout.getLineCount() - 1))[1];
            int delta = Math.round((up + down) / 2f) - viewport.centerY();
            boolean round = Build.VERSION.SDK_INT >= 23 && Api23.round(owner);
            Geometry g = new Geometry(owner, input, text, clip, viewport, dm, origin, xBasis, yBasis, alpha, round, dx, dy, delta);
            // The fixed, actual appearance-page heading must also be painted in
            // both screenshots. A stale parent card or previous settings section
            // that happens to contain the same digits is not the same owner.
            int titleId = owner.getResources().getIdentifier("pageName", "id", owner.getPackageName());
            TextView title = (TextView) owner.findViewById(titleId);
            if (title == null || !"界面设置".contentEquals(title.getText()) || !title.isShown()
                    || title.getWidth() <= 0 || title.getHeight() <= 0 || title.getLayout() == null) return null;
            Rect display = new Rect(0, 0, dm.widthPixels, dm.heightPixels), titleClip = visible(title);
            if (titleClip == null || !titleClip.intersect(display)) return null;
            Layout titleLayout = title.getLayout();
            if (titleLayout.getLineCount() == 0) return null;
            check(titleLayout.getLineEnd(titleLayout.getLineCount() - 1) == title.length(), "actual owner title clipped");
            for (int i = 0; i < titleLayout.getLineCount(); i++)
                check(titleLayout.getEllipsisCount(i) == 0, "actual owner title ellipsized");
            float titleAlpha = 1f;
            for (View v = title; v != null; v = v.getParent() instanceof View ? (View) v.getParent() : null)
                titleAlpha *= v.getAlpha();
            Geometry heading = new Geometry(owner, input, title, titleClip, display, dm,
                    screenPoint(title, 0, 0), screenPoint(title, 1, 0), screenPoint(title, 0, 1),
                    titleAlpha, round, title.getCompoundPaddingLeft() - title.getScrollX(),
                    title.getTotalPaddingTop() - title.getScrollY(), 0);
            g.header = heading;
            if (clip == null) { g.reason = "actual glyph clip absent"; return g; }
            if (alpha < .95f || titleAlpha < .95f) { g.reason = "actual scene is still fading"; return g; }
            if (reference) {
                heading.template(titleLayout);
                if (heading.cells == null) { g.reason = "owner title: " + heading.reason; return g; }
                g.template(layout);
            }
            return g;
        }

        boolean same(Geometry b) {
            if (b == null || owner != b.owner || text != b.text || input != b.input || clip == null || b.clip == null
                    || !clip.equals(b.clip) || !viewport.equals(b.viewport) || displayW != b.displayW || displayH != b.displayH
                    || width != b.width || height != b.height || dx != b.dx || dy != b.dy || alpha < .95f || b.alpha < .95f
                    || !content.equals(b.content)) return false;
            // Compare the full transformed corners, not merely a one-pixel
            // basis: a small scale mismatch magnifies across a wrapped label.
            return near(origin, b.origin) && near(project(width, 0), b.project(width, 0))
                    && near(project(0, height), b.project(0, height))
                    && near(project(width, height), b.project(width, height))
                    && (header == null ? b.header == null : header.same(b.header));
        }

        private static boolean near(float[] a, float[] b) {
            return Math.abs(a[0] - b[0]) <= .5f && Math.abs(a[1] - b[1]) <= .5f;
        }

        boolean safe(int x, int y) {
            if (x < 0 || y < 0 || x >= displayW || y >= displayH) return false;
            if (!round) return true;
            double a = x - displayW / 2d, b = y - displayH / 2d, radius = Math.min(displayW, displayH) / 2d - 2;
            return a * a + b * b < radius * radius;
        }

        private float[] project(float x, float y) {
            return new float[]{origin[0] + (xBasis[0] - origin[0]) * x + (yBasis[0] - origin[0]) * y,
                    origin[1] + (xBasis[1] - origin[1]) * x + (yBasis[1] - origin[1]) * y};
        }

        private int screenX(float x, float y) {
            return (int) Math.floor(origin[0] + (xBasis[0] - origin[0]) * x + (yBasis[0] - origin[0]) * y);
        }
        private int screenY(float x, float y) {
            return (int) Math.floor(origin[1] + (xBasis[1] - origin[1]) * x + (yBasis[1] - origin[1]) * y);
        }

        /** Layout.draw is a reference only. Its pixels are never saved or treated
         * as evidence. Every actual per-glyph sample comes from UiAutomation. */
        private void template(Layout layout) {
            if ((long) width * height > 250000) { reason = "unbounded glyph template"; return; }
            int background = targetColor > 127 ? 0 : 255;
            Bitmap ref = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            ref.eraseColor(background == 0 ? Color.BLACK : Color.WHITE);
            try {
                Canvas canvas = new Canvas(ref); canvas.translate(dx, dy); layout.draw(canvas);
                List<Cell> result = new ArrayList<>();
                for (int line = 0; line < layout.getLineCount(); line++) {
                    int top = dy + layout.getLineTop(line), bottom = dy + layout.getLineBottom(line);
                    for (int i = layout.getLineStart(line); i < layout.getLineEnd(line); i++) {
                        if (Character.isWhitespace(content.charAt(i))) continue;
                        float a = dx + layout.getPrimaryHorizontal(i);
                        // LTR Chinese/ASCII fixture: at a wrapped line boundary
                        // getPrimaryHorizontal(end) may refer to the next line.
                        // Use the current line's actual right edge instead.
                        float b = dx + (i + 1 == layout.getLineEnd(line) && line + 1 < layout.getLineCount()
                                ? layout.getLineRight(line) : layout.getPrimaryHorizontal(i + 1));
                        int left = (int) Math.floor(Math.min(a, b)), right = (int) Math.ceil(Math.max(a, b));
                        if (left < 0 || right > width || top < 0 || bottom > height || right <= left || bottom <= top) {
                            reason = "actual glyph cell is clipped index=" + i; return;
                        }
                        int inkTop = bottom, inkBottom = top, inkCount = 0;
                        for (int y = top; y < bottom; y++) for (int x = left; x < right; x++) {
                            if (normalized(luminance(ref.getPixel(x, y)), targetColor, background) >= .38) {
                                inkTop = Math.min(inkTop, y); inkBottom = Math.max(inkBottom, y + 1); inkCount++;
                            }
                        }
                        if (inkCount < 2) { reason = "empty actual glyph reference index=" + i; return; }
                        Cell cell = new Cell(i, (right - left) * (Math.min(bottom, inkBottom + 2) - Math.max(top, inkTop - 2)));
                        for (int y = Math.max(top, inkTop - 2); y < Math.min(bottom, inkBottom + 2); y++)
                            for (int x = left; x < right; x++) {
                                float refInk = normalized(luminance(ref.getPixel(x, y)), targetColor, background);
                                int px = screenX(x + .5f, y + .5f), py = screenY(x + .5f, y + .5f);
                                boolean visible = clip.contains(px, py) && viewport.contains(px, py) && safe(px, py);
                                if (refInk >= .38f && !visible) { reason = "actual glyph outside viewport index=" + i; return; }
                                if (visible) cell.add(px, py, refInk);
                            }
                        if (cell.count < 4) { reason = "insufficient actual glyph geometry index=" + i; return; }
                        result.add(cell);
                    }
                }
                int expectedGlyphs = 0;
                for (int i = 0; i < content.length(); i++) if (!Character.isWhitespace(content.charAt(i))) expectedGlyphs++;
                check(result.size() == expectedGlyphs && expectedGlyphs > 0, "incomplete actual glyph coverage");
                cells = result;
            } finally { ref.recycle(); }
        }
    }

    private static final class Cell {
        final int index;
        final int[] xs, ys;
        final float[] ink;
        int count;
        Cell(int index, int max) { this.index = index; xs = new int[max]; ys = new int[max]; ink = new float[max]; }
        void add(int x, int y, float reference) { xs[count] = x; ys[count] = y; ink[count++] = reference; }
    }

    private static final class Score {
        boolean pass = true;
        int glyphs, correlation = 1000, ink = 1000, blank = 1000, titleCorr = 1000;
        String reason;
    }

    private static Score compare(Bitmap actual, Geometry g) {
        Score out = new Score();
        for (Cell cell : g.cells) {
            int[] pixels = new int[cell.count], background = new int[cell.count];
            int blanks = 0;
            for (int i = 0; i < cell.count; i++) {
                pixels[i] = luminance(actual.getPixel(cell.xs[i], cell.ys[i]));
                if (cell.ink[i] <= .06f) background[blanks++] = pixels[i];
            }
            if (blanks < 2) { out.pass = false; out.reason = "empty actual background glyph=" + cell.index; return out; }
            Arrays.sort(background, 0, blanks);
            int localBackground = background[blanks / 2];
            if (Math.abs(g.targetColor - localBackground) < 35) {
                out.pass = false; out.reason = "missing actual text contrast glyph=" + cell.index; return out;
            }
            double sx = 0, sy = 0, sxx = 0, syy = 0, sxy = 0;
            int expectedInk = 0, matchingInk = 0, expectedBlank = 0, matchingBlank = 0;
            for (int i = 0; i < cell.count; i++) {
                double a = cell.ink[i], b = normalized(pixels[i], g.targetColor, localBackground);
                sx += a; sy += b; sxx += a*a; syy += b*b; sxy += a*b;
                if (a >= .38) { expectedInk++; if (b >= .30) matchingInk++; }
                if (a <= .06) { expectedBlank++; if (b <= .25) matchingBlank++; }
            }
            double n = cell.count, denom = Math.sqrt(Math.max(0, (sxx - sx*sx/n) * (syy - sy*sy/n)));
            double correlation = denom > 0 ? (sxy - sx*sy/n) / denom : 0;
            int ink = expectedInk > 0 ? (matchingInk * 1000 / expectedInk) : 0;
            int blank = expectedBlank > 0 ? (matchingBlank * 1000 / expectedBlank) : 0;
            if (expectedInk < 2 || expectedBlank < 2 || ink < 600 || blank < 600 || correlation < .45) {
                out.pass = false; out.reason = "actual glyph/blank mismatch index=" + cell.index
                        + " corr=" + correlation + " ink=" + ink + " blank=" + blank; return out;
            }
            out.correlation = Math.min(out.correlation, (int) Math.floor(Math.min(1d, correlation) * 1000d));
            out.ink = Math.min(out.ink, ink); out.blank = Math.min(out.blank, blank); out.glyphs++;
        }
        out.reason = "actual glyphs=" + out.glyphs + " corr=" + out.correlation;
        return out;
    }

    private static float normalized(int pixel, int target, int background) {
        if (target == background) return 0;
        return Math.max(0f, Math.min(1f, (pixel - background) / (float) (target - background)));
    }
    private static int luminance(int color) { return (Color.red(color) + 2 * Color.green(color) + Color.blue(color)) / 4; }

    private static Rect visible(View v) {
        Rect r = new Rect();
        if (!v.isShown() || !v.getGlobalVisibleRect(r)) return null;
        int[] root = new int[2]; v.getRootView().getLocationOnScreen(root); r.offset(root[0], root[1]);
        return r;
    }
    private static float[] screenPoint(View view, float x, float y) {
        float[] p = {x, y}; View child = view;
        while (child.getParent() instanceof View) {
            View parent = (View) child.getParent(); child.getMatrix().mapPoints(p);
            p[0] += child.getLeft() - parent.getScrollX(); p[1] += child.getTop() - parent.getScrollY(); child = parent;
        }
        int[] location = new int[2]; child.getLocationOnScreen(location);
        p[0] += location[0]; p[1] += location[1]; return p;
    }
    @android.annotation.TargetApi(23)
    private static final class Api23 { static boolean round(Activity a) { return a.getResources().getConfiguration().isScreenRound(); } }
    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
}
