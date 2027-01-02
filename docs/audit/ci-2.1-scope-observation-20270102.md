# CI 2.1：范围调度与构建复用的实测（2027-01-02）

**决策：保持 shadow，不启用减测。** 在 #368–397 的 30 个 PR 中，27 个能比对的计划全是 FULL。没有一个 LIGHT 或 TARGETED 样本能回答“按此规则少跑会不会漏测”。同一包在一次运行中供多设备复用已有独立、可量化的效果；它和降低覆盖率是两件事。

[逐 PR、run、job、时间窗及摘要](ci-2.1-scope-observation-20270102.json)。参照源码 `545c096d58a089ac8bfb881b3a0c402c4f9fe75c`；未修改 Planner、workflow、覆盖矩阵或门禁。所有合并/发布授权均为 false。

## 样本和证据边界

按创建时间取截至 #397 最新的 30 个 base=main PR，不按成败、Draft 或是否合入筛选；每个取查询时的 head，而非把每次 synchronize 都算一个 PR。查询该 head 的 pull_request 运行，每个均恰有一个 Standard，全部 Standard job 属 attempt 1。30 个候选均取 Standard Debug job 的真实 checkout，并用 GitHub Git commit 对象核验 SHA、tree 和有序双亲。Scope ZIP 只从同 head 的 advisory 读取，逐个比对服务端 SHA256，比较 scope 和 risk 收据中的 candidate；只和 Standard 对上同一 merge/base/head 且来自 opened/synchronize 等 Standard 可触发事件的计划比。7 个后来的 ready_for_review advisory 不覆盖先前记录。这里比较的是同一候选，不是合并时的有效绿灯；采集跨多个请求，不是原子快照。

- 27 份计划全部 FULL；0 LIGHT，0 TARGETED。理由可重叠：24 unknown、14 multi-commit-pr、12 ci-or-governance、5 shared、4 media。不要把含 documentation 的混合改动当成纯文档。
- #377（Standard 53170439069）、#374（53161444139）、#370（53170523735）身份回执是 SUPERSEDED / verified-base-drift。实际有跑 Standard，但没有该候选的范围计划；从调度比较的分母排除，保留在时长与总体结果分母，不用后来的 base 重造计划。
- 对专项按 workflow/run 和其一个实际 checkout job 绑定 merge；不是每个测试、APK 或设备的产品证据。没有查询所有重试/记录来声称可用于合并。

## 计划和实际分配

|27 个 FULL 提议的 Standard 槽|AVD 步 success|failure|进行中|步 skipped|未生成该设备 job|
|---|---:|---:|---:|---:|---:|
|圆屏|21|3|3|0|0|
|小屏|20|2|3|2|0|
|方屏|8|2|3|0|14|
|标准手机|7|2|2|0|16|
|合计|56|9|11|2|30|

- 名义 108 槽，实际分配 78，缺 30 个 job；2 个已分配但 AVD 步被跳过。成功是 GitHub job step 元数据，不等于证明整套设备契约。在该组中没有实际 Standard 设备超出 FULL 的四类，不代表针对未见过的变更能够安全减测。
- 280 个建议专项“PR × workflow”中 50 个有同 merge 的 checkout（workflow 汇总 36 success / 12 failure / 2 in_progress），230 个在该 PR head 的事件清单中未出现。例：计划要求的 27 次 Cache pilot 实际是 9 success / 18 skipped（独立统计，非 280 个专项）。这些是生产路径过滤/调度和保守影子计划的差异，不能直接算成 230 个产品漏测或节约的 runner。
- 例：[#371 的 Standard](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/53149911053)只分配圆＋小屏，圆屏失败；[#397](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/53253153455)分配四设备。在样本读取时尚有在途 job，后续可重采但不可覆盖历史快照。
- 30 个 Standard：15 success，12 failure，3 in_progress。用 27 个结束的 run（含 3 个无计划样本）统计：排除 skipped job，首个 job 启动至最后一个结束跨度中位 **1867 秒**，P90 **2048 秒**；每轮累计实际 job 秒数中位 **3519 秒**、P90 **5913 秒**，27 轮共 116316 秒。不含首个 job 之前的排队、其他 workflow 或计费倍率。P90 用 nearest-rank；27 个可比较计划中只有 24 个已完成（对应中位跨度 1896 秒）。

## 一次构建、多设备使用：单列观察，非跨运行复用

读取 settings 与 recommendation 工作流 job 列表及阶段时间。旧样本为仓库已有 ci_pair 性能表的 3+2 个历史 run；新样本为上述 30 PR head 中所有相应 workflow（另含 #370 两个红 run）。表内只对完整成功样本比较相同口径，旧/新不配对，不估算因果节约。

|专项目标|旧样本→新成功样本|每 run 的构建组|累计 job 秒数中位（旧→新）|首末 job 跨度中位，秒（旧→新）|
|---|---|---|---:|---:|
|Settings，4 设备|3→3|4 组 baseline+candidate+test → 1 个 pair producer，4 个消费者|1419→1102|426→464|
|Recommendation，2 设备|2→4|2 组 app+test → 1 个 pair producer，2 个消费者|591.5→525.5|318→366.5|

Settings：[53246752943](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/53246752943) 单个构建步 225 秒，四消费者通过；另两轮 173/176 秒。Recommendation：[53179697037](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/53179697037) 单个构建步 134 秒，两消费者通过。#370 两个失败 producer（53170523739 / 53170523747）是失败，不把短运行计为省时。旧样本含手动及 PR 事件、不同 SHA/运行镜像/缓存/负载；并行减少的重复工作不等于更短的总等待。

依据 scripts/ci_pair 和 #341 的既有协议：普通 Debug、带 kitkatWatchUiTest 的候选、Settings 固定 baseline、KitKat IJK 特化、unsigned/signed Release 不能互借。当前仅同一次运行复用；现有配对校验精确 commit/tree/有序父、角色与 Gradle 参数、实际工具链（AGP/JDK/SDK/Build Tools/NDK/CMake 等）、一次性 Debug signer、同 run/attempt 的成功 producer 与上传步骤、immutable artifact ID 和摘要、APK SHA256 及 staging 回读。#382/#384 所在系列针对 event base 与实际 checkout 双亲漂移；不会因 APK 内容相似就允许跨提交。复用证明不等于设备测试通过。

## 下一项实验（不触发新 CI）

1. 继续用自然到达的 PR 做连续观察；预先标注样本窗口、分层记录普通文档、单域白名单、公共/Gradle/Manifest、播放器/IJK/缓存/网络、CI 配置及未知路径。没有覆盖的分层标 NOT_RUN，不用造一个历史绿灯补齐。保留当前全部生产检查；schedule/RC 保持完整矩阵。
2. 先对最常缺的标准手机和方屏区分“实际需求缺口”和“FULL 策略过于宽泛”。对高风险/不认识的路径只给增加范围的候选，特别针对设置和播放器专项，不先删 job。待受信任回执、doc/TARGETED 对照、足够连续样本和漏选检查齐备再讨论小范围调度，当前 no-go。
3. 构建复用跟踪同时记录 runner 秒与用户等待：按 variant、缓存命中、同测试清单、相同硬件镜像分层，登记排队/串行 producer/下载和验证时间；用相同冻结候选与等价环境才做因果对照。跨工作流复用还需证明依赖、源码、工具链、签名与生产者完全一致，不从这些数据推导发布就绪或任何放宽。

回滚：仅移除本文及其独立样本；生产行为没有变化。
