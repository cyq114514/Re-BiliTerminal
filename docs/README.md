# 文档地图（docs 索引）

> 用途：仓库内所有文档的入口索引，按「什么时候读」分三级，避免每次全量扫描。
> 新增文档请同时在本页登记。
> 根目录入口：[AGENTS.md](../AGENTS.md)（Agent/开发总规范）、[readme.md](../readme.md)（项目介绍/下载/构建）、[DESIGN.md](../DESIGN.md)（界面规范）、[CODENAMES.md](../CODENAMES.md)（版本代号档案）。

## 一级 · 每次先读

| 文档 | 什么时候读 |
| --- | --- |
| [AGENTS.md](../AGENTS.md) | 任何 Agent/开发工作开始前：规则、验证要求、Git 纪律、红线 |
| [architecture/overview.md](architecture/overview.md) | 第一次接触项目：分层实况、启动链、全局状态、线程模型 |
| [readme.md](../readme.md) | 用户视角：它是什么、怎么装、怎么构建、已知问题 |
| [app/AGENTS.md](../app/AGENTS.md) | 改 `app/` 代码前：模块专属约束（界面 token、播放器线程、网络隐私、设置 4 处） |
| [CONTRIBUTING.md](../CONTRIBUTING.md) | 提 Issue/PR、本地验证命令与红线（面向人类贡献者） |
| [DESIGN.md](../DESIGN.md) | 任何界面改动前：颜色/字号/圆角/间距/顶栏按钮的强制规范 |
| [更新日志.md](更新日志.md) | 查「某版本改了什么、为什么」；按版本检索，**不要从头通读**（2,500+ 行） |

## 二级 · 按任务查

### 架构

| 文档 | 什么时候读 |
| --- | --- |
| [architecture/module-map.md](architecture/module-map.md) | 找模块归属、判断文件属于本项目还是第三方 |
| [architecture/dependency-map.md](architecture/dependency-map.md) | 查依赖版本、`app/libs` 二进制、构建仓库/镜像、能不能升级 |
| [architecture/data-flow.md](architecture/data-flow.md) | 追播放/番剧/下载/崩溃上报/更新/登录态的数据流与线程切换 |
| [architecture/risk-map.md](architecture/risk-map.md) | 改动前评估「会连带崩哪里」；高风险机制与全局状态清单 |
| [architecture/legacy-android.md](architecture/legacy-android.md) | 升级依赖/写新代码/排查 Android 4.4 兼容：minSdk19 约束、Java 脱糖与标准库 API 区分、API19 守卫与白名单、依赖锁定原因 |

### 模块专项（改对应模块前必读）

| 文档 | 什么时候读 |
| --- | --- |
| [modules/player.md](modules/player.md) | 播放器、弹幕、字幕、直播、后台播放、进度上报 |
| [modules/anime.md](modules/anime.md) | 番剧/追番/索引、PGC 进度、Bangumi 反代、番剧缓存 |
| [modules/network.md](modules/network.md) | 网络封装、API、Cookie/登录态、WBI、TLS、错误处理 |
| [modules/download.md](modules/download.md) | 下载/缓存、`download.db`、DASH 合成、音频缓存代理 |
| [modules/settings.md](modules/settings.md) | 设置项、设置搜索、主题/强调色、SP 持久化、关于页的版本代号彩蛋 |
| [../CODENAMES.md](../CODENAMES.md) | 新增/修改版本代号：历代代号档案、匹配规则与新增步骤（不参与版本管理） |
| [audit/settings-inventory.md](audit/settings-inventory.md) | 设置重构基线，逐键读写、合法值、备份与兼容决策 |
| [modules/crash-console.md](modules/crash-console.md) | 改官网崩溃控制台前：`crash_reports` 真实字段清单、筛选/统计口径、不可用能力与索引迁移 |

### 开发与协作

| 文档 | 什么时候读 |
| --- | --- |
| [development/environment.md](development/environment.md) | 首次构建、换环境、构建报错、ARM64/PRoot 限制 |
| [development/commands.md](development/commands.md) | 需要真实可用的构建/验证/产物核验命令时 |
| [development/ci.md](development/ci.md) | 改 CI、看 Actions 结果、判断失败属于编译/测试/环境、发布链边界 |
| [development/testing.md](development/testing.md) | 写/改测试、查已覆盖与未覆盖风险、本地跑单测 |
| [development/ui-testing.md](development/ui-testing.md) | 改 UI/布局、看云端多屏幕 UI 冒烟、截图基线与 AVD 配置、哪些页面还不能自动化 |
| [development/workflow.md](development/workflow.md) | 标准任务七步、验证矩阵、Diff 自查、多 Agent 协作 |
| [development/agent-handoff.md](development/agent-handoff.md) | 任务中断/换模型/接力时写与读交接 |
| [templates/task-template.md](templates/task-template.md) | 复杂任务开工前记录目标/范围/验收 |
| [templates/handoff-template.md](templates/handoff-template.md) | 写交接时直接套用 |

