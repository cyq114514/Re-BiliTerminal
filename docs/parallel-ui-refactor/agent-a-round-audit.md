# Agent A 审计报告：圆屏适配体系现状（2026-11-27）

> 本文件由「圆屏适配体系重构」窗口（Agent A）维护。
> 只读审计结论，不含实施内容；实施见 `agent-a-status.md`，接口见 `round-ui-contract.md`。
> 所有结论均附 `文件:行号` 依据，未验证项单独标注。

## 0. 共享工作区状态（审计时点）

| 项 | 结果 | 依据 |
|---|---|---|
| 当前分支 | `main` | `git branch --show-current` |
| 未提交修改 | **无**（`git status --porcelain` 输出为空） | `git status --porcelain=v1` |
| 另一窗口（Re Glass × MD3）产出 | **尚未落盘**：`docs/parallel-ui-refactor/` 目录不存在，工作区无其新增文件 | `ls docs/`、`ls docs/parallel-ui-refactor` |
| 最近提交 | `bcc2cc2 feat(player): 新增旧版播放器样式一键切换开关` | `git log --oneline -15` |

结论：**本次审计没有与另一窗口的改动交错**。后续每次改文件前仍需重新读文件 + `git diff` 复核（协议 §2）。

## 1. 现有圆屏体系全景

当前「圆屏适配」= 一个布尔开关 + 三处零散补偿，没有统一的屏幕形态抽象。

### 1.1 开关与读取点

- 存储键：`player_ui_round`（布尔，默认 `false`）。键名带 `player_` 前缀是历史遗留，实际已作用于全站。
- 全项目 13 处直接读取，**没有任何一处做 API 版本保护**：

| 读取点 | 用途 |
|---|---|
| `activity/base/BaseActivity.java:151` | `roundUi` 判定（`roundPref && isScreenRound()`） |
| `activity/base/BaseActivity.java:706` | 顶栏重排分支 |
| `activity/player/PlayerActivity.java:2247` | 视频区域按内接圆缩放 |
| `activity/player/PlayerActivity.java:4665` | `screen_round` 字段 |
| `activity/ImageViewerActivity.java:94` | 下载按钮/页码内缩 8%/6% |
| `activity/video/shortvideo/ShortVideoFeedFragment.java:235` | 返回键内缩 |
| `activity/video/shortvideo/ShortVideoPagerAdapter.java:96` | 操作栏/底部信息内缩 |
| `activity/message/ShareToMsgDialog.java:153` | 弹窗内缩 |
| `util/AdaptiveDialog.java:288` | 按钮字号/内边距缩小 |
| `util/AdaptiveDialog.java:342` | 窗口尺寸按内接圆反算 |
| `activity/settings/SettingUIActivity.java:128/133/138/222` | 设置页开关读写 |
| `activity/settings/setup/SetupUIActivity.java:35/40/45/68` | 首次引导开关读写 |

### 1.2 主要内容区通道

`BaseActivity.onCreate()` 里一次性算好并把边距加到 `android.R.id.content`：

```136:189:app/src/main/java/com/RobinNotBad/BiliClient/activity/base/BaseActivity.java
        int paddingH_percent = SharedPreferencesUtil.getInt("paddingH_percent", 0);
        ...
        boolean roundPref = SharedPreferencesUtil.getBoolean("player_ui_round", false);
        roundUi = roundPref && getResources().getConfiguration().isScreenRound();
        if (paddingH_percent != 0 || paddingV_percent != 0) {
            ...
        } else if (roundPref && roundContentInset()) {
            int paddingH;
            int paddingB;
            if (roundUi) {
                paddingH = Math.max(1, Math.round(scrW * 0.12f) + ToolsUtil.dp2px(3));
                paddingB = Math.max(1, RoundGeometry.verticalInsetForWidth(scrW, scrH, scrW - paddingH * 2)
                        + ToolsUtil.dp2px(3));
                ...
            } else {
                //方屏/手机开了「圆屏适配」：保持旧观感，避免这次改动影响非圆设备
                paddingH = (int) (scrW * 0.08);
                paddingB = (int) (scrH * 0.06);
            }
```

第二遍（`setContentView` 后补顶边距）在 `applyRoundContentPadding()`：

