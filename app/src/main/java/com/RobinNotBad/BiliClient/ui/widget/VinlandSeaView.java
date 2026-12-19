package com.RobinNotBad.BiliClient.ui.widget;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

import com.RobinNotBad.BiliClient.R;

/**
 * 「文兰」原创极简插画：深蓝渐变天空、层叠远山、浅色圆月、平静海面与一艘孤帆。
 *
 * <p>Canvas 直绘，设计坐标 1000×500（2:1），绘制时按实际宽度等比缩放；不加载位图、不跑动画。
 * Paint / Shader / Path 都在构造时建好，{@link #onDraw(Canvas)} 不分配对象。
 * 版本代号页按登记表里的绘制标识创建它（见 {@code VersionCodenameActivity}）。
 */
public class VinlandSeaView extends View {

    private static final float DESIGN_WIDTH = 1000f;
    private static final float DESIGN_HEIGHT = 500f;
    /** 海平线：天空到这里为止，其下是海 */
    private static final float HORIZON = 340f;

    //配色（文兰主题，见 values/codename.xml 与 CODENAMES.md）
    /** 天空顶端与页面同色：画面从页面里自然亮起 */
    private static final int SKY_TOP = 0xFF101820;
    private static final int SKY_LOW = 0xFF69869D;
    private static final int MOUNTAIN_FAR = 0xFF526F8C;
    private static final int MOUNTAIN_NEAR = 0xFF344B5C;
    /** 海平线附近映着一点天光，往下沉回海色 */
    private static final int SEA_HORIZON = 0xFF2B4659;
    private static final int SEA = 0xFF233D50;
    private static final int MOON = 0xFFD5D2BA;
    private static final int HULL = 0xFF101820;
    private static final int SAIL = 0xFFD2D6D6;
    private static final int WAVE = 0x3DA5B8C8;
    /** 船身下那道反光 */
    private static final int GLINT = 0x66A5B8C8;

    private final Paint sky = new Paint();
    private final Paint sea = new Paint();
    private final Paint moon = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mountainFar = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mountainNear = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sail = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hull = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mast = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint wave = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path farRange = new Path();
    private final Path nearRange = new Path();
    private final Path sailShape = new Path();
    private final Path hullShape = new Path();
    private final Path waveLines = new Path();
    private final Path clip = new Path();
    private final RectF bounds = new RectF();
    private float cornerRadius;

    public VinlandSeaView(Context context) {
        super(context);
        init();
    }

    public VinlandSeaView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        sky.setShader(new LinearGradient(0f, 0f, 0f, HORIZON, SKY_TOP, SKY_LOW, Shader.TileMode.CLAMP));
        sky.setDither(true);
        sea.setShader(new LinearGradient(0f, HORIZON, 0f, DESIGN_HEIGHT,
                new int[]{SEA_HORIZON, SEA, SEA}, new float[]{0f, 0.4f, 1f}, Shader.TileMode.CLAMP));
        sea.setDither(true);
        moon.setColor(MOON);
        mountainFar.setColor(MOUNTAIN_FAR);
        mountainNear.setColor(MOUNTAIN_NEAR);
        sail.setColor(SAIL);
        hull.setColor(HULL);
        mast.setStyle(Paint.Style.STROKE);
        mast.setStrokeWidth(3.5f);
        mast.setColor(HULL);
        glint.setStyle(Paint.Style.STROKE);
        glint.setStrokeWidth(2f);
        glint.setColor(GLINT);
        wave.setStyle(Paint.Style.STROKE);
        wave.setStrokeWidth(2f);
        wave.setColor(WAVE);
        wave.setStrokeCap(Paint.Cap.ROUND);

