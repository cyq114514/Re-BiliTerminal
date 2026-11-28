# UI 修复记录（UI_FIX_LOG）

> 基线：`feature/md3-visual-and-round-ui` @ `2b7b94d`。
> 约束：全部修复均为「只影响目标场景」的最小改动；圆屏专属行为只在圆屏/窄列命中，方屏与手机布局不变。
> 回归证据：见 `UI_TEST_RESULTS.md`；问题分级口径见 `UI_FULL_AUDIT.md` §五。

## 1. 修复 A（P1）：热搜窄列标题不可读

- **现象**：384×384 圆表上热搜行标题被挤成 1 字/行（实测 `keywordText` 仅 12px 宽）、`..` 截断，页面不可用。方表 206dp、小屏手机 314dp 均正常。
- **根因**：`item_hot_search.xml` 是单行布局，固定元素合计约 134dp（边距 24 + 排名 36 + 徽标 21+8 + 热度 ~39 + 间距 6），而圆屏内容宽只有 140dp，`layout_weight=1` 的标题只剩约 6dp。
- **修法**：
  - 新增 `app/src/main/res/layout/item_hot_search_compact.xml`：排名/徽标/热度收进首行（热度右对齐），标题独占次行（14sp、最多 3 行、尾部省略）；行内 id 与旧布局完全一致，Holder 绑定零分支。
  - `app/src/main/java/com/RobinNotBad/BiliClient/adapter/video/HotSearchAdapter.java`：`onCreateViewHolder` 按 `ScreenProfile.current(context).contentWidth < dp(180)` 选择布局。140dp（圆表）命中；206dp（方表）/314dp（小屏）/360dp+（手机）不命中，布局与旧版逐像素一致。
- **影响面**：仅热搜列表；`ThemeApplier.apply`、rank 前三强调色、icon Glide 加载、点击跳搜索等逻辑不变。
- **验证**：圆表截图 `regression/round-hotsearch-after.png`（两行标题可读）；方表截图 `regression/square-hotsearch-after.png`（单行布局未变）。

## 2. 修复 B（P2）：首启向导不按设备形态预置「圆屏适配」

- **现象**：圆表首次安装进入 `SetupUIActivity` 时开关恒为 OFF；用户若直接「确认设置」，圆屏设备一路使用方屏布局（顶栏/卡片四角出圆）。此前审计（`docs/变更记录-圆屏适配体系重构-20261127.md` 缺陷 3）只修了设置页 `SettingUIActivity`，首启向导遗漏。
- **修法**：`SetupUIActivity.onCreate` 的默认值由 `false` 改为 `ScreenProfile.isRoundScreen(this)`；已存过值（含用户显式关闭）仍以存值为准，不覆盖。程序化 `setChecked` 在注册监听器之前，不会触发旧监听器预填 5/3 边距的副作用。
- **影响面**：仅首启向导首次运行；其它页面与已配置用户无感。
- **验证**：圆表 `pm clear` 后首启截图 `regression/round-setup-default-on.png`（开关初始为开）。

## 3. 修复 C（P2）：圆屏三态「屏幕形态」对话框一屏只见一项

- **现象**：圆屏上 `AdaptiveDialog` 列表型弹窗的列表视口被内接圆几何反解压到约 91px；44dp 行高恰好吃掉一整行，「强制圆屏/强制方屏」两个选项完全看不见，也无滚动提示。
- **根因**：`AdaptiveDialog.applySize()` 的圆屏窗口高度上限由内接圆反算（卡片约 262×277px），固定开销（标题 ~43px + 按钮 ~96px + 内边距）之后只剩 ~91px 给列表；而 `item_dialog_choice` 的 44dp 最小行高 > 91px/2。
- **修法**：`AdaptiveDialog.ChoiceAdapter.onCreateViewHolder` 在 `ScreenProfile.isRoundUi` 为真时：行最小高 36dp、radio 宽度 28dp、正文 12sp、上下内边距 4dp。行高降到 ~72px，第二行露出一截作为「可滚动」提示。**未扩大视口**（受内接圆地理硬约束），非圆屏完全不变。
- **影响面**：所有圆屏列表型弹窗（三态选择、删除确认列表、选集等）的行高/字号；消息型弹窗不变。
- **验证**：圆表 `regression/round-mode-dialog-after.png`（第二项可见半截）。

## 4. 修复 D：播放器紧凑层判定改用实际窗口方向（词典笔）

