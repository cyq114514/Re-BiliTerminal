# Agent B 视觉体系审计（Re Glass × Material 3 Expressive）

> 本文件由**视觉体系窗口（Agent B）**维护，只读审计结论 + 现状记录，不代表另一个窗口（圆屏适配）的结论。
> 审计时间：2026-11-27（工作日）。审计期间**未修改任何业务代码**。

## 0. 工作区状态快照

| 项目 | 结果 |
|---|---|
| `git status --porcelain` | 空（工作区干净，无未提交修改） |
| 当前分支 | `main` |
| 最近提交 | `bcc2cc2 feat(player): 新增旧版播放器样式一键切换开关（回退到 1.3.9 观感） (#5)` |
| `docs/parallel-ui-refactor/` | 审计前**不存在**，本次由 Agent B 创建 |
| 另一窗口痕迹 | 未发现 `ScreenProfile.java`；圆屏相关实现仍集中在 `BaseActivity` / `RoundGeometry` |

**结论**：审计时另一窗口尚未落盘任何文件。后续每次改文件前仍需重新 `git status` + 读文件，
不能把本条当成"对方永远不会动"的保证。

## 1. 主题与配色现状

### 1.1 ThemeManager（`ui/theme/ThemeManager.java`，326 行）

- 只暴露 **4 个强调色角色**：`getPrimary()` / `getPrimarySoft()` / `getPrimaryBorder()` / `getAmbient()`。
- 默认种子 `DEFAULT_SEED = 0xFFFE679A`，走硬编码常量快路径（`DEFAULT_PRIMARY/_SOFT/_BORDER/_AMBIENT`），
  保证默认主题逐像素与原版一致（`ThemeManager.java:45-55`）。
- 自定义种子用 `Hct` 派生（`derive()`，`ThemeManager.java:234-256`）：
  `tone < 50` 提到 `55`，`primarySoft = primary @ 0x1A`，`ambient` 比 primary 亮 2 度、彩度 ×0.95。
- **没有** secondary / neutral / surface / outline / error / success / warning 等语义角色。
- **没有** tonal palette（只用 `Hct.from` 单点解算，没生成 0…100 色阶）。
- 监听机制：`OnThemeChangedListener` + `WeakReference` 列表（`ThemeManager.java:76-85, 286-325`）。
- 线程模型：主线程读写，`refreshSeed()` 同步通知。

### 1.2 主题应用方式

- `ThemeApplier.apply(View)`：**按精确值白名单替换**（只认 `#FE679A` 及其两个派生资源），
  默认主题下首行返回（`ThemeApplier.java:61-66`）。
- `UiAlpha`：全局卡片/胶囊透明度（`SharedPreferencesUtil.UI_PANEL_ALPHA`），默认 0 时零遍历。
- `BiliCardView`：选中态描边/底色跟 `ThemeManager`，并实现 `OnThemeChangedListener`。
- `AmbientBackground`：径向光晕取 `ThemeManager.getAmbient()`，主题变化只重建缓存图。

### 1.3 设计 Token 现状（`res/values/`）

| Token | 现值 | 备注 |
|---|---|---|
| `card_round_new` | 10dp | 卡片/输入框/按钮唯一圆角 |
| `radius_chip` | 14dp | 胶囊 chip |
| `badge_round` | 3dp | 角标 |
| `card_stroke_new` | 0.5dp | 发丝描边 |
| `card_bg_new` | `#4D262626` | 玻璃卡片底（30% 灰） |
| `card_bg_nested` | `#66262626` | 嵌套/浮层底 |
| `card_border_new` | `#363636` | 描边 |
| `dialog_bg` | `#F21C1C1C` | 弹窗底（不透明，保证长文本可读） |
| `player_chrome_bg` | `#B31C1C1C` | 视频画面上控制层 |
| 文字 | `textwhite #EBE0E2` / `text_gray #999999` / `text_dim #666666` | alpha 三档 0.9/0.7/0.5 |

- 间距：`activity_padding_horizontal 6dp`、`list_margin_vertical 4dp`、`grid_spacing 6dp`、
  `topbar_padding_horizontal 12dp`。
- **没有**动效时长/插值的 token（`BiliCardView.ANIM_DURATION=200`、`AmbientBackground` 1000ms 各自写死）。

## 2. 壁纸与动态取色现状（已存在，可复用）

链路：**选图 → 私有目录 + 主色落盘 → ThemeManager 解析有效种子**。

