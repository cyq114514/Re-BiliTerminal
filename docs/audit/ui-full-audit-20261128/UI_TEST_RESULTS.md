# 实测报告（UI_TEST_RESULTS）

> 任务：全量 UI 巡检 + 四形态适配审计（圆屏手表 / 方屏手表 / 词典笔 / 手机）。
> 基线：`feature/md3-visual-and-round-ui` @ `2b7b94d`（工作区另有并行窗口未提交改动，本轮基线包在改动前构建，见 §1）。
> 证据目录：`build/audit-20261128/`（构建产物，不入库）：
> - `_apk/baseline-installed.apk`：巡检用安装包（从模拟器 `pm path` 拉回）
> - `round/` `square/` `dictpen/` `phone/`：各形态截图
> - `round/ui-shots/` `square/ui-shots/` `phone/ui-shots/`：冒烟截图（每页首拍 + 重建拍）
> - `*/TEST-ui-smoke.xml`：JUnit XML
> - `regression/`：修复后回归截图

## 1. ABI 临时配置记录

任务书要求的「临时加入 arm64-v8a 运行库」在本仓库**已是内置开关**，无需改动任何构建文件：

| 项 | 取值 |
|---|---|
| 生效位置 | `app/build.gradle:113-115`：debug 变体 `abiFilters('armeabi-v7a','x86')`，`-PemuArm64` 时追加 `arm64-v8a` |
| 本次命令 | `./gradlew :app:assembleDebug :app:assembleDebugAndroidTest -PemuArm64` |
| 安装包实际 native-code | `arm64-v8a`（仅 `libconscrypt_jni.so`）、`armeabi-v7a`、`x86` |
| 修改前的正式 ABI 配置 | 未改动（`git status` 无 `build.gradle`/`gradle.properties` 变更） |
| 恢复动作 | 无需恢复（纯构建参数）；已用 `git status` 确认无残留配置修改 |
| 局限 | arm64 目录没有 `libijkplayer/libijkffmpeg/libbrotli`（仓库不重建 .so），**播放链路在本机臂架模拟器上不可用**；`brotlij` 缺失不影响本次已触达路径 |

> 已知限制依据：`docs/变更记录-圆屏适配体系重构-20261127.md` §4.2/§4.6。

## 2. 模拟器配置（本机 macOS ARM64，AVD 独立于并行窗口）

| AVD | 设备档/镜像 | 面板/密度 | 逻辑尺寸 | 用途 | 备注 |
|---|---|---|---|---|---|
| `AuditRound` | `wearos_small_round` / `system-images;android-30;android-wear;arm64-v8a` | 384×384 / 320dpi / `FLAG_ROUND` | 192×192dp | 圆表巡检 + 冒烟 + 补丁回归 | 与 CI `round-watch` 同档 |
| `AuditSquare` | `wearos_square` / 同镜像 | 412×502 / 320dpi | 206×251dp | 方表巡检 + 冒烟；另做词典笔横屏代理（`wm size 824x540`）与小屏手机代理（`wm size 824x1004; wm density 420`） | 与 CI `square-watch` 同档 |
| `DictPen` | `pixel_6` 模板 / `system-images;android-36;google_apis_playstore;arm64-v8a` | 1440×540 / 320dpi（原生横屏） | 720×270dp | 词典笔「原生横屏」行为实测 | 手机镜像，非词典笔 OS；见 §7 限制 |
| 被占用未用 | `BiliPhone30` / `BiliRoundAudit` | — | — | 并行窗口（另一任务）正在使用的模拟器 | 为防互相污染证据，未触碰 |
| 真机 | OnePlus PJZ110（USB 在线） | — | — | 未使用 | 避免打断用户 |

