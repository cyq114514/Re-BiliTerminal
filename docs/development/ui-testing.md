# 多屏幕 UI 冒烟（ui-smoke）

> 什么时候读：改 UI/布局/资源、看云端 UI 失败、补截图基线、评估「哪些页面还没有自动化」时。
> 相关：[ci.md](ci.md)（job 与触发）、[testing.md](testing.md)（JVM 单测边界）、[commands.md](commands.md)（命令）、[workflow.md](workflow.md)（Agent 流程）。

## 1. 目标与边界

云端在真实 Android Emulator 上验证：页面能启动、根视图可见且不越界、页面重建不崩、关键交互/滚动可用，并保存截图、Logcat、JUnit XML/HTML，供 Agent 定位。

**不做**：不改业务 UI、不做像素级强制门禁（第一阶段只报告差异）、不覆盖 native 播放/Service/真机传感器。IJKPlayer/Surface/Service/真实播放链路仍按真机回归清单执行。

## 2. 设备矩阵（真实 AVD 配置）

| id | 设备 | API | target | arch | AVD profile | 实测屏幕 | 备注 |
|---|---|---|---|---|---|---|---|
| `round-watch` | 圆屏手表 | 30 | `android-wear` | `x86` | `wearos_small_round` | 384×384 @320dpi，`ro.build.characteristics=watch` | 系统镜像 `system-images;android-30;android-wear;x86`；真圆屏 |
| `small-phone` | 小屏手机 | 26 | `default` | `x86` | `Nexus One` | 480×800 @240dpi | 代表性小屏 |
| `standard-phone` | 标准手机 | 29 | `default` | `x86` | `pixel_2` | 待 CI 实测记录 | API 30 的 default 只有 x86_64 镜像，32 位 x86 最高 API 29 |
| `square-watch` | 方屏手表 | 30 | `android-wear` | `x86` | `wearos_square` | 待 CI 实测记录 | 与圆屏同一 Wear 镜像，不同 profile |

选择 `x86`（而非 x86_64）的原因：debug 包只带 `armeabi-v7a`/`x86` 原生库（`app/libs` 无 x86_64，且不可重建）。不升级 compileSdk/AGP/Gradle 来适配新系统镜像。

## 3. 触发矩阵

| 事件 | 设备 | 目的 |
|---|---|---|
| PR | `round-watch` + `small-phone` | 快速反馈圆屏裁切与小屏挤压 |
| push `main` | `standard-phone` + `square-watch` | 主分支常规覆盖 |
| schedule（周日 18:00 UTC） | 全部 4 种 | 每周完整矩阵 |
| `workflow_dispatch`（`ui_devices`） | all / 单个 | 手动复现、发版前抽查 |

`ui-prepare` 生成矩阵；`ui-smoke` 每个 matrix 条目独占一个 runner + 一个 AVD，不与其他 job 争抢。tag push 不跑 UI 矩阵，`release` 的 `needs` 不含 `ui-smoke`，UI 失败不阻断正式发版（稳定后再评估）。

## 4. Job 流程

```text
build job: assembleDebug + assembleDebugAndroidTest → artifact Re-BiliTerminal-debug
  ↓
ui-smoke（每设备）:
  download APK artifact
  Enable KVM
  android-emulator-runner 创建/启动 AVD（profile/API/target/arch）
  scripts/ui/run-on-device.sh:
    install app + androidTest APK
    pm clear + 注入隔离 prefs（setup=true, telemetry=false, 教程已读, last_version）
    adb wake / stayon / 关动画 / 锁定方向
    冷启动 App（LauncherDefault）→ 截图 + Logcat
    手表和标准手机先关闭 Wi-Fi 和移动数据；API 26 小屏手机保留默认网络配置。所有设备运行冒烟和各自专项，挂载 UiReportListener
      → 设备侧写 TEST-ui-smoke.xml、截图 ui-shots/
    adb pull 截图；用 run-as 读取 app 私有目录中的 XML；收集 Logcat、crash buffer、dumpsys
    scripts/ui/visual-diff.py（基线存在时）
    scripts/ui/make-report.py（status.json / index.html / job-summary.md）
  upload artifact ui-report-<device>-api<API>-<run_number>（始终，14 天）
```

## 5. 覆盖页面与断言