- `BackgroundManager`（`util/BackgroundManager.java`）
  - 选图后复制压缩到 `filesDir/custom_background.jpg`（最长边 1600px、JPEG 88、RGB_565）。
  - 导入时顺手 `ImageSeeder.extractSeed(bitmap)`，写 `KEY_SEED` / `KEY_SEED_DONE` / `KEY_SEED_VERSION`。
  - `SEED_VERSION = 3`，版本不符时 `getSeed()` 返回 0（先回退默认配色，解码时重算）。
  - 进程内 `cached` Bitmap，`resetCache()` 在换图/清图时失效。
  - `install()` 把底图挂到 DecorView 第 0 层，`isFullscreenPage` 排除 NoSwipe 页面。
  - 暗度 `KEY_DIM` 用 `PorterDuffColorFilter` 叠黑实现。
- `ImageSeeder`（`ui/theme/ImageSeeder.java`）
  - 主路径：**色相直方图（36 段 + 环形平滑）→ 赢家桶 ±1 内 HCT 圆平均色相 + 彩度下限 26/上限 60 + 明度 p75**。
  - 兜底：`QuantizerCelebi + Score`（过滤 `Score` 内置默认蓝）。
  - 灰阶图（有彩像素 < 20%）返回 0 → 回退默认粉。
  - 采样边长 112px，先缩放再统计。
  - 已用 javap 校验 `Hct/QuantizerCelebi/Score` 不引用 `java.util.function`（minSdk 19 可用）。
- `ThemeManager.resolveEffectiveSeed()`：**手选优先；无手选且背景图启用时用图主色**。
  这正好符合任务书的「手动 > 壁纸动态 > 默认」优先级，**无需新建第二套主题管理器**。

### 2.1 缺口

| 缺口 | 影响 |
|---|---|
| 没有显式「动态取色」开关文案/入口 | 用户只能通过「启用背景图」间接开启，语义不清晰（本次以文档 + 设置页文案补足，不新增开关避免行为变更） |
| 没有壁纸亮度记录 | 无法评估「玻璃卡片 + 亮壁纸」合成后的文字对比度 |
| 只派生 primary | 无 secondary/surface/outline 等语义角色 |
| 没有 tonal palette | 新组件（chip/segment）拿不到同色系色阶 |

## 3. 组件现状

| 组件 | 现状 | 缺口 |
|---|---|---|
| Card | `CardStyle` + `BiliCardView` + `background_card_gradient_border` | 无统一 state layer（现靠 `press_scale` animator，API 23+） |
| Button | `ButtonStyle`（MaterialComponents.Button，卡片同语言） | 无统一 pressed/focused/disabled 语义 |
| Chip | `sel_filter_chip.xml`（selector：选中 `bili_pink` 实底 / 未选中卡片灰） | **选中态写死 `@color/bili_pink`**，自定义主题下不变色（`DESIGN.md` 已记录该坑）；无 Java 控件 |
| Segmented Button | **不存在** | 互斥选项目前靠零散 TextView/RadioButton 拼 |
| Dialog | `AdaptiveDialog` + `dialog_adaptive.xml`（`dialog_bg` + 10dp + 0.5dp + 8dp elevation） | 无出现/退出动效；按钮 `textColor` 写死 `bili_pink`（靠 ThemeApplier 替换） |
| BottomSheet | `Theme.BiliClient.BottomSheet`（顶部 16dp 圆角 + `dialog_bg`） | 圆角 16dp 不在三档 token 内；无动效 token |
| 弹窗按钮 | `button_dialog_text.xml`（TextButton，48dp 高） | 无 state layer 统一 |

`Material Components` 版本：`com.google.android.material:material:1.9.0`（`app/build.gradle:163`）。
该版本**有** `com.google.android.material.color.utilities`（`Hct/QuantizerCelebi/Score`），
但**没有** MD3 Expressive 组件（1.12+ 才有），且项目主题是 `Theme.MaterialComponents.*` 而非 `Theme.Material3.*`。

**结论**：不升级依赖、不切 MD3 主题；用自定义 Java/XML 控件实现 Chip / Segmented Button，
语义色彩由 `ThemeManager` 提供。这是本任务书 §11「优先使用现有兼容组件或自定义 Java/XML 控件」的直接落地。

## 4. 圆屏体系现状（只读，不得修改）