- **现象（静态+设备实测）**：`applyCompactLandscapeUi()` 的触发条件是 `screen_landscape`（由 prefs `player_autolandscape || ui_landscape` 派生）。词典笔这类**原生横屏**设备被系统强制横屏时 prefs 开关仍是关的 → 紧凑层不触发 → 1.4.2 修复在真机可能失效（历史反馈「顶栏/底栏/左右按钮互压」）。API36 1440×540 模拟器实测同时暴露另一面：应用在原生横屏面板上锁竖屏、整屏旋转 90°。
- **修法**：新增 `isCompactLandscapeScreen()`（`PlayerActivity` 内）：横屏口径 = `screen_landscape || screen_width > screen_height`，短边 <300dp。替换两处旧判定（`applyCompactLandscapeUi` 的压缩门槛、左侧 ±秒按钮的矮屏压缩档）。`screen_width/height` 来自窗口 `DisplayMetrics`，软件旋屏模式下已由 `softwareRotate()` 按逻辑横屏换轴，min() 口径不变。
- **影响面**：只放宽/收敛「紧凑压缩」的触发条件：
  - 手机竖屏（宽<高、pref 关）→ 不触发（与旧版一致）；
  - 手机开了「默认横屏」→ 短边 >300dp 不触发（一致）；
  - 软件旋屏（窗口竖着、内容转）→ 与旧版一致（`screen_landscape` 仍参与判定）；
  - **新增命中**：原生横屏设备被系统强制横屏且 prefs 关 —— 正是目标场景。
- **未改**：应用在原生横屏设备上的默认方向（是否自动按横屏排版）涉及所有原生横屏设备（含部分平板）的默认观感，属产品决策，只记录（`UI_FULL_AUDIT.md` P1-B）。
- **验证**：编译通过；静态断言口径见下；真机/CI 起播复测待做（arm64 模拟器无 ijk 原生库，播放页无法起播——`BLOCKED`）。

## 4.5 修复 E（P1-B 的最小安全解）：新增「横屏模式」设置开关

- **现象/根因**：`ui_landscape` 这个 SP 键自旧版起被 `BaseActivity`（页面方向锁定，`BaseActivity.java:141`）、`MenuActivity`（3 列）以及 8 处列数分支**只读不写**——全仓没有设置入口。结果：词典笔这类原生横屏设备被锁竖屏（整屏旋转 90°，API36 1440×540 实测，见 `DEVICE_COMPATIBILITY.md` §3.1），用户无法把「整个应用」切成横屏；播放器的「默认横屏」只管播放页。
- **修法（最小）**：
  - `res/layout/activity_setting_ui.xml`：在「圆屏适配」卡片后新增「横屏模式」开关行（与相邻开关同款 10dp 卡片 + 11sp 说明样式，文案沿用本页既有的 XML 内联写法）。
  - `activity/settings/SettingUIActivity.java`：读写既有 `ui_landscape` 键；开关文案「重进页面生效」（方向在页面 `onCreate` 锁定，与本页其它开关同一口径）。
  - `activity/settings/SettingSearchActivity.java`：界面设置的关键词索引补「横屏模式」，保证设置搜索能命中。
- **影响面**：纯设置入口，不引入新键、不改任何读取方；关闭（默认）时行为与之前完全一致。开启后由既有读取点生效：全站横屏 + 列表 3 列 + 播放器 `screen_landscape`（配合修复 D 的紧凑层判定）。
- **明确不做**：不按「rotation==0 且宽>高」自动判定原生横屏（会影响所有原生横屏平板，属未评审的行为变更，留作产品决策）。
- **验证**：见 `UI_TEST_RESULTS.md` §5 修复 E 行。

## 5. 明确不改的记录项

| 编号 | 项 | 理由 |
|---|---|---|
| P3-D | `activity_dialog.xml` 滚动区无渐隐 | 为提示引入新视觉需设计评审；P3 可选 |
| P3-E | 页签行半截裁切 | `HorizontalScrollView` 可滑动是 DESIGN 既定「横向内容可滚动」，本轮不动 |
| P3-F | 设置行标题省略 | 单行省略是 DESIGN 硬规则，圆屏宽度极限 |
| P3-G | 圆屏弹窗按钮折行 | 圆屏卡片 262px 宽度受限；改文案/字号会牵动全局弹窗 |
| P3-H | 冒烟截图偶发白屏 | 测试管线（截图时机），非产品缺陷；断言不受影响 |
| P3-I | 横屏菜单 2 列 | 列数跟随 `ui_landscape` 开关，不按实测宽度改列 |

## 6. 涉及文件清单（均为本轮独占改动，未触碰并行窗口的文件）