`app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/UiSmokeTest.java`（10 个用例 + 旋转）：

| 用例 | 页面 | 断言 |
|---|---|---|
| `menuPage` | `MenuActivity` | 启动、`android.R.id.content` 可见且不越界、重建 |
| `homeRecommendPage` | `RecommendActivity` | 同上 |
| `bangumiPage` | `BangumiActivity` | 同上 |
| `bgmDetailPage` | `BgmSubjectActivity`（预置模拟缓存条目，不依赖线上 ID） | 同上 |
| `videoDetailPage` | `VideoInfoActivity`（aid=2） | 同上 |
| `searchPage` | `SearchActivity` | 启动/可见；**不重建**（搜索页重建后无法回到 RESUMED，原因记录在测试代码） |
| `downloadsPage` | `DownloadListActivity` | 启动、可见、重建 |
| `settingsPage` | `SettingMainActivity` | 启动、可见、重建（asyncInflate 最多轮询 8s） |
| `audioQueuePage` | `AudioQueueActivity` | 空队列也能启动、可见、重建 |
| `favoriteFolderPage` | `FavoriteFolderListActivity` | 游客未登录也能启动、空态可见、重建 |
| `rotationSmoke` | 设置页横屏 | **仅手机设备**（Wear skip）；临时启用应用横屏设置并断言屏宽大于屏高，结束后恢复偏好 |

冒烟测试等待异步加载占位标题消失。常规截图最多尝试三次，连续失败或全黑会报错，失败现场截图仅供诊断。下载列表和音频队列重建后实际点击标题并检查页面退出。下载页与视频详情还会检查可见操作区和标题的边界，下载标题不允许省略。

辅助判断：`android.R.id.content` 作为根视图（避免页面隐藏/替换 topbar 的误报），`pageName` 存在时校验可见，失败时 dump window hierarchy 与当前包名。单测有 180s 超时；instrumentation 总超时 1200s。

### 离线专项回归

- 所有矩阵设备：旧弹幕退出/切集（`DanmakuRetirementDeviceTest`）及前后台音频组件、搜索历史（`P2LifecycleDeviceTest`）。
- 所有矩阵设备：版本代号彩蛋（`VersionCodenameDeviceTest`）——关于页入口按登记表显隐、点入口进代号页、系统返回/点顶栏回到关于页且保留滚动位置；文字完整、触摸与表冠滚动、圆屏安全区、1.5/1.8 倍界面缩放、自定义主题与壁纸下代号页配色不变、反复进出不残留视图。截图 `codename-about*`、`codename-page*`。
- 圆屏、方屏手表：卡片边缘动画与设置（`WearEdgeMotionDeviceTest`，按 AVD 形态传参；转场保持关闭，只恢复系统属性动画比例以验证真实动效）。
- 标准手机：Toy WebView 会话同步、域隔离与登出（`ToyCookieDeviceTest`，仅连接本地测试页，使用合成数据）。
- 旧系统（API 19 / 21 / 28 / 30）：另一条手动触发的 `settings-acceptance.yml`（`scripts/ui/settings-acceptance.sh`）用不带 AndroidX 的 `KitkatWatchUiDeviceTest` 跑设置页验收；末尾的 codename 套件在 100/150/180% 缩放下验收版本代号彩蛋（关于页入口 → 点进代号页 → 文字完整 → 滚到底 → 点顶栏返回），产出 `codename-<缩放>-{about,page,page-bottom}.png`。api-smoke 矩阵跑不了 API 19，这条是 Android 4.4 的唯一云端证据。

运行器退出异常、报告缺失或被选中的专项全部跳过，均不会记为通过；单个有明确设备限制的用例仍可按原规则跳过。

### 暂不自动化（NOT COVERED）

- **视频播放页 `PlayerActivity`**：需要真实视频 URL/网络/ijkplayer 解码，模拟器上 native 行为不稳定；只做真机回归。
- **音乐播放页 `AudioPlayerActivity`**：依赖 `AudioPlayerService` 正在播放；无播放时页面会主动 finish，启动服务又会真实联网播放音频，不在冒烟中强行构造。
- 登录后的收藏夹内容/账号切换/写操作：禁止真实账号，游客空态只验证布局。
- 真实番剧/视频数据加载成功态：依赖线上接口，结果不稳定；只保证页面骨架与错误/空态不崩。
- IJKPlayer/Surface/Service 生命周期、通知、后台音频：真机回归。

