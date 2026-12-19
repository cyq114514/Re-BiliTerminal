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
    private static final int DECK = 0x66A5B8C8;

    private final Paint sky = new Paint();
    private final Paint sea = new Paint();
    private final Paint moon = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mountainFar = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mountainNear = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sail = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hull = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mast = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint deck = new Paint(Paint.ANTI_ALIAS_FLAG);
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
        deck.setStyle(Paint.Style.STROKE);
        deck.setStrokeWidth(2f);
        deck.setColor(DECK);
        wave.setStyle(Paint.Style.STROKE);
        wave.setStrokeWidth(2f);
        wave.setColor(WAVE);
        wave.setStrokeCap(Paint.Cap.ROUND);

        //近处的山（左）：两座峰之后落到海平线
        nearRange.moveTo(0f, 318f);
        nearRange.lineTo(168f, 245f);
        nearRange.lineTo(250f, 316f);
        nearRange.lineTo(335f, 272f);
        nearRange.lineTo(500f, HORIZON);
        nearRange.lineTo(0f, HORIZON);
        nearRange.close();
        //远处的山（右）：更平缓、被天光洗淡
        farRange.moveTo(620f, HORIZON);
        farRange.lineTo(745f, 297f);
        farRange.lineTo(862f, 272f);
        farRange.lineTo(935f, 288f);
        farRange.lineTo(DESIGN_WIDTH, 300f);
        farRange.lineTo(DESIGN_WIDTH, HORIZON);
        farRange.close();
        //孤帆：船身、桅杆与挂在桅杆左侧的三角帆
        sailShape.moveTo(500f, 242f);
        sailShape.lineTo(500f, 386f);
        sailShape.lineTo(420f, 386f);
        sailShape.close();
        hullShape.moveTo(428f, 390f);
        hullShape.lineTo(572f, 390f);
        hullShape.quadTo(556f, 404f, 516f, 406f);
        hullShape.lineTo(484f, 406f);
        hullShape.quadTo(444f, 404f, 428f, 390f);
        hullShape.close();
        //海浪：几段浅色的短弧线
        waveLines.moveTo(28f, 374f);
        waveLines.quadTo(92f, 367f, 162f, 374f);
        waveLines.moveTo(96f, 400f);
        waveLines.quadTo(176f, 393f, 262f, 400f);
        waveLines.moveTo(150f, 428f);
        waveLines.quadTo(244f, 421f, 346f, 428f);
        waveLines.moveTo(396f, 448f);
        waveLines.quadTo(500f, 441f, 596f, 448f);
        waveLines.moveTo(632f, 384f);
        waveLines.quadTo(712f, 377f, 792f, 384f);
        waveLines.moveTo(720f, 414f);
        waveLines.quadTo(812f, 407f, 906f, 414f);
        waveLines.moveTo(822f, 444f);
        waveLines.quadTo(900f, 438f, 972f, 444f);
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
        canvas.drawCircle(760f, 150f, 70f, moon);
        canvas.drawPath(farRange, mountainFar);
        canvas.drawPath(nearRange, mountainNear);
        canvas.drawRect(0f, HORIZON, DESIGN_WIDTH, DESIGN_HEIGHT, sea);
        canvas.drawPath(waveLines, wave);
        canvas.drawPath(sailShape, sail);
        canvas.drawLine(500f, 238f, 500f, 394f, mast);
        canvas.drawPath(hullShape, hull);
        canvas.drawLine(434f, 389f, 566f, 389f, deck);
        canvas.restore();
    }
}
