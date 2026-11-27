# 设计系统契约（Agent B → 圆屏适配窗口）

> 本文件是**视觉体系窗口对外暴露的接口说明**。另一个窗口可以读取、按此对接，但**不得直接修改**
> `ui/theme/**` 的接口实现。若发现接口不满足屏幕形态需求，请写进你们的状态文档并提出调整建议。

## 1. ThemeManager：唯一主题数据源

包路径：`com.RobinNotBad.BiliClient.ui.theme.ThemeManager`
（**已存在**，本次在原类上扩展，没有新建第二个主题管理器。）

### 1.1 颜色读取

| 接口 | 语义 | 默认主题值 | 随主题变化 |
|---|---|---|---|
| `getPrimary()` | 强调色 | `#FE679A` | 是 |
| `getPrimarySoft()` | 高亮卡片底 | `#1AE75688` | 是 |
| `getPrimaryBorder()` | 高亮描边 | `#FE679A` | 是 |
| `getAmbient()` | 氛围光晕本色 | `#FE679A` | 是 |
| `getPrimaryContainer()` | = primarySoft（MD3 语义名） | 同上 | 是 |
| `getOnPrimary()` | 强调实底上的文字 | `#EBE0E2` | 是（自定义主题按对比度自适应） |
| `getSecondary()` | 低彩度伴色 | `#F0B7C5` | 是 |
| `getSecondaryContainer()` | 半透明次级容器 | `#24E75688` | 是 |
| `getOnSecondaryContainer()` | 次级容器文字 | `#EBE0E2` | 否 |
| `getSurface()` | 页面黑底 | `#000000` | 否 |
| `getSurfaceContainer()` | 玻璃卡片底 | `#4D262626` | **否** |
| `getSurfaceContainerHigh()` | 浮层/嵌套底 | `#66262626` | **否** |
| `getOnSurface()` | 主要文字 | `#EBE0E2` | 否 |
| `getOnSurfaceVariant()` | 次要文字 | `#999999` | 否 |
| `getOutline()` | 焦点/选中描边 | `#4A4A4A` | 是 |
| `getOutlineVariant()` | 卡片发丝描边 | `#363636` | **否** |
| `getError()` / `getSuccess()` / `getWarning()` | 状态色 | `#FF5722` / `#7BC86C` / `#FFB74D` | 否 |
| `getScheme()` | 完整 `ReColorScheme` 对象 | `ReColorScheme.DEFAULT` | — |

### 1.2 状态读取

| 接口 | 含义 |
|---|---|
| `getSeed()` | 用户手选的种子（设置页展示用） |
| `getEffectiveSeed()` | 实际生效的种子（手选优先，否则壁纸主色） |
| `isSeedFromBackground()` | 当前配色是否来自应用内壁纸 |
| `isDynamicFromWallpaper()` | 同义（新增别名，语义更直白） |
| `isDefault()` | 是否走默认配色（含「新版美学」关闭） |

### 1.3 调色板

`getPrimaryPalette()` / `getSecondaryPalette()` / `getNeutralPalette()` /
`getNeutralVariantPalette()` → `TonalPalette`

```java
int tone60 = ThemeManager.getPrimaryPalette().tone(60);        // 不透明色
int soft   = ThemeManager.getPrimaryPalette().toneAlpha(80, 0x24); // 带 alpha
```

`TonalPalette` 是 HCT 色阶，内部对 0…100 逐档缓存，创建后不可变、可跨线程读。
**不要**在布局/绘制里新建调色板（会重复算 HCT），从 `ThemeManager` 取现成对象。

## 2. Design Token

