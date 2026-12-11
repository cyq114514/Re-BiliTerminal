# 圆屏布局接口约定（Round UI Contract）

> 维护者：Agent A（圆屏适配体系重构）。
> 读者：Agent B（Re Glass × MD3 视觉体系升级）、后续任何改 UI 的窗口。
> 状态：**v1 已冻结**（2026-11-27）。Agent B 可读取、可按 §5 提修改建议，**不得直接改本文件与其中列出的实现**。

## 1. 职责边界（一句话）

| 系统 | 负责 | 不负责 |
|---|---|---|
| `ScreenProfile`（A） | **屏幕几何**：是不是圆屏、用哪种布局策略、可用列宽是多少、安全区在哪里 | 颜色、材质、描边、动效 |
| `ThemeManager` / `ThemeApplier`（B） | **视觉语义**：强调色、Surface、Outline、透明度、组件样式 | 屏幕形态、布局宽度 |

两者**零耦合**：`ScreenProfile` 不 import 任何 `ui.theme` 类，也不定义任何颜色常量。

## 2. `ScreenProfile` 对外接口

位置：`app/src/main/java/com/RobinNotBad/BiliClient/util/ScreenProfile.java`

### 2.1 模式常量与持久化键

```java
int MODE_AUTO   = 0;   // 跟随设备（默认）
int MODE_ROUND  = 1;   // 强制按圆屏布局
int MODE_SQUARE = 2;   // 强制按方屏布局

String KEY_ROUND_ENABLED = "player_ui_round";  // 兼容旧键，布尔，语义=「启用按屏幕形态布局」
String KEY_MODE          = "round_ui_mode";    // 新增，"auto" | "round" | "square"
```

- `KEY_ROUND_ENABLED` **沿用旧键名**，老用户配置无需迁移；它现在的语义是「总开关」。
- 新增 `KEY_MODE`，缺省/非法值一律回退 `auto`。

### 2.2 静态查询

```java
/** 设备是否真的是圆屏。API 19–22 用「手表 + 方形像素」近似，绝不抛异常 */
static boolean isRoundScreen(Context context)
static boolean isRoundScreen(Configuration configuration)

/** 特殊布局页（播放器/看图/短视频）口径：启用且未强制方屏 */
static boolean isRoundLayoutEnabled(Context context)

/** 当前生效的完整快照（读 config + SP，无缓存，开销为几次 sqrt） */
static Profile current(Context context)
```

### 2.3 纯函数（不依赖 Android，供单测）

```java
static int  parseMode(String raw)                 // "round"/"square"/其它→0
static String modeToString(int mode)              // 0→"auto" 1→"round" 2→"square"
static Profile of(int widthPx, int heightPx, float density,
                  boolean deviceRound, int mode, boolean enabled)
```

### 2.4 `ScreenProfile.Profile` 字段（只读）

| 字段 | 含义 |
|---|---|
| `enabled` | 总开关 |
| `mode` | `MODE_*` |
| `deviceRound` | 设备真实形态 |
| `roundUi` | **是否按圆屏几何布局** = `enabled && (mode==ROUND || (mode==AUTO && deviceRound))` |
| `specialPagesRound` | 播放器/看图/短视频是否走圆屏特殊布局 = `enabled && mode!=SQUARE` |
| `widthPx` / `heightPx` / `density` | 实际窗口像素与密度 |
| `radius` | 内接圆半径 px |
| `contentInsetH` | 内容区左右安全内缩 px（`roundUi` 为假时是 0） |
| `contentInsetV` | 内容区上下安全内缩 px（首尾项用） |
| `contentWidth` | `widthPx - 2*contentInsetH` |
| `bandHeight` | 中央可视安全带高度（内容列宽对应的内接矩形高） |
| `topBarSidePadding` | 顶栏标题左右留白 px（取代旧的 `window_width*0.18`） |
| `dp(float)` | 按快照密度换算 dp→px |

**约定**：`contentInsetH/V` 已经含了 3dp 抗锯齿余量；调用方**不要再叠加百分比**。

## 3. `RoundGeometry` 对外接口

位置：`app/src/main/java/com/RobinNotBad/BiliClient/util/RoundGeometry.java`（纯静态、纯 px、无 Android 依赖）

### 3.1 保留（已上线验证，语义与数值不变）

```java
static int   radius(int screenW, int screenH)
static int   maxHeightForWidth(int screenW, int screenH, int width)
static int   verticalInsetForWidth(int screenW, int screenH, int width)
static float maxCornerDepth(Rect rect, int centerX, int centerY, int radius)
static float maxCornerDepth(int screenW, int screenH, int width, int height)
```

### 3.2 新增

```java
/** 反解：想让内容列在圆内保持 minBandRatio×短边 的可视带宽，列宽最多能有多宽 */
static int contentWidthForBand(int screenW, int screenH, float minBandRatio)

/** 单点安全判定：点相对圆心是否在圆内 */
static boolean isInsideCircle(float x, float y, int cx, int cy, int radius)

/** 居中矩形的四角出圆深度（宽高给定，不用构造 Rect，避免在滚动回调里分配对象） */
static float cornerDepthForSize(float width, float height,
                                int cx, int cy, int radius)
```

