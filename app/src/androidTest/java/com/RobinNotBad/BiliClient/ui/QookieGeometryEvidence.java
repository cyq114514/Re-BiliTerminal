package com.RobinNotBad.BiliClient.ui;

import android.app.Activity;
import android.app.Instrumentation;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.text.Layout;
import android.view.Gravity;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Actual Android rendering and coordinate dispatch; no authenticated media or network. */
final class QookieGeometryEvidence {
    private QookieGeometryEvidence() {}

    static void render(Instrumentation inst, Activity host) throws Exception {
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
                // Every radius is attached to a real Activity window before capture.
                // On 240-wide APIs the 320-wide case is still a real measured View Canvas,
                // not claimed as an entirely visible physical screen.
                for (float orbit : new float[]{135f, 148f, 150f}) {
                    renderAttachedHud(inst, host, hudContext, id, width, dpi, orbit);
                }
                final Throwable[] failure = {null};
                inst.runOnMainSync(() -> {
                    try { renderWheels(inst, host, menuContext, id, width, dpi); }
                    catch (Throwable t) { failure[0] = t; }
                });
                if (failure[0] != null) throw new AssertionError(failure[0]);
            }
        }
    }

    private static void renderAttachedHud(Instrumentation inst, Activity host, Context context,
                                          String id, int width, int dpi, float orbit) throws Exception {
        final QookieHudView[] view = {null};
        CountDownLatch rendered = new CountDownLatch(1);
        final int[] preDrawCalls={0};
        inst.runOnMainSync(() -> {
            FrameLayout root = new FrameLayout(host);
            root.setBackgroundColor(0xff101010);
            QookieHudView hud = new QookieHudView(context);
            view[0] = hud;
            hud.setOrbitUnits(orbit);
            hud.setOnlineShown(true);
            hud.setProgressText("01:24:35/12:34:56");
            hud.setOnline("123456\n正在观看");
            hud.setProgress(30000, 60000);
            // No forced text scroll or manual child layout: the framework must run its
            // normal traversal and TextView.OnPreDrawListener on this actual host.
            root.addView(hud, new FrameLayout.LayoutParams(width, 240, Gravity.CENTER));
            host.setContentView(root);
            hud.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
                @Override public boolean onPreDraw() {
                    preDrawCalls[0]++;
                    if (hud.isAttachedToWindow() && hud.getWidth() == width && hud.getHeight() == 240
                            && host.hasWindowFocus()) {
                        hud.getViewTreeObserver().removeOnPreDrawListener(this);
                        rendered.countDown();
                    }
                    return true;
                }
            });
            hud.invalidate();
        });
        long end = SystemClock.uptimeMillis() + 9000;
        boolean warningAcknowledged = false;
        while (!rendered.await(100, TimeUnit.MILLISECONDS) && SystemClock.uptimeMillis() < end) {
            if (!warningAcknowledged && android.os.Build.VERSION.SDK_INT == 28 && Api28DebugWarning.acknowledge(inst))
                warningAcknowledged = true;
            inst.runOnMainSync(() -> view[0].invalidate());
        }
        if (rendered.getCount()!=0) {
            String[] detail={""};
            inst.runOnMainSync(() -> {
                QookieHudView hud=view[0];
                View decor=host.getWindow().getDecorView();
                String lifecycle=host instanceof androidx.lifecycle.LifecycleOwner
                        ? ((androidx.lifecycle.LifecycleOwner)host).getLifecycle().getCurrentState().name() : "unavailable";
                detail[0]="preDrawCalls="+preDrawCalls[0]+" actual="+hud.getWidth()+"x"+hud.getHeight()
                        +" measured="+hud.getMeasuredWidth()+"x"+hud.getMeasuredHeight()+" attached="+hud.isAttachedToWindow()
                        +" shown="+hud.isShown()+" visibility="+hud.getVisibility()+" token="+(hud.getWindowToken()!=null)
                        +" parent="+(hud.getParent()==null?"none":hud.getParent().getClass().getSimpleName())
                        +" rootOwned="+(hud.getRootView()==decor.getRootView())+" decor="+decor.getWidth()+"x"+decor.getHeight()
                        +" hudFocus="+hud.hasWindowFocus()+" hostFocus="+host.hasWindowFocus()+" finishing="+host.isFinishing()
                        +" destroyed="+host.isDestroyed()+" lifecycle="+lifecycle;
            });
            android.view.accessibility.AccessibilityNodeInfo root=inst.getUiAutomation().getRootInActiveWindow();
            boolean ours=false; int ownedWindow=-1;
            if(root!=null) try {
                ours=root.getPackageName()!=null && host.getPackageName().contentEquals(root.getPackageName());
                if(ours) ownedWindow=root.getWindowId();
                // Only fixed component metadata: never inspect text or unknown window contents.
                detail[0]+=" activeOwnPackage="+ours+" rootClass="+root.getClassName()+" ownWindow="+ownedWindow;
            } finally {root.recycle();}
            String msg="actual focused HUD pre-draw not delivered " + id + " orbit=" + orbit + " " + detail[0];
            Bundle failed=new Bundle();failed.putString("stream", "QOOKIE_HUD_ATTACH_FAILED "+msg);inst.sendStatus(2,failed);
            if(ours && ownedWindow>=0) try {
                Bitmap screen=inst.getUiAutomation().takeScreenshot();
                if(screen!=null)try {
                    android.view.accessibility.AccessibilityNodeInfo after=inst.getUiAutomation().getRootInActiveWindow();
                    boolean same=false;
                    if(after!=null)try{same=after.getWindowId()==ownedWindow && after.getPackageName()!=null
                            && host.getPackageName().contentEquals(after.getPackageName());}finally{after.recycle();}
                    if(same)saveBitmap(host.getFilesDir(),"qookie-attach-failure",screen);
                }finally{screen.recycle();}
            } catch(Exception | AssertionError diagnostic) {
                Bundle supplement=new Bundle();supplement.putString("stream", "QOOKIE_HUD_ATTACH_DIAGNOSTIC_UNAVAILABLE "
                        +diagnostic.getClass().getSimpleName());inst.sendStatus(2,supplement);
            }
            throw new AssertionError(msg);
        }
        inst.waitForIdleSync();
        // Waiting for the real frame, not setting TextView.scrollX programmatically.
        SystemClock.sleep(100);
        final Throwable[] failure = {null};
        final HudInk[] ink = {null};
        inst.runOnMainSync(() -> {
            try {
                QookieHudView hud = view[0];
                require(host.hasWindowFocus() && hud.isAttachedToWindow(), "HUD lost its actual window");
                Bitmap frame = save(host.getFilesDir(), id + "-hud-" + (int) orbit, hud);
                try {
                    assertHud(hud);
                    ink[0] = HudInk.read(hud);
                    ink[0].verify(frame, 0, 0);
                    assertActualIconBounds(hud);
                } finally { frame.recycle(); }
            } catch (Throwable t) { failure[0] = t; }
        });
        if (failure[0] != null) throw new AssertionError(failure[0]);
        if (width == 240 && dpi == 288) {
            // Also inspect and store original full physical screenshots of the actual
            // compositor. The viewport can sit inside a larger API21/28 emulator.
            int[] origin = new int[2];
            inst.runOnMainSync(() -> {
                QookieHudView hud = view[0];
                Rect visible = new Rect();
                require(host.hasWindowFocus() && hud.getGlobalVisibleRect(visible)
                        && visible.width() >= width && visible.height() >= 240,
                        "native high-density HUD is not fully visible");
                hud.getLocationOnScreen(origin);
            });
            for (int repeat=0; repeat<2; repeat++) {
                Bitmap screen = inst.getUiAutomation().takeScreenshot();
                require(screen != null, "original physical HUD screenshot unavailable");
                try {
                    // Save both the first diagnostic and final stable real frame at
                    // the same fixed path; a failing frame never yields a PASS.
                    saveBitmap(host.getFilesDir(), "qookie-window-240x240-288-hud-" + (int) orbit, screen);
                    ink[0].verify(screen, origin[0], origin[1]);
                } finally { screen.recycle(); }
                if (repeat == 0) SystemClock.sleep(70);
            }
        }
        inst.runOnMainSync(() -> {
            try {
                QookieHudView hud = view[0];
                hud.setPlaying(true);
                renderBitmap(hud).recycle();
                assertActualIconBounds(hud);
                hud.setPlaying(false);
            } catch (Throwable t) { failure[0] = t; }
        });
        if (failure[0] != null) throw new AssertionError(failure[0]);
        Bundle status = new Bundle();
        status.putString("stream", "QOOKIE_HUD_PRE_DRAW " + id + " orbit=" + orbit + " calls="+preDrawCalls[0]+" " + ink[0].describe());
        inst.sendStatus(2, status);
    }

    /** Pixel probes are tied to the actual TextView Layout and framework scroll position,
     * not a separately painted approximation of the expected timecode. */
    private static final class HudInk {
        final List<Rect> glyphs = new ArrayList<>();
        final List<String> names = new ArrayList<>();
        final List<Integer> colors = new ArrayList<>();
        int progressScroll, onlineScroll;

        static HudInk read(QookieHudView hud) throws Exception {
            HudInk out = new HudInk();
            TextView progress = field(hud, "textProgress", TextView.class);
            TextView online = field(hud, "textOnline", TextView.class);
            out.progressScroll = progress.getScrollX(); out.onlineScroll = online.getScrollX();
            out.addText(progress, "timecode");
            out.addText(online, "online");
            Drawable eye = online.getCompoundDrawables()[0];
            require(eye != null && eye.getBounds().width() > 0, "missing eye drawable");
            Rect eyeBounds = eye.getBounds();
            int x = online.getLeft() + online.getPaddingLeft();
            int y = online.getTop() + (online.getHeight() - eyeBounds.height()) / 2;
            out.glyphs.add(new Rect(x, y, x + eyeBounds.width(), y + eyeBounds.height()));
            out.names.add("eye"); out.colors.add(online.getCurrentTextColor());
            return out;
        }
        void addText(TextView text, String label) {
            require(text.isShown() && text.getAlpha() > .99f && text.getWidth() > 0 && text.getHeight() > 0,
                    "missing actual visible " + label);
            Layout layout = text.getLayout();
            int x0 = text.getLeft() + text.getTotalPaddingLeft() - text.getScrollX();
            int y0 = text.getTop() + text.getTotalPaddingTop() - text.getScrollY();
            for (int line=0; line<layout.getLineCount(); line++) {
                float l = x0 + layout.getLineLeft(line), r = x0 + layout.getLineRight(line);
                int top = y0 + layout.getLineTop(line), bottom = y0 + layout.getLineBottom(line);
                require(l>=text.getLeft()-.75f && r<=text.getRight()+.75f && top>=text.getTop() && bottom<=text.getBottom(),
                        "actual " + label + " line clipped: " + l + "," + top + "," + r + "," + bottom + " scroll=" + text.getScrollX());
                for(int i=layout.getLineStart(line);i<layout.getLineEnd(line);i++) {
                    if (Character.isWhitespace(text.getText().charAt(i))) continue;
                    float a = x0 + layout.getPrimaryHorizontal(i), b = x0 + layout.getPrimaryHorizontal(i+1);
                    int gl = Math.max(text.getLeft(),(int)Math.floor(Math.max(l, Math.min(a,b))));
                    int gr = Math.min(text.getRight(),(int)Math.ceil(Math.min(r, Math.max(a,b))));
                    require(gr-gl>=2 && bottom>top,"empty actual " + label + " glyph " + i);
                    glyphs.add(new Rect(gl,top,gr,bottom)); names.add(label+"-"+i); colors.add(text.getCurrentTextColor());
                }
            }
        }
        void verify(Bitmap actual, int ox, int oy) {
            for (int i=0;i<glyphs.size();i++) {
                Rect r = glyphs.get(i); int target = luminance(colors.get(i)); int count=0;
                require(r.left+ox>=0 && r.top+oy>=0 && r.right+ox<=actual.getWidth() && r.bottom+oy<=actual.getHeight(),
                        "HUD ink outside real capture " + names.get(i));
                require(Math.abs(target-16)>=35, "HUD theme text lacks contrast " + names.get(i));
                for (int y=r.top;y<r.bottom;y++) for(int x=r.left;x<r.right;x++) {
                    int p=luminance(actual.getPixel(x+ox,y+oy));
                    if (Math.abs(p-16)>=30 && Math.abs(p-target)<Math.abs(p-16)) count++;
                }
                require(count>=("eye".equals(names.get(i))?5:2), "missing visible HUD ink " + names.get(i) + " in " + r + " count=" + count);
            }
        }
        String describe() { return "progressScrollX=" + progressScroll + " onlineScrollX=" + onlineScroll + " visibleGlyphRegions=" + glyphs.size(); }
        private static int luminance(int c) { return (Color.red(c)+2*Color.green(c)+Color.blue(c))/4; }
    }

    private static void renderWheels(Instrumentation inst, Activity host, Context menuContext, String id, int width, int dpi) throws Exception {
                for (int style : new int[]{WheelMenuView.STYLE_WHEEL, WheelMenuView.STYLE_FAN}) {
                    String styleName = style == WheelMenuView.STYLE_FAN ? "fan" : "wheel";
                    for (float ring : new float[]{102f, 113f}) {
                      for(float labelSp : width==240 && dpi==288 && ring==113f
                              ? new float[]{18f,WheelMenuView.LABEL_SP_DEFAULT} : new float[]{18f}) {
                        boolean defaultSize=labelSp==WheelMenuView.LABEL_SP_DEFAULT;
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
                        wheel.setLabelSp(labelSp);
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
                        for (int rotation = 0; rotation <= (ring == 113f && !defaultSize ? 1 : 0); rotation++) {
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
                            android.graphics.RectF[] expectedNames = new android.graphics.RectF[names.length];
                            for(int i=0;i<names.length;i++) expectedNames[i]=new android.graphics.RectF(nameBoxes[i]);
                            wheel.setBadge("message", 9);
                            wheel.setBadge("dynamic", 103); // preserve 99+ semantics at a neighbouring angle.
                            wheel.setShowLabels(false);
                            if (rotation == 0 && !defaultSize)
                                save(host.getFilesDir(), id + "-" + styleName + "-" + (int) ring + "-off", wheel).recycle();
                            wheel.setShowLabels(true);
                            Bitmap badges = save(host.getFilesDir(), id + "-" + styleName + "-" + (int) ring
                                    + (defaultSize ? "-default-10-on" : (rotation == 1 ? "-rotated-on" : "-on")), wheel);
                            // Verify each actual upright CJK glyph rather than merely a nonempty
                            // joint rectangle. At the explicitly chosen 18sp setting a 6-8px
                            // horizontal name is not a successful legibility result.
                            boolean[] vertical = field(wheel,"nameVertical",boolean[].class);
                            float[] glyphH = field(wheel,"nameGlyphHeight",float[].class);
                            float[] glyphW = field(wheel,"nameGlyphWidth",float[].class);
                            float[] fit = field(wheel,"nameFit",float[].class), base = field(wheel,"nameBaselineOffset",float[].class),
                                    stack0=field(wheel,"verticalFirstBaseline",float[].class),stack1=field(wheel,"verticalSecondBaseline",float[].class);
                            android.graphics.Paint paint=field(wheel,"namePaint",android.graphics.Paint.class);
                            Rect glyphBounds=new Rect();
                            float minH=Float.POSITIVE_INFINITY,minW=Float.POSITIVE_INFINITY;
                            int stackedNames=0;
                            float actualRing = style == WheelMenuView.STYLE_FAN ? ring + 1 : ring;
                            float pixelRadius = 240f / WheelMenuView.DESIGN * WheelMenuView.MENU_SCALE_BOOST * actualRing;
                            float buttonR=Math.round(240f / WheelMenuView.DESIGN * WheelMenuView.MENU_SCALE_BOOST * WheelMenuView.BUTTON_R);
                            for (int i=0;i<names.length;i++) {
                                android.graphics.RectF rect=nameBoxes[i];
                                require(expectedNames[i].equals(rect), "badge toggle moved the label " + names[i]);
                                minH=Math.min(minH,glyphH[i]);minW=Math.min(minW,glyphW[i]);if(vertical[i])stackedNames++;
                                require(glyphH[i]>=10.99f && glyphW[i]>=8.99f, "actual name glyph too small: " + names[i]+" h="+glyphH[i]+" w="+glyphW[i]);
                                require(rect.height() >= 6f && rect.width() >= 8f, "name fitted too small: "+names[i]+" "+rect);
                                // Real glyph corners must stay in their own slot's sector, inside
                                // the physical circle, and off all original button discs.
                                double angle=Math.toRadians(WheelMenuView.START_ANGLE+(i+rotation)*WheelMenuView.STEP_ANGLE);
                                float ux=(float)Math.cos(angle),uy=(float)Math.sin(angle);
                                for(float x:new float[]{rect.left,rect.right})for(float y:new float[]{rect.top,rect.bottom}) {
                                    float vx=x-width/2f,vy=y-120f;
                                    require(Math.hypot(vx,vy)<=119.05f,"name leaves the physical circle "+names[i]);
                                    require(ux*vx+uy*vy>0 && Math.abs(ux*vy-uy*vx)<=(ux*vx+uy*vy)*Math.tan(Math.PI/8)+.05,
                                            "name crossed another menu slot "+names[i]);
                                }
                                for(int other=0;other<names.length;other++) {
                                    double otherAngle=Math.toRadians(WheelMenuView.START_ANGLE+(other+rotation)*WheelMenuView.STEP_ANGLE);
                                    float x=width/2f+(float)Math.cos(otherAngle)*pixelRadius,y=120f+(float)Math.sin(otherAngle)*pixelRadius;
                                    float dx=Math.max(0f,Math.max(rect.left-x,x-rect.right)),dy=Math.max(0f,Math.max(rect.top-y,y-rect.bottom));
                                    require(Math.hypot(dx,dy)>=buttonR-.05,"label covers a button "+names[i]+" -> "+names[other]);
                                    if(other!=i)require(!android.graphics.RectF.intersects(rect,nameBoxes[other]),"two label rectangles overlap");
                                }
                                // Derive each actual glyph's own box from real font bounds,
                                // measured advances and the drawn baseline; do not assume two
                                // possibly different character heights divide the union equally.
                                for(int k=0;k<2;k++) {
                                    paint.getTextBounds(names[i],k,k+1,glyphBounds);
                                    float xStart=vertical[i]?rect.centerX()-paint.measureText(names[i],k,k+1)*fit[i]/2:
                                            rect.centerX()-paint.measureText(names[i])*fit[i]/2+paint.measureText(names[i],0,k)*fit[i];
                                    float baseline=rect.centerY()+fit[i]*(vertical[i]?(k==0?stack0[i]:stack1[i]):base[i]);
                                    int gl=(int)Math.floor(xStart+glyphBounds.left*fit[i]), gr=(int)Math.ceil(xStart+glyphBounds.right*fit[i]);
                                    int gt=(int)Math.floor(baseline+glyphBounds.top*fit[i]),gb=(int)Math.ceil(baseline+glyphBounds.bottom*fit[i]);
                                    require(gl>=0 && gt>=0 && gr<=width && gb<=240,"actual individual name glyph outside viewport");
                                    int pixels=0,minX=Integer.MAX_VALUE,minY=Integer.MAX_VALUE,maxX=-1,maxY=-1;
                                    for(int x=gl;x<gr;x++)for(int y=gt;y<gb;y++) {
                                        int color=namesOnly.getPixel(x,y);
                                        if(plain.getPixel(x,y)!=color && Color.red(color)>140 && Color.green(color)>140 && Color.blue(color)>140) {
                                            pixels++;minX=Math.min(minX,x);maxX=Math.max(maxX,x);minY=Math.min(minY,y);maxY=Math.max(maxY,y);
                                        }
                                    }
                                    require(pixels>=8 && maxX-minX+1>=8 && maxY-minY+1>=10,
                                            "individual name glyph missing/tiny " + names[i]+" char="+k+" pixels="+pixels
                                                    +" ink="+(maxX-minX+1)+"x"+(maxY-minY+1));
                                }
                            }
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
                            Bundle status=new Bundle();
                            status.putString("stream", "QOOKIE_NAMES " + id + " style=" + styleName + " ring=" + ring + " rotation=" + rotation
                                    + " labelSp=" + labelSp + " minGlyph=" + minW + "x" + minH + " stacked=" + stackedNames
                                    + " badges=" + rs[1] + "," + rs[2] + " glyphs=16");
                            inst.sendStatus(2,status);
                            plain.recycle();namesOnly.recycle();badges.recycle();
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
        saveBitmap(dir, name, b);
        return b;
    }

    private static void saveBitmap(File dir, String name, Bitmap b) throws Exception {
        File target = new File(dir,"qookie-geometry");
        require(target.isDirectory() || target.mkdirs(), "private render directory");
        try (FileOutputStream out = new FileOutputStream(new File(target, name + ".png.b64"));
             android.util.Base64OutputStream encoded = new android.util.Base64OutputStream(out,android.util.Base64.NO_WRAP)) {
            require(b.compress(Bitmap.CompressFormat.PNG, 100, encoded), "screenshot encode");
        }
    }

    private static void require(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }
}
