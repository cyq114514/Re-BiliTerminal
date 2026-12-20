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

## 规则

- 代号按**版本周期**匹配：版本名开头的 major.minor 相同即命中，同一周期的全部补丁版本（1.6.0、1.6.1……以及 1.6.0-BETA1）沿用同一代号。
- 当前版本没有登记代号时，关于页不显示入口；登记表读不出来或条目残缺时同样只是不显示，不影响关于页。
- 开发者模式（关于页连点「版本号」卡片 7 次）下，当前版本还没有代号时可以预览最新一条代号，用来在版本号走到那个周期之前提前看效果；正式规则不变。
- 代号页使用代号自己的主题配色，不跟随应用主题、壁纸或 Qookie 主题；全局字体与界面缩放照常生效。

## 新增一个代号

1. [`values/codename.xml`](app/src/main/res/values/codename.xml)：追加一组 `codename_NNN_*` 文案与配色（主标题按普通写法登记，如 `VINLAND`；字距由代号页统一拉开）。
2. [`VersionCodenames.TABLE`](app/src/main/java/com/RobinNotBad/BiliClient/util/VersionCodenames.java)：加一行（编号、英文代号、版本周期 major.minor、资源 id、插画标识）。
3. 需要新插画时实现一个 Canvas 自绘 View，并在 `VersionCodenameActivity.createIllustration` 登记标识；沿用现有插画则直接填已有标识。
4. 在本文件追加档案。

关于页入口与代号页都不需要改。
