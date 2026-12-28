# 版本代号档案（CODENAMES）

> Re：哔哩终端的版本代号只是项目文化、审美表达与开发者纪念彩蛋，**不承担任何版本管理功能**：
> 不进入 versionName / versionCode，不参与更新判断、Tag 与 APK 命名，正式版本仍然使用三位数字版本号。
>
> 代码里的登记表在 [`app/src/main/java/com/RobinNotBad/BiliClient/util/VersionCodenames.java`](app/src/main/java/com/RobinNotBad/BiliClient/util/VersionCodenames.java)，
> 文案与配色在 [`app/src/main/res/values/codename.xml`](app/src/main/res/values/codename.xml)。
> 本文件只是长期档案，不参与任何判断逻辑，也不要混进更新日志。

## 代号一览

### 001 — Vinland（文兰）

- Version: 1.6.x
- Inspiration: Vinland Saga（冰海战记）
- Theme: #526F8C

在大海的彼端，

是尚未抵达的理想之地。

### 002 — Clannad

- Target version: 1.7.x（设计目标 1.7.0，尚未发布；本分支不修改正式版本号）
- Inspiration: Clannad
- Palette: 樱花粉 #EAB5C5、嫩叶绿 #B9D1A6、暖黄 #F2D59D、天空蓝 #B9D3E5、奶油色 #F5E4CC、薰衣草紫 #D7C4E3

だんご大家族

把温柔聚在一起。

原创 Canvas 团子插画，仅本页跟随系统日夜模式：浅色暖白/浅樱渐变，深色柔和夜空与光玉。点按轻弹、长按花瓣/光玉；进入/交互动效均为有限时长，离开和失焦停止，尊重系统及应用的关动画设置。不使用原作图像、音频或网络。

## 规则

- 代号按**版本周期**匹配：版本名开头的 major.minor 相同即命中，同一周期的全部补丁版本（1.6.0、1.6.1……以及 1.6.0-BETA1）沿用同一代号。
- 当前版本没有登记代号时，关于页不显示入口；登记表读不出来或条目残缺时同样只是不显示，不影响关于页。
- 001 的历史开发者回退不变。002 在正式 1.7.x 自然命中；当前 1.6.x 仅 Debug 构建且现有开发者模式开启时，同一张可点击版本彩蛋卡片标明「开发预览」，并在页内显示实际安装的数字版本。普通模式或 Release 不会提前显示，并且代号页独立核验；未增加入口、连点规则或设置项。
- 代号页使用代号自己的主题配色，不跟随应用主题色、壁纸或 Qookie 主题；002 只在自身页面采用系统日夜主题。全局字体与界面缩放照常生效。

## 新增一个代号

1. [`values/codename.xml`](app/src/main/res/values/codename.xml)：追加一组 `codename_NNN_*` 文案与配色（主标题按普通写法登记，如 `VINLAND`；字距由代号页统一拉开）。
2. [`VersionCodenames.TABLE`](app/src/main/java/com/RobinNotBad/BiliClient/util/VersionCodenames.java)：加一行（编号、英文代号、版本周期 major.minor、资源 id、插画标识）。
3. 需要新插画时实现一个 Canvas 自绘 View，并在 `VersionCodenameActivity.createIllustration` 登记标识；沿用现有插画则直接填已有标识。
4. 在本文件追加档案。

普通静态代号沿用通用入口和版式；下一周期开发预览及独立日夜插画应在同一入口和代号页来实现，不能改变正式版本号。
