# Phase 4：checks / JVM 执行凭据、CI 自身改动与签名边界

状态：**设计供评审；生产启用 HOLD**。源码快照为
`6f79d11dc7c09896be1f4c13442b88af37784678`（tree
`04465b3f10914494d8b0b40f111a228597c38f1a`；仅此提交源码复核，不代表实时管理员配置）。不创建第三套判定器，
不导入任何证明库，不修改工作流。本文件不能作为绿灯、证明、发布或管理员授权。

## 现有能力与缺口

* [采集器](../../scripts/ci_required_verdict/server_collect.py) 的 `_adapt_check`、
  `collect_pr_verdict` 已核对当前 base/head/synthetic merge/tree、run/attempt、
  job、步骤、上传身份和产物摘要。checks 的六项日志凭据与 JUnit XML 的
  checkout 日志只能得到 `UNAUTHENTICATED_LOG_ONLY`，状态仍是 UNKNOWN。
  `debug_pair`/`device_report` 的内部 PASS 仅代表现有产物内容契约满足。
  Stage 3 仍关闭；没有发布器，`publish_check_run=false`。
* [现有契约](../../scripts/ci_required_verdict/policy_spec.example.json) 用
  `repo_checks` 与 `junit_xml` 两个证据角色；不要把新凭据当作替代这
  两类原始证据的收据。R6 的受保护路径及 inventory 不得由 PR 调小。
* [现行发布](../../.github/workflows/ci.yml) 已检查官方签名指纹、包名、
  min/target SDK、版本、IJK 和教程资源，建立 Draft 并核对两个资产后才公开。
  **不要重新开发这些功能**。Gradle 仍与签名材料处于同一 job；终验远端
  资产检查数量、名称与大小，不等价于按资产 ID 回读并核对实际字节。
  [发布影子守卫](../../scripts/ci_release_guard/shadow.py) 永不授权。

### 最新基线的源码事实与保留行为

以下按 `6f79d11dc` 的工作流和脚本逐项核对；它们是**已有实现的源码检查**，
不是一次真实签名、发布或权限演练的 PASS。实际 Environment、Ruleset、权限及
凭据迁移未读取或变更，须由维护者另行核验。

| 已有实现（当前源码） | 尚未实现 / 迁移要保留的边界 |
| --- | --- |
| `ci.yml:release` 仅仓库内新建 `v*` tag 的 push，排除手动 tag、force push 与删除；串行发布；`needs: [build, checks, unit-test]`；同 tag 已有草稿或 Release 拒绝覆盖。 | 尚未绑定完整 RC 设备矩阵、可信 verifier、受保护生产 Environment；tag 上的候选代码仍执行，源码 `if` 不构成服务端隔离。保持现状不是批准正式发版。 |
| 普通手动 CI 已移除 `test-apk`；源码配置记录现有 `qa/*` 固定 commit/tree/branch、官方 signer 核验、仅加密 `.cms` 私发流程（见[现行 CI 文档](../development/ci.md)）。 | 独立 QA 路径的实际远端执行与覆盖安装为 NOT_RUN；不得撤销私测能力、恢复通用 `test-apk` 或添加普通 artifact 明文签名 APK。QA 也需与生产发布权隔离，另行审批，不自动公开。 |
| Release 现行 `app/build.gradle` 使用 versionName `1.6.1`、versionCode `20261221`、minSdk 19、targetSdk 26；[check-release](../../scripts/check-release.sh) 要求 tag 与版本一致（现有历史 fix 命名兼容不变），versionCode 严格递增，仅确认首个 Release 才允许例外。 | 本设计不变更任何版本号、签名或版本规则；当前签名身份与目标包规则继续作为迁移约束。 |
| Release 构建读取四项业务键与四项签名键，写入临时 `local.properties` / JKS 后运行 Gradle；不保存 release cache，最后 `always()` 清理。APK 的证书、包名、SDK、版本、IJK 集合、教程资源已核对；Draft 先验两项资产名与大小，最后公开。 | 真实隔离、独立执行证明、固定工具镜像、按 ID 回读远端资产内容尚未实现；不可把清理、签名校验或 Draft 可见性切换视为保密隔离/原子事务的证据。 |
| `pages-deploy` 每次成功 tag Release 后部署；`deploy-site` 使用 [部署记录器](../../scripts/site/should-deploy.sh) 对上次成功 tag 之后累积 4 次发布判断（含当前，非总数取模）；可信 main 显式输入允许两者手动刷新，取最新 Release。 | 迁移应保留记录缺失/被撤销时的保守部署、同 tag 不重复自动部署、显式手动刷新及失败报告。自动路径当前检出 tag 源码，尚未迁移到独立可信 main 控制器；真实站点部署 NOT_RUN。 |


