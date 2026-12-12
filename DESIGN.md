# 界面规范（Re-BiliTerminal）

> 颜色、字号、圆角、间距一律沿用 `res/values/colors.xml` / `themes.xml` / 现有控件样式，不自己另定一套。

## 顶栏操作按钮

- **不要只放一个裸文字按钮**：用「图标 + 文字 + 圆角卡片」，30dp 高、单行、手表小屏不挤占标题（`pageName` 预留固定 `marginEnd`）。
  **Why:** 用户 2026-11-06 指出「推荐/动态页刷新按钮只放一个文字按钮」不符合项目本身的 UI 风格。
- **顶栏刷新按钮始终半透明灰卡片，和视频卡片一个风格**：复用 `@color/card_bg_new` / `@dimen/card_round_new`(10dp) / `@dimen/card_stroke_new` / `@color/card_border_new`，文字与图标用 `@color/text_gray`；**加载中不高亮、不切主题强调色**，只有按压时底色略实一点。
  **Why:** 用户 2026-11-06 第二次纠正：加载时变成高亮色很突兀；此前两次的「选中态走强调色」做法作废。
  **How to apply:** 顶栏操作按钮都按这个灰卡片语言；强调色留给内容里最重要的按钮。

- 圆屏列表页保持标题栏原有点击操作，长按标题栏（含时钟）或下拉刷新，不显示刷新按钮。批量或选取本地视频按钮仍在标题下方居中，保留完整图标与文案。首次开启圆屏适配时横纵边距默认各为 5%，可分别调整至 0%～30%。开关两种状态分别记忆边距，过小可能导致圆边裁切。

- **跟自定义主题的强调色不要写死在 XML selector 里**（对其它需要强调色的控件仍成立）：`ThemeApplier.applyBackground()` 只换 `ColorDrawable` 和 `@drawable/background_badge` 的 `GradientDrawable`，对 `StateListDrawable` 不生效。凡选中态要显示强调色的控件，必须在 Java 里用 `ThemeManager.getPrimary()` 重建 drawable，并注册 `OnThemeChangedListener`（改色页 `setSeed()` 不重启进程）。

- **番剧分区所有独立页面统一「点标题栏返回」**，图标用 `arrow_back`。子页面用 `setTopbarExit()`（finish 回上一级）；**顶级主页 `BangumiActivity` 例外，用 `setMenuClick()` 打开导航菜单**——菜单跳转时会把自己 finish 掉，主页再 finish 就是直接退出应用。
  **Why:** 用户 2026-11-06 先要求所有页面点标题栏能返回，随后纠正「点返回要回到导航菜单那一屏」。
  **How to apply:** 新增番剧分区子页面一律 `setTopbarExit()`；共用布局不能改 XML 图标时，就只在该页代码里给 `pageName` 换箭头。顶级入口页不要照抄子页的 `finish()`。

## 字号（2026-11-07 排查后收敛）

- **角标/徽章/说明类小字 11sp 合法，正文仍 ≥12sp**：badge（如选集"会员"角标）、列表次级信息、"读一眼"的说明文字用 11sp；10sp 仅限卡片角标。**Why:** 2026-11-07 全项目排查：11sp 有 131 处、10sp 有 30 处，是第二/第五常用字号——规范要贴合现实，全量升字号在手表小屏有溢出风险，且大字号并不带来信息增量。
- **新组件字号走 `DesignTokens.FONT_*` 常量**（24/20/16/14/13/12/11/10sp，只登记现状档位）：供 Java 自绘/新建组件取值；布局 XML 沿用既有写法不回写（全量替换违背最小改动）。34sp 仅开屏一处不设 token；现存 1 处 9sp 属越轨，改动到时收敛进 10sp 角标档。
- **不要用 `screenWidthDp` 阈值在代码里压按钮字号**：同页按钮必须同一字号（`ButtonStyle` 的 14sp）。**Why:** 视频详情页「稍后再看」曾按 `<400dp → 11sp` 处理长文案，而 1080p/2.75density 的普通手机正好 393dp，命中后比同页「缓存/播放/转发」小约 30%，用户反馈「文字不统一」（2026-11-29 修）。**How to apply:** 文案放不下就改文案或让 TextView `ellipsize`，不要单独缩字号；真要适配手表，阈值须 ≤320dp 且只影响该设备类别。

## 圆角、间距、次要文字（2026-11-14 视觉系统收敛）

