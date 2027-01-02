# 同一个原始 APK 产物的十轮试验：尚未运行
基线 `545c096d58a089ac8bfb881b3a0c402c4f9fe75c`，tree `ca65a0391efa2f2420630293719fcd874dd507c3`。只读原型，不是工作流或门禁。没有真实运行，也不报速度或稳定性改善。

## 为什么现在不能直接开十轮
- 既有 `ci_verdict/shadow.py::artifact` 和 R7 的 `collector.py::verify_trusted_round_witness` 要求 APK 的生产 run 等于消费 run。R7 的聚合器要求不同轮不能使用相同的 (run, attempt)，而且把 **APK artifact ID** 和 **设备证据 artifact ID** 混在同一个跨轮排重集合。跨轮只比较 subject、variant、recipe、app/test 内容摘要，不比较原始 ZIP 和原始生产 ID。
- 所以「同一构建」不能通过每轮重新编译、重新上传、重写生产身份、十次 Actions rerun 或放宽去重来模拟。即便相同 APK 哈希，重传也不是原始 artifact。不能把一个标准圆屏 job 拆作十轮；一次成功也不能替十轮。
- 该提交上的 15 个 workflow 没有一个调用 ui_shards。GitHub run/job/artifact 元数据能证明平台记录了哪个作业、上传了哪些字节，不能证明某台 guest 实际安装并执行了这两个 APK，也不能独立证明 boot_id/QEMU 会话。APK 中的自述、日志中的自述或来自候选分支的签名均不能补足这条链。
- Standard CI 仅在 PR 输出无私密凭据的 Debug build subject，主分支同名归档不能假定也含该 subject。工具只支持同仓 PR 的这一种归档；正式签名、QA、Release 和 KitKat 专用产物均不适用。

## 已实现的窄接口，不改变 R7
- `cohort_inputs.observe_archive`：控制器在可信目录从审定清单读取不可变 pin，使用现有 `ReadOnlyGitHubClient`。六个接口读取（含下载；线上底层可能另有存储跳转）：Git commit（tree 与顺序 base/head parents）、生产 run 的指定 attempt、生产 job、artifact 元数据、该 job 日志、原始 ZIP。复用 Phase 4 的上传 step 窗口、日志 ID/大小/SHA、受限 ZIP 和 Debug subject/两个 APK 摘要校验。artifact 过期、替身或不明确时停止；不从 JSON 获取 URL、不触发任何 Actions。观测时钟由操作方提供 UTC；真采集必须用可信当前时间。即使全部匹配也只得出 `archive_bytes_matched`。固定 pin 的身份和值必须非零且三个产物摘要互异；生产 job 的 workflow 名、时间窗须与 run 一致。若 producer attempt=2，其首轮原因仍须另证。实际 recipe、受信任 workflow blob、执行环境完整性必须另证。
- `inspect_ledger`：将独立预约的十个 device run 与冻结 producer 分开核对。安装包唯一 ID 可重复引用；消费 run、job、device 证据 ID/原始 ZIP 摘要和 guest boot_id 不得跨槽复用。runner 名称、局部 PID 不是唯一身份。受保护观察器给出的临时 runner 会话摘要也必须唯一，不能以机器名称代替。设备 ID 与 profile（分别为 round-watch / wearos_small_round）、API/ABI、policy 摘要与原始 pair/source/recipe 任一不符都记录问题。只汇总十轮首个 workflow attempt，保留首个非通过记录（含后续重试成功）；第二次执行不作为稳定首轮通过，且不会进入通过计数。表格记录缺失或任何失败均不放行。
- 账本可接受模拟记录；`inventory_consistent` **仅为引用关系一致**。即使全 40 项均一致，`real_rounds_verified=0`，设备验证、审核就绪与合并授权均为 false。它不读取 R7 的 ready 标志，不将输入作为 `trusted_witness`，也不替代对 R7 原始 XML/媒体/收据的重算。没有在线消费证据下载/见证器集成。