### 决策与历史记录

| 文档 | 什么时候读 |
| --- | --- |
| [decisions-theme-color.md](decisions-theme-color.md) | 改主题/强调色/`ThemeManager`、`ThemeApplier` 前（代码里有引用） |
| [decisions-tls-backport.md](decisions-tls-backport.md) | 改 `CrashUploader` / 老设备 TLS / Conscrypt 前（代码里有引用） |
| [变更记录-*.md](变更记录-UI视觉系统升级-20261114.md) | 追某批改动（2026-11-14 共 8 份）的根因、取舍与回滚方式 |
| [需求-私信反馈整理2-20261114.md](需求-私信反馈整理2-20261114.md) | 用户私信反馈的原文、研究结论与实施/验证记录 |
| [需求-动态与播放器反馈-20261127.md](需求-动态与播放器反馈-20261127.md) | 动态详情/图片/评论区/私信撤回/播放器横屏 7 条需求的需求整理与可行性判断（未改代码） |
| [变更记录-动态详情与播放器横屏-20261127.md](变更记录-动态详情与播放器横屏-20261127.md) | 该批需求里 D1/D4/D7 的实施细节、回滚方式与真机复测清单 |
| [测试流程-第三方播放源-20261106.md](测试流程-第三方播放源-20261106.md) | 回归第三方播放源（线路/剧集/弹幕）前 |
| [测试流程-功能移植-20261105.md](测试流程-功能移植-20261105.md) | 回归功能移植批次前 |
| [功能移植评估-Plan.md](功能移植评估-Plan.md) | 评估从上游/第三方移植功能时 |
| [交接-收藏夹音频播放.md](交接-收藏夹音频播放.md) | 历史交接范例（含当时构建/真机做法；本机路径为历史记录） |
| [handoffs/20261128-全量UI巡检与四形态适配.md](handoffs/20261128-全量UI巡检与四形态适配.md) | 接力全量 UI 巡检/四形态适配前：当前状态、未提交清单、修复 E 验证步骤与提交计划 |
| [Netlify部署教程.md](Netlify部署教程.md) | 改官网/部署前（注意：教程未覆盖 `netlify/functions/` 反代函数） |
| [console.html](../site/console.html) | 崩溃上报控制台（唯一源文件；`docs/crash-console.html` 只是跳转页） |
| [变更记录-崩溃控制台重构-20261127.md](变更记录-崩溃控制台重构-20261127.md) | 该次重构改了什么、验证证据、已知限制与回滚方式 |
| [变更记录-圆屏适配体系重构-20261127.md](变更记录-圆屏适配体系重构-20261127.md) | 改圆屏布局 / `ScreenProfile` / `RoundGeometry` / 列表圆屏适配前 |
| [parallel-ui-refactor/agent-a-round-audit.md](parallel-ui-refactor/agent-a-round-audit.md) | 想知道圆屏体系改造前的现状与缺陷清单（2026-11-27 审计） |
| [parallel-ui-refactor/round-ui-contract.md](parallel-ui-refactor/round-ui-contract.md) | 屏幕形态接口约定（Agent A / Agent B 共用边界） |
| [计划-视觉体系阶段C与收尾-20261128.md](计划-视觉体系阶段C与收尾-20261128.md) | 执行或跟进 MD3 视觉体系阶段 C（手机端页面统一）任一批次前：批次表、每批固定动作、验证矩阵与协调前提 |
| [audit/MD3-全项目视觉审计-20261128.md](audit/MD3-全项目视觉审计-20261128.md) | 全项目视觉现状、页面清单、P0/P1/P2 问题与双端截图证据（2026-11-28） |
| [调研-外部视觉参考-20261128.md](调研-外部视觉参考-20261128.md) | 需要外部设计依据时：M3 Expressive/Wear、NIA、Re-WearBili、Auxio 等 14 项的许可证、源码落点与取舍 |
| [计划-全项目视觉深度美化-20261128.md](计划-全项目视觉深度美化-20261128.md) | 执行本轮视觉美化前：优先级、批次、验证矩阵、回滚与非目标 |
| [变更记录-更新源官网优先-20261128.md](变更记录-更新源官网优先-20261128.md) | 改更新检查源 / 官网部署 / `update.json` 链路前：根因实测、取舍、验证证据与回滚 |
| [变更记录-番剧搜索页番剧库开关-20261128.md](变更记录-番剧搜索页番剧库开关-20261128.md) | 改番剧搜索补漏 / Bangumi 接口前：现状核查、开关矩阵、`BGM_PROXY_AUTH` 缺失的影响与回滚 |
| [变更记录-第三方源直连缓存-20261128.md](变更记录-第三方源直连缓存-20261128.md) | 改第三方源下载 / download.db v6 / HLS 下载器前：为什么原来不能、直链与 HLS 两阶段的取舍、契约与限制 |
| [变更记录-全项目视觉美化-20261128.md](变更记录-全项目视觉美化-20261128.md) | 追本轮实际改了什么、涉及文件、编译/测试/截图证据与未验证项 |
| [变更记录-合集批量下载-20261205.md](变更记录-合集批量下载-20261205.md) | 合集页加「批量下载（音频）」：补 cid、同名标题、可与收藏夹下载对比时 |
| [变更记录-分P批量下载-20261205.md](变更记录-分P批量下载-20261205.md) | 改分P选集页 / 清晰度选择页 / 批量入队前：跳过规则与不支持项 |
| [变更记录-定时关闭-20261205.md](变更记录-定时关闭-20261205.md) | 改播放器定时相关（音频暂停保留队列 / 视频退出）前：挂载点与风险 |
| [变更记录-界面微调与液态玻璃-20261205.md](变更记录-界面微调与液态玻璃-20261205.md) | 改卡片圆角/描边/动画/底色或液态玻璃前：作用面边界与未覆盖项 |
| [变更记录-音频导出mp3-20261205.md](变更记录-音频导出mp3-20261205.md) | 改音频导出 / LAME / ID3 前：构建链、许可证、转码链路与未验证项 |
| [变更记录-官网降频与Pages备用站-20261205.md](变更记录-官网降频与Pages备用站-20261205.md) | 改官网部署频率 / 加 Pages 备用站前：记录器设计、闸门分支、权限与未验证项 |
| [变更记录-控制台安卓版本分布-20261205.md](变更记录-控制台安卓版本分布-20261205.md) | 改崩溃控制台统计面板前：样本口径、sdk_int 分组与未验证项 |
| [变更记录-控制台活跃与版本统计-20261205.md](变更记录-控制台活跃与版本统计-20261205.md) | 改日活 / 版本渗透率面板前：launch 打点口径与样本截断的影响 |
| [变更记录-控制台其他展开与快捷版本选择-20261205.md](变更记录-控制台其他展开与快捷版本选择-20261205.md) | 改分布面板行渲染 / 工具栏快捷筛选前：展开态与控件同步链路 |
| [变更记录-Toy内置WebView-20261205.md](变更记录-Toy内置WebView-20261205.md) | 改 Toy 卡片解析 / 内置网页页 / WebView Cookie 同步前：入口规则、设置与安全边界 |
| [变更记录-播放器贴边与底栏修复-20261205.md](变更记录-播放器贴边与底栏修复-20261205.md) | 本批播放器横屏挖孔贴边、短视频底栏、设置页开关与播放器侧列按钮的根因、验证与回滚 |
| [audit/ui-full-audit-20261128/UI_FULL_AUDIT.md](audit/ui-full-audit-20261128/UI_FULL_AUDIT.md) | 全项目 UI 巡检底册：页面/布局/Fragment 清单、四形态实测覆盖与问题分级（2026-11-28） |
| [audit/ui-full-audit-20261128/DEVICE_COMPATIBILITY.md](audit/ui-full-audit-20261128/DEVICE_COMPATIBILITY.md) | 圆屏 / 方屏 / 词典笔 / 手机四形态适配报告、屏幕参数与未验证项 |
| [audit/ui-full-audit-20261128/UI_TEST_RESULTS.md](audit/ui-full-audit-20261128/UI_TEST_RESULTS.md) | 本轮实测记录：AVD 配置、ABI 临时口径、构建/单测/冒烟结果、截图与 Logcat |
| [audit/ui-full-audit-20261128/UI_FIX_LOG.md](audit/ui-full-audit-20261128/UI_FIX_LOG.md) | 本轮 5 处修复（热搜窄列 / 首启圆屏默认 / 三态对话框行 / 播放器矮屏判定 / 横屏模式入口）的文件、理由与回滚 |
| [变更记录-关注列表分页上屏优化-20261122.md](变更记录-关注列表分页上屏优化-20261122.md) | 关注列表分页上屏优化的改动与验证 |
| [变更记录-帧监控-20261122.md](变更记录-帧监控-20261122.md) | 帧监控的改动与验证 |
| [变更记录-快捷面板默认关闭-20261122.md](变更记录-快捷面板默认关闭-20261122.md) | 快捷面板默认关闭的改动与验证 |
| [变更记录-搜索动画与播放器贴底-20261122.md](变更记录-搜索动画与播放器贴底-20261122.md) | 搜索动画与播放器贴底的改动与验证 |
| [变更记录-搜索头部触发与矮屏控制层-20261122.md](变更记录-搜索头部触发与矮屏控制层-20261122.md) | 搜索头部触发与矮屏控制层的改动与验证 |
| [变更记录-消息页跑马灯-20261122.md](变更记录-消息页跑马灯-20261122.md) | 消息页跑马灯的改动与验证 |
| [变更记录-视觉体系升级-20261127.md](变更记录-视觉体系升级-20261127.md) | 视觉体系升级的改动与验证 |
| [变更记录-移植批次1崩溃与安全修复-20261212.md](变更记录-移植批次1崩溃与安全修复-20261212.md) | 追批次 1 移植（弹幕正则 / opus 字号 / 链接域 / 屏幕尺寸 / 播放器尺寸 / 计算器形态）的取舍、验证与未验证项 |
| [变更记录-仓库整理与Agent规范-20261212.md](变更记录-仓库整理与Agent规范-20261212.md) | 本轮仓库整理（`.gitignore` / README / CONTRIBUTING / 文档索引）与 `AGENTS.md` 规范落地的证据、明确未做项与回滚 |
| [需求-群与评论区反馈汇总-20261121.md](需求-群与评论区反馈汇总-20261121.md) | 群与评论区反馈的原文、结论与实施记录 |

