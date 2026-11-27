# Agent A 状态：圆屏适配体系重构

> 维护者：圆屏适配窗口（Agent A）。最后更新 2026-11-27。
> 另一窗口（Re Glass × MD3，Agent B）的接口说明见 `design-system-contract.md`，本文件不改它。

## 阶段进度

| Phase | 内容 | 状态 |
|---|---|---|
| 1 | 代码审计与接口设计 | **完成**（`agent-a-round-audit.md`、`round-ui-contract.md`） |
| 2 | `ScreenProfile` + `RoundGeometry` | **完成** |
| 3 | `BaseActivity` 统一适配 | **完成** |
| 4 | RecyclerView 圆屏布局 | **完成**（`RoundRecyclerInset` 自挂 `RotaryRecyclerView`） |
| 5 | 主要页面迁移 | **以统一入口替代逐页改**：内容内缩 + 列表自适应 + 顶栏重排都在基类完成，页面无需逐个改 |
| 6 | 与 MD3 视觉体系整合 | **接口层完成**（见下），视觉层无耦合 |
| 7 | 圆屏专项测试 | **本地完成**；CI 待验证（见「未解决问题」） |

## 已完成

1. **`util/ScreenProfile`**（新，259 行）：三态 `AUTO/ROUND/SQUARE`；`isRoundScreen()` 做 API 23 版本保护；
   `Profile` 快照给出 `contentInsetH/V`、`contentWidth`、`bandHeight`、`topBarSidePadding`。
2. **`util/RoundGeometry`**：保留原有 4 个方法（数值一行未改），新增
   `contentWidthForBand` / `cornerDepthForSize` / `isInsideCircle`。
3. **`BaseActivity`**：形态判定收敛成一次；内容内缩改几何反解；「界面边距」在圆屏上降级为下限；
   新增 `getScreenProfile()` 供子类与自绘控件取快照。
4. **`RoundRecyclerInset`**（新）+ `RotaryRecyclerView` 自挂：列表横向列宽与首尾安全带自适应，幂等、只收缩、滚动期零回调。
5. **设置页三态切换**：复用 `switch_round_desc` 作为入口（**未改布局 XML**），新增 `round_ui_mode`。
6. **特殊页豁免改为统一口径**：播放器 / 看图 / 短视频 / 分享面板 / 弹窗全部走 `ScreenProfile`。
7. **测试**：JVM 21 例（几何 10 + 形态 11）、设备侧 3 例（`RoundLayoutDeviceTest`，已挂进 `run-on-device.sh`）。

## 关于「圆屏专属资源」（为什么不建一套 `layout-round`）

Android **没有** `-round` 资源限定符（只有一个给 Launcher 用的 `android:roundIcon`），
圆屏形态只能从 `Configuration` 读，不能靠资源目录分流。因此本次没有、也不应该新建
「圆屏专用布局 xml」：那会立刻长成第二套视觉体系，与 `DESIGN.md`「卡片语言只有一套」冲突。

实际做法：同一套布局 + 运行期按几何参数改 padding / LayoutParams。落到资源上的只有三样：

| 资源 | 用途 |
|---|---|
| `res/values/ids.xml` → `round_list_original_padding` | 保存列表原始 padding，保证重复 apply 不累加 |
| `res/values/strings.xml` → `round_mode_*` / `round_device_*` | 三态模式的名称与状态文案 |
| 无新增 dimens | 内缩值由 `ScreenProfile` 按屏宽/密度现算，写死 dimen 反而会在别的尺寸上错 |

## 修改文件清单

新增：

- `app/src/main/java/com/RobinNotBad/BiliClient/util/ScreenProfile.java`
- `app/src/main/java/com/RobinNotBad/BiliClient/ui/widget/recycler/RoundRecyclerInset.java`
- `app/src/test/java/com/RobinNotBad/BiliClient/ui/RoundGeometryTest.java`
- `app/src/test/java/com/RobinNotBad/BiliClient/ui/ScreenProfileTest.java`
- `app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/RoundLayoutDeviceTest.java`

修改（本窗口部分）：

- `util/RoundGeometry.java`（仅追加）
- `activity/base/BaseActivity.java`
- `activity/settings/SettingUIActivity.java`
- `ui/widget/RotaryRecyclerView.java`
- `util/AdaptiveDialog.java`（2 处布尔判定）
- `activity/player/PlayerActivity.java`（2 处布尔判定）
- `activity/ImageViewerActivity.java`、`activity/message/ShareToMsgDialog.java`、
  `activity/video/shortvideo/ShortVideoFeedFragment.java`、`ShortVideoPagerAdapter.java`（各 1 处）
- `res/values/ids.xml`、`res/values/strings.xml`、`scripts/ui/run-on-device.sh`、`docs/README.md`

## 新增接口（对 Agent B 公开）

`ScreenProfile` 的完整接口见 `round-ui-contract.md`。给 Agent B 直接用的三个入口：