```456:461:app/src/main/java/com/RobinNotBad/BiliClient/activity/base/BaseActivity.java
    private void applyRoundContentPadding() {
        if (customPaddingApplied || !roundUi || !roundContentInset()) return;
        View top = findViewById(R.id.top);
        boolean hasTopBar = top != null && top.getVisibility() == View.VISIBLE;
        applyContentPadding(roundInsetH, hasTopBar ? 0 : roundInsetT, roundInsetH, roundInsetB);
    }
```

### 1.3 顶栏重排

`BaseActivity.setRound()` 里，圆屏时把时钟/标题改为居中，并把落到圆弧外的动作按钮收进底部「⋮」：

- 标题左右 `paddingH = (int) (window_width * 0.18)`（`BaseActivity.java:714`）——**固定百分比**，且这个 padding 随后立刻被 `pagename.setPadding(0, 0, dp2px(5), 0)` 覆盖（`BaseActivity.java:733`），实际是死代码。
- 顶栏动作收纳用四角出圆判定 `RoundGeometry.maxCornerDepth(...) > tolerance`（`BaseActivity.java:878`），逻辑正确。
- 「⋮」按钮固定在 DecorView 底部居中（`BaseActivity.java:796-800`），与内容区 padding 无关。

### 1.4 RecyclerView 现状

- 31 个布局含 RecyclerView；主力容器是自绘 `ui/widget/RotaryRecyclerView`（表冠滚动），另有 `CustomLinearManager` / `CustomGridManager` 只做 `onLayoutChildren` 异常兜底。
- **没有任何列表感知圆屏几何**：既没有按圆形收缩内容列，也没有首尾项安全边距，也没有滚动位置感知。目前靠 §1.2 的内容区 padding「间接」保护。
- 已核对：在 384×384、内容宽 280px 的情况下，首卡顶边（顶栏下 ≈68px）四角距离圆心 187px < 半径 192px，**当前首页/列表页首卡确实没有出圆**。所以「列表感知」不是修 bug，而是补齐非标准页面（无顶栏页、自绘 Fragment、弹窗列表）的缺口并消除百分比魔法值。

### 1.5 特殊页面豁免

`roundContentInset()`（`BaseActivity.java:443-450`）按类名豁免 `PlayerActivity` / `ShortVideoPlayerActivity` / `ImageViewerActivity`，`CalculatorActivity` 也挡掉；这三类页面各自用手写百分比内缩（§1.1 表）。

## 2. 几何算法审查（`util/RoundGeometry.java`）

| 方法 | 数学正确性 | 结论 |
|---|---|---|
| `radius(w,h)` = `min(w,h)/2` | 正确（圆屏取短边） | 保留 |
| `maxHeightForWidth(w,h,width)` = `2*sqrt(r²-(width/2)²)` | 正确：居中矩形四角落在圆内的最大高度 | 保留 |
| `verticalInsetForWidth(w,h,width)` = `r - maxHeight/2` | 正确；宽度 ≥ 直径时退化为 `r`（保守但安全） | 保留 |
| `maxCornerDepth(rect,cx,cy,r)` | 正确（四角取最大距离减半径，>0 即出圆） | 保留 |

**缺陷（本次要补的）：**

1. **没有「根据目标可视带宽反解内容列宽」的能力**，所以 `BaseActivity` 只能写死 `12%` 百分比，与「避免固定百分比内缩」的要求冲突。
2. **没有「单点/局部矩形是否安全」的轻量入口**（只有 4 角 `Rect` 版本），页面里零散内缩只能各拍百分比。
3. **没有版本安全的 `Configuration.isScreenRound()` 封装**（见 §3）。
4. 几何方法全部是 `int` px，未考虑 View 边距/描边，调用方各自补 3dp，口径不统一。

## 3. 已发现的实际缺陷（按严重度）

### P0 — `Configuration.isScreenRound()` 无 API 保护，minSdk 19 上会崩

```152:152:app/src/main/java/com/RobinNotBad/BiliClient/activity/base/BaseActivity.java
        roundUi = roundPref && getResources().getConfiguration().isScreenRound();
```