- **圆角只有三档**：卡片/输入框/按钮 `@dimen/card_round_new`(10dp)、胶囊 chip `@dimen/radius_chip`(14dp)、角标 `@dimen/badge_round`(3dp)。
  不再出现 8dp / 12dp / 16dp 这类「同一语义换个值」的卡片圆角；`cell_up_avatar` 的 28dp（圆形头像）与播放器封面 16dp 属形状，不在此列。
  **Why:** 2026-11-14 全项目排查：布局里有 8dp×4、12dp×3、16dp×1 的 `cardCornerRadius`，同一列表里卡片圆角不一致。
- **卡片垂直间距 4dp**（`@dimen/list_margin_vertical`）。2dp 在暗底上两张卡几乎糊成一片。
- **次要文字只有三档 alpha**：0.9（描述/说明）、0.7（次级 meta，如播放量、UP 名）、0.5（弱提示/禁用）。
  不再写 0.55 / 0.75 / 0.78 / 0.85 / 0.86 / 0.88 这类中间值。
  **Why:** 2026-11-14 排查时全项目有 15 档 alpha，同一条「播放量+UP名」在视频卡是 0.7、用户卡是 0.86。
- **`@color/text_gray` 与 alpha 两条通道并存是既成事实**：文字色用 token、需要连同图标一起弱化时用 alpha。不要为了「统一」把 alpha 换成 textColor（会连带改 compound drawable 的图标颜色）。

## 渐变豁免（新版美学既有语言）

- **两个 drawable 的渐变/光晕豁免「不加渐变」条款**：`background_card_gradient_border`（卡片渐变描边）、`splash_text`（开屏光晕，与 AmbientBackground 同源）。**Why:** 2026-11-07 排查确认三者的文件注释都声明是有意的 Re-WearBili 视觉语言，已随新版美学上线。**新增 UI 不得新造渐变/发光**，需要强调时用强调色实底或既有描边 token（`card_border_new` 等）。

## 主菜单圆形按钮

- **与视频卡片同一套 token**：`background_menu_button`（cell_menu_grid 的圆形图标底）用 `card_bg_new` 半透明灰底 + `card_border_new` 0.5dp 描边，与选集卡片、顶栏刷新胶囊统一。**Why:** 用户 2026-11-07 先反馈灰底渐变描边「灰蒙蒙」，白描边方案后最终定稿为视频卡片统一 token——圆形/方形只是形状差异，卡片语言只有一套。

## 播放器控制层（2026-11-21 视觉换肤）

- **顶/底是 10dp 发丝描边卡片，但底色用 `@color/player_chrome_bg`（#B31C1C1C），不是 30% 卡片灰**：视频画面亮度不可控，`card_bg_new`/`card_bg_nested` 压到亮画面上会把白字变成低对比度。**Why:** 亮色视频帧实测白字读不清；结构、圆角、描边仍是卡片 token，只调整底的不透明度。
- **播放键 = 38dp 主题强调色实心圆 + 深色 glyph**（`player_icon_play/pause`，不再自带旧灰圆环）；进度条/滑块 tint 也走 `ThemeManager.getPrimary()`。
- **开关态图标统一走 `setPlayerToggleIcon()`**：开启=主题强调色，关闭=`textwhite` + alpha 0.5。旧资源里写死的 B 站蓝不再直接出现在界面上。
- **浮层面板用 `dialog_bg`**（与 AdaptiveDialog 同款）+ 10dp + 0.5dp；选项 chip 用 `radius_chip` 14dp，选中强调色实心 + 可读前景，未选中 `player_chrome_bg`。选择器 item 用 TextView 版 `cell_player_chip`，不要换回 MaterialButton——`Theme.NoSwipe` 不是 MaterialComponents 后代。
- **圆屏（`player_ui_round`）不铺顶/底卡片**：圆边缘弦宽放不下；顶栏退回浮动文字 + 1px 阴影，底排上移并加宽侧边距、右列缩到 26dp。**Why:** 384 圆屏实测 5 键底排的外两键会掉出可视圆。
- **不改按钮顺序、id、Click 与显隐逻辑**；视觉集中在 `PlayerActivity.applyPlayerVisualTheme()` 与 `setPlayerToggleIcon()`，浮层用 shape drawable，避免在 NoSwipe 主题下引入 Material 容器。

## Re Glass × Material 3（2026-11-27 视觉体系升级）