> 并发冲突处置：会话中途发现工作区另一窗口启动了自己的 AVD（`BiliRoundAudit`/`BiliPhone30`）并在共享模拟器上跑测试（`pm clear` 会清登录态），本任务随即改用**自建 AVD + 显式端口**（`-port 5564/5566`）隔离验证；本机唯一被外部关闭过的实例（AuditRound 首次启动、DictPen 首启崩溃）均记录在案。
> 主机资源：8 GiB 内存，三实例并发时 swap 一度 13 GiB；`DictPen`（API36+GMS）因此反复 `SystemUI ANR`/`system_server` 重启，词典笔交互巡检降级为「API36 首启行为取证 + API30 横屏代理」，均如实标注为近似。

## 3. 构建与单测

| 项 | 命令/产物 | 结果 |
|---|---|---|
| 基线构建（HEAD 清洁树） | `assembleDebug + assembleDebugAndroidTest -PemuArm64`（14:24 产物，`app-debug.apk` 20,618,820B） | ✅ BUILD SUCCESSFUL |
| 基线包归属核验 | 拉回 `base.apk`（22,873,854B）→ 与纯净 HEAD 包文件清单逐项比较：**1835/1835 全同**；不含并行窗口资源（`layout-sw360dp`/`ReSwipeRefreshLayout` 均 0 命中） | ✅ 基线=HEAD |
| 修复包（HEAD+4 补丁，隔离副本 `/tmp/rebili-audit-fix`） | `assembleDebug + assembleDebugAndroidTest -PemuArm64` | ✅ BUILD SUCCESSFUL；最终 `app-debug.apk` 18,831,215B，sha256 `33dc36f5c8cfe10d8d1c39cd639e13db0cdaf9dc395eee5110757780dc826894`（中间版 18,749,924B / `c06c0744…` 在修复 B 落盘补丁后重建，以最终版为准） |
| 纯净 HEAD 对照包 | 同上（隔离副本） | ✅ 18,746,950B，sha256 `a4b34ec9669c2e73d133c6d201639be133992cfefc197f884a1ae584c67042f8` |
| JVM 全量单测（基线工作区构建） | `testDebugUnitTest` | **suites=30 / tests=264 / failures=0 / errors=0 / skipped=0** |
| 仓库自检脚本 | `check-env / check-repo / project-info / validate-ci / check-links / check-tests` | 见 §8 |

## 4. 自动化冒烟（项目自带 `UiSmokeTest` + `RoundLayoutDeviceTest`，isolated prefs 游客模式）

| 设备 | 用例 | 结果 | 耗时 | XML |
|---|---|---|---|---|
| 圆表 384×384（基线包） | UiSmokeTest 11 + RoundLayoutDeviceTest 3 + rotation（Wear 跳过） | **OK (15 tests)**，failures=0 errors=0 skipped=1 | 28.8s | `round/TEST-ui-smoke.xml` |
| 方表 412×502（基线包） | 同上 | **OK (15 tests)**，skipped=3 | 24.1s | `square/TEST-ui-smoke.xml` |
| 小屏代理 314×382dp（基线包） | 同上 | **OK (15 tests)**，skipped=3 | 26.6s | `phone/TEST-ui-smoke.xml` |
| 方表（补丁包） | 同上 | **OK (15 tests)** | — | 现场输出 |
| 圆表（补丁包） | 同上 | 见 §5 | — | 现场输出 |

> 冒烟覆盖 11 个页面骨架（菜单/推荐/番剧/番剧详情/视频详情/搜索/下载/设置/音频队列/收藏夹/旋转），断言「启动、根视图可见且不越界、重建不崩」；播放页与音乐页明确不在覆盖范围（`docs/development/ui-testing.md` §5）。
> 已知测试管线瑕疵：截图偶发纯白（537B PNG：`round/ui-shots/menu.png`、`bgm-detail*.png`、`audio-queue-recreated.png`），断言不受影响；记录为 P3-H。

## 5. 补丁回归（圆表 + 词典笔，修复 A/B/C/E 的设备验证）