```text
新增  app/src/main/res/layout/item_hot_search_compact.xml
修改  app/src/main/java/com/RobinNotBad/BiliClient/adapter/video/HotSearchAdapter.java   (+9/-1)
修改  app/src/main/java/com/RobinNotBad/BiliClient/activity/settings/setup/SetupUIActivity.java (+15/-1)
修改  app/src/main/java/com/RobinNotBad/BiliClient/util/AdaptiveDialog.java              (+18/-0)
修改  app/src/main/java/com/RobinNotBad/BiliClient/activity/player/PlayerActivity.java   (+20/-4)
修改  app/src/main/res/layout/activity_setting_ui.xml                                    （+30/-0，横屏模式卡片）
修改  app/src/main/java/com/RobinNotBad/BiliClient/activity/settings/SettingUIActivity.java (+11/-0)
修改  app/src/main/java/com/RobinNotBad/BiliClient/activity/settings/SettingSearchActivity.java (+1/-1，关键词）
```

> 工作区当前同时存在并行窗口的未提交文档（`MD3-全项目视觉审计`、`计划-全项目视觉深度美化` 等）；本清单之外的文件改动**不属于本次任务**。上述文件的 diff 在本轮修复前已逐个核对归属。

## 7. 回滚方式

```bash
git checkout -- app/src/main/java/com/RobinNotBad/BiliClient/adapter/video/HotSearchAdapter.java \
                app/src/main/java/com/RobinNotBad/BiliClient/activity/settings/setup/SetupUIActivity.java \
                app/src/main/java/com/RobinNotBad/BiliClient/util/AdaptiveDialog.java \
                app/src/main/java/com/RobinNotBad/BiliClient/activity/player/PlayerActivity.java \
                app/src/main/java/com/RobinNotBad/BiliClient/activity/settings/SettingUIActivity.java \
                app/src/main/java/com/RobinNotBad/BiliClient/activity/settings/SettingSearchActivity.java \
                app/src/main/res/layout/activity_setting_ui.xml
rm app/src/main/res/layout/item_hot_search_compact.xml
```

无数据/配置兼容性影响；`ScreenProfile` 与 SP 键均未改动（修复 E 只给既有 `ui_landscape` 键补了入口）。

## 8. 验证结果（本轮实际执行）

| 项 | 结果 |
|---|---|
| 编译（HEAD+补丁隔离副本，`assembleDebug + assembleDebugAndroidTest -PemuArm64`） | ✅ BUILD SUCCESSFUL；最终补丁包 18,831,215B，sha256 `33dc36f5c8cfe10d8d1c39cd639e13db0cdaf9dc395eee5110757780dc826894`（修复 B 落盘补丁后的最终版） |
| 纯净 HEAD 对照构建 | ✅ 18,746,950B，sha256 `a4b34ec9…`（与补丁包差异仅 +3.7KB，符合新增布局与代码） |
| JVM 全量单测（共享工作区构建，含并行改动，仅作参考） | **suites=30 / tests=264 / failures=0 / errors=0 / skipped=0**；隔离副本复跑见 UI_TEST_RESULTS §3 |
| 方表回归 | ✅ 热搜保持单行布局（`regression/square-hotsearch-after.png`）；补丁包冒烟 **OK (15 tests)** |
| 圆表回归 | ✅ 开关首启默认开且落盘（`regression/round-setup-switch.png`，SP 校验 `player_ui_round=true`）；热搜两行可读（`regression/round-hotsearch-after.png`）；三态对话框行紧凑化（radio 96→56px、文案 3→2 行，`regression/round-mode-dialog-after.png`）；补丁包冒烟 **OK (15 tests)**（`regression/TEST-ui-smoke-round-patched.xml`） |
| 横屏回归 | 见 `UI_TEST_RESULTS.md` §5/§6；方表/小屏代理回归均已跑 |
| 横屏模式入口（修复 E） | ✅ 词典笔实测：行存在且初值随 SP 显示；开关 OFF → SP `false`、ON → SP `true`；`false` 冷启动回退竖排条，恢复 `true` 后冷启动回三列横屏；证据 `regression/dictpen-landscape-switch-row-final.png`、`dictpen-landscape-switch-off-final2.png`、`dictpen-landscape-switch-on-again.png`、`dictpen-portrait-after-toggle-off.png`、`dictpen-landscape-restored.png` |
| 播放起播 | `BLOCKED`（arm64 无 ijk；真机/CI 复测）。圆表上误点短视频实测崩于 `UnsatisfiedLinkError: libijkffmpeg.so`（环境限制，基线同样复现） |