> 一句话：**MD3 在这里提供"颜色的名字"，Re Glass 决定"材质的做法"。**
> 不迁移 Compose、不换 MD3 主题、不把玻璃卡片改成不透明 Surface。
> **浅色主题为显式非目标**（2026-11-28 决策）：黑底玻璃是冻结的产品视觉身份；
> 引入浅色需要重定义全部结构色并全站回归，成本远超收益，如需浅色单独立项评审。

### 语义色彩（唯一出口 `ThemeManager.getScheme()`）

| MD3 角色 | Re Glass 映射 | 是否随主题变化 |
|---|---|---|
| `surface` | 页面黑底 `#000000` | 否（结构色） |
| `surfaceContainer` | 玻璃卡片 `#4D262626` | **否**（结构色，禁止按主题调透明度） |
| `surfaceContainerHigh` | 浮层/嵌套卡片 `#66262626` | **否** |
| `primary` | 强调色（默认 `#FE679A`） | 是 |
| `primaryContainer` | 高亮卡片底 `primary@0x1A` | 是 |
| `secondary` | 强调色的低彩度伴色（Tonal Palette tone 80） | 是 |
| `secondaryContainer` | 半透明次级容器（`secondary@0x24`） | 是 |
| `tertiary` | 三级强调：主色相 +60°、低彩度（tone 80），可区分的第二类强调 | 是 |
| `tertiaryContainer` | 半透明三级容器（`tertiary@0x24`） | 是 |
| `outline` | 焦点/选中描边（自定义主题下 = 强调色） | 是 |
| `outlineVariant` | 卡片发丝描边 `#363636` | **否** |
| `onSurface` | 主要文字 `#EBE0E2` | 否 |
| `onSurfaceVariant` | 次要文字 `#999999` | 否 |
| `error` / `success` / `warning` | `#FF5722` / `#7BC86C` / `#FFB74D` | 否 |

- **组件不许再写死 RGB**：新代码一律 `ThemeManager.getPrimary()` / `getSecondary()` / `getSurfaceContainer()` …
  需要更细的档位用 `ThemeManager.getPrimaryPalette().tone(60)`（HCT 0~100 明度色阶）。
- **默认主题逐像素不变**：`ReColorScheme.DEFAULT` 全是改造前常量，不走任何算法。 默认粉色实底、品牌色和图标口径不变；实底上的小字与数字角标另用可读前景，优先达到 4.5:1。
- **`onPrimary` 自适应只发生在自定义主题**：自定义强调色配白字对比度 < 3.0 时自动改用同色系暗字；
  默认粉配白字（约 2.2:1）是既成视觉语言，**不改**。

### 卡片材质（不可动）

- 玻璃卡片 = `surfaceContainer` 半透明底 + `outlineVariant` 0.5dp 描边 + `card_round_new` 10dp；
  **不得**改成 MD3 默认不透明 Surface，**不得**为了"更像 MD3"统一调透明度。
- 卡片仍走 `press_scale` 按压缩放（API 23+），不叠 MD3 水波纹。
- 全局「卡片透明度」设置（`UiAlpha`）继续生效；新组件在取色时用 `UiAlpha.fade()` 自行折算。

### 组件状态（P0，统一口径）

| 状态 | 表现 | Token |
|---|---|---|
| Default | 玻璃底 + 发丝描边 | `surfaceContainer` / `outlineVariant` |
| Pressed | 内容之上叠 12% 状态层（卡片走按压缩放） | `STATE_PRESSED_ALPHA 0x1F` |
| Focused | 12% 状态层 | `STATE_FOCUSED_ALPHA 0x1F` |
| Selected / Checked | 强调色实底或 20% 强调槽 + 强调文字 | `primary` / `primaryContainer` |
| Disabled | 内容整体 38%，底不变 | `STATE_DISABLED_CONTENT_ALPHA 0x61` |

- 新组件用 `StateLayer.pill(...)`（自绘 overlay，跟随圆角）；**旧卡片不要改造**，避免一次全站换交互。

### Chip（`ReChip`）

- 用途：搜索筛选、番剧分类、动态分类、标签、收藏夹筛选。**不是**所有文字标签都要变 chip。
- 尺寸：高 28dp、水平内边距 10dp、圆角 `radius_chip` 14dp、文字 12sp 单行省略；
  触摸目标自动补到 48dp。
