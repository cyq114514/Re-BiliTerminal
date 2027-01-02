# Re-BiliTerminal CI 2.1：基线审计、治理路线与验收清单（2026-12-31）

> 本文是 **Phase 0 审计快照与实施路线**，不是已经完成的升级报告。基线为 [main 88fffb55](https://github.com/cyq114514/Re-BiliTerminal/commit/88fffb55d81257e561c4df842e80d8e2be286285)（完整 commit：`88fffb55d81257e561c4df842e80d8e2be286285`，tree：`e9dec31ee6622b26626ded8b2441cd66cbc8243a`）。以代码、实际 GitHub Actions 结果及冻结的测试对象为准。统计时间为 UTC；在 08:27 UTC 后补充 #329 情况，不回写基线样本。当前普通功能 PR 暂停推进，专项以 CI 工程改造为先；未授权发布、签名流程实跑、分支权限或付费资源变更。

## 1. 结论与不可突破的边界

* 主要瓶颈是设备验证和证据链，不是 Java 编译。最近 50 次已完成 Standard CI 中，JVM 和 Debug 编译 50/50 通过，但工作流 26 次失败；有效 UI 断言不能当成基础设施噪声。圆屏是最高成本和风险的优化对象。
* 已有规范检查、API19 守卫、明确方法契约、离线媒体与真实触摸/像素/生命周期断言、APK 对及摘要、模拟器隔离、视觉证据、Job Summary 和候选影响范围试点。保留并复用成熟机制，不另起一套。
* **不允许假绿**：保持历史失败与原日志，不删除测试/缩短测试媒体/弱化断言/扩大默认 skip/用 `continue-on-error` 掩盖真实失败；不把 JVM、可见控件、模拟器启动或 advisory 当成实际功能通过。不因 runner 不完整就定为基础设施，也不把一次后来成功抹去原红。未执行、取消、不明、证据缺失、过期基线均不得认证为通过。
* 真机兼容性目标：Android 4.4/5.0/9.0（API19/21/28）及 Standard API26/29/30；圆/方屏、小分辨率、1.0/1.5/1.8 缩放、触摸/表冠、播放器和完整历史回归。真实物理硬件、认证内容与 B 站外部波动不得用合成媒体或模拟器冒充。云端 Actions 承担主要构建和设备测试，不给本地 M1 Mac 增加重型 Android 环境。
* 每个阶段独立分支/PR/审核；共享 runner 只有一个写入负责人；变更须重新验证最终合并树，串行合并。普通功能 PR 继续暂停，不借机引入业务重构、不改变最低 API、版本号、签名、发布节奏或默认操作习惯。新增强制门禁、仓库权限、付费 runner 和发布行为须另有明确维护者批准。

## 2. 现有体系（基线实际源码）

14 个 Workflow，其中 12 个含真实设备作业（含通过仓库脚本启动 AVD 的 Legacy 和 Watch acceptance）；2 个为宿主 advisory/视觉契约。以下为文件和主要触发范围；精确路径条件、额外条件和 matrix 以链接中的固定 SHA 为准，手动入口不是运行授权。

| Workflow | 触发 | 覆盖/用途 | Job 预算 |
| --- | --- | --- | --- |
| [ci.yml](https://github.com/cyq114514/Re-BiliTerminal/blob/88fffb55d81257e561c4df842e80d8e2be286285/.github/workflows/ci.yml) | main/tag push；main PR（纯文档/站点忽略）；每周；手动 | 静态/JVM/Debug、标准4形态分流、缓存试点；混合签名和部署 | UI 40m |
| [indexed-dash-compat.yml](https://github.com/cyq114514/Re-BiliTerminal/blob/88fffb55d81257e561c4df842e80d8e2be286285/.github/workflows/indexed-dash-compat.yml) | main PR 路径；手动 | API19/21/28 AU + CORE；Debug 测试对及无凭据 Release 包验证 | 设备 38m |
| [legacy-resource-compat.yml](https://github.com/cyq114514/Re-BiliTerminal/blob/88fffb55d81257e561c4df842e80d8e2be286285/.github/workflows/legacy-resource-compat.yml) | main PR 路径 | API19/21/28，资源/彩蛋/HiWear 真机式 AVD；同运行产物对 | 设备 40m |
| [short-video-legacy.yml](https://github.com/cyq114514/Re-BiliTerminal/blob/88fffb55d81257e561c4df842e80d8e2be286285/.github/workflows/short-video-legacy.yml) | main PR 路径 | API19/21/28 短视频/离线媒体；当前每个 API 各构建 | 40m |
| [animeko-playback-acceptance.yml](https://github.com/cyq114514/Re-BiliTerminal/blob/88fffb55d81257e561c4df842e80d8e2be286285/.github/workflows/animeko-playback-acceptance.yml) | 指定开发分支 push；main PR 路径；手动 | 第三方番剧播放器专项 | 35–36m |
| [kitkat-pull-refresh.yml](https://github.com/cyq114514/Re-BiliTerminal/blob/88fffb55d81257e561c4df842e80d8e2be286285/.github/workflows/kitkat-pull-refresh.yml) | main PR 路径 | API19 下拉刷新 | 42m |
| [myspace-kitkat.yml](https://github.com/cyq114514/Re-BiliTerminal/blob/88fffb55d81257e561c4df842e80d8e2be286285/.github/workflows/myspace-kitkat.yml) | main PR 路径 | 个人空间 API19 专项 | 45m |
| [qookie-159.yml](https://github.com/cyq114514/Re-BiliTerminal/blob/88fffb55d81257e561c4df842e80d8e2be286285/.github/workflows/qookie-159.yml) | 指定修复分支 push | Qookie 专项实际交互与证据 | 18–45m（含辅助 job） |
| [recommend-card-layout.yml](https://github.com/cyq114514/Re-BiliTerminal/blob/88fffb55d81257e561c4df842e80d8e2be286285/.github/workflows/recommend-card-layout.yml) | main PR 路径；手动 | 推荐卡片多形态 | 42m |
| [settings-acceptance.yml](https://github.com/cyq114514/Re-BiliTerminal/blob/88fffb55d81257e561c4df842e80d8e2be286285/.github/workflows/settings-acceptance.yml) | 指定开发分支 push；main PR 路径；手动 | 设置对比/触摸/布局专项 | 20–48m |
| [watch-acceptance.yml](https://github.com/cyq114514/Re-BiliTerminal/blob/88fffb55d81257e561c4df842e80d8e2be286285/.github/workflows/watch-acceptance.yml) | 指定审计分支 push；main PR 有条件 | 手表验收；普通 PR 可按原条件 skipped | 30–45m |
| [watch-video-picker.yml](https://github.com/cyq114514/Re-BiliTerminal/blob/88fffb55d81257e561c4df842e80d8e2be286285/.github/workflows/watch-video-picker.yml) | main PR 路径 | 手表视频选择器 | 20–30m |
| [ci-scope-advisory.yml](https://github.com/cyq114514/Re-BiliTerminal/blob/88fffb55d81257e561c4df842e80d8e2be286285/.github/workflows/ci-scope-advisory.yml) | main PR 五种事件 | 宿主身份/风险分流建议（不作合并凭证） | 4m |
| [visual-contract-selftest.yml](https://github.com/cyq114514/Re-BiliTerminal/blob/88fffb55d81257e561c4df842e80d8e2be286285/.github/workflows/visual-contract-selftest.yml) | main PR 路径 | 宿主视觉契约自测 | 3m |

### 分层与调度

Standard 的规范、Debug、JVM 并行，UI 依赖一次 Debug + androidTest 构建；同运行 matrix 各 job 下载自己的 APK 对并启动独立 AVD（[ci.yml L96–177](https://github.com/cyq114514/Re-BiliTerminal/blob/88fffb55d81257e561c4df842e80d8e2be286285/.github/workflows/ci.yml#L96-L177)、[L181–298](https://github.com/cyq114514/Re-BiliTerminal/blob/88fffb55d81257e561c4df842e80d8e2be286285/.github/workflows/ci.yml#L181-L298)）。缓存试点同属独立离线验证。PR 通常圆屏 API30、小屏 API26；main push 补方屏 API30、标准 API29；风险门控可扩大 PR matrix，定时/指定验收四形态。周任务为周日 18:00 UTC（北京时间周一 02:00），不是每日全兼容性。Standard 只忽略纯文档/站点 PR；专项路径过滤存在传递依赖遗漏风险，不能因为某专项未触发就推论功能无影响。

实际 [main 推送 CI 52890734149](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52890734149) 为绿色，但只有方屏、标准手机两项 UI；圆屏、小屏及其他专项未在该次 CI 执行。**它不是最终全功能回归。** 当前 [scope advisory](https://github.com/cyq114514/Re-BiliTerminal/blob/88fffb55d81257e561c4df842e80d8e2be286285/.github/workflows/ci-scope-advisory.yml) 只规划、无授权跳过，不是门禁。

Standard 取消过期同 ref 普通运行，tag/周任务不参与普通取消；专项多数采用独立 per-ref concurrency、matrix `fail-fast: false`。必须保留兄弟 lane 的真实结论。现有 Gradle/JDK 缓存、一次构建多 job、上传/下载与隔离机制是基线，不能把不同 API/harness/variant 的 APK 对混用。Standard 全量 UI 报告保留14天、Debug 产物7天；Indexed/Legacy build pair 3天、设备报告7天。旧证据可能过期或下载受限，不能以不存在的日志推断通过。GitHub 公共仓库 API 可读取现有元数据；不据此推断账单、额度、runner 并发上限或管理员配置。

## 3. 实际失败率、耗时与成本基线

### 方法

从 Actions runs 列表获取最近运行并用 Job API 读取实际最新 attempt；全部 Standard 50 次样本为 attempt 1。冻结最近进入样本的 Standard run（2026-12-31 07:57:03 UTC 创建的 52927285389 当时 in_progress），并保留最近已完成20/50两组，避免把在跑的算失败或通过。已完成50窗口：2026-12-30 05:47:38 至 2026-12-31 07:13:02 创建（最后一个终态至07:41:58）。45 个 PR、5 个 push；见附录完整 ID。

* workflow wall = run_started_at 到 updated_at 的墙钟代理值；并行 job 不相加。
* Runner elapsed = 已分配 Runner、实际 started_at/completed_at、非 skipped 的 job 时差之和，包括设置、构建、设备、报告上传等阶段。失败 Job 时间只求失败 Job 之和，不把成功兄弟 Job 或未执行 Job 假算成失败成本。
* 不是 GitHub 计费分钟、账单、实际电费或付费额度；未知计费倍率、免费额度与并行上限。取消需单列。
* 历史另一个 50 次 Standard 审计窗口曾观察 22 红、33 失败 Job、37,286 秒失败 Job 时间，与本次窗口不同，不能当作同组前后因果比较。

| 指标 | 最近20已完成 | 最近50已完成 |
| --- | ---: | ---: |
| 工作流成功 / 失败 | 12 / 8 | 24 / 26 |
| Job 记录数 | 238 | 592 |
| 成功 / 失败 / skipped | 140 / 10 / 88 | 339 / 36 / 217 |
| 实际分配 Runner 的 Job（有效时间戳） | 150 | 375 |
| Runner elapsed 总秒数 | 81,170（22.55h） | 193,753（53.82h） |
| 失败 Job elapsed 秒数 | 11,828（3.29h） | 41,497（11.53h） |
| 失败 Job 时间占比 | 14.57% | 21.42% |
| Workflow wall P50 / P90 | 31m34s / 32m24s | 31m31s / 32m24s |
| 单次所有 job Runner sum P50 / P90 | 53m28s / 91m35s | 52m42s / 90m35s |

最近20个 Standard（含在跑）8红、11绿、1在跑；最近50个 Standard（含在跑）25红、24绿、1在跑。覆盖全部 Workflow 的最近50运行：23成功、13失败、10 skipped、1取消、3在跑；47个终态记录内实际分配159 jobs，Runner elapsed 86,071秒，其中失败13,533秒、取消2,283秒（另列，非账单）。最近20全部 Workflow 9成功、4失败、4 skipped、3在跑；终态分配51 jobs，25,871秒，失败5,170秒。与 Standard 专项样本分母不同，不能相加。

| Standard job | 执行 | 失败 | P50 / P90 | Runner 总秒数 | 失败秒数 |
| --- | ---: | ---: | ---: | ---: | ---: |
| JVM | 50 | 0 | 179 / 200s | 9,018 | 0 |
| Debug | 50 | 0 | 125 / 139s | 6,194 | 0 |
| 规范 | 50 | 1 | 91 / 102s | 4,496 | 101 |
| UI round API30 | 45 | 17 | 1750 / 1800s | 74,467 | 25,497 |
| UI small API26 | 45 | 7 | 832 / 884s | 35,134 | 3,162 |
| UI square API30 | 26 | 5 | 1296 / 1369s | 33,587 | 6,555 |
| UI standard API29 | 26 | 6 | 984 / 1093s | 25,703 | 6,182 |
| cache pilot | 33 | 0 | 139 / 149s | 4,837 | 0 |

UI 累计 168,891 秒（87.17%）；圆屏单项25,497失败秒数（61.44%全部失败 Job 时间）。此处圆/小 45 分母与方/标准 26 分母反映实际选择，不是设备缺席当成功。正式发布/签名测试包/网站作业在此样本全部 skipped，不计通过。

同一个 #329 head `416dfa33` 的独立工作流（[Standard](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52917482078)、[Indexed](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52917482067)、[Legacy](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52917482046)、[Short](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52917482041)、[Advisory](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52917482037)）实际合计12,260 Runner 秒（3h24m20s），Standard 最长墙钟约32分钟；Watch acceptance 按原条件 skipped。不要用32分钟作为全部 Runner 用量。

### 失败分类与优先级

36 个失败 Job 皆已读实际日志，主类别互斥：28 个完整设备报告红（原 instrumentation rc0，report gate 真实拦截，38,584 秒）；5 个前置 LiveResync 物理触摸/窗口归属断言红（749秒）；1 个原 instrumentation TIMEOUT rc124（1,803秒）；1 个中断 rc255（260秒，UNKNOWN）；1 个宿主源码契约断言红（101秒）。没有把 UI 断言统一标 INFRA。重复签名（可重叠）HiWear attachment 9 jobs（14,450秒）另有1个混合回执红；设置编辑7（8,983秒）；LiveResync5；Clannad4；Offline3；PlayerMoreSort3；Rotary2；HiWear manual1。跨不同 PR/合并树重复不等于同构建重复故障。

| 问题 | 实证与根因边界 | 优先与下一步 |
| --- | --- | --- |
| 圆屏超时 | [#329 52917482078/job163830282957](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52917482078/job/163830282957)：1650s rc124，IME rc0；晚段资源测试已进入，未取得原始终态。历史 numtests 原 artifact 下载受限，尾段资格 UNKNOWN。 | P0；仅精确进度条件的受限 tail，保留旧红灯。 |
| HiWear owner/attachment | [#337 52916368330/job163826697355](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52916368330/job/163826697355)：方100/圆180 各68次采样 exact=0；[另一方屏失败](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52897376658/job/163764400430) 67次 exact=0。真实归属失败，无物理遮挡根因证明。 | P0；紧邻失败时采集焦点/窗/root/归属的固定摘要及脱敏帧；只读观测，不重放动作。 |
| Clannad 退场 | [52897376658/job163764400335](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52897376658/job/163764400335) pending=attached；主线程采样和原8秒门禁仍在，另有 sample-timeout。确认退场阻塞，不证明具体业务根因。 | P0；独立生命周期证据/同帧复现，禁止放宽8秒/把 finishing 当 destroyed。 |
| OfflineFeed / Sort / Rotary | [#332 Offline overlap-first](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52921653437/job/163843946244)，[Sort 新控件 visible 未满足](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52907643849/job/163798113525)，[Rotary detail/comment 隔离失败](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52921653437/job/163843946232)。#338 隔离诊断未复现，不证明已经修复。 | P1；原触摸/窗口/重建断言保留；复现后明确产品、测试或 UNKNOWN，再修。 |
| 直播重连物理控件 | [早期失败](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52891619523/job/163745705453)，原物理 owner 不满足；[后续 #335 小屏通过](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52907643849/job/163798113491)，但另一方屏 Sort 仍红。 | P1；测试观察辅助独立于产品，不能把模拟器手动重连等同真实直播音画同步。 |
| #329 Settings 编辑 | [四设备旧红](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52721758293)，真实搜索/触摸流程；[后续含该测试的三形态通过、圆屏超时](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52917482078)。 | P1；已证明的旧选择器/回退窗口测试修正保留，功能与覆盖单独验收。 |
| API19 AU、CORE core-boot 与 guest 退场 | [#332 Indexed 52921653327/job163845406896](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52921653327/job/163845406896)：AU 暂停控件在有 focus 时物理触摸不可达（原 AssertionError，根因 UNKNOWN）；随后独立 CORE 启动 07:26:42.336 UTC 原日志 `OS_INFRA_FAILURE: android.process.acore stage=core-boot`，boot inventory CLEAN、verified pre-APK，归为已证实的产品行为前 INFRA_FAIL。core-attempt1 已归档，原策略申请一次 fresh guest；07:28:43 退场锁超时（avd-locks=1、端口 free）而拒绝启动第二实例。没有 CORE 通过或第二次执行。 | P0；三段失败分别保留，初始 acore 启动反馈只在该精确原始 Job 得到证实；不能把 AU 触摸红重分类为 infra，既有 API19 受限重试不扩大。 |
| API21 ART native | [#318 Legacy 52905160361/job163789913857](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52905160361/job/163789913857)：square180 已 verified，round180 recommend-feed GC 线程 SIGSEGV、libart、fault unmapped；历史两种 x86 镜像均有实际红，未证明根因。 | P0 保持真实 x86 API21 gate；不得换 ARM 冒充解除。更精确只读诊断 SOURCE GO 不等于修复；未独立验证 ELF/符号时明确 UNKNOWN。 |
| API21 不同 NPE | [#332 Legacy 52921653472/job163844107901](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52921653472/job/163844107901)：square180 正常、round180 runner-fail NPE，HiwearLegacyAutomaticContract 862,211,139,95，正常源码 receipt 参数没有已证明的空返回路径。与 ART 不是同一结论。 | P0；读实际首个异常，不加 null-skip 或把坏回执当 PASS。 |
| API28 AU evidence/native | [#333 Indexed 52899450508/job163772925045](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52899450508/job/163772925045)：38m 外层取消，最后 COVER_LEASE_PIN_RETURNED，CORE 不执行；[另一次 #318](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52905160342/job/163791721417) 单独第二次 native clock 读不满足，CORE 部分真实通过也不覆盖 AU 红。 | P0；已评审的被动确定性诊断只记录现有读/阶段，无额外 JNI/强持有、无 standalone 重放；实际根因未证实。 |
| PCM 宿主测试夹具 | [#318 52899856154/job163771721201](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52899856154/job/163771721201)：FFmpeg 8 AAC fixture 25024≠24000，宿主101 tests 1F，设备未执行。合成 AAC 实测复现，按实际采样截取不补 EOF 的修正已有独立宿主验证，后续 packaging 通过。 | P1 已有 Draft 修复；不合并偷带业务，不缩短40分钟合法媒体或放宽 exact PCM。 |
| Loopback closure | [#329 52911219389/job163810928730](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52911219389/job/163810928730)：实际 socket100ms timeout，不证明端口关闭；修正 bounded 2s 内仅真实 ECONNREFUSED 通过，别的 errno/timeout 保持红。后续 [Indexed 52917482067](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52917482067) 三 API 真实绿。 | P1 已有 Draft CI harness 修复和独立 host 验证；不能把此局部修复称为所有 Indexed 故障解决。 |
| 规范宿主契约陈旧 | [52760395051/job163299373183](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52760395051/job/163299373183)：178 host 中1F，原断言绑定旧源码字面文本而不存在。 | P1；换成手段独立的行为合同，不能删除原失败保留语义。 |

补充：#330 40分钟合成 AU 媒体和工具依赖修复已经合入基线，原短夹具不足以支撑长时合法测试；#334 KitKat Launcher 独立救济策略已合入，后续 API19 [Indexed](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52863692385) 真正通过，但该次没有实际使用 Launcher modal 处理，不能称恢复已真机验证。任何类似特殊处理只限可证明系统窗口且发生在明确断言前；不得吞用户操作、应用弹窗或失败。

## 4. Phase 0 其他独立审计发现

### A 运行与证据（上节）

Standard 原设备命令输出重定向到 instrumentation.txt，事后严格报告仍能拦截真实红；外层取消/中断可能丢失现场，不保证 always 清理或上传完成。[#329 超时 artifact 列表](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52917482078) 有报告元数据，但部分下载权限/日志缺失，不能重建原状态。最新失效证据要在**原执行**流中持久化固定类别的安全里程碑。

失败/成功证据大小实测：#329 Standard 145.82 MiB、#337 150.79 MiB、#332 两 lane 61.77 MiB；#332 Indexed 21.92 MiB、Legacy 60.77 MiB。合理压缩/去重复、保留期及成功证据分级需证明全部必需报告和视觉审查仍在。失败帧、原日志、XML、报告、测试身份与关键回执不可省略。动作 Node 运行时升级提示已经出现，但没有证据这是当前红灯根因；固定版本升级需另验。

### B 设备/播放器分片

当前 Standard 实际源方法 inventory：round 98、square 68、small 88、standard 64；opt-in round 110、square 105（按现行具体路由；唯一原允许 skip 等以契约为准）。#329 增加独有 settings 测试后各适用 lane 多一项。固定真实方法覆盖不等于仅核对总数；要逐个执行、独立判定，明确约定 rotation 等既有 skip。

已有实际样本：#335 [round 98：97通过/1skip，方法耗时和1569.923秒](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52907643849/job/163798113438)；按有效原报告归域，核心64约1059.322秒、HiWear6约325.088秒、媒体28约185.513秒。#329 [square69：67通过/2skip，1178.86秒](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52917482078/job/163830282925)；[small89：87通过/2skip，700.58秒](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52917482078/job/163830282988)。方法耗时和不等于 Job 墙钟。Round 98 项串行高成本，拆分需保留原前置、全套独立真实方法、每个分片的新鲜 AVD/数据隔离与完整后置 gate（图片/帧产物、IME 还原、缓存、Watch Later、菜单等实际需要的证据），总报告验证不缺、不重复或串代、同一源/同一 APK 对。不能仅按方法名或耗时匆忙移动导致互相污染，也不能削减媒体内容、长时播放或分片名义预算。先利用同一构建完整证明原始与分片等价，再改变调度。

Round 资源尾段 R2 为独立 SOURCE GO：同一原 child、原始字节和 rc，1650s 基础、仅已证明临近最后资源测试且进度新鲜/原 rotation skip/当前唯一完整 inventory 时最多90s，40s 无进度停止，保留6s 终止清理和420s 后置证据预算，原40m外层不变；58/58相关宿主测试及独立40项严格控制，原失败不能重写。R2 只存在 #329 Draft，新建独立维护提交待最终基线/evidence 决策，不同时由多个 agent 写同一 runner。

### C 构建复用与路径选择

* Standard、Legacy、Indexed 已分别做到先构建 pair 后多 lane 复用，保持正确 flag/签名/资源和 ABI。不能把 `-PkitkatIjkTest`、`-PkitkatWatchUiTest`、普通 Debug、MySpace/Picker 专项或正式带签名包合为同一产物；也不将同一 APK 直接跨不同 merge tree/attempt 复用。
* [Short workflow L32–48](https://github.com/cyq114514/Re-BiliTerminal/blob/88fffb55d81257e561c4df842e80d8e2be286285/.github/workflows/short-video-legacy.yml#L32-L48) 在三个 API Job 各执行一次相同 -PkitkatWatchUiTest 构建。候选构建对象 `40a250f9…` 的 [实际 Short run52917482041](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52917482041) 三个构建步骤 API19 87s、API21 119s、API28 127s，共333s。改为同运行一个 producer，目标 gross 可避免重复步骤约206–246秒/次（3.4–4.1分钟，未扣下载/上传/等待；**不是实测节省或账单**）。三 API 实际旧测试不减、每次新鲜 guest，artifact 用明确 run/attempt/merge tree/variant/APK+test digest 及 producer 状态绑定，错误/缺失立即红。媒体 fixture 不随意跨来源混用。Settings 比较链历史 paired build 四次507s，Recommendation 两次219s，都是候选重复建设点，待逐项证明配方与身份一致再改。
* 路径 planner 先 shadow 模式：`suppress_jobs=false`，同时记录预期计划及实际运行/未运行差异，不改变当前 Workflow trigger 或任何 required 判定。将共享基础模块、Gradle/SDK/CI workflow、公共资源、测试工具、间接依赖及无法解析的文件/rename/不完整 diff 视作保守扩域，不用只看目录名猜影响。审计有效期足够、无漏选/假绿控制、同源证明后方可提出实际调度变更；明确每项 skip 的原因，不将“计划”变成“已运行”。

### D 可信证据、合并及发布安全

当前各 host report/JUnit 可能在后置 fixture gate 验完前产生 PASS；以 job 原 rc、所有后置 gate、严格完整的 terminal receipt 与可信身份共同作为最终判定，不信孤立 `status.json`。统一协议需区分 product assertion、test harness、已证明的 pre-product infrastructure、external service、timeout/cancel、UNKNOWN。尤其原 `INFRA_FAILED` / 缺失报告只说明证据不足，不能自动归为 infra。未来独立受信任判定只接受固定 source/test identity/run/attempt/merge SHA/variant/ABI/完整方法/postgate/artifact 摘要，拒绝缺失/重复/冲突/伪造收据；任何 UNKNOWN、required 未运行、取消、证据过期要阻塞。最多一个明确合规的**实际 pre-product infra** 重试可考虑；已开始产品行为、任何原红或超时/未知结果禁止自动重放洗绿，特殊既有 KitKat 办法先保持原样。

**统一结果状态（维护者 §5 要求）**：`PASS`、`PRODUCT_FAIL`、`INFRA_FAIL`、`FIXTURE_FAIL`、`TIMEOUT`、`FLAKY`、`NOT_RUN`、`NOT_REQUIRED`、`CANCELLED`。含义：

| 状态 | 证明标准及合并边界 |
| --- | --- |
| PASS | 确认实际测试及全部必需前后置 gate、身份和证据均通过，且为当前合并候选。 |
| PRODUCT_FAIL | 已有证据证明真实产品行为失败，原红保留；阻塞。 |
| INFRA_FAIL | 有明确原始基础设施失败证据；不是仅凭报告缺失，阻塞。只有确证发生在产品行为前的合格情形才允许既定一次受限重试。 |
| FIXTURE_FAIL | 已证明夹具、测试工具或测试代码本身错误，修夹具并保留原行为断言；阻塞。 |
| TIMEOUT | 原预算触达且未取得必需终态；阻塞，不自动归为 INFRA_FAIL。 |
| FLAKY | 同一冻结构建在受控、可追溯的独立复验中确证非确定性；原结果保留，仍阻塞，不能以后来 PASS 洗去真实红。 |
| NOT_RUN | 明确应执行而实际未执行；阻塞且不计成功。执行与否无法证明时标 UNKNOWN/UNVERIFIED。 |
| NOT_REQUIRED | 受信任的已批准范围契约明确此项不适用，记录依据，不计成功；不能把 required 项的缺失或任意 skipped 改称 NOT_REQUIRED。 |
| CANCELLED | 实际取消，原结果和已有现场保留；必需项不满足时阻塞。 |

`UNKNOWN` / `UNVERIFIED` 是证据不明时的阻塞标记，不是绿色结果或擅自新增通过类型；外部服务的确证原因作为分类证据附记，不因来源外部就自动放行。优先保留原始 rc、故障阶段与证据，不用推测替换真实分类。

现有 [main 分支公开元数据](https://api.github.com/repos/cyq114514/Re-BiliTerminal/branches/main) 显示 protected=false、保护未启用、Required Checks contexts/checks 为空；[可见规则集](https://github.com/cyq114514/Re-BiliTerminal/rules/28765020) 为disabled、只含删除/非快进规则。管理保护详情 API 403，完整管理员设置不可核验，**不能宣称已有强制 Required Checks/Rulesets/merge queue**。当前维护者与 Agent 串行合并规则仍要执行；如采用受信任稳定 gate、最新基线、过期审核失效或合并队列/等效门禁，需要事先维护者批准；不对不可用权限作规避。

**P0 发布/签名隔离**：[ci.yml](https://github.com/cyq114514/Re-BiliTerminal/blob/88fffb55d81257e561c4df842e80d8e2be286285/.github/workflows/ci.yml) 把普通 PR / 手动测试包（含正式签名和凭据）/ tag 发布 / Pages / Netlify 混在一处，存在任意候选 ref 和生产权限边界需收敛的风险。未读取、输出或尝试使用真实秘密，未执行发布、更新站点或触发签名包。应首先把无凭据、只读的诊断入口与受保护的加密私人 QA / 发布入口分离；固定经批准的 source SHA/tree、受信任工作流/环境、最小权限、产物签名/包名/versionCode/版本/覆盖安装身份核验。保留官方 signer、包名、版本码与用户数据的覆盖安装行为，已有加密私人可覆盖 QA 交付须原子迁移；同 tag 精确再发布只能由维护者明示批准并核对精确源/产物，Pages/Netlify 原发布节奏不提前改变。先用无真实凭据的模拟控制与审核证明，达到门禁后才允许独立批准下的真实 QA/发布，不以“CI 迁移”为由提前发布 v1.7.0。

### E 统一模拟器预检与退场

现有仓库 `scripts/ci-isolate-emulator.sh`、`scripts/ci_emulator/` 已有严格 serial/API/AVD/offline 预检及失败证据，但普通入口期望 ABI 的显式校验有缺口。多个入口还手工实现 AVD 清理、KVM、local server、等待与报告，可能重复/漂移，Standard report 与 KitKat 特殊 retry 不宜一次耦合改写。

Phase1a 只补普通 Standard 的 expected ABI 及明确预检失败输出，原 Android19 特殊 retry 行为不变；现为本地专项候选，不宣称已合并或已通过 Android。后续公共 runner 由唯一负责人统一，但逐个入口证明精确 API/serial/ABI/AVD/profile/geometry、无账户/无生产流量、新鲜数据、端口/锁/后台任务退场和有界时间；仅允许已证实本机服务恢复或设备未开始产品行为前的一次合格重试，实际失败仍红。旧不受控 adb/AVD 锁和端口异常要保留原故障记录，不借公共化消掉关键的 API19/21/28 以及报表条件。

## 5. 实施路线与进度清单

顺序以风险优先，允许对不相交的文件/模块并行准备；同一 runner/合并树串行推进。每阶段单独 PR，可回滚，独立审核，真实相关 CI 完成且最新 main 组合证据完整才能合并。当前只记录审计、待验候选及已观察的自然运行，不代表下面路线已实施。

| 阶段 | 优先 | 任务与验收 | 当前状态 |
| --- | --- | --- | --- |
| 0 | P0 | 全量 Workflow/历史成本/分片/复用/协议/安全/预检审计；固定 SHA、失败列表与限制 | A–E 已独立审计；本文待独立文档审核 |
| 1a | P0 | 普通 Standard expected ABI，保持原设备/网络/前置 gate；宿主正负控制 + 实际 AVD；KitKat 特殊 retry 不变 | 本地专项进行中，Android 未运行 |
| 1b | P0 | 无凭据 CI 与签名/发布生产权限隔离、加密私人 QA 原子迁移；无真实秘密的正负/错 ref/误触发控制；维护者批准的受保护入口 | 设计待审核，不实跑发布 |
| 1c | P0 | 原执行进度和结构化失败证据流、统一外层/内层预算与清退，R2 round tail 的独立维护决策；公共 runner 单一写入负责人，明确真实 product/fixture/infra/TIMEOUT/UNKNOWN | R2 源级已审、实际 Draft 见第6节；其余待推进 |
| 2 | P0/P1 | HiWear、Clannad、player/ART/Offline 等独立根因及 strict 诊断；分片试点保持所有真实方法、独立 fresh guest、后置证据和聚合严谨 | 实际红仍在，不能假绿；未完整实施 |
| 3a | P1 | Short 3 lane 复用一次 unsigned pair；同树/attempt/ABI/digests 验证，缺失错配/重放控制；Settings/Recommendation 独立评估 | 未实施；已有可测量的节省假设 |
| 3b | P1 | risk planner shadow，计划与实际对比，fail-closed 未知/传递依赖；落实传递依赖后才考虑分流、完整夜间与 release 回归 | 未实施，不抑制现有 job |
| 4 | P0/P1 | 独立可信最终 verdict、固定 required gate、串行最新 main 验证/过期审核、高风险批准、独立审核规则；如需权限或付费资源先确认 | 当前服务器强制门禁不可宣称，待方案批准 |
| 5 | P0 | 同构建至少10轮实际重复与完整设备/播放器/视觉/历史 Bug/RC 验收；升级前后统计与真机待验；私人覆盖测试包待单独安全交付条件 | 未开始最终验收；禁止发布 |

任务清单（每项可单独跟踪）：

- [x] 基线固定、最近20/50实际运行与失败 Job 日志、成本分母、源码/规则边界。
- [x] 识别可复用的现有构建/预检/完整报告/严格设备契约，明确缺口。
- [ ] 1a 普通 Standard ABI exact source 审核、宿主控制与真实 AVD。
- [ ] 私人签名 QA / release 权限隔离、模拟测试、独立审核及维护者批准。
- [ ] 原执行脱敏进度/终态证据流及公共 runner，原始 red/postgate 不改变。
- [ ] 将 round tail CI-only 改动独立推进，实际 qualified tail 的正负设备验证；旧 red 原证据保留。
- [ ] HiWear/Clannad/离线/Sort/Rotary/ART/AU 各根因实证复现与适当修复，避免互相覆盖。
- [ ] Short 构建复用，三 API 仍真实测试；其它重复配方评估与有证据节省测量。
- [ ] 分片原方法/skip/postgate/同源覆盖等价验证；完整 fresh guest。
- [ ] Planner shadow `suppress_jobs=false`，覆盖间接依赖、未知路径、旧基线、rename 与错误 diff。
- [ ] 统一 verdict、标准化 Job Summary、错误类别/证据和签名权限，维护者确认强制门禁。
- [ ] 同构建10轮、全设备完整回归、最小真机验收说明、最终成本对比、正式 RC 验收；私人可覆盖包按授权；不自动发布。

## 6. 基线后独立观察（2026-12-31 08:27 UTC）

[#329](https://github.com/cyq114514/Re-BiliTerminal/pull/329) 仍 Draft，head `d28c260265d58910c29e0ab45b5bb1d75833ccba`，候选合并 commit `daaf700d3dd8ce61b97a0f6a966b22302bbcc8df`，base 仍为上文固定 main。此前真实 Standard timeout 仍保留。

- [Standard 52927285389](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52927285389) 已真实成功，四设备、JVM、Debug、规范和 cache pilot 通过，签名/发布/站点 skipped。圆屏 [job163862150533](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52927285389/job/163862150533) 报告99 tests、0F/0E/1skip、306截图、1496.8s 测试耗时。原 shell 开始08:00:25、instrumentation rc0 结束08:26:00，间隔本身小于1650s，**没有证明实际 qualifying tail 被触发**；回执内容未独立读取。只能证明该最新候选完整普通圆屏通过。
- [Indexed 52927285397](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52927285397) API19/21/28 全成功。
- [Legacy 52927285408/job163862293153](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52927285408/job/163862293153) API19/28 成功，API21 红：square180 verified，round180 recommend title gate AssertionError（HiwearLegacyAutomaticContract:738,228,139,95；物理480×800，score100,13，late0）。这不是已确认的 ART GC 或 NPE；保持原 title/截图/实际触摸断言。根因 UNKNOWN。
- [Short 52927288142](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52927288142) API21/28 通过，API19 在该次核对时仍在跑；Advisory [52927285416](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52927285416) success 仅建议；Watch acceptance [52927285401](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52927285401) 原条件 skipped。

尚未合并或批准发布；补充观察不改变上文20/50的历史分母，不以后续绿抹除原红。

## 7. 验收与持续监测

**维护者的阶段性效率/可靠性目标（§11）**：普通功能 PR 墙钟耗时 10—15 分钟、高风险 PR 20—30 分钟；长期滚动统计的基础设施失败率低于 2%；必要测试证据完整率 100%。四项均为目标、目前未达到的部分不得写成已达标，不是缩减覆盖或放行阈值。分别明确窗口及分母：滚动基础设施失败率按已实际执行且严格证实的基础设施失败与实际执行总次数统计，未知/取消/未运行另列；证据完整率按实际适用的全部必要证据项中完整、身份匹配、终态有效者统计，未运行或缺失不计完整。保持与第3节统计的范围/口径区别，前后比较采用相同口径，不能因 UNKNOWN 改名或取消漏计而假降失败率。

1. 每个 PR 提交精确 base/head/synthetic merge SHA、tree、测试对象、variant/ABI、run/attempt、实际执行方法与预先声明的必需项；验证原始失败版本确实可红、真实修复后可绿、无欺骗后置门禁。
2. 宿主负控制覆盖错源/错签名目标/错设备、失效/过期/缺失/重复/冲突证据、部分 XML、旧 artifact、错误 ABI、跳过必测、native crash、死进程/锁/端口、断网/超时/取消、重复/失败 job、恶意或无效触发参数、影子分流漏选；所有应红/UNKNOWN，不得通过。合法原通过路径须真实通过。
3. 分片、runner 与调度改造先用**同一冻结构建至少 10 轮**观察稳定性、故障分布、每个必需方法和后置证据完整性，对比未改原方案；记录实际 attempt 与取消、失败分类、P50/P90、累计 Runner 秒/产物大小（区分墙钟与费用），不只追求一次全绿。无同一 build 的复现不能称确定 flaky 或产品修好。
4. 最终固定最新 main 运行完整 Standard 四设备及 opt-in 必需真实方法、API19/21/28 Legacy/Indexed/Short、IJKPlayer 初始化/释放、AU/DASH/MP4/seek/缓冲/生命周期/缓存/断点续传/弱网与更多专项（HiWear/设置/图片选择/评论回复/播放速度无极调音/直播/官方与第三方番剧/登录态/Vinland 历史彩蛋与 Clannad 等），覆盖圆/方小设备、1.0/1.5/1.8、安装与覆盖、Debug 与适用的无凭据 Release 验证，并提供视觉 baseline 差异、实际关键触摸/回执、性能与首帧/seek/缓冲/内存数据。保留各层 raw evidence。不能在低版本运行的项目明确 NOT COVERED 及人工/真机方案。网络真实大会员/CDN、HiWear真实登录、物理表冠与真机外放同步须独立验收，不把外部服务波动挡全部常规 PR。
5. 最终发布阻塞项真实全绿/明确待验，维护者确认后再按保护机制提供一个加密、私发、覆盖安装的测试 Release。校验官方 signer、包名、versionCode、ABI/SDK19、保留用户数据；不提前正式发布、不将凭据写进仓库/公开日志/产物、不自动升版本或改站点节奏。
6. 进度更新只写 VERIFIED / SOURCE GO / IN PROGRESS / FAILED / NOT RUN / UNKNOWN / BLOCKED 等有证据的状态；最终完整报告包括覆盖范围、局限、真实前后成本比较、已/待合并 PR、剩余问题与真机验收，不做假绿或账单承诺。

## 附录 A：Standard 50 次已完成样本的 36 个失败 Job（追溯表）

除标明宿主规范外，失败 step 为“启动 AVD 并执行 UI 冒烟”；完整 JUnit failure / LiveResync early assertion 不预判产品、夹具或基础设施根因。以下是实际首要失败摘要（多方法失败列在同一 job）；原日志是唯一完整来源。秒数为 Runner elapsed，合计41,497秒。

| run/job（实际链接） | Lane | Runner 秒 | 原失败证据（摘要） |
| --- | --- | ---: | --- |
| [52921653437/163843946232](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52921653437/job/163843946232) | 小屏 API26 | 829 | Rotary detail/comment 灵敏度与隐藏页隔离断言 |
| [52921653437/163843946244](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52921653437/job/163843946244) | 圆屏 API30 | 1596 | OfflineFeed overlap-first；入口与高层/归属不明窗口重叠 |
| [52917482078/163830282957](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52917482078/job/163830282957) | 圆屏 API30 | 1803 | TIMEOUT：instrumentation 1650s 截止，rc124；IME rc0；终态未完成 |
| [52916368330/163826697355](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52916368330/job/163826697355) | 圆屏 API30 | 1668 | HiWear attachment 方屏100 / 圆屏180；各68次采样、exact=0 |
| [52911219349/163809572707](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52911219349/job/163809572707) | 标准 API29 | 1204 | HiWear manualReadOnlyRoundAtHighScale |
| [52907643849/163798113525](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52907643849/job/163798113525) | 方屏 API30 | 1309 | PlayerMoreSort scale180 recreation：新可见窗口未满足门禁 |
| [52897376658/163764400335](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52897376658/job/163764400335) | 标准 API29 | 899 | Clannad 退出 pending=attached |
| [52897376658/163764400430](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52897376658/job/163764400430) | 方屏 API30 | 1296 | HiWear attachment 方屏100；67次采样、exact=0 |
| [52891619523/163745705453](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52891619523/job/163745705453) | 小屏 API26 | 159 | LiveResync 物理输入 active-window 归属断言 |
| [52891067860/163743921809](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52891067860/job/163743921809) | 标准 API29 | 1065 | Clannad 退出 pending=attached |
| [52874870290/163690173910](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52874870290/job/163690173910) | 圆屏 API30 | 1614 | OfflineFeed overlap-first |
| [52871838989/163680080202](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52871838989/job/163680080202) | 小屏 API26 | 144 | LiveResync 物理输入 active-window 归属断言 |
| [52869135708/163671022036](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52869135708/job/163671022036) | 圆屏 API30 | 1715 | HiWear attachment 方屏100；68次采样、exact=0 |
| [52868611486/163669166544](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52868611486/job/163669166544) | 标准 API29 | 959 | Clannad 退出 pending=sample-timeout |
| [52867991562/163667050931](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52867991562/job/163667050931) | 圆屏 API30 | 136 | LiveResync 确认按钮未达到安全物理触摸目标 |
| [52864249840/163654290327](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52864249840/job/163654290327) | 圆屏 API30 | 170 | LiveResync 确认按钮未达到安全物理触摸目标 |
| [52864249840/163654290341](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52864249840/job/163654290341) | 小屏 API26 | 140 | LiveResync 物理输入 active-window 归属断言 |
| [52849981653/163605853805](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52849981653/job/163605853805) | 小屏 API26 | 822 | Rotary detail/comment 灵敏度与隐藏页隔离断言 |
| [52849981653/163605853883](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52849981653/job/163605853883) | 圆屏 API30 | 1638 | PlayerMoreSort scale100 recreation |
| [52844367959/163587046367](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52844367959/job/163587046367) | 圆屏 API30 | 1603 | HiWear 圆屏180 owner exact=0；原报告2个失败，另一项精确方法未证实 |
| [52822377784/163512409598](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52822377784/job/163512409598) | 圆屏 API30 | 1737 | HiWear attachment 方屏100 |
| [52805379906/163454574175](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52805379906/job/163454574175) | 圆屏 API30 | 1583 | OfflineFeed cache retries/release 断言（原栈229,69） |
| [52805379906/163454574176](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52805379906/job/163454574176) | 方屏 API30 | 1295 | HiWear attachment 圆屏180 |
| [52760395051/163299373183](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52760395051/job/163299373183) | 宿主规范 | 101 | 宿主源码契约陈旧文本断言：test_post_failure_capture_does_not_replace_actual_fixture_verdict |
| [52754021019/163279103859](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52754021019/job/163279103859) | 圆屏 API30 | 1768 | HiWear attachment 方屏100；67次采样、exact=0 |
| [52746009897/163252089700](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52746009897/job/163252089700) | 小屏 API26 | 260 | UNKNOWN：instrumentation rc255；IME rc0；未取得有效终态 |
| [52733777385/163210872011](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52733777385/job/163210872011) | 方屏 API30 | 1327 | SettingsHomeLayout 实际搜索/触摸断言 |
| [52733777385/163210872047](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52733777385/job/163210872047) | 标准 API29 | 962 | SettingsHomeLayout + Clannad 退出 sample-timeout |
| [52733777385/163210872132](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52733777385/job/163210872132) | 圆屏 API30 | 1770 | SettingsHomeLayout 实际搜索/触摸断言 |
| [52721758293/163170160872](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52721758293/job/163170160872) | 标准 API29 | 1093 | SettingsHomeLayout 实际搜索/触摸断言 |
| [52721758293/163170160942](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52721758293/job/163170160942) | 小屏 API26 | 808 | SettingsHomeLayout 实际搜索/触摸断言 |
| [52721758293/163170161045](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52721758293/job/163170161045) | 方屏 API30 | 1328 | SettingsHomeLayout 实际搜索/触摸断言 |
| [52721758293/163170161053](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52721758293/job/163170161053) | 圆屏 API30 | 1695 | SettingsHomeLayout + HiWear attachment 方屏100 |
| [52707753163/163123351790](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52707753163/job/163123351790) | 圆屏 API30 | 1756 | HiWear attachment 方屏100；68次采样、exact=0 |
| [52699682349/163096993396](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52699682349/job/163096993396) | 圆屏 API30 | 1725 | PlayerMoreSort scale180 recreation |
| [52689464851/163063433173](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52689464851/job/163063433173) | 圆屏 API30 | 1520 | HiWear attachment 方屏100；68次采样、exact=0 |

完整50次 Standard 运行 ID（按创建时间从近到远，固定样本；新运行不混入）：[52921653437](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52921653437)、[52917482078](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52917482078)、[52916368330](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52916368330)、[52911219349](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52911219349)、[52907643849](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52907643849)、[52905160326](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52905160326)、[52899856055](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52899856055)、[52899450471](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52899450471)、[52897376658](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52897376658)、[52891619523](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52891619523)、[52891353768](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52891353768)、[52891067860](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52891067860)、[52890734149](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52890734149)、[52886959644](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52886959644)、[52886645275](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52886645275)、[52886440306](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52886440306)、[52885968618](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52885968618)、[52880769968](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52880769968)、[52878641541](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52878641541)、[52877331397](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52877331397)、[52874870290](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52874870290)、[52871838989](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52871838989)、[52869135708](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52869135708)、[52868611486](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52868611486)、[52867991562](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52867991562)、[52866006901](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52866006901)、[52864249840](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52864249840)、[52863692427](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52863692427)、[52857465159](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52857465159)、[52849981653](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52849981653)、[52844367959](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52844367959)、[52822377784](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52822377784)、[52816114915](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52816114915)、[52805379906](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52805379906)、[52767138824](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52767138824)、[52760395051](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52760395051)、[52754067245](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52754067245)、[52754021019](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52754021019)、[52752791211](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52752791211)、[52746009897](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52746009897)、[52744581350](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52744581350)、[52744464166](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52744464166)、[52743151103](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52743151103)、[52740093655](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52740093655)、[52736727032](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52736727032)、[52733777385](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52733777385)、[52721758293](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52721758293)、[52707753163](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52707753163)、[52699682349](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52699682349)、[52689464851](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52689464851)。

参考现有仓库规范：[AGENTS.md](https://github.com/cyq114514/Re-BiliTerminal/blob/88fffb55d81257e561c4df842e80d8e2be286285/AGENTS.md)、[CI 与自动化测试](https://github.com/cyq114514/Re-BiliTerminal/blob/88fffb55d81257e561c4df842e80d8e2be286285/docs/development/ci.md)、[测试指南](https://github.com/cyq114514/Re-BiliTerminal/blob/88fffb55d81257e561c4df842e80d8e2be286285/docs/development/testing.md)、[UI 测试](https://github.com/cyq114514/Re-BiliTerminal/blob/88fffb55d81257e561c4df842e80d8e2be286285/docs/development/ui-testing.md)、[Standard 设备矩阵](https://github.com/cyq114514/Re-BiliTerminal/blob/88fffb55d81257e561c4df842e80d8e2be286285/scripts/ui/prepare-matrix.py)、[Standard device runner](https://github.com/cyq114514/Re-BiliTerminal/blob/88fffb55d81257e561c4df842e80d8e2be286285/scripts/ui/run-on-device.sh)、[报告](https://github.com/cyq114514/Re-BiliTerminal/blob/88fffb55d81257e561c4df842e80d8e2be286285/scripts/ui/make-report.py)、[隔离预检](https://github.com/cyq114514/Re-BiliTerminal/blob/88fffb55d81257e561c4df842e80d8e2be286285/scripts/ci-isolate-emulator.sh)。所有外部链接指向公共仓库固定源码、工作流运行或 Job；未包含内部环境、真实账户、签名密钥或私密资料。