| Token | 位置 | 说明 |
|---|---|---|
| 圆角 | `@dimen/card_round_new` 10dp / `radius_chip` 14dp / `badge_round` 3dp | 只有三档 |
| 描边 | `@dimen/card_stroke_new` 0.5dp | 发丝 |
| Chip/段控件尺寸 | `@dimen/chip_height` 28dp / `chip_padding_horizontal` 10dp / `segment_height` 32dp | 与 `DesignTokens.java` 同值 |
| 动效时长 | `DesignTokens.DURATION_STATE_MS` 120 / `SELECT` 160 / `ENTER` 200 / `EXIT` 140 | 经 `duration()` 读取才会跟随「关闭界面过渡动画」 |
| 状态层 alpha | `DesignTokens.STATE_*_ALPHA` | 12% / 8% / 禁用 38% |
| 间距 | `DesignTokens.SPACE_*` + 既有 `@dimen/` | 沿用 2/4/6/8/10/12 序列 |

## 3. 主题变更通知

```java
public interface ThemeManager.OnThemeChangedListener {
    void onThemeChanged();   // 只重绘，不做布局变更
}
ThemeManager.addListener(listener);      // 建议在 onAttachedToWindow
ThemeManager.removeListener(listener);   // 必须在 onDetachedFromWindow 移除
```

- 监听表是 `WeakReference`，View 销毁后自动失效；实现方仍应显式移除。
- `onThemeChanged()` **可能在页面可见时同步触发**（设置页改色），实现里不得 `requestLayout()`、
  不得改变滚动位置、不得重放交互动画（直接落终态）。
- 触发点：`setSeed()` / `resetToDefault()` / `refreshSeed()`（背景图主色变化）。

### 3.1 与 BaseActivity 的现状（只读说明，本窗口不修改）

- `BaseActivity.setContentView(...)` 在 inflate 后调用 `ThemeApplier.apply(content)` + `UiAlpha.apply(content)`。
- `BaseActivity.setRound()` 在每次 `onStart` 复核顶栏与内缩。
- **没有** Activity 级别的主题变更回调；当前语义是「改色后重新进入页面生效」。
  若圆屏窗口需要"主题变化立即刷新整页"，建议在 `BaseActivity` 加一个
  `protected void onThemeChanged()` 并转发给内容 View，**由圆屏窗口实现**，本窗口只依赖该回调存在。

## 4. 玻璃材质映射（不得改动）

| Re 资源 | MD3 角色 | 使用方 |
|---|---|---|
| `@color/card_bg_new` | `surfaceContainer` | `CardStyle`、`BiliCardView`、`ReChip`、`ReSegmentedButton` |
| `@color/card_bg_nested` | `surfaceContainerHigh` | 嵌套卡片、浮层 |
| `@color/card_border_new` | `outlineVariant` | 所有卡片描边 |
| `@color/card_bg_highlight` | `primaryContainer` | 高亮卡片 |
| `@color/textwhite` / `text_gray` | `onSurface` / `onSurfaceVariant` | 文字 |
| `@color/dialog_bg` | 弹窗专用（不透明） | `AdaptiveDialog`、BottomSheet |

**约束**：以上结构色在任何主题、任何屏幕形态下都不变。新增组件只能引用 token，
不得自造透明度/圆角/描边档位。

## 5. 通用组件接口

### 5.1 `ReChip`（`ui/widget/ReChip.java`）

```java
chip.setChecked(true);                    // 带 160ms 过渡
chip.setChecked(true, false);             // 直接落终态（列表复用/初始绑定）
chip.setToggleOnClick(false);             // 关掉点击自动切换
chip.setOnCheckedChangeListener((c, checked) -> {});
```

- 已在 `attach` 时注册主题监听、`detach` 时移除。
- 触摸目标自动补到 48dp（设置父容器 TouchDelegate；父容器已有代理时不覆盖——见下）。

### 5.2 `ReSegmentedButton`（`ui/widget/ReSegmentedButton.java`）

```java
group.setItems(new String[]{"综合", "最新", "最热"}, 0);
group.setCheckedIndex(2);
group.setOnSegmentChangedListener((g, index, label) -> {});
group.setSegmentTextSizeSp(11f);   // 手表小屏
group.setMaxWidthDp(220f);         // 需要限宽时
```

- 子项在 Java 里生成（`TextView` + state layer），容器背景随主题重建。
- 不要在 XML 里给它加子 View：`setItems()` 会清空。

### 5.3 状态层