- 颜色：未选中 = 玻璃底 + 发丝描边 + 次要文字；选中 = 强调色实底 + `onPrimary` 文字。
- 点击默认切换选中（`setToggleOnClick(false)` 可关）；切换动效 160ms 颜色过渡。
- 布局里**不要**写 `android:background`，会被控件的状态层替换。

**已迁移到 ReChip（2026-11-27，第一批）**：

| 位置 | 说明 |
|---|---|
| 番剧页签 tab0~3 + 索引筛选行 | 原先手拼 `chipBackground()`，未选中是 `0x15000000`（偏暗、无描边），已回到卡片 token |
| 搜索页类别页签 | 同上，删除 `searchChipBackground()` |
| 收藏夹排序/管理 chip | 同上，`styleChip/applyChipState` 只保留尺寸 |

**仍保留 `@drawable/sel_filter_chip` 的位置**：源列表「导入/嗅探/还原」、源匹配头部、源搜索、番剧源入口、
`activity_simple_refresh` 的非排序动作。这些胶囊**没有选中态**，现状与 ReChip 未选中视觉一致，
迁移只增加回归面，故不动。若其中之一将来需要选中态，必须改用 `ReChip`（否则又会踩 `sel_filter_chip`
选中态写死 `bili_pink` 的老坑）。

### Segmented Button（`ReSegmentedButton`）

- 只用于**互斥**且选项 2~4 个的场合（内容分类、播放模式、少量设置项）。
- 视觉：整块玻璃容器（`surfaceContainer` + `outlineVariant` + 14dp），
  选中槽 = 强调色 20% 填充 + 强调色 0.5dp 描边 + 强调色文字；未选中 = 次要文字、无底。
- 尺寸：单项高 32dp，容器内边距 2dp；文字 12sp 单行，`setSegmentTextSizeSp()` 可在手表降到 11sp。
- 选中切换 160ms 过渡；换主题直接落终态。

### 空态、加载与提示（2026-11-28 全项目视觉审计）

- **列表空态只有一个入口**：`style="@style/Widget.BiliClient.EmptyTip"`（13sp `text_gray` + `icon_empty` + 8dp `drawablePadding` + 居中；定位留在各布局）。此前 11 处空态 6 处是白字 14sp 无图标，同一语义三种长相，不得再新增白字空态。
- **下拉刷新只有一个入口**：`ReSwipeRefreshLayout`（进度圆底透明、圆环 `ThemeManager.getPrimary()`、监听换色）。不要回退到 `SwipeRefreshLayout` 默认的白底圆——那是「白盘 + 粉点」的根因。
- **Snackbar 是玻璃浮条**：`dialog_bg` 底 + 10dp 圆角 + 0.5dp `outlineVariant` 描边 + 左右 12dp / 底 8dp 外边距；正文 13sp 常规、`maxLines=8`；圆屏的 `bottomInset` 抬升继续生效。旧版 52% 灰全宽直角块作废。
- **占位图必须是深色**：`mipmap-nodpi/placeholder.png` / `article_placeholder.png` 底 `#232323`、图形 `#5E5E5E`；亮灰/亮青占位图会在弱网时压过整屏深色 UI。
- **封面圆角 = 10dp**：`GlideUtil.COVER_ROUND_DP` 与 `card_round_new` 同档；6dp 只属于旧的 `card_round`，不得再用于新封面/新图片。

### 弹窗与底部面板

- `AdaptiveDialog`：`dialog_bg` + `card_round_new` + 0.5dp `outlineVariant`；标题 16sp 粗、正文 13sp、
  按钮 13sp 文字按钮，统一由 `DialogStyle.apply()` 挂 200ms 淡入 + 0.96 缩放，退出 140ms。
- 关掉「界面过渡动画」后**不挂**动效（`DesignTokens.duration()` 返回 0）。
- `AdaptiveDialog.applySize()` 的圆屏几何属于圆屏窗口的责任范围，**本窗口不改**。
- BottomSheet 顶部圆角从 16dp 收到 `card_round_new`（10dp），与三档圆角规范一致。

### 动效规范（`DesignTokens`）

| 场景 | 时长 | 插值 |
|---|---|---|
| 状态反馈（按下/焦点） | 120ms | `DesignTokens.standard()` |
| 选中切换（chip / segment） | 160ms | `standard()` |
| 弹窗进入 | 200ms | `decelerate_cubic`（XML） |
| 弹窗退出 | 140ms | `accelerate_quad`（XML） |