## 6. 截图与视觉差异

- 每个页面截图：`<page>.png` 与 `<page>-recreated.png`；冷启动：`00-app-launch.png`；失败页：`<page>-FAILED.png`（仍上传）。
- 截图目录：App 外部目录 `Android/data/<pkg>/files/ui-shots/`，host 脚本拉取并平铺到 artifact 的 `screenshots/`。
- 基线：`ui-baselines/<device-id>/<page>.png`（手动从首次 PASS artifact 入库）。`scripts/ui/visual-diff.py` 用 Pillow 比较，忽略顶部 6%/底部 4%（状态栏/导航区），输出差异比例、红色差异图 `diff/<page>.png` 与 `diff/summary.json`。
- 第一阶段差异**只报告不失败**；动态内容（推荐流、头像、时间）允许差异，基线和阈值需要人工判断后再考虑门禁。
- 基线缺失时报告 `BASELINE_MISSING`，不会伪造 PASS；`ui-baselines/README.md` 记录了入库约定。

## 7. 报告与 Artifact

Artifact 名：`ui-report-<device-id>-api<API>-<run_number>`，保留 14 天；内容包括：

- `TEST-ui-smoke.xml`（JUnit XML）、`index.html`（含截图与失败消息）、`job-summary.md`（GitHub Step Summary）
- `screenshots/`（全部页面 + 失败页）、`diff/`（差异报告）
- `logcat/all-threadtime.txt`、`logcat/crash-buffer.txt`、`logcat/00-cold-start.txt`
- `device-info.json/txt`、`dumpsys-*`、`instrumentation.txt`、`stages.txt`、`status.json`

失败分类：`status.json.result = FAIL`（有失败用例）/**`INFRA_FAILED`**（无 XML、模拟器未启动、安装失败、instrumentation 超时）。两者都上传现有产物；后者看 `stages.txt` 与 Actions 日志。

## 8. 安全与隔离（硬要求）

- 不登录、不使用真实账号/Cookie/API Key；不做点赞/收藏/投币/删除等写操作。
- 标准 `ci.yml` 的 `ui-smoke` 先在一次性 AVD 上执行 `scripts/ci-isolate-emulator.sh`。确认出站规则已生效才允许安装/启动应用；不能确认就停，不能继续联网测试。其他专项必须逐一核验，关 Wi-Fi 或只用游客接口不等于隔离。
- 独立的辅助措施：`scripts/ui/run-on-device.sh` 将 `crash_report_enabled_v2` 和 `usage_stats_enabled_v2` 显式设为 `false`；两项在应用中均默认开启。旧偏好键和值不能保护首次冷启动。普通 PR 使用离线 fixture 和指定套件，真实站点或登录态未验证应另列。
- 不修改网络安全配置，不放宽 `UrlGuard`/`RuleLimits`/`SafeRegex`/HLS 代理校验。
- 日志和产物中不输出凭据；普通 UI 作业无需签名或业务凭据。手动 `CI` 是例外入口，会另跑签名测试包，不用于不受信任的候选分支。

## 9. 本地执行与 GitHub 查看

本机（ARM64/PRoot）**无法启动 x86 模拟器**，UI 冒烟本地状态为 **NOT RUN**，只能云端执行：

```bash
# 查看最近一次 UI run（示例）
gh run list --workflow=ci.yml --limit 10
gh run view <run-id>
```

GitHub UI：Actions → CI → 对应 run → Job `UI 冒烟（…）` → Job Summary 与 Artifacts。

## 10. Agent 分析闭环

1. 从 artifact 下载 `index.html` / `status.json` / `screenshots/` / `logcat/crash-buffer.txt`；
2. 失败用例名 → `UiSmokeTest` 对应页面与断言；`stages.txt` 判断是否基础设施失败；
3. 截图差异图 `diff/` 指向具体页面；`device-info.json` 确认设备/API/密度；
4. 修复后在新提交上核查自动 PR 测试，需额外设备时只使用经审核、无签名及部署的隔离专项；
5. 不得用「跳过/放宽断言/删测试」让 UI job 变绿；基础设施失败与 UI 失败分开记录。