- `isScreenRound()` 是 **API 23** 新增（`android.content.res.Configuration#isScreenRound`，Added in API level 23）。
- 本项目 `minSdk 19`（`app/build.gradle:30`）；`assembleDebug` 不跑 lint，编译期不会报错，**只在运行时抛 `NoSuchMethodError`**。
- 触发条件：API 19–22 设备 + 用户打开「圆屏适配」→ `getFitDisplayContext` 之后进入任意 `BaseActivity` 页面即闪退。
- 同类隐患：`UiSmokeTest.java:75` 也直接调用（测试进程 API 30，无风险，但口径应统一）。
- **影响**：这是本次任务书明确要求修复的项，也是唯一会「把用户挡在门外」的缺陷。

### P1 — 屏幕形态判定重复且口径不一致

- `BaseActivity` 用 `pref && isScreenRound()`，`AdaptiveDialog` 只用 `pref`（`AdaptiveDialog.java:342`），`PlayerActivity` 只用 `pref`。
- 结果：手机上打开「圆屏适配」→ 弹窗按圆屏收窄（卡片 262px）但内容区按方屏 8%/6% 内缩；两者对同一设备给出不同结论。
- `BaseActivity.setRound()` 第 706 行又独立读了一次 `player_ui_round`，与第 151 行算出的 `roundUi` 是两条口径。

### P1 — 没有 AUTO / ROUND / SQUARE 三态

只有布尔开关。用户在圆形手表上默认 `false`，必须手动去设置里打开；在方屏手表上如果误开，内容区仍按 8%/6% 内缩（`BaseActivity.java:179-180`），无法显式声明「这是方屏」。

### P2 — 顶栏百分比魔法值

`window_width * 0.18`、`window_height * 0.01`（`BaseActivity.java:714/730/731`）。在 384 圆屏上 0.18×280=50px，与内容区 52px 内缩接近，纯属巧合对齐。

### P2 — 列表首尾安全边距依赖内容区 padding 的「副作用」

`SwipeRefreshLayout` + `RecyclerView` 都 `match_parent` 撑满内容区，底部安全完全由 content 的 `paddingBottom` 提供，没有 `clipToPadding=false` 的统一约定；`menu_grid` 自带 `paddingHorizontal=6dp` 叠加在内容 padding 之上（`activity_menu.xml:47`）。

## 4. 测试与 CI 现状

- **JVM 单测：0 个覆盖 `RoundGeometry`**（`app/src/test/` 29 个测试类，无几何/屏幕形态相关）。
- **UI 冒烟**：`app/src/androidTest/.../UiSmokeTest.java` 有 `collectRoundBad(...)`，用内联的四角判定扫描控件出圆，理由是「test APK 引用 `RoundGeometry` 会 ClassNotFoundException」（`UiSmokeTest.java:411-412`）。这是**测试侧的重复实现**，几何一改两边就会漂移。
- **CI 矩阵**（`.github/workflows/ci.yml:174-229` + `scripts/ui/prepare-matrix.py`）：

| 设备 | API | profile | round |
|---|---|---|---|
| 圆屏手表 | 30 | `wearos_small_round` | 1 |
| 方屏手表 | 30 | `wearos_square` | 0 |
| 小屏手机 | 30 | `Nexus One` | 0 |
| 标准手机 | 30 | `pixel_2` | 0 |

- 圆屏参数由 host 脚本写 SP 注入：`scripts/ui/run-on-device.sh:84-93`（`player_ui_round`）。
- 仪器化只跑一个类：`scripts/ui/run-on-device.sh:143` `-e class com.RobinNotBad.BiliClient.ui.UiSmokeTest`。
- **API 19 兼容性没有任何覆盖**：矩阵最低 API 30，API 23 门槛的崩溃不会被 CI 拦下。

## 5. 与另一窗口的边界（当前值）

- `ThemeManager` 目前**只接管强调色**（`getPrimary/getPrimarySoft/getPrimaryBorder/getAmbient` + 监听器），**没有 Surface / OutlineVariant 语义 Token**，也没有 `SemanticColors` 一类类。
- `docs/parallel-ui-refactor/` 不存在，另一窗口尚未写入任何文件。
- 因此：**ScreenProfile 不得依赖尚不存在的语义色接口**；圆屏代码继续只调 `ThemeManager.getPrimary()` 等已有公开方法，不新增颜色常量。

## 6. 待验证项（我没有验证过的）