```java
StateLayerDrawable bg = StateLayer.pill(fill, stroke, strokePx, radiusPx, layerColor);
view.setBackground(bg);
StateLayer.setFill(bg, newFill);      // 选中态改色
bg.setLayerColor(newLayerColor);
```

- 自带 pressed/focused/hovered/selected/checked → 12%/12%/8%/12%/12% overlay。
- 禁用态把内容压到 38%，不改结构色。

## 6. 圆屏对接要求（给圆屏窗口）

本窗口承诺：

1. 不读 `Configuration.isScreenRound()`、不碰 `RoundGeometry`、不碰 `BaseActivity` 内缩计算。
2. 新组件（chip / segmented）不设固定像素宽度，宽度由父布局决定；水平内容用
   `HorizontalScrollView` 承载，窄宽下可滑动。
3. 新组件触摸目标 ≥ 48dp，视觉高度不变。

需要圆屏窗口确认/提供：

| 事项 | 当前状态 | 说明 |
|---|---|---|
| 屏幕形态统一读取接口（`ScreenProfile`） | **已于 2026-11-27 20:36 落盘** | 本窗口已按 `round-ui-contract.md` v1 读取接口定义，**不重复实现检测**；现有新组件不依赖它（宽度由父布局决定） |
| 主题变化通知 Activity | 仍未提供 | 本窗口组件自带 `OnThemeChangedListener`，不强依赖；若 Agent A 在 `BaseActivity` 加钩子，请只转发、不改布局 |
| 圆屏专属布局是否引用新组件 | 尚未 | 引用时不改组件内部实现，只在外层控制宽度/可见性 |

若 `ScreenProfile` 落地后需要视觉层配合（例如"强制 ROUND 时 chip 内边距收窄"），
请写进 `agent-a-status.md` 的需求清单，本窗口按需求在组件内加开关，**不复制屏幕检测逻辑**。

### 6.1 对 Agent A 请求清单（`round-ui-contract.md` §8）的回应

| # | 请求 | 本窗口处理 |
|---|---|---|
| 1 | 提供 Surface / SurfaceVariant / OutlineVariant 的 `static int` 读取方法 | **已提供**：`getSurface()`、`getSurfaceContainer()`、`getSurfaceContainerHigh()`、`getSurfaceVariant()`、`getOutline()`、`getOutlineVariant()`、`getError()`、`getSuccess()`、`getWarning()`、`getOnSurface()`、`getOnSurfaceVariant()`，全部 `static int` |
| 2 | 保留原有方法签名 | **全部保留**：`getPrimary/getPrimarySoft/getPrimaryBorder/getAmbient/isDefault/addListener/removeListener` 签名与语义未变（`getScheme()` 为新增） |
| 3 | 组件内不要加圆屏分支 | **已遵守**：`ReChip` / `ReSegmentedButton` 内无任何屏幕形态判断、无 `player_ui_round` 读取；宽度由父布局决定，横向内容用 `HorizontalScrollView` 承载 |
| 4 | 不改 `activity_setting_ui.xml` 的 `switch_round` 行 | **未改**：本窗口只改了 `activity_setting_ui_preview.xml`（设计系统画廊） |

### 6.2 构建协作

- 2026-11-27：`Widget.BiliClient.SegmentedButton` 缺 `parent=""` 导致 AAPT 链接失败（Agent A 构建时发现）。
  **已修复**（显式 `parent=""`），并已用 `:app:compileDebugJavaWithJavac` 验证资源链接通过。
- 本窗口只在修复后跑过一次 `compileDebugJavaWithJavac` 与一次定向单元测试；
  整包 `assembleDebug` 与模拟器/真机验收仍由 Agent A 统一执行。

## 7. 兼容性

- `minSdk 19`：未新增任何 API 24+ 依赖；`PathInterpolatorCompat` 来自 androidx.core。
- `material:1.9.0`：未升级、未使用 `Scheme/DynamicScheme`（引 `java.util.function`，API 24+）。
- 未改 `applicationId` / 版本号 / 签名 / 构建配置。