`contentWidthForBand` 用 `minBandRatio = 0.65f`：在 384×384 上反解出 291px，配合 3dp 余量得到内容宽 280px，**与改造前 `12% + 3dp` 的实测值逐像素一致**，因此圆屏手表观感不变。

## 4. `BaseActivity` 适配入口（约定）

| 入口 | 行为 |
|---|---|
| `onCreate` | 用 `ScreenProfile.current(this)` 得到快照，存为 `screenProfile` 字段；一次算好内容内缩 |
| `setContentView(*)`（三个重载） | `applyRoundContentPadding()`：有顶栏 → 顶边距 0；无顶栏 → 补顶边距 |
| `onStart` → `setRound()` | 顶栏重排（时钟/标题居中、隐藏小房子）；全部读 `screenProfile`，不再二次读 SP |
| `roundContentInset()` | 页面级豁免口（播放器/短视频/看图/计算器），语义不变 |

**禁止**：任何新页面再出现 `SharedPreferencesUtil.getBoolean("player_ui_round", ...)` 或 `getConfiguration().isScreenRound()` 的直接调用。

## 5. 列表适配接口

位置：`app/src/main/java/com/RobinNotBad/BiliClient/ui/widget/recycler/RoundRecyclerInset.java`

```java
/** 幂等：已满足就什么都不做；由 RotaryRecyclerView 在 attach 时自挂 */
static void apply(RecyclerView recyclerView, ScreenProfile.Profile profile)
```

规则：
1. 只在 `profile.roundUi` 为真时动作。
2. **只收缩、不放大**：当前内容宽已经能落在圆内时不动（保证已上线页面零变化）。
3. 不注册任何 `OnScrollListener`，不逐帧计算几何，滚动期零分配。
4. 不改变 Item 的绘制（不加缩放、不加透明度），只调 padding。

## 6. 与 ThemeManager 的依赖边界

允许（只读公开 API）：

```java
ThemeManager.getPrimary()
ThemeManager.getPrimarySoft()
ThemeManager.getPrimaryBorder()
ThemeManager.getAmbient()
ThemeManager.isDefault()
ThemeManager.addListener(...) / removeListener(...)
ThemeApplier.apply(View) / applySwitch(...)
```

禁止：

- 在圆屏代码里新增颜色常量或直接 `Color.parseColor`。
- 新增第二套主题/Drawable 体系。
- 修改 `ThemeManager` / `ThemeApplier` / `DESIGN.md` / `colors.xml` / `themes.xml`。
- 复制 Agent B 的 Token 值到圆屏布局里。

## 7. 主题刷新时的布局兼容

- 主题改色走 `ThemeManager.setSeed()` → 通知 `OnThemeChangedListener`，**只重绘、不改布局**；圆屏内缩与主题无关，不需要重算。
- 「新版美学设计」开关切换会重启进程（`SettingUIActivity.java:101-113`），因此 `ScreenProfile` 不需要订阅它。
- 「圆屏适配」开关 / 模式切换是**即时生效**（回页面即生效），因为它只改 padding 与顶栏 layoutParams，不重启进程。

## 8. 给 Agent B 的请求清单（需要你确认/提供）

| # | 请求 | 用途 | 阻塞与否 |
|---|---|---|---|
| 1 | 若后续引入 `Surface` / `SurfaceVariant` / `OutlineVariant` 语义 Token，请提供 `static int` 形式的公开读取方法 | 圆屏专属卡片将来要跟随语义色，而不是继续用现有硬编码 `0x66000000` | 不阻塞，当前沿用既有实现 |
| 2 | 若 `ThemeManager` 改为可变快照（非 `static final` 常量），请保留上述 §6 的方法签名 | 圆屏代码已固定调用这几个方法 | 不阻塞 |
| 3 | 新增 Chip / SegmentedButton / BottomSheet 时，**不要**在组件内部加「圆屏专属宽度/圆角」分支 | 圆屏只通过 padding 与可用列宽适配；组件内部再写一套圆屏分支会与 `ScreenProfile` 口径打架 | 不阻塞，但会要求返工 |
| 4 | 若你要改 `activity_setting_ui.xml` 的 `switch_round` / `switch_round_desc` 行，请先告知 | 这一行由 Agent A 接管（三态模式选择） | **阻塞项**：谁先改谁改，另一人不得覆盖 |

## 9. 变更记录

| 日期 | 变更 |
|---|---|
| 2026-11-27 | 建立 v1，冻结 `ScreenProfile` / `RoundGeometry` / `RoundRecyclerInset` 三个对外接口 |
| 2026-12-12 | 移除底部「⋮」溢出按钮及顶栏动作收纳机制：圆屏顶栏动作留在原位，小房子仍隐藏；`round_overflow_hidden` id 一并删除 |