## A. 新凭据由谁产生

决策：先做**受信任的外部执行控制器**的一条无特权、仅影子试验通道。
GitHub App 身份可以证明“谁发布了结果”，不能独自证明“什么程序执行了测试”。
GitHub job 的日志、checkout 后的 HEAD、候选生成的 JSON、候选给自身输出做的
attestation，以及从同一 runner 上传两份一致文件，均不能替代独立执行凭据。

| 角色 | 输入 / 输出 | 不得持有什么 |
| --- | --- | --- |
| 调度与验证服务 | 依据独立只读 API 按数值 repo/PR/run/job ID 固定当次 Git 图、有效工作流与策略；先生成唯一 challenge 并建待处理记录 | 无发布权限；不执行候选脚本，不从候选读取 verifier 身份或公钥 |
| 隔离监督器 | 从独立只读来源取得同一候选，以只读文件系统和已固定镜像启动一次性执行器；监督进程生命周期、输入挂载、命令顺序、退出状态、资源终止及输出归档；关闭后由监督器生成证明 | 凭据/签名/判定通道不可进入执行器；不在候选进程/容器中自报事实 |
| 执行器 | 仅取固定输入，输出到本次独占临时区；只写指定构建与报告目录。每次从空状态开始；不使用可被 PR 预填的工具、Gradle/init、缓存或输出 | 无签名、发布、写仓权限或宿主 socket；不可修改受信策略、测试监督器或原始源码 |
| 只读采集器 | 用可信策略内独立登记的服务身份，通过维护中的标准验证器验证证明、身份与环境，再重算原始产物摘要；与调度记录双向匹配 | 不接受候选提供的信任根；不发布 check-run，不把“结构完整”当成“已认证” |

原输入树应来自独立解析的 `refs/pull/N/merge`，验证有序双亲
`[base, head]` 与 tree；不要拿最终合并提交替代当时 tested merge。
若 Gradle 或宿主测试确须写源码位置，先隔离到声明的 scratch 路径并验证行为；
做不到则维持 UNKNOWN，不能把整个 checkout 改成可写。所有间接执行依赖
（环境、构建插件、导入模块、工具链、测试启动器等）都需有受控来源；R6 清单
不是代码依赖闭包。受信监督器只证明自己实际观察到的事件。若 candidate 能在
同一 JVM 内替换测试监听器、伪造方法完成事件或写出假 XML，单纯再执行一遍
Gradle 也不能证明方法实际通过；该执行模型不得赋予 JUnit 已认证结论。

## B. 精确比较的数据契约（提案，不接线）

由控制面保留 **dispatch**，监督器生成 **execution**，归档器提供 **outputs**。
批准策略的制品与 issuer/subject/受信镜像的期望值在控制面固定，不能由
execution 自报后自证。原生 Git 对象用完整 SHA；内容摘要用明确算法与字节长度。

| 数据组 | 必需字段及约束 |
| --- | --- |
| 候选与策略 | repo 数值 ID、base/head 的 repo/ref/SHA、PR 号、有序双亲、merge SHA/tree、策略 blob 与策略版本、基准测试清单摘要、profile、受控 harness/image/toolchain/依赖摘要。采集前后重新确认。 |
| 两侧执行身份 | 分开记录源 Actions 的 workflow ID/path/blob、run ID/attempt、job ID、step 序号与名称，以及独立验证作业的 controller/worker/execution ID；后者不是前者的 step。只证明“独立复验”时，不得报告为“原 job 已被监督”。 |
| 时效与重放 | 服务生成的不可预测 challenge、不可复用 execution ID、签发/过期时间、启动/完成时间；dispatch 上保存本次请求身份。验收以事务方式将 challenge 与这份 statement 的 digest 绑定；重复读取同一份只应幂等，第二份不同 statement 或改绑其他 scope 拒绝。 |
| 执行与结果 | 固定命令 ID、已批准 argv/环境摘要、输入挂载摘要、实际进程状态、终止原因；保留单项 FAIL/SKIP/NOT_RUN，不把非零退出或缺记录当成功。任何“不知道”应落 UNKNOWN，不能猜 INFRA。 |
| 归档 | 唯一角色、规范相对路径、原始字节大小和 SHA-256、文件集合清单摘要、存储对象 ID、归属 run/attempt/job 与上传/接收时间。复用已有受限 ZIP/JUnit 解析；禁止自引用、重复/歧义成员、符号链接。独立执行与原始 CI 是两份不同的证据，不以重跑得到的 ZIP 字节相同为前提。 |
| 身份与传输 | 使用成熟的签名证明格式和验证器；验证签发者、服务/工作流身份、固定版本/部署、受众、有效期、statement 类型和内容摘要。生产信任根、登记、吊销、轮换与审计均须独立验证；本轮没有部署这些服务。 |