```java
ScreenProfile.Profile p = ScreenProfile.current(context);
p.roundUi              // 几何上是否按圆处理（内容内缩/列宽）
p.specialPagesRound    // 播放器/看图/短视频是否走圆屏特殊布局（旧口径）
p.contentWidth         // 安全内容列宽 px（组件外层可用它限宽，不要在组件内部判形态）
p.deviceRound          // 设备真实形态
p.mode                 // MODE_AUTO / MODE_ROUND / MODE_SQUARE
```

`BaseActivity.getScreenProfile()` 供页面内子 View 取同一份快照。

## 当前依赖 Agent B 的接口

| 依赖 | 现状 | 是否阻塞 |
|---|---|---|
| `ThemeManager.getPrimary()` 等强调色 | 已存在，本窗口只读 | 不阻塞 |
| `getSurfaceContainer()/getOutlineVariant()` 等语义色 | **B 已提供**（`design-system-contract.md` §1.1） | 不阻塞；本窗口暂未使用，圆屏代码零硬编码颜色 |
| `DialogStyle.apply(dialog)` | 已接入 `AdaptiveDialog` | 不阻塞 |
| `BaseActivity.onThemeChanged()` 钩子 | B 建议由本窗口实现 | **暂不实现**，理由见下 |

### 关于 `BaseActivity.onThemeChanged()`

B 承诺"组件自带主题监听"，且 `onThemeChanged()` 明确要求"不得 `requestLayout()`"。
圆屏内缩只改 padding、与颜色无关，**主题变化不需要重算布局**，因此本窗口暂不加整页级钩子——
避免为了一个当前没人用的回调，在基类里引入一次全树遍历。若后续确有"改色后整页立即换肤"的需求，
再由本窗口按 B 的约定补 `protected void onThemeChanged()`。

### 关于 B 提议的「强制 ROUND 时 chip 内边距收窄」

**拒绝**。原因：组件内部再判一次屏幕形态，就会出现「组件认为窄、外层认为宽」的第二套口径，
正是本次重构要消灭的问题。圆屏适配只通过**外层宽度与 padding** 生效；组件保持形态无关。
已写入 `round-ui-contract.md` §8 第 3 条。

## 未解决问题

### 已解除的 P0（2026-11-27 晚复核）

两处阻塞都由 Agent B 自行修掉了，本窗口**一行代码都没改他们的文件**：

| 位置 | 问题 | 现状 |
|---|---|---|
| `res/values/styles.xml:148` | `<style name="Widget.BiliClient.SegmentedButton">` 缺 parent，隐式父样式不存在 → AAPT 失败 | 已补 `parent=""` |
| `activity/settings/UIPreviewActivity.java:47` | `setItems(String[], int)` 重载不存在 → javac 失败 | 已补 `setItems(String[], int)` 重载 |

共享工作区现在 `./gradlew :app:assembleDebug :app:testDebugUnitTest :app:assembleDebugAndroidTest`
一次通过，`suites= 29 tests= 259 fail= 0 skip= 0`。

### 本窗口在共用文件上的一处改动（需 Agent B 知晓）

`app/src/androidTest/.../ui/UiSmokeTest.java`，2 行：

```java
- if (!activity.getResources().getConfiguration().isScreenRound()) return;
+ if (!ScreenProfile.isRoundUi(activity)) return;
```

原因：圆屏模拟器实测发现，强制方屏模式下内容按设计铺满全屏，而 `assertRoundSafe` 仍按
「设备是圆屏」判定，把预期行为误报成 `menu：圆屏出圆（>32dp）`。改成 `ScreenProfile` 后
AUTO 模式行为不变（实测 15 条用例全过）。

## 圆屏手表模拟器实测（2026-11-27）

AVD `BiliRoundWatch`（`wearos_small_round`，`system-images;android-30;android-wear;arm64-v8a`）：

```
wm size → 384x384 ; wm density → 320 ; DisplayDeviceInfo → FLAG_ROUND
```

```
$ adb shell am instrument -w -r \
    -e class com.RobinNotBad.BiliClient.ui.UiSmokeTest,com.RobinNotBad.BiliClient.ui.RoundLayoutDeviceTest \
    -e listener com.RobinNotBad.BiliClient.ui.UiReportListener \
    com.RobinNotBad.BiliClient.re.test.test/androidx.test.runner.AndroidJUnitRunner
Time: 26.839
OK (15 tests)
TEST-ui-smoke.xml: tests="15" failures="0" errors="0" skipped="1"   (skip = rotationSmoke)
```

三态实测（只改 `round_ui_mode`）：`round` 25.2s / `square` 2.1s（两条 UI 用例被 Assume 跳过）/
`auto` 17.6s，三者均 OK。截图见 `~/Desktop/圆屏适配实测截图-20261127/`。

**注意**：本机镜像与正式 APK 的 ABI 不交集（APK 只有 armeabi-v7a/x86，镜像只有 arm64-v8a；
32 位 ARM 镜像被 emulator 36.6.11 拒绝：`CPU Architecture 'arm' is not supported`）。