- `RoundGeometry`：内接圆几何计算（`radius` / `maxHeightForWidth` / `verticalInsetForWidth` / `maxCornerDepth`）。
- `BaseActivity`：`roundPref = player_ui_round` && `isScreenRound()`；`padH = 12% + 3dp`，
  底部按内接圆反算；顶栏动作落在圆外时收进「⋮」。
- **`ScreenProfile.java` 尚不存在**（另一窗口未落盘）。
- `AdaptiveDialog` 内**自带**一套圆屏几何（`applySize()` 里 0.76 宽比 + 内接圆反算），
  与本窗口的弹窗视觉改动可能重叠 → 本次对 `AdaptiveDialog` **只做增量式动效挂载**，不改其尺寸算法。

## 5. 本窗口的改动边界（自我约束）

允许改：

- `DESIGN.md`、`docs/parallel-ui-refactor/agent-b-*.md`、`design-system-contract.md`
- `ui/theme/**`（ThemeManager、ThemeApplier、UiAlpha、新增 token/scheme/state layer/motion）
- `ui/widget/ReChip.java`、`ui/widget/ReSegmentedButton.java`（新增）
- `res/values/colors.xml`、`dimens.xml`、`styles.xml`、`themes.xml`（**只增不改语义**）
- 新增 `res/drawable/*`（chip/segment 专用）
- `activity/settings/UIPreviewActivity` + 其布局（设计系统画廊，本窗口自有）
- `AdaptiveDialog`：仅追加一行动效挂载（不改尺寸/圆屏算法）

明确不改：

- `BaseActivity`、`RoundGeometry`、任何圆屏专属布局与安全区计算
- `ScreenProfile`（对方尚未创建，本窗口不代建）
- 业务页面 XML（除非完成文件交接；本次只做组件画廊）

## 6. 待验证项（NOT RUN）

| 项 | 状态 | 复测方法 |
|---|---|---|
| 本机 Gradle 编译 | 见状态文档 | `./gradlew :app:assembleDebug`（需与另一窗口错峰） |
| JVM 单元测试 | NOT RUN | `./gradlew :app:testDebugUnitTest` |
| 真机/模拟器视觉验收 | NOT RUN | 装 Debug 包，进「界面预览」与「主题配色」页 |
| 圆屏实际观感 | NOT RUN | ONEPLUS PJZ110 或 384 圆屏模拟器，开「圆屏适配」 |

## 7. 审计之后工作区的变化（2026-11-27 20:15→20:45）

审计时（20:1x）工作区干净、无 `ScreenProfile`。**审计完成后另一窗口开始落盘**，本次会话结束时
`git status` 新增了以下与本窗口无关的改动（仅记录，未触碰）：

- 新增 `util/ScreenProfile.java`、`ui/widget/recycler/RoundRecyclerInset.java`、
  `androidTest/.../RoundLayoutDeviceTest.java`、`test/.../RoundGeometryTest.java`、`ScreenProfileTest.java`
- 修改 `BaseActivity`、`RoundGeometry`、`PlayerActivity`、`AudioPlayerActivity`、`ImageViewerActivity`、
  `ShortVideo*`、`ReplyAdapter`、`PlaybackService`、`RotaryRecyclerView`、`SettingUIActivity`、
  `ShareToMsgDialog`、`ids.xml`、`strings.xml`、`scripts/ui/run-on-device.sh`、`site/console.html`
- 新增 `docs/parallel-ui-refactor/agent-a-round-audit.md`、`round-ui-contract.md`

**冲突排查结论**：

- 双方只在 `AdaptiveDialog.java` 各改一处（A：`ScreenProfile.isRoundUi` ×2；B：`DialogStyle.apply` ×1），
  同一文件内互不重叠，已用 `git diff` 逐行确认。
- 本窗口负责的 `ThemeManager` / `ImageSeeder` / `UiAlpha` / `BackgroundManager` /
  `styles.xml` / `themes.xml` / `dimens.xml` 的 diff **只包含本窗口的改动**（按行数与内容逐条核对）。
- `UIPreviewActivity.java` 的改动全部来自本窗口（原文件仅 20 行，diff 显示为整体重写）。
- A 报告的 AAPT 失败（`Widget.BiliClient.SegmentedButton` 缺 parent）确系本窗口引入，**已修复**。

**教训（写进流程）**：在共享工作区里，`git status` 只能看到"有人改过"，看不出"谁改的"。
本窗口后续每次写入文件前都会重新读取目标文件最新内容，并在状态文档里登记本次写入的文件名。
