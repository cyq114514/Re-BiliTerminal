package com.RobinNotBad.BiliClient.ui;

import android.app.Activity;
import android.content.Context;
import android.content.ComponentName;
import android.util.TypedValue;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.ContextThemeWrapper;
import android.view.MotionEvent;
import android.view.View;
import android.widget.ImageButton;
import android.widget.TextView;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.player.QookieHudView;
import com.RobinNotBad.BiliClient.activity.player.PlayerActivity;
import com.RobinNotBad.BiliClient.ui.widget.WheelMenuView;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

/** Actual Android rendering and coordinate dispatch; no authenticated media or network. */
final class QookieGeometryEvidence {
    private QookieGeometryEvidence() {}

    static void render(Activity host) throws Exception {
        // Recreate the real production style against each configuration's own Resources.
        // setTo() on a theme from another Resources/AssetManager can leave unresolved
        // native textColorPrimary on Dalvik/ART. Do not substitute an arbitrary platform style.
        int hudTheme = host.getPackageManager().getActivityInfo(new ComponentName(host, PlayerActivity.class), 0)
                .getThemeResource();
        require(hudTheme != 0, "PlayerActivity manifest theme missing");
        for (int dpi : new int[]{160, 288}) {
            Configuration config = new Configuration(host.getResources().getConfiguration());
            config.densityDpi = dpi;
            Context configured = host.createConfigurationContext(config);
            ContextThemeWrapper hudContext = new ContextThemeWrapper(configured, hudTheme);
            // MenuActivity.onCreate explicitly applies this style when useWheel is true.
            ContextThemeWrapper menuContext = new ContextThemeWrapper(configured, R.style.Theme_BiliClient_Fullscreen);
            for (Context context : new Context[]{hudContext, menuContext}) {
                require(context.getResources().getDisplayMetrics().densityDpi == dpi, "density not applied");
                TypedValue color = new TypedValue();
                require(context.getTheme().resolveAttribute(android.R.attr.textColorPrimary, color, true)
                        && color.type != TypedValue.TYPE_ATTRIBUTE && color.type != TypedValue.TYPE_NULL,
                        "production textColorPrimary did not resolve at density " + dpi);
            }
            for (int width : new int[]{240, 320}) {
                String id = "qookie-" + width + "x240-" + dpi;
                QookieHudView hud = new QookieHudView(hudContext);
                hud.setOnlineShown(true);
                hud.setProgressText("01:24:35/12:34:56");
                hud.setOnline("123456\n正在观看");
                for (float orbit : new float[]{135f, 148f, 150f}) {
                    hud.setOrbitUnits(orbit);
                    layout(hud, width, 240);
                    assertHud(hud);
                    save(host.getFilesDir(), id + "-hud-" + (int) orbit, hud).recycle();
                    assertActualIconBounds(hud);
                    hud.setPlaying(true);
                    renderBitmap(hud).recycle();
                    assertActualIconBounds(hud);
                    hud.setPlaying(false);
                }
                for (int style : new int[]{WheelMenuView.STYLE_WHEEL, WheelMenuView.STYLE_FAN}) {
                    String styleName = style == WheelMenuView.STYLE_FAN ? "fan" : "wheel";
                    for (float ring : new float[]{102f, 113f}) {
                        WheelMenuView wheel = new WheelMenuView(menuContext);
                        List<WheelMenuView.WheelItem> items = new ArrayList<>();
                        String[] keys = {"short_video", "message", "dynamic", "follow_videos", "movie", "settings", "history", "favorite"};
                        String[] names = {"短片", "消息", "动态", "追更", "电影", "设置", "历史", "收藏"};
                        int[] icons = {R.drawable.icon_menu_media_short, R.drawable.icon_play_16, R.drawable.icon_play_16,
                                R.drawable.icon_menu_media_follow, R.drawable.icon_menu_media_film, R.drawable.icon_play_16,
                                R.drawable.icon_play_16, R.drawable.icon_play_16};
                        for (int i = 0; i < keys.length; i++) items.add(new WheelMenuView.WheelItem(keys[i], names[i], icons[i]));
                        wheel.setItems(items);
                        wheel.setStyle(style);
                        wheel.setLabelRadius(8); // historically valid, remains a real setting.
                        wheel.setLabelSp(18);
                        final List<String> clicked = new ArrayList<>();
                        wheel.setListener(new WheelMenuView.Listener() {
                            @Override public void onItemClick(String key) { clicked.add(key); }
                            @Override public void onCancel() { }
                        });
                        wheel.setButtonRing(ring);
                        layout(wheel, width, 240);
                        // Verify the real rotated orbit too at the tightest configured ring.
                        // The legacy runner disables animator duration; this must settle to the
                        // actual new angle, not assert against a guessed intermediate frame.
                        for (int rotation = 0; rotation <= (ring == 113f ? 1 : 0); rotation++) {
                            if (rotation == 1) {
                                require(wheel.crownRoll(1), "crown rotation not accepted");
                                require(Math.abs(wheel.getWheelRotation() - WheelMenuView.STEP_ANGLE) < .01f,
                                        "crown did not reach the next real slot");
                            }
                            wheel.setBadge("message", 0);
                            wheel.setBadge("dynamic", 0);
                            wheel.setShowLabels(false);
                            Bitmap plain = renderBitmap(wheel);
                            wheel.setShowLabels(true);
                            Bitmap namesOnly = renderBitmap(wheel);
                            android.graphics.RectF[] nameBoxes = field(wheel, "nameRects", android.graphics.RectF[].class);
                            for (int i=0; i<names.length; i++) {
                                android.graphics.RectF rect = nameBoxes[i];
                                require(rect.height() >= 6f && rect.width() >= 8f, "name fitted too small: "+names[i]+" "+rect);
                                int pixels = 0;
                                for (int x=(int)Math.floor(rect.left);x<(int)Math.ceil(rect.right);x++)
                                    for (int y=(int)Math.floor(rect.top);y<(int)Math.ceil(rect.bottom);y++) {
                                        require(x>=0 && y>=0 && x<width && y<240, "name rectangle left viewport");
                                        if (plain.getPixel(x,y)!=namesOnly.getPixel(x,y)) pixels++;
                                    }
                                require(pixels>=8, "missing per-item name pixels: "+names[i]+" "+pixels);
                            }
                            wheel.setBadge("message", 9);
                            wheel.setBadge("dynamic", 103); // preserve 99+ semantics at a neighbouring angle.
                            wheel.setShowLabels(false);
                            if (rotation == 0)
                                save(host.getFilesDir(), id + "-" + styleName + "-" + (int) ring + "-off", wheel).recycle();
                            wheel.setShowLabels(true);
                            Bitmap badges = save(host.getFilesDir(), id + "-" + styleName + "-" + (int) ring
                                    + (rotation == 1 ? "-rotated-on" : "-on"), wheel);
                            // Badges must not change a single glyph pixel in the actual text rectangles.
                            for (int i=0;i<names.length;i++) {
                                android.graphics.RectF rect=nameBoxes[i];
                                for (int x=(int)Math.floor(rect.left);x<(int)Math.ceil(rect.right);x++)
                                    for (int y=(int)Math.floor(rect.top);y<(int)Math.ceil(rect.bottom);y++)
                                        require(namesOnly.getPixel(x,y)==badges.getPixel(x,y), "badge obscures name: "+names[i]);
                            }
                            float[] rs=field(wheel,"badgeR",float[].class), xs=field(wheel,"badgeX",float[].class),
                                    ys=field(wheel,"badgeY",float[].class);
                            for (int i : new int[]{1,2}) {
                                require(rs[i]>=8f && Math.hypot(xs[i]-width/2f,ys[i]-120f)+rs[i]<=119.01f,
                                        "badge unreadable or outside circle: "+i+" r="+rs[i]);
                                int changed=0, ink=0;
                                for (int x=Math.max(0,(int)(xs[i]-rs[i]));x<Math.min(width,Math.ceil(xs[i]+rs[i]));x++)
                                    for (int y=Math.max(0,(int)(ys[i]-rs[i]));y<Math.min(240,Math.ceil(ys[i]+rs[i]));y++) {
                                        if (Math.hypot(x+.5-xs[i],y+.5-ys[i])>rs[i]-1f) continue;
                                        if (namesOnly.getPixel(x,y)!=badges.getPixel(x,y)) changed++;
                                        int c=badges.getPixel(x,y);
                                        if (android.graphics.Color.red(c)>220&&android.graphics.Color.green(c)>220&&android.graphics.Color.blue(c)>220) ink++;
                                    }
                                require(changed>=20 && ink>=3,"badge not rendered with visible digit ink: "+i);
                            }
                            require(Math.hypot(xs[1]-xs[2],ys[1]-ys[2])>=rs[1]+rs[2],"badge overlap");
                            plain.recycle();namesOnly.recycle();badges.recycle();
                            float actualRing = style == WheelMenuView.STYLE_FAN ? ring + 1 : ring;
                            float pixelRadius = 240f / WheelMenuView.DESIGN * WheelMenuView.MENU_SCALE_BOOST * actualRing;
                            // Every actual center is touch dispatched to its original key (badges never become hit targets).
                            for(int i=0;i<keys.length;i++) {
                                clicked.clear();
                                double angle=Math.toRadians(WheelMenuView.START_ANGLE+(i+rotation)*WheelMenuView.STEP_ANGLE);
                                tap(wheel,width/2f+(float)Math.cos(angle)*pixelRadius,120f+(float)Math.sin(angle)*pixelRadius);
                                require(clicked.size()==1&&keys[i].equals(clicked.get(0)),"wheel/fan hit differs from drawn orbit: "+keys[i]);
                            }
                        }
                    }
                }
            }
        }
    }