**checks**：按现有 workflow 顺序对 check-env、check-repo、check-links、
validate-ci、check-tests、scripts/ui unittest 分别记录监督器观察的终止状态。
由受信 harness 从 base 获取测试清单与脚本，并验证与候选受保护部分一致；
保留实际数目和允许跳过原因。不得从日志文字反推出子进程成功。

**JVM**：保留现有每个 XML 的摘要、base 必需方法全量清单、计数和
重复/缺失/跳过检查。另绑定编译输入、classpath、测试字节码及受信运行器。
独立记录逐方法的开始/终止与 suite 完成，并与 XML 双向对齐。必须能说明
为何待测代码不能改写监督通道；若现有 JVM 边界做不到，明示只能证明“运行了
命令并收集这些 XML”，不授予方法级可信结论。原 CI 红灯不能因旁路绿灯消失。

**重试**：只接受一次独立确认的基础设施故障；保留首轮真实失败原始摘要、
原因、两次 execution、两次 attempt 与一致候选，绑定新 challenge。业务断言、
夹具失败、不明原因、只有第二轮通过或首轮缺失都不得转换为 PASS。
不得混合不同 attempt 的 job/证据“拼绿”；部分重跑的 GitHub 元数据不足时 HOLD。

## C. CI 自修改与分阶段验证

1. 普通 PR 继续由 R6 执行受保护路径比较。有改动立即退出普通通道，不采信
   拟议的新 workflow 给自己开的证明。不要临时移除保护路径或先合入再补 pin。
2. 独立调度器以 **base 已审核控制器** 选择 `ci-change`，保留全部旧门禁；
   在无 secrets、无特权、无持久共享状态的环境中，运行旧控制和拟议新控制的
   对照，分别记录两套策略摘要、候选、配置、覆盖、漏测和失败差异。
3. 另由独立人工复核 *精确候选*、受影响执行依赖、权限和覆盖差异。不能获得
   所需独立复核时记为阻塞，不冒称单维护者的两次点击为双人审批。base 或候选
   漂移即废弃，重新验证；老控制器和老必需检查在升级完成前保持有效。
4. Stage 2 连续 30 个实际 PR 对照，按风险类型留存样本；原必要红灯/漏测、
   证据缺失、凭据异常均不允许切换。十轮同产物真机/AVD 稳定性属于另一
   验收维度，不拿 30 个 PR 或单元测试代替。Stage 3 独立授权，当前关闭。

**上线前最小试验**（全部 NOT_RUN）：基线正例；缺一个 checks 步骤；
陈旧或跨候选/跨 attempt 证明；元数据一致但产物不同；只有照抄日志与清单；
消费者能写监督通道；候选直接改变测试或间接依赖；执行中 base 前进；
非基础设施失败后再次成功；过期/吊销/未登记身份；源 job 红而独立复验绿。
每个负例都要同时断言旧门禁不被屏蔽、无发布、无授权。不要用一组模拟
PASS 替代独立服务身份及隔离能力的真实演练。

## D. D-1C：签名、私测、发布分开审查

1. 受保护 `release-build` 仅处理已审核的目标与 4 项业务构建输入，隔离旧缓存；
   无签名材料。输出唯一对齐的 unsigned APK，记录原始 digest、构建配方、依赖、
   工具链、来源、RC 以及去敏后的配置身份。业务信息编入客户端，发布 APK 的
   保护不能等同于服务端保密。不得在内容清单、摘要输入描述或报告打印其值。