> **2026-11-14 批次（共 8 份变更记录）**：[UI 一致性与主题色收口](变更记录-UI一致性与主题色收口-20261114.md)、[UI 视觉系统升级](变更记录-UI视觉系统升级-20261114.md)、[开屏跟随配色](变更记录-开屏跟随配色-20261114.md)、[性能审计修复](变更记录-性能审计修复-20261114.md)、[批量删除与私信按钮](变更记录-批量删除与私信按钮-20261114.md)、[搜索页头部防抖](变更记录-搜索页头部防抖-20261114.md)、[番剧缓存](变更记录-番剧缓存-20261114.md)、[缓存听歌与网络错误](变更记录-缓存听歌与网络错误-20261114.md)。


## 三级 · 历史审计（只作史料，不代表当前状态）

| 位置 | 内容 |
| --- | --- |
| [audit/](audit/) | 21 份一次性审计：`ui-audit-20261105/`（12 份）、`ui-adaptation-audit-20261107/`（2 份）、番剧/第三方源/弹幕/收藏夹/主题等专项 |
| [第二阶段 L1 与调度对照](audit/ci-l1-shadow-20270101.md) | 50 个历史 head、事件复测与尚缺的证据 |
| [audit/ci-2.1-baseline-20261231.md](audit/ci-2.1-baseline-20261231.md) | CI 2.1：2026-12-31 固定基线、历史失败/耗时、兼容性与证据边界、分阶段治理和验收清单（执行前先核对最新 main） |
| [audit/piliplus-home-recommendation-audit.md](audit/piliplus-home-recommendation-audit.md) | 首页推荐改造的 79KB 详细审计 |
| [audit/UI卡死与ANR专项审计-20261220.md](audit/UI卡死与ANR专项审计-20261220.md) | 2026-12-20 UI 卡死/ANR 专项：真机崩溃日志、圆屏布局风暴、Qookie 每 tick 重排/热区、播放器线程累积（Draft PR #181） |
| [screens/](screens/) | 39 张历史截图（约 24.7MB）。**仅风格参考，不能当当前 UI 的证据**（最新审计自述为「历史遗留」） |

## 阅读注意

- **不要**把 `audit/` 里的结论直接当现状：它们对应的是当时的代码，后续批次已多次改动。
- 文档中的 `path:line` 以写作时的分支为准；代码变动后行号会漂移，优先用方法名/常量名（`grep -n`）重新定位。
- `audit/第三方播放源-移植方案-20261106.md` 引用的 `docs/optional-features.md`、`util/OptionalFeatures.kt` 是**上游私有仓库**的文件，本仓库没有，属上游事实，不是本仓库缺陷。
- 站点（`site/`）与文档（`docs/`）存在同源内容，当前**靠手工同步**（如更新日志快照），改动时两边都要看。
  崩溃控制台自 2026-11-27 起已收敛为单一源文件 `site/console.html`，`docs/crash-console.html` 只做跳转。
- 版本事实以 `app/build.gradle`（versionName/versionCode）与 `git tag` 为准；`site/assets/site.js` 里的兜底版本号只是离线预览用的旧快照。