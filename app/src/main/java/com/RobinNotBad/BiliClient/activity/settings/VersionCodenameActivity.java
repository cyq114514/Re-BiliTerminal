package com.RobinNotBad.BiliClient.activity.settings;

import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.annotation.ColorRes;
import androidx.core.content.ContextCompat;
import androidx.core.widget.TextViewCompat;

import com.RobinNotBad.BiliClient.BuildConfig;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.model.VersionCodename;
import com.RobinNotBad.BiliClient.ui.theme.DesignTokens;
import com.RobinNotBad.BiliClient.ui.widget.VinlandSeaView;
import com.RobinNotBad.BiliClient.util.ScreenProfile;
import com.RobinNotBad.BiliClient.util.VersionCodenames;

/**
 * 版本代号彩蛋页：从关于页的入口卡片进入，按登记表里的 {@link VersionCodename} 渲染。
 *
 * <p>页面用代号自己的主题配色，不跟随应用主题/壁纸：不铺氛围背景、顶栏不叠渐隐遮罩，
 * 并给内容容器铺整窗底色（「界面边距」让出的四周与自定义壁纸都被盖住）。
 * 全局字体与界面缩放仍由基类照常应用。本页不联网、不建线程、没有动画循环，
 * 只在进入时做一次淡入（时长走 {@link DesignTokens#duration}，受「关闭界面过渡动画」控制）。
 */
public class VersionCodenameActivity extends BaseActivity {

    /** Intent extra：代号编号（{@link VersionCodename#number}） */
    public static final String EXTRA_CODENAME_NUMBER = "codename_number";

    /** 内容淡入时长 */
    private static final int FADE_IN_MS = 180;

    private View content;

    @Override
    protected boolean ambientEnabled() {
        return false;   //彩蛋页用自己的底色，不铺氛围背景
    }

    @Override
    protected boolean titlebarFadeEnabled() {
        return false;   //顶栏不叠黑色渐隐遮罩，整页保持同一底色
    }

    @Override
    protected boolean applyScreenCenterInsets() {
        return false;   //页面留白自成节奏，不参与列表的「屏幕正中滚动」内缩
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        VersionCodename codename = VersionCodenames.byNumber(
                getIntent() == null ? 0 : getIntent().getIntExtra(EXTRA_CODENAME_NUMBER, 0));
        if (codename == null) {
            //没有这个代号（登记表被改坏、入口与页面版本不一致）：直接退回关于页
            finish();
            return;
        }
        setContentView(R.layout.activity_version_codename);
        bind(codename);
        fadeIn();
    }

    private void bind(VersionCodename codename) {
        VersionCodename.Palette palette = codename.palette;
        int pageColor = color(palette.page);
        View root = findViewById(R.id.codename_root);
        paintWindowBackground(root, pageColor);

        //顶栏：标题与返回箭头同色，时钟更淡一些
        TextView pageName = findViewById(R.id.pageName);
        pageName.setTextColor(color(palette.title));
        TextViewCompat.setCompoundDrawableTintList(pageName, ColorStateList.valueOf(color(palette.title)));
        ((TextView) findViewById(R.id.timeText)).setTextColor(color(palette.secondary));

        //圆屏：内容收进安全列宽，上下余量交给基类，让首尾内容都能滚进圆内
        View scroll = findViewById(R.id.scrollView);
        ScreenProfile.Profile profile = getScreenProfile();
        int sideInset = profile != null && profile.roundUi
                ? profile.contentInsetH
                : getResources().getDimensionPixelSize(R.dimen.list_margin_vertical);
        scroll.setPadding(sideInset, scroll.getPaddingTop(), sideInset, scroll.getPaddingBottom());
        allowRoundEdgeScroll((ViewGroup) scroll);

        GradientDrawable cardBackground = new GradientDrawable();
        cardBackground.setCornerRadius(getResources().getDimension(R.dimen.card_round_new));
        cardBackground.setColor(color(palette.card));
        View card = findViewById(R.id.codename_card);
        card.setBackground(cardBackground);

        TextView caption = findViewById(R.id.codename_caption);
        caption.setText(getString(R.string.codename_caption, BuildConfig.VERSION_NAME));
        caption.setTextColor(color(palette.secondary));

        ViewGroup illustrationHost = findViewById(R.id.codename_illustration);
        View illustration = createIllustration(codename.illustration);
        if (illustration == null) {
            illustrationHost.setVisibility(View.GONE);
        } else {
            illustrationHost.addView(illustration, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        TextView title = findViewById(R.id.codename_title);
        title.setText(codename.titleRes);
        title.setTextColor(color(palette.title));

        TextView subtitle = findViewById(R.id.codename_subtitle);
        subtitle.setText(codename.nameZhRes);
        subtitle.setTextColor(color(palette.secondary));

        findViewById(R.id.codename_divider).setBackgroundColor(color(palette.divider));

        TextView message = findViewById(R.id.codename_message);
        message.setText(codename.messageRes);
        message.setTextColor(color(palette.message));

        TextView footer = findViewById(R.id.codename_footer);
        footer.setText(getString(R.string.codename_footer, codename.number, codename.name));
        footer.setTextColor(color(palette.footer));

        //淡入只作用于滚动内容这一列，顶栏照常出现
        content = card.getParent() instanceof View ? (View) card.getParent() : card;
    }

    /** 绘制实现标识 → 插画视图；登记了未知标识时不画插画，其余内容照常展示。 */
    private View createIllustration(String key) {
        if (VersionCodename.ILLUSTRATION_VINLAND_SEA.equals(key)) return new VinlandSeaView(this);
        return null;
    }

    /**
     * 给内容容器铺整窗底色。
     *
     * <p>氛围背景/自定义壁纸挂在 DecorView 上、位于内容层之下，「界面边距」让出的四周会露出它们。
     * {@code android.R.id.content} 的背景会画满自身（含 padding），直接给它上色即可整窗盖住，
     * 不必往视图层级里塞别的视图。取不到容器时退回只给页面根上色。
     */
    private void paintWindowBackground(View root, int pageColor) {
        View contentFrame = findViewById(android.R.id.content);
        if (contentFrame != null && contentFrame != root) {
            contentFrame.setBackgroundColor(pageColor);
        } else {
            root.setBackgroundColor(pageColor);
        }
    }

    /** 内容淡入；用户关掉界面过渡动画时直接落终态，不做动画。 */
    private void fadeIn() {
        int duration = DesignTokens.duration(FADE_IN_MS);
        if (duration <= 0 || content == null) return;
        content.setAlpha(0f);
        content.animate().alpha(1f).setDuration(duration).setInterpolator(DesignTokens.decelerate());
    }

    @Override
    protected void onDestroy() {
        //淡入途中退出：摘掉还挂在内容列上的属性动画，页面销毁后不留引用
        if (content != null) content.animate().cancel();
        content = null;
        super.onDestroy();
    }

    private int color(@ColorRes int colorRes) {
        return ContextCompat.getColor(this, colorRes);
    }
}