2. 不能在 Android 安装未签名 APK 来声称“覆盖真机验收”。可从同一份固定
   unsigned APK 内部测试签名得到 RC 测试副本；记录签名前后双摘要与除签名
   元数据外所有 payload 条目的逐项一致性。须区分 x86 测试变体与正式
   armeabi-v7a 包；x86 Debug 不能替代正式 ARM 产物测试。官方签名后再以
   同一最终 APK 在适配设备复核覆盖安装、保留应用数据与登录状态（不导出凭据）。
3. `release-signing` 只得签名 4 项、没有业务键或发布写权；固定可信镜像与
   apksigner/zipalign/aapt2 版本和摘要；不检出/执行候选 Gradle、脚本、actions
   或依赖。重算并比对 RC 批准的 unsigned digest；签名前对齐，签名后不得
   重写 APK。独立验证 official signer（使用既有
   `ci_release_guard/shadow.py:OFFICIAL_SIGNER_SHA256` 的公共指纹）、
   单一预期签名身份并验证 API19 可接受的 v1 签名及受支持新版方案。binary
   manifest 必须是 `com.RobinNotBad.BiliClient.re`、min 19、target 26，版本
   名/码来自批准记录并与最终 APK 一致；正式发版检查版本规则。相同签名和
   包名仍不能代替实际覆盖升级（不卸载、保留数据的实测）。
4. 复用并区分 [IJK 检查器](../../scripts/ijk-api19/verify-ijk-package.py)：
   `check_inputs` 校验源码侧预编译文件摘要，`check_apk` 核对 APK 条目名集合。
   后续可信验证器要另比对**最终 APK 内解压的原生字节**与已批准的打包后
   manifest；不要误把现有两项合起来当字节等价。若工具链 strip/转换库，
   记录输入、转换与打包后摘要；不可为消除差异改为只比文件名。
   复核 release 只有 armeabi-v7a、完整 IJK 三库，无额外 IJK 变体，
   教程资源及既有播放器/缓存/Legacy 兼容回归齐全。私签 QA 单独授权；保留
   既有独立 `qa/*` 固定源码、官方证书与收件人 CMS 公钥加密 `.cms` 私发。
   新 QA 若使用 D-1C 分段，也需独立受保护环境与凭据最小化：保留正式包名、
   原版号与证书覆盖装兼容，不让签名 job 得到业务键或发布写权；现有正式
   应用卸载或修改版号均不得作为覆盖安装的替代验证。不得上传原始签名 APK
   到普通 CI artifact。本轮没有执行 QA 或签名。
5. 生产发布需**另行明确授权**：沿用 Draft→公开的单次可见性切换；不得假设
   多个远端调用是数据库事务。依据精确 draft ID 和资产 ID 回读 APK 与
   update.json 的实际字节，检查唯一资产、名称、大小、摘要、版本码与说明
   中元数据一致，复核 tag→commit、RC/签名记录与当前批准身份，再执行一次
   可见性切换。若超时后状态未知，先只读重查；不重复创建、不覆盖、不重签。
   公开前失败保留不可见 Draft 并隔离；公开后不得自动回退版本或移动 tag，
   通过独立事故/修复审批处理。Pages 与 Netlify 按已批准节奏消费已核验发布，
   不与公开动作混为一项“原子”承诺。

## E. 管理员与运维核对单（报告项，不执行）

逐项保存已脱敏的日期、对象 ID、规则版本、有效范围、核验人和结果；无法读取
标为 UNKNOWN，配置与端到端演练分开计数。严禁在核对时列出凭据值。
必查：main/tag 规则与 bypass、固定生产者身份的 required check、旧门禁保留、
专用 verifier 权限仅限必要读取/发布窄接口、签名身份与 check 发布身份隔离、
环境分支/reviewer/自审及管理员例外、旧仓库级凭据迁移和撤销证明、action /
镜像 / 工具链固定版本、fork/非可信 ref 不可得特权、日志/制品权限与保留期、
独立撤回/吊销与可演练恢复步骤。如缺一项，保持现行门禁和 Stage 3 关闭。

不要把仓库级 secrets 恢复或复制到普通 PR 可达范围当作默认回滚手段；撤销有问题的入口、保留服务端限制，必要时暂缓发布并单独审批恢复。此说明取代[历史 P4 草案](ci-2.1-p4-trusted-gate-and-isolation-20270101.md) §3、§5 A/B 的签名与业务键混存建议。

本设计不改变用户约定的先验收、后发布顺序；未运行网络采集、受信服务、
真实签名、私测、发布及部署，也没有变更任何服务端配置。