        //左边的山两层：后面一层更淡、更高，从前面的峰谷间露出来；前面的山更近、更暗
        farRange.moveTo(0f, 300f);
        farRange.lineTo(150f, 250f);
        farRange.lineTo(262f, 296f);
        farRange.lineTo(400f, 262f);
        farRange.lineTo(580f, HORIZON);
        farRange.lineTo(0f, HORIZON);
        farRange.close();
        nearRange.moveTo(0f, 292f);
        nearRange.lineTo(103f, 254f);
        nearRange.lineTo(178f, 318f);
        nearRange.lineTo(216f, 265f);
        nearRange.lineTo(300f, 322f);
        nearRange.lineTo(361f, 282f);
        nearRange.lineTo(551f, HORIZON);
        nearRange.lineTo(0f, HORIZON);
        nearRange.close();
        //右边的山只有一层，更平缓、离得更远
        farRange.moveTo(640f, HORIZON);
        farRange.lineTo(745f, 297f);
        farRange.lineTo(862f, 272f);
        farRange.lineTo(935f, 288f);
        farRange.lineTo(DESIGN_WIDTH, 300f);
        farRange.lineTo(DESIGN_WIDTH, HORIZON);
        farRange.close();
        //孤帆：桅杆在船身偏左，三角帆挂在桅杆右侧，船身落在离海平线不远的海面上
        sailShape.moveTo(503f, 266f);
        sailShape.lineTo(503f, 378f);
        sailShape.lineTo(586f, 378f);
        sailShape.close();
        hullShape.moveTo(436f, 404f);
        hullShape.lineTo(564f, 404f);
        hullShape.quadTo(548f, 417f, 506f, 418f);
        hullShape.lineTo(494f, 418f);
        hullShape.quadTo(452f, 417f, 436f, 404f);
        hullShape.close();
        //海浪：几段浅色的短弧线，左侧三道由近及远，右侧两道更低
        waveLines.moveTo(28f, 362f);
        waveLines.quadTo(80f, 355f, 132f, 362f);
        waveLines.moveTo(140f, 374f);
        waveLines.quadTo(195f, 367f, 250f, 374f);
        waveLines.moveTo(265f, 392f);
        waveLines.quadTo(322f, 385f, 378f, 392f);
        waveLines.moveTo(640f, 430f);
        waveLines.quadTo(706f, 423f, 772f, 430f);
        waveLines.moveTo(810f, 452f);
        waveLines.quadTo(856f, 446f, 902f, 452f);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        //小圆角走角标那一档 token；画面很矮时收到不越过高度的一半。圆角裁剪路径只在尺寸变化时重建
        cornerRadius = Math.min(getResources().getDimensionPixelSize(R.dimen.badge_round), Math.min(w, h) / 2f);
        bounds.set(0f, 0f, w, h);
        clip.reset();
        clip.addRoundRect(bounds, cornerRadius, cornerRadius, Path.Direction.CW);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = MeasureSpec.getSize(widthMeasureSpec);
        int heightMode = MeasureSpec.getMode(heightMeasureSpec);
        if (heightMode == MeasureSpec.EXACTLY) {
            setMeasuredDimension(width, MeasureSpec.getSize(heightMeasureSpec));
            return;
        }
        //高度跟随宽度保持 2:1；父容器给了上限时不超过上限
        int height = Math.round(width * DESIGN_HEIGHT / DESIGN_WIDTH);
        if (heightMode == MeasureSpec.AT_MOST) height = Math.min(height, MeasureSpec.getSize(heightMeasureSpec));
        setMeasuredDimension(width, height);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int width = getWidth();
        int height = getHeight();
        if (width <= 0 || height <= 0) return;
        canvas.save();
        canvas.clipPath(clip);
        canvas.scale(width / DESIGN_WIDTH, height / DESIGN_HEIGHT);
        canvas.drawRect(0f, 0f, DESIGN_WIDTH, HORIZON, sky);
        canvas.drawCircle(762f, 146f, 66f, moon);
        canvas.drawPath(farRange, mountainFar);
        canvas.drawPath(nearRange, mountainNear);
        canvas.drawRect(0f, HORIZON, DESIGN_WIDTH, DESIGN_HEIGHT, sea);
        canvas.drawPath(waveLines, wave);
        canvas.drawPath(sailShape, sail);
        canvas.drawLine(500f, 258f, 500f, 412f, mast);
        canvas.drawPath(hullShape, hull);
        //船身下的一道反光
        canvas.drawLine(452f, 425f, 548f, 425f, glint);
        canvas.restore();
    }
}