- 只做 alpha / 颜色 / 极轻 scale；**不做位移、回弹、发光、模糊**。
- 所有时长必须经过 `DesignTokens.duration()`，跟随「关闭界面过渡动画」开关。
- 低性能设备优先：不为动效新增 View 层级，不在 `onDraw` 里逐帧算渐变。
- 卡片边缘动画适用于 Android 8.0 及以上设备，默认关闭，不依赖手表标识、屏幕比例或 DPI：仅竖向 RecyclerView 的独立卡片行按可视位置变换，不改变高度或触控路由。缩小（0–20%）和淡化（0–50%）独立设置，圆屏默认比方屏明显；播放器、弹窗、横向列表和普通行不动。关闭全局动效即停用；列表首尾正常可读。

### 动态取色（唯一来源：应用内自定义壁纸）

- 优先级：**手动指定主题 > 动态取色（应用内壁纸主色） > Re 默认主题**。
  实现即 `ThemeManager.resolveEffectiveSeed()`（手选优先，未手选且背景图启用时用图主色）。
- **绝对禁止**读取系统壁纸 / 使用系统 Monet / 因 Android 12+ 自动应用系统动态色。
  系统壁纸变化不得影响应用主题。
- 取色链路：`BackgroundManager.importImage()` → `ImageSeeder.extractSeed()`（色相直方图 + HCT 圆平均）
  → `ThemeManager.derive()` → `ReColorScheme`（Tonal Palette 派生）。
- 性能：解码/取色全部在后台线程；采样边长 112px；主色与亮度随图落盘
  （`bg_image_seed` / `bg_image_luma`），冷启动零解码；`SEED_VERSION` 变更时自动重算。
- 失败回退：无图 / 取色为 0（灰阶图）/ URI 失效 / 版本不符 → 回退默认主题或手选色。

### 配色可读性（评估，不自动改材质）

- `ThemeContrast.evaluate()`：把 `card_bg_new` 的 30% alpha 与壁纸亮度合成后再算 WCAG 对比度；
  正文阈值 4.5、图标/次要文字 3.0。
- 结果只用于**提示**（界面预览页 / 主题配色页），不允许据此自动改透明度或圆角。
- 已知偏差：亮度线性混合对 sRGB 是近似，误差约 ±0.5 个对比度单位；不是无障碍合规报告。

### 圆屏与方屏的通用视觉要求

- 颜色语义、卡片材质、组件状态**与屏幕形态无关**：圆屏和方屏共享同一套 token。
- 本窗口不检测屏幕形态、不算安全区、不改圆屏布局；新组件靠父布局的既有内缩工作。
- 新组件必须能在窄宽（384 圆屏内容宽约 271px）下不溢出：文字单行省略、横向内容可滚动、
  触摸目标 ≥ 48dp。

### 手机/宽屏密度（2026-11-28 全项目视觉审计，当日已回退）

- **已回退，勿再落地**：手机/方屏默认布局以 1.4.2 为准。用户实测 411dp 手机上的
  38% 封面 + 14sp/2 行标题卡片变体「文字显示很奇怪」，要求恢复原版；`layout-sw360dp`、
  `values-sw360dp` 已删除，`MenuActivity` 列数恢复 `ui_landscape ? 3 : 2`。
- 历史方案（仅存档，不再执行）：最短边 ≥360dp 时页面留白 12dp、视频卡封面 38% /
  标题 14sp/2 行顶对齐、主菜单 ≥360dp 3 列（≥600dp 4 列）、手机格 56dp 圆钮。
- 结论：手机与方表沿用 1.4.2 的基础 `cell_video_list.xml`（12sp/3 行/48% 封面）；圆屏适配不受影响。
  Wear 质量分级「更大屏不得更少信息」不适用于本项目的手机默认观感。

### 主菜单列数（2026-12-06 改为默认 2 列 + 用户可切换）

- **默认 2 列，2/3 列由用户在「偏好设置 → 主菜单列数」切换**（`SharedPreferencesUtil.MENU_GRID_COLUMNS`）。
  上一条「列数恢复 `ui_landscape ? 3 : 2`」是 2026-11-28 的旧结论，已被本节取代。
- 横竖屏都按同一列数渲染，不再按 `ui_landscape` 分支；`cell_menu_grid.xml` 的格子宽度由
  `CustomGridManager` 的 spanCount 均分，2/3 列均自适应，无需改该布局。