| 项 | 影响 | 复测方法 |
|---|---|---|
| 真机圆屏观感（OnePlus PJZ110 非圆屏，无圆形手表在手） | 只能靠 CI `round-watch` AVD 截图 | 云端 `ui-smoke（圆屏手表）` 的 `screenshots/` 逐页看 |
| API 19–22 运行时行为 | 本机无该 AVD | 建 API 21 AVD 打开「圆屏适配」进首页，确认不崩 |
| 「强制圆屏」在手机上的观感 | 新能力，未曾存在 | 手机开 `强制圆屏` 走一遍首页/列表/设置 |
| 字体放大（`fontScale` > 1.3）叠加圆屏 | 未测 | 系统字体调到最大 + 圆屏 AVD 跑列表页 |

## 7. 实施方向（对应任务书 Phase 1–7）

1. 新增 `util/ScreenProfile`：唯一屏幕形态入口，三态 `AUTO/ROUND/SQUARE`，API 19 安全，纯函数可测。
2. 扩充 `RoundGeometry`：保留现有四个方法（已验证），新增「目标可视带宽 → 内容列宽」反解与单点安全判定。
3. `BaseActivity` 去掉重复判定与百分比魔法值，全部改由 `ScreenProfile` 供数。
4. 新增 `ui/widget/recycler/RoundRecyclerInset`，由 `RotaryRecyclerView` 自挂，幂等、只在需要时收缩。
5. 设置页复用现有 `switch_round` + `switch_round_desc`（不改 XML），补三态选择。
6. 补 JVM 几何/策略测试 + 一个独立的 `RoundLayoutDeviceTest`（不改 `UiSmokeTest`，避免与另一窗口的视觉测试冲突），并挂进 `run-on-device.sh`。

## 8. 审计后补充（同日，实施期间发现）

### 8.1 工作区在实施过程中被其他窗口写入

审计时工作区是干净的；实施中期 `git status` 出现另外两批改动，说明**至少有两个其他窗口在并发工作**：

| 批次 | 代表文件 | 与本窗口的关系 |
|---|---|---|
| Re Glass × MD3 视觉体系 | `ui/theme/ThemeManager.java`、`DesignTokens.java`、`ReChip.java`、`res/values/styles.xml`、`docs/parallel-ui-refactor/design-system-contract.md` | 边界清晰，未交叉；`AdaptiveDialog` 被双方各改一处，各自的改动都在 |
| 1.4.2 线上崩溃批次修复 | `adapter/ReplyAdapter.java`、`service/PlaybackService.java`、`activity/player/AudioPlayerActivity.java`、`docs/更新日志.md` | 无交叉 |

因此本文件的 §0「工作区干净」只描述审计时点，不代表当前状态。后续每次改文件前都已重新读取。

### 8.2 新发现缺陷：圆屏安全区被「界面边距」覆盖（P0 观感）

`app/src/main/java/com/RobinNotBad/BiliClient/activity/settings/SettingUIActivity.java:131-133`（改前）

```java
if (isChecked) {
    uiPaddingH.setText("5");
    uiPaddingV.setText("3");
    SharedPreferencesUtil.putBoolean("player_ui_round", true);
```

首次引导页 `SetupUIActivity.java:38-40` 同样会写入 `paddingH_percent=5` / `paddingV_percent=3`。
而 `BaseActivity` 的分支优先级是 `padding_percent != 0` **先于** 圆屏几何分支，
于是通过这些入口打开圆屏适配的用户，实际拿到的是 5%/3% 而不是几何安全区：

- 384 圆屏：`paddingH = 384*5% ≈ 19px` → 内容宽 `346px`；
- 而内接圆在首卡顶边（y≈68）处只允许约 `280px` 宽 → **卡片四角必然出圆**。

修法：圆屏上「界面边距」降级为**下限**（`max(用户值, 几何值)`），并让设置页开关不再预填 5/3。
见 `docs/变更记录-圆屏适配体系重构-20261127.md` §二 第 3 条。

### 8.3 新发现缺陷：另一个窗口的资源导致整包构建失败

`res/values/styles.xml` 新增的 `<style name="Widget.BiliClient.SegmentedButton">` 缺 parent，
隐式父样式 `Widget.BiliClient` 不存在，AAPT 链接失败。属视觉体系窗口的文件，本窗口未改动，
详见 `agent-a-status.md`「未解决问题 / P0」。