## 下一轮协议，仍需独立评审
1. 用带版本的新 envelope，旧版继续原样评估且 fail closed，不自动升级/填充字段。分开 `frozen_build`（repo ID、ordered base/head/merge/tree、可信 workflow ID/path/blob、run/attempt/job、artifact ID/原始 ZIP SHA、app/test SHA、variant、工具链/依赖/recipe 内容摘要）与 `consumer`（冻结构建引用、policy、轮次与 lane、平台 run/attempt/job/runner 会话、设备证据 ID/ZIP SHA/内部文件树摘要、guest 启动与执行时间、逐次原始失败/重试收据）。不得拿 zip SHA 当内部清单摘要，也不得拿 producer ID 当 consumer ID。
2. 从受信任基线和独立控制器认定 producer/consumer workflow 身份。消费 job 外部或受保护的 host observer 独立观测 server job 身份、每次启动的宿主实例/进程起始值、guest boot_id、安装前后及测试后身份、实际安装的两个 APK 字节摘要；验证者独立连接服务取回原始证据。候选脚本不得写见证器、选择预期摘要或持有认证凭据。没有这种隔离就保持 NOT_RUN/UNKNOWN；不能把 `INDEPENDENT_WITNESS_AUTHORITY_WIRED` 手动置真。
3. 版本适配需同时覆盖 v1 artifact 绑定、v2 sharded evaluator 与 R7 的收集/聚合，不能单改一行 producer_run 相等或忽略 duplicate。新协议仅允许**预注册那个** build artifact 被重复引用，设备 evidence 仍一轮一份；所有授权来源、recipe 和 producer job 精确匹配。变化后重复运行旧协议全部负例，覆盖“同字节换 ID/换生产 run/换 recipe”、“换 lane/attempt/设备证据”、“删除首红并换一轮”及“缺方法/后门禁”。
4. 审核最新冻结源与 gate；受保护脚本变化转受控 CI 验证。根源未知不归 INFRA；confirmed pre-install infra retry 仍按原协议至多一次、保留首次 raw 包且全新 guest。重试成功可以解释原因，但不制造普通 PASS 或计作 uninterrupted round。

## 真实试验的排期与验收（全部 NOT_RUN）
1. **登记、构建**：先登记候选、控制器、镜像版本、方法/门禁清单、拓扑、预算及十个有序轮次。用受信任调度系统在知道结论前把 run ID（第一次 attempt）绑定到对应槽；未启动记 NOT_RUN，中断/取消/失败保留，不挪用相邻 PR。冻结同一个标准无签名凭据的 Debug APK 对与原始 GitHub artifact ID；重验 SHA、recipe、工具链、依赖和足够的留存期。任一变化，旧队列留档，新试验单独算。预算/留存不足暂停，不冒名沿用。
2. **测量选片**：先做短期独立探索，不计入后面的十轮。每个试跑轮同一原始 pair、相同 API30 圆表配置，比较 monolithic 98 项与 3 分片（64/6/28）和 4 分片（34/30/6/28），整类执行不共享 guest。轮内轮换提交顺序，同一 runner 池、相同并发上限；记录排队、镜像和 AVD 冷启、APK 安装、instrumentation、后置校验、上传的实际秒数，最长分片与全部 runner 秒数均报告。若 4 分片的配对墙钟或尾部改善不能抵消额外启动成本，默认 3；二者都不改善则保留整套。不把脚本预算当测量值。
3. **冻结后连续 10 轮**：每轮在相同机器类型/系统映像上独立跑整套 + 已选分片，以 core CI 串行合并策略允许的并发压测；不改变原来整套门禁。3 分片=至少 10×4 = 40 个独立 round-watch guest 作业，4 分片=至少 50 个；探索及失败重试另外列出。每轮核对 21 类、98 个方法集合、41 个必测、唯一允许跳过项及理由、10 个后置门禁、14 种原始证据和两边所有终态；源清单若变化，重新冻结。分片统计相加不可掩盖不同名方法一缺一重。原始 XML、屏录/截图、logcat 按现有校验器复验；保留首次失败与失败所在步骤，同 SHA 的另一次绿不能覆盖。
4. **其余矩阵**：同一标准 pair 在每轮保留方表 API30 (wearos_square)、小屏 API26 (Nexus One)、标准手机 API29 (pixel_2) 三个完整基线作业，加上圆屏 API30 (wearos_small_round)，全部 x86。故标准四设备共至少 70 或 80 个作业，非 70/80 轮。对 1.0/1.5/1.8 单列每个既有场景的实测截图、断言/测试 ID、退出状态；scales 是覆盖维度，不是轮次数。若所需组合在当前契约不存在，明确 NOT_RUN，不能用某个 case 在别的设备上通过代替。
5. **播放器兼容专项另算**：保留 indexed DASH 的 API19/21/28、既有 AU/CORE fresh guest/形态、IJK、MP4、cache、断点续传，以及 Vinland/Clannad 现有验收。专用 `-PkitkatIjkTest` recipe 如与标准 Debug 不同，固定自己的 producer/archive/pair，一份跨十轮消费并独立出表，不声称与标准同一二进制；不改变已规定的 Release/RC 验收。不同方案、不同 device image 或插入产品修复都重新立项。
6. **结果**：按槽披露 ok/red/missing/skip/infra-retry 和首红，附 run/job/attempt、原始 digest/时效、JUnit 清单差、p50/p95（nearest rank，n=10 的 p95 即最大值）、逐轮 wall 配对差、总 runner 分钟及队列时间。十轮的 0 次 infra 失败仍不能证明长期故障率 <2%；保留真实滚动分母另报。必要证据不完整，或来源无法独立证明，一律保持 shadow；无正式发布/部署/签名或 ruleset 操作。

宿主回归：`python3 -B -m unittest discover -s scripts/ui_shards -p 'test_*.py'`。删除本提交即可撤回上述旁路与文档，原 R7、生产矩阵和门禁不受影响。
