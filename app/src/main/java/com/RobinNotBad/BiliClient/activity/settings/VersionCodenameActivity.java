package com.RobinNotBad.BiliClient.activity.settings;

import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.util.DisplayMetrics;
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
import com.RobinNotBad.BiliClient.ui.widget.ClannadFamilyView;
import com.RobinNotBad.BiliClient.ui.widget.CodenameScrollView;
import com.RobinNotBad.BiliClient.util.ScreenProfile;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.VersionCodenames;

/**
 * 版本代号彩蛋页：从关于页的入口卡片进入，按登记表里的 {@link VersionCodename} 渲染。
 *
 * <p>页面用代号自己的主题配色，不跟随应用主题/壁纸：不铺氛围背景、顶栏不叠渐隐遮罩，
 * 并给内容容器铺整窗底色（「界面边距」让出的四周与自定义壁纸都被盖住）。
 * 全局字体与界面缩放仍由基类照常应用。本页不联网、不建线程、没有动画循环。
 * 文兰沿用静态插画；002 在本页按系统日夜模式呈现，仅在入场和主动交互时播放有限动画。
 */
public class VersionCodenameActivity extends BaseActivity {

    /** Intent extra：代号编号（{@link VersionCodename#number}） */
    public static final String EXTRA_CODENAME_NUMBER = "codename_number";

    /** 内容淡入时长 */
    private static final int FADE_IN_MS = 180;
    /** 可用宽度不到这个数（手表、开了大字号的手机）时用紧凑留白，把宽度让给文字和插画 */
    private static final int COMPACT_WIDTH_DP = 300;
    /** 主标题字距（em） */
    private static final float TITLE_LETTER_SPACING = 0.18f;