> 补丁包：§3 隔离副本产物（含修复 B 落盘补丁后重建，sha256 `33dc36f5c8cfe10d8d1c39cd639e13db0cdaf9dc395eee5110757780dc826894`）；`pm clear` 后全新首启，逐项截图。

| 验证项 | 步骤 | 结果 | 证据 |
|---|---|---|---|
| 修复 B：首启预置圆屏开关（含落盘） | `pm clear` → 冷启动 → 设置向导 | ✅ 开关初始为**开**（粉色）；`shared_prefs/default.xml` 首启即含 `player_ui_round=true`；向导确认后进入「初次见面」页，内容列已按圆屏内缩为 [52..332]（280px） | `regression/round-setup-switch.png`、`regression/round-login.png`（内容列 52..332） |
| 修复 A：热搜窄列两行布局 | 菜单 → 热搜 | ✅ 首行 rank+徽标+热度右对齐，标题独占整行、2 行完整可读（「黎曼猜想证明为何能被大幅压缩」全文显示） | `regression/round-hotsearch-after.png` |
| 修复 C：三态对话框行紧凑化 | 设置 → 界面设置 → 圆屏适配行 → 对话框 | ◐ **缓解达成**：radio 由 96px 收窄至 56px、选项文案由 3 行压到 2 行；列表可滚动、点选即应用并关闭。视口仍为 91px（内接圆几何硬约束），第二行提示仅 ~11px——**未彻底解决，如实标注** | `regression/round-mode-dialog-after.png`、`round-mode-dialog-scrolled.png` |
| 方屏热搜保持单行 | 补丁包实测 | ✅ 单行布局与基线逐像素一致（阈值 180dp 未命中 206dp） | `regression/square-hotsearch-after.png` |
| 方表冒烟（补丁包） | 15 用例 | ✅ **OK (15 tests)**，failures=0 | 现场输出 |
| 圆表冒烟（补丁包） | 15 用例 | ✅ **OK (15 tests)**，failures=0 errors=0 skipped=1，60.2s | `regression/TEST-ui-smoke-round-patched.xml` |
| 修复 E：横屏模式入口与落盘 | 词典笔（1440×540，API36）→ 设置 → 界面设置 → 横屏模式 | ✅ 行存在且初值跟随 SP（`ui_landscape=true`，checked）；点开关关 → SP `false`，再点开 → SP `true`（`run-as cat shared_prefs/default.xml` 校验）；`false` 时 force-stop 冷启动回退为 540×1440 竖排条，恢复 `true` 后冷启动回到三列横屏。**最终恢复采用 SP 直改**（竖排态下导航成本高）；ON 写路径已由 UI 点击单独验证，非仅改文件 | `regression/dictpen-landscape-switch-row-final.png`、`dictpen-landscape-switch-off-final2.png`、`dictpen-landscape-switch-on-again.png`、`dictpen-portrait-after-toggle-off.png`、`dictpen-landscape-restored.png` |

> 修复 E 验证期间观测到两次**非本窗口发起**的 `am force-stop` + `am start LauncherDefault`（17:26:39、17:28:34），应用被外部拉回首页；已重试并完成上述步骤，结果不受影响。

> 附带发现：在圆表上误触「短视频」菜单会进入 `CatchActivity`——崩溃栈为 `UnsatisfiedLinkError: libijkffmpeg.so not found`（`ShortVideoFeedFragment.ensurePlayer`），属 arm64 模拟器缺 ijk 原生库的**环境限制**，与补丁无关（基线包同样复现）。崩溃页本身在圆屏显示完整（`CatchActivity` 顺带完成巡检）。
> 方表回归（`square-hotsearch-after.png` 与方表冒烟）在修复 B 落盘补丁之前的初版补丁包上完成；B 仅影响全新首启，方表已有数据不涉及，结论不受影响。

## 6. 词典笔形态实测