- **默认值只在 SP 无记录时生效**：该 key 自 1.4.5 起已落库，老用户的 2/3 列选择原样保留，
  不会因为改默认值被覆盖。
- **圆屏 + 3 列必须传 40dp 图标**：圆屏可用宽约 271px，三等分后格子仅约 90px，
  布局里固定的 48dp 图标会被裁切。方屏或 2 列仍用布局默认值
  （`MenuActivity.java` 的 `menuIconSizeDp` 分支）。
- **Why:** 需求方要求默认 2 列——格子更宽，图标和文字都更好点按，圆屏也不必缩图标；
  想要一屏更多入口的用户仍可切到 3 列。

## 通用清单

- 图标只用一套风格（项目现有 `icon_*.xml` 为 filled vector），正文/按钮里不用 emoji，不手画复杂 vector 路径。
- 层级靠字重、颜色、间距拉开，不靠不断加大字号；间距沿用现有 chip 的 6dp / 10dp / 12dp，不另造 13dp、17dp 这类手调值。
- 硬编码文案进 `strings.xml`；同一件事只说一遍，标题上面的装饰小字一律删。
- 不加渐变、发光描边、毛玻璃；分组先靠留白，其次底色，最后分割线。
- **长文页（免责声明/协议/更新说明）**：正文 13sp 左对齐 + `lineSpacingExtra=3dp`、卡片内边距 8dp；
  标题放进滚动区（短文本首屏可见，长文本可滚走），底部按钮固定 40dp 高、上下 inset 归零；
  滚动条常显（`fadeScrollbars=false`）。不得再用「居中 14sp + 卡片 alpha 0.7」的长文排版。
- **首次引导/设置表单**：分组用 `CardStyle` 卡片，行标题 14sp 粗、说明 11sp `text_gray`；
  次要操作（预览/恢复默认）用 `ButtonStyle.Text`（不要带底/描边），主操作只有一个玻璃实底按钮。
- **输入行**：数字输入右对齐 + 单位 `%` 同行居中；EditText 在自带底的行容器里必须 `background="@null"`，
  不得出现「胶囊/卡片底 + 系统下划线」双底。

## 2026-12-06 视觉补充（图标/卡面信息/锁屏/老设备反馈）

- **播放器与音频页不再用位图开关图标**：统一 24dp 网格 filled vector（`icon_sound_*` / `icon_danmaku_toggle` /
  `icon_loop*` / `icon_subtitle` / `icon_rotate` / `icon_more_square` / `icon_media_*`）。
  开/关只靠 `setPlayerToggleIcon()` 的主题色/白 0.5 区分；新图标不得再放 `mipmap-nodpi` 128px PNG。
- **互动激活态图标（点赞/投币/收藏/评论点赞）不再写死 `bili_pink`**：vector fill 为白，
  统一由 `ToolsUtil.setVectorIcon()` 在运行时按 `ThemeManager.getPrimary()` 着色；切回未激活态清除 filter。
- **视频卡封面信息层**：`cell_video_list` 右下角 10sp 时长（阴影字，0 秒隐藏），封面底边 2dp 观看进度线
  （仅 `progress>0 && duration>0`，功能绿 `progress_green`，不占卡片高度）。
- **音频页锁屏模式（R6）**：纯黑覆盖层 + 38sp `TextClock` + 电量 + 单行歌名 + 上滑 72dp 解锁；
  双击覆盖层暂停/播放；`FLAG_KEEP_SCREEN_ON` 只在锁屏期间持有，onStop/解锁立即释放；
  时钟每 60 秒在 3dp 内漂移防烧屏。不得把它做成系统锁屏或常驻通知。
- **老设备按压反馈**：API<26 没有可用的 `stateListAnimator`，卡片/列表项由 `PressFeedback`
  以 0.97 scale 触摸反馈补齐；关闭界面动画时直接落终态。关键操作（长按菜单/锁屏/双击 seek）加轻触感。
- **长列表滚动指示**：`RotaryRecyclerView` 在可滚动时右侧画 2dp、40% textwhite 短条，1.4 秒淡出；
  位置取 `getWidth()-getPaddingRight()`，圆屏安全区由父布局 padding 负责。
- **加载态统一**：`view_loading` / `cell_loading` 用 2233 插画 + 13sp「加载中…」；
  消息会话与音频队列为空时用 `Widget.BiliClient.EmptyTip`。不引入 shimmer/骨架屏库。