最终证据用的是仓库既有开关 `-PemuArm64` 打的原版调试包（未改包体）：

```
$ ./gradlew :app:assembleDebug -PemuArm64
native-code: 'arm64-v8a' 'armeabi-v7a' 'x86'      # v8a 下只有 libconscrypt_jni.so
Time: 19.403   OK (14 tests)
tests="14" failures="0" errors="0" skipped="1"
```

`favoriteVideoPage` 一度被排除：`FavoriteVideoListActivity.java:247`（Agent B 20:59 改）
把 `findViewById(R.id.sortByFavTime)` 强转 `ReChip`，而 `activity_simple_refresh.xml` 仍是
`<TextView>` → 全设备必崩。

**已由本窗口在该轮之后修复（用户明确授权）**：`activity_simple_refresh.xml` 里四个排序胶囊换成
`ReChip` 并去掉 `background`/`textColor`/`gravity`/`paddingHorizontal`/`singleLine`/`textSize`
（这些 `ReChip.init()` 自带）。`FavoriteVideoListActivity.java` 一行未动。
复验：`favoriteVideoPage` 单独 `OK (1 test)`，全量 `OK (15 tests) / failures=0 / skipped=1`。

### 待验证项

| 项 | 状态 | 复测方式 |
|---|---|---|
| **原版 APK** 在圆表上安装/播放 | NOT RUN（ABI 不交集，见上） | 真机或 CI `ui-smoke（圆屏手表）`（x86 镜像 + 原版 APK） |
| `RoundLayoutDeviceTest` 在 **CI** 是否被执行 | NOT RUN（未推送、无凭据） | Actions 的 `TEST-ui-smoke.xml` 中查这三条用例 |
| API 19–22 不再崩 | NOT RUN（无 AVD） | 建 API 21 AVD，打开圆屏适配进首页 |
| 三种模式在手机上 | NOT RUN | 手动切 `round_ui_mode` 三态 |
| 列表滚动性能 | NOT RUN | 圆表真机快速甩动首页/动态页 |
| `git diff --check` | 全仓库对 CRLF 文件报 "trailing whitespace" | 仓库未声明 `* text=auto`，`.java`/`.xml` 以 CRLF 入库；Agent B 的新增行同样被报出，属既有噪声，非本次引入。已确认无整文件行尾重写（`git diff --numstat` 只有预期行数变化） |

## 模拟器上「播放崩溃」的结论（仓库侧不改）

两层根因：包内没有 arm64 原生库；公开的 arm64 ijkplayer 二进制没编 TLS（仓库自带的 v7a 版有）。
仓库不做改动，正式设备是 32 位、不存在此问题。本机手动验证用 `/tmp` 隔离副本打的临时包
（第三方 arm64 ijk + 播放地址 http 降级），圆表上长视频播放/弹幕/控件层/退出均正常。
完整证据与"为什么不能入库"见变更记录 §4.6。

## 下一阶段计划

1. push 后看 CI `ui-smoke` 矩阵：圆屏手表 job 必须包含 `RoundLayoutDeviceTest` 三条用例，且
   `contentAreaRespectsSafeColumn` 不能失败（它卡的就是"界面边距把内容撑出圆"这个回归）。
2. 若圆屏手表截图上仍见首卡被切，调 `ScreenProfile.BAND_RATIO`（当前 0.65）而不是改回百分比。
3. 视 CI 结果评估是否把「列表面/首尾项」从 padding 方案升级为 `RoundRecyclerInset` 的逐项版本
   ——**前提是**手表实测滚动帧率不掉；在拿到实测数据前不动。

## 追加（同日 22:50）：播放器圆屏布局重排 + 动态页崩溃修复

用户圆表实测反馈 4 条（底排缺角/左列遮挡/字幕挤视频+右列重叠/动态详情崩溃），已全部定位：

- 前三条同根因：圆屏视频取"内接矩形"占满中带（335×188），所有控制层都压在画面上。
  已改为「左右 26dp / 上 39dp / 下留底排带」的 letterbox：视频 280×157 靠上放，
  底排 y 269-322 完全脱离画面，字幕贴视频下缘，左右列换 90% 实底 + 白描边
  （新 drawable `player_round_chip_bg`）。视频面积 -22%，是零遮挡的代价。
- 第四条：`DynamicInfoFragment.initView` 把两个 View 都 inflate 进同一个 `ScrollView`
  → `ScrollView can host only one direct child` 必崩。已包一层纵向 LinearLayout（最小改动）。

状态：编译 ✅、临时包已打进圆表模拟器（桌面 `Re-BiliTerminal-圆表模拟器-测试包-1127晚.apk`）；
**设备端视觉验证与动态页复验 NOT RUN**——被"夜间提醒弹窗 + 视频详情接口加载超时"挡住。
复验步骤见变更记录第二轮 §五。