| 项 | 环境 | 结果 |
|---|---|---|
| 原生横屏（1440×540，API36）默认方向 | `pm clear` 后首启 | 应用锁竖屏，界面呈 540×1440 竖条（整屏旋转 90°）——**证据截图 `dictpen/10-setup.png`、`dictpen/11-setup-portrait.png`、`dictpen/12-state.png`**；期间遇系统 `SystemUI ANR`/`system_server` 重启（主机内存压力），记账 |
| 横屏布局代理（824×540，412×270dp） | 首页/菜单/搜索/IME/热搜 | 全部无压叠、可读：`dictpen/21..28` |
| 播放器紧凑层实际画面 | — | `BLOCKED`（arm64 无 ijk 原生库，无法起播；静态判定已改，见 UI_FIX_LOG 修复 D） |

## 7. 未验证 / 无法验证项（如实）

| 项 | 原因 | 状态 |
|---|---|---|
| 播放起播、弹幕、清晰度/倍速/旋转手势 | arm64 模拟器无 `libijkplayer` v8a（.so 不可重建） | `BLOCKED`（真机 or CI x86 复测） |
| 真实词典笔 OS 的横屏策略与输入法遮挡 | 无真机/资料 | `NOT RUN` |
| 标准手机 411dp 真机级回归 | 无合适 AVD（并行窗口占用手机 AVD）+ 内存不足 | `NOT RUN`（依托 CI `ui-smoke`） |
| API 19–22 | 无 AVD | `NOT RUN` |
| 系统字体放大 + 圆屏叠加 | 未跑 | `NOT RUN` |
| 深浅色双主题 | 项目仅深色（浅色为显式非目标） | 不适用 |
| 真实 Actions CI | 本机无 `gh`/凭据，且工作区含并行窗口未提交改动 | `NOT RUN`（未 push） |

## 8. 仓库自检脚本输出

| 脚本 | 结果 |
|---|---|
| `check-env.sh` | `FAIL 0 项，WARN 0 项` —— 环境可用 |
| `check-repo.sh` | `FAIL 0 项，WARN 3 项` —— 仓库规范检查通过 |
| `check-tests.sh` | `FAIL 0 项，WARN 0 项` —— 测试体系不变量检查通过 |
| `validate-ci.sh` | `FAIL 0 项，WARN 1 项` —— CI 配置静态检查通过 |
| `project-info.sh` | 正常输出（版本/sdk/AGP/Gradle 等字段） |
| `check-links.sh` | **PASS**（交接时复跑：扫描 91 个 Markdown、检查 156 条相对链接、`FAIL 0`）。审计中途曾因**并行窗口**登记的文档/截图暂缺报 1–11 条失效链接（全部指向 `docs/audit/MD3-全项目视觉审计-20261128.md`），已由对方修复；本任务 4 份文档始终无失效链接。另：脚本在 macOS `/bin/sh` 下因进程替换语法报错，需 `bash scripts/check-links.sh` 显式运行（既有脚本问题，非本次改动） |
| `git diff --check` | 本仓库 `check-repo.sh` 规定以 `--ignore-cr-at-eol` 口径检查（历史文件含 313 个 CRLF Java 文件）。`git -c core.whitespace=cr-at-eol diff --check` → **OK**；直接运行时唯一的告警是 `SetupUIActivity.java`（CRLF 文件）的 CR 行尾噪声，非真实尾随空格 |
| ABI/构建配置恢复确认 | `git status` 无 `build.gradle` / `gradle.properties` / `local.properties` 变更——`-PemuArm64` 是纯命令行开关，无残留配置 |

## 9. Logcat 异常

- 圆表/方表/小屏代理巡检全程 `logcat -b crash`：**无 `com.RobinNotBad.BiliClient` 记录**；仅系统组件（Google Play services `GmsIntentOperationChimeraService`、`SystemUI`）自身异常（词典笔 API36 实例因内存压力出现 `DeadSystemException`）。
- 应用内未见 `UnsatisfiedLinkError`/`ANR`（播放页未进入，见 §7）。