    private static void assertActualIconBounds(QookieHudView hud) throws Exception {
        ImageButton[] buttons = field(hud,"orbitButtons",ImageButton[].class);
        for (ImageButton button:buttons) {
            if (button.getVisibility()!=View.VISIBLE || button.getDrawable()==null) continue;
            Rect b=button.getDrawable().getBounds();
            require(b.width()>0 && b.height()>0 && Math.abs(b.exactCenterX()-button.getWidth()/2f)<=1f
                    && Math.abs(b.exactCenterY()-button.getHeight()/2f)<=1f,"actual icon not centred: "+b);
        }
    }

    static void assertHud(QookieHudView hud) throws Exception {
        View bar = field(hud, "seekBar", View.class);
        TextView progress = field(hud, "textProgress", TextView.class);
        TextView online = field(hud, "textOnline", TextView.class);
        ImageButton[] buttons = field(hud, "orbitButtons", ImageButton[].class);
        require(online.isShown() || online.getVisibility() == View.VISIBLE, "online count hidden");
        require(bar.getBottom() < progress.getTop() && progress.getBottom() < online.getTop(), "rows intersect");
        require(progress.getLayout() != null && progress.getLayout().getLineEnd(0) == progress.length()
                && progress.getLayout().getEllipsisCount(0) == 0,
                "progress text clipped");
        require(online.getLayout() != null && online.getLayout().getLineCount() == 2
                && online.getLayout().getLineEnd(1) == online.length()
                && online.getLayout().getEllipsisCount(0) == 0 && online.getLayout().getEllipsisCount(1) == 0, "two-line count clipped");
        for (View row : new View[]{bar, progress, online}) {
            Rect rect = new Rect(row.getLeft(), row.getTop(), row.getRight(), row.getBottom());
            require(rect.left >= 0 && rect.top >= 0 && rect.right <= hud.getWidth()
                    && rect.bottom <= hud.getHeight(), "row outside HUD");
            float radius = Math.min(hud.getWidth(), hud.getHeight()) / 2f;
            for (int x : new int[]{rect.left, rect.right})
                for (int y : new int[]{rect.top, rect.bottom})
                    require(Math.hypot(x-hud.getWidth()/2f,y-hud.getHeight()/2f) <= radius,
                            "progress or viewer row exceeds circular safe area");
            for (ImageButton button : buttons) {
                if (button.getVisibility() == View.VISIBLE)
                    require(!Rect.intersects(rect, new Rect(button.getLeft(), button.getTop(),
                            button.getRight(), button.getBottom())), "row overlaps button");
            }
        }
    }

