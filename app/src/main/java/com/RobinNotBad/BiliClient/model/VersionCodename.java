package com.RobinNotBad.BiliClient.model;

import androidx.annotation.ColorRes;
import androidx.annotation.StringRes;

/**
 * 一条版本代号配置（不可变）。
 *
 * <p>版本代号只是纪念彩蛋：不参与版本比较、更新判断或任何业务分支。登记表与匹配规则见
 * {@link com.RobinNotBad.BiliClient.util.VersionCodenames}，历代档案见仓库根目录 CODENAMES.md。
 * 新增代号只需在登记表加一条，关于页入口与代号页都不用改。
 */
public final class VersionCodename {

    /** 插画绘制实现标识：文兰的海、月与孤帆（{@link com.RobinNotBad.BiliClient.ui.widget.VinlandSeaView}） */
    public static final String ILLUSTRATION_VINLAND_SEA = "vinland_sea";
    public static final String ILLUSTRATION_CLANNAD_FAMILY = "clannad_family";

    /** 代号编号，从 1 开始；展示时补零为 001 */
    public final int number;
    /** 英文代号，同时用于入口标题与页脚 */
    public final String name;
    /** 适用的版本周期 major.minor：该周期的全部补丁版本（x.y.0、x.y.1…）沿用同一代号 */
    public final int cycleMajor;
    public final int cycleMinor;
    /** 主标题的展示写法（带字距，如 V I N L A N D） */
    @StringRes
    public final int titleRes;
    /** 中文名称 */
    @StringRes
    public final int nameZhRes;
    /** 专属寄语，多行用换行符分隔 */
    @StringRes
    public final int messageRes;
    /** 来源说明（可选，0 表示没有） */
    @StringRes
    public final int inspirationRes;
    /** 插画资源或绘制实现标识；代号页据此创建插画，未知标识不画插画 */
    public final String illustration;
    /** 主题配色 */
    public final Palette palette;

    public VersionCodename(int number, String name, int cycleMajor, int cycleMinor,
                           @StringRes int titleRes, @StringRes int nameZhRes,
                           @StringRes int messageRes, @StringRes int inspirationRes,
                           String illustration, Palette palette) {
        this.number = number;
        this.name = name;
        this.cycleMajor = cycleMajor;
        this.cycleMinor = cycleMinor;
        this.titleRes = titleRes;
        this.nameZhRes = nameZhRes;
        this.messageRes = messageRes;
        this.inspirationRes = inspirationRes;
        this.illustration = illustration;
        this.palette = palette;
    }

    /** 代号页用到的颜色，全部是资源 id，由页面在创建时解析。 */
    public static final class Palette {
        /** 页面底色（整窗铺满） */
        @ColorRes
        public final int page;
        /** 内容卡片底 */
        @ColorRes
        public final int card;
        /** 主标题、顶栏返回 */
        @ColorRes
        public final int title;
        /** 次要文字：顶部小标题、中文名、时钟 */
        @ColorRes
        public final int secondary;
        /** 寄语 */
        @ColorRes
        public final int message;
        /** 分隔线 */
        @ColorRes
        public final int divider;
        /** 底部小字 */
        @ColorRes
        public final int footer;
        /** 代号主题色（档案用；插画可自行取用） */
        @ColorRes
        public final int theme;

        public Palette(@ColorRes int page, @ColorRes int card, @ColorRes int title,
                       @ColorRes int secondary, @ColorRes int message, @ColorRes int divider,
                       @ColorRes int footer, @ColorRes int theme) {
            this.page = page;
            this.card = card;
            this.title = title;
            this.secondary = secondary;
            this.message = message;
            this.divider = divider;
            this.footer = footer;
            this.theme = theme;
        }
    }
}