    private View content;
    private ClannadFamilyView family;
    private boolean preview;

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
        int number = getIntent() == null ? 0 : getIntent().getIntExtra(EXTRA_CODENAME_NUMBER, 0);
        boolean developer = SharedPreferencesUtil.getBoolean("developer", false);
        VersionCodename codename = VersionCodenames.byNumber(number);
        if (codename == null || !VersionCodenames.canOpen(number, BuildConfig.VERSION_NAME, developer, BuildConfig.DEBUG)) {
            //没有这个代号（登记表被改坏、入口与页面版本不一致）：直接退回关于页
            finish();
            return;
        }
        preview = number == VersionCodenames.CLANNAD_NUMBER
                && VersionCodenames.isClannadPreview(BuildConfig.VERSION_NAME, developer, BuildConfig.DEBUG);
        setContentView(R.layout.activity_version_codename);
        bind(codename);
        fadeIn();
    }

    private void bind(VersionCodename codename) {
        boolean clannad = VersionCodename.ILLUSTRATION_CLANNAD_FAMILY.equals(codename.illustration);
        boolean night = clannad && (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        VersionCodename.Palette palette = night ? clannadNightPalette() : codename.palette;
        int pageColor = color(palette.page);
        View root = findViewById(R.id.codename_root);
        if (clannad) {
            int end = color(night ? R.color.codename_002_night_end : R.color.codename_002_page_end);
            GradientDrawable sky = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{pageColor, end});
            windowBackgroundTarget(root).setBackground(sky);
        } else {
            paintWindowBackground(root, pageColor);
        }

        //顶栏：标题与返回箭头同色，时钟更淡一些
        TextView pageName = findViewById(R.id.pageName);
        pageName.setTextColor(color(palette.title));
        TextViewCompat.setCompoundDrawableTintList(pageName, ColorStateList.valueOf(color(palette.title)));
        ((TextView) findViewById(R.id.timeText)).setTextColor(color(palette.secondary));

        //圆屏：内容收进安全列宽，上下余量交给基类，让首尾内容都能滚进圆内
        CodenameScrollView scroll = findViewById(R.id.scrollView);
        // The pre-N fillViewport comparison ignored safe-area padding. Correct
        // Clannad locally before round insets can constrain its long content.
        if (clannad && Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            scroll.enableSafeLegacyFill();
        }
        ScreenProfile.Profile profile = getScreenProfile();
        int sideInset = profile != null && profile.roundUi
                ? profile.contentInsetH
                : getResources().getDimensionPixelSize(R.dimen.list_margin_vertical);
        scroll.setPadding(sideInset, scroll.getPaddingTop(), sideInset, scroll.getPaddingBottom());
        allowRoundEdgeScroll((ViewGroup) scroll);

        GradientDrawable cardBackground = new GradientDrawable();
        cardBackground.setCornerRadius(getResources().getDimension(R.dimen.card_round_new));
        cardBackground.setColor(color(palette.card));
        //留白：常规屏幕按参考图的节奏（卡片内边距 16dp、两侧再让 6dp）；手表和大字号下可用宽度
        //变小，收成紧凑版，把宽度让给文字和插画
        boolean compact = widthDp() < COMPACT_WIDTH_DP;
        int cardPadding = getResources().getDimensionPixelSize(compact
                ? R.dimen.codename_card_padding_compact : R.dimen.codename_card_padding);
        int cardInset = compact ? 0 : getResources().getDimensionPixelSize(R.dimen.codename_card_inset);
        View card = findViewById(R.id.codename_card);
        card.setBackground(cardBackground);
        card.setPadding(cardPadding, cardPadding, cardPadding, cardPadding);
        ViewGroup.LayoutParams cardParams = card.getLayoutParams();
        if (cardParams instanceof ViewGroup.MarginLayoutParams) {
            //平板与横屏不让卡片（连同插画）无限拉宽，超过最大宽度后居中
            int columnWidth = getResources().getDisplayMetrics().widthPixels
                    - 2 * sideInset - 2 * getResources().getDimensionPixelSize(R.dimen.activity_padding_horizontal);
            cardParams.width = Math.min(Math.max(1, columnWidth - 2 * cardInset),
                    getResources().getDimensionPixelSize(R.dimen.codename_card_max_width));
            ((ViewGroup.MarginLayoutParams) cardParams).setMargins(cardInset, 0, cardInset, 0);
            card.setLayoutParams(cardParams);
        }

        TextView caption = findViewById(R.id.codename_caption);
        caption.setText(getString(preview ? R.string.codename_preview_caption : R.string.codename_caption,
                BuildConfig.VERSION_NAME));
        caption.setTextColor(color(palette.secondary));

        ViewGroup illustrationHost = findViewById(R.id.codename_illustration);
        View illustration = createIllustration(codename.illustration, night);
        if (illustration == null) {
            illustrationHost.setVisibility(View.GONE);
        } else {
            illustrationHost.addView(illustration, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        TextView title = findViewById(R.id.codename_title);
        title.setText(codename.titleRes);
        title.setTextColor(color(palette.title));
        spreadTitleTracking(title, Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP);

        TextView subtitle = findViewById(R.id.codename_subtitle);
        subtitle.setText(codename.nameZhRes);
        subtitle.setTextColor(color(palette.secondary));

        findViewById(R.id.codename_divider).setBackgroundColor(color(palette.divider));

        TextView message = findViewById(R.id.codename_message);
        message.setText(codename.messageRes);
        message.setTextColor(color(palette.message));
        //寄语行距：常规宽度下两句之间留出参考图那种空行感；窄屏上句子自己会折行，收紧行距免得散
        //参数顺序是 (额外行距 px, 倍率)：倍率传成尺寸会把每一行撑成几百像素高，几行字散得七零八落
        message.setLineSpacing(getResources().getDimension(compact
                ? R.dimen.codename_line_gap_compact : R.dimen.codename_line_gap), 1f);

        TextView footer = findViewById(R.id.codename_footer);
        footer.setText(getString(R.string.codename_footer, codename.number, codename.name));
        footer.setTextColor(color(palette.footer));

        //淡入只作用于滚动内容这一列，顶栏照常出现
        content = card.getParent() instanceof View ? (View) card.getParent() : card;
    }

    /** 主标题拉开字距；API 21 起用真正的 letterSpacing，更早的系统没有这个属性，退回用空格撑开。 */
    static void spreadTitleTracking(TextView title, boolean letterSpacingSupported) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP && letterSpacingSupported) {
            title.setLetterSpacing(TITLE_LETTER_SPACING);
            return;
        }
        CharSequence text = title.getText();
        StringBuilder spaced = new StringBuilder(text.length() * 2);
        for (int i = 0; i < text.length(); i++) {
            if (i > 0) spaced.append(' ');
            spaced.append(text.charAt(i));
        }
        title.setText(spaced);
    }

    /** 当前界面缩放下的可用宽度（dp）：UI 缩放靠放大 density 实现，所以要用像素除以 density。 */
    private int widthDp() {
        DisplayMetrics metrics = getResources().getDisplayMetrics();
        return Math.round(metrics.widthPixels / metrics.density);
    }

    /** 绘制实现标识 → 插画视图；登记了未知标识时不画插画，其余内容照常展示。 */
    private View createIllustration(String key, boolean night) {
        if (VersionCodename.ILLUSTRATION_VINLAND_SEA.equals(key)) return new VinlandSeaView(this);
        if (VersionCodename.ILLUSTRATION_CLANNAD_FAMILY.equals(key)) {
            family = new ClannadFamilyView(this, night);
            return family;
        }
        return null;
    }

    private static VersionCodename.Palette clannadNightPalette() {
        return new VersionCodename.Palette(
                R.color.codename_002_night_page, R.color.codename_002_night_card,
                R.color.codename_002_night_title, R.color.codename_002_night_secondary,
                R.color.codename_002_night_message, R.color.codename_002_night_divider,
                R.color.codename_002_night_footer, R.color.codename_002_sakura);
    }

    /**
     * 给内容容器铺整窗底色。
     *
     * <p>氛围背景/自定义壁纸挂在 DecorView 上、位于内容层之下，「界面边距」让出的四周会露出它们。
     * {@code android.R.id.content} 的背景会画满自身（含 padding），直接给它上色即可整窗盖住，
     * 不必往视图层级里塞别的视图。取不到容器时退回只给页面根上色。
     */
    private void paintWindowBackground(View root, int pageColor) {
        windowBackgroundTarget(root).setBackgroundColor(pageColor);
    }

    private View windowBackgroundTarget(View root) {
        View contentFrame = findViewById(android.R.id.content);
        return contentFrame == null ? root : contentFrame;
    }

    /** 内容淡入；用户关掉界面过渡动画时直接落终态，不做动画。 */
    private void fadeIn() {
        int duration = DesignTokens.duration(FADE_IN_MS);
        if (duration <= 0 || content == null) return;
        content.setAlpha(0f);
        content.animate().alpha(1f).setDuration(duration).setInterpolator(DesignTokens.decelerate());
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (family != null) family.setPageActive(true);
    }

    @Override
    protected void onPause() {
        if (family != null) family.setPageActive(false);
        if (family != null && content != null) {
            content.animate().cancel();
            content.setAlpha(1f);
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        //淡入途中退出：摘掉还挂在内容列上的属性动画，页面销毁后不留引用
        if (content != null) content.animate().cancel();
        content = null;
        if (family != null) family.setPageActive(false);
        family = null;
        super.onDestroy();
    }

    private int color(@ColorRes int colorRes) {
        return ContextCompat.getColor(this, colorRes);
    }
}