    private static <T> T field(Object owner, String name, Class<T> type) throws Exception {
        Field f = owner.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return type.cast(f.get(owner));
    }

    private static void tap(View view, float x, float y) {
        long now = SystemClock.uptimeMillis();
        MotionEvent down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0);
        MotionEvent up = MotionEvent.obtain(now, now + 10, MotionEvent.ACTION_UP, x, y, 0);
        try {
            require(view.dispatchTouchEvent(down) && view.dispatchTouchEvent(up), "tap not handled");
        } finally {
            down.recycle(); up.recycle();
        }
    }

    private static void layout(View view, int width, int height) {
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        view.layout(0, 0, width, height);
    }

    private static Bitmap renderBitmap(View view) {
        Bitmap b = Bitmap.createBitmap(view.getWidth(), view.getHeight(), Bitmap.Config.ARGB_8888);
        b.eraseColor(0xff101010);
        view.draw(new Canvas(b));
        return b;
    }

    private static Bitmap save(File dir, String name, View view) throws Exception {
        Bitmap b = renderBitmap(view);
        File target = new File(dir,"qookie-geometry");
        require(target.isDirectory() || target.mkdirs(), "private render directory");
        try (FileOutputStream out = new FileOutputStream(new File(target, name + ".png.b64"));
             android.util.Base64OutputStream encoded = new android.util.Base64OutputStream(out,android.util.Base64.NO_WRAP)) {
            require(b.compress(Bitmap.CompressFormat.PNG, 100, encoded), "screenshot encode");
        }
        return b;
    }

    private static void require(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }
}
