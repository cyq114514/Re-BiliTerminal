# CI 2.0 · 范围建议（试运行）

`CI 2.0 advisory scope / Scope plan (advisory only)` 对每个指向 main 的
`pull_request` 计算建议范围，包括纯文档及站点变更。它不是 Required Check，
不触发任何产品测试、不启动模拟器，也不接触签名、账号或发布流程。
查看 Job Summary；同次 artifact `ci-scope-plan-<run_id>-<attempt>`（7 天）
提供等价机器可读证据。绿色仅表示本次补丁空白格式、离线 Markdown 相对链接、分类器自测、候选核验及计划生成成功（轻量步骤单列于 `observed_host_checks`）。

- 核对事件 base/head SHA 及实际 checkout 的合并 SHA、两位有序父提交。
  对 base → 合并候选使用 NUL 分隔的树差异；删除和重命名两侧都计入。
  无法证明身份则失败；已证实的 base 漂移单记未执行（见下）。有冲突且
  GitHub 未产生合并候选时，缺少这项结果是未验证，不可用于合并。
- 已知局部功能使用相应集合；跨模块设置、CI、公共代码、未知或空差异
  采用完整范围。L1 始终列入。矩阵名是建议验证的能力，不表示现有
  Actions 一定覆盖。不同 Android 版本、体验、成本及真机均不能由此推断。
- JSON v1 固定 `mode=advisory`，记录 `subject.{base_sha,head_sha,merge_sha}`、
  路径数、触发分类及 `planned_suites`。所有套件均为 `NOT_RUN`。后续汇总
  必须另行匹配同一候选、run/attempt、真实执行的断言和产物；不要把本计划
  的成功状态当作设备报告或门禁。
- `scripts/validate-ci.sh` 仅对两个指定的纯宿主工作流检查只读、限时、
  action 固定版本及无显式 Android 工具等约束，不套用 Gradle 缓存规则；
  原 Android 工作流检查不变。语义验证依赖 PyYAML（标准 CI runner 已有）；
  缺失即失败。它不替代对 PR 代码及所有间接调用的独立审查。

在仓库根目录：`(cd scripts/ci_scope && python3 -B -m unittest -v test_plan.ScopeTests test_host_workflow.ValidatorTests)`。

## 事件与合并候选不同步

元数据 job 和计划 job 分开。前者只接收事件 base/head 和 `github.sha`，核对实际检出和有序双亲。精确吻合时为 **MATCH**；对这个冻结事件离线计算范围，不把稍后 main 前移误报为本轮测试失败，也不声称该 SHA 仍可合并。
仅当 checkout 和 PR head 完全吻合、实际和事件 base **都在远端 main 最近 64 个一号父提交内**时，才把 base 不一致归为 **SUPERSEDED**；仅为这种不一致执行一次限时只读拉取。其他错误、无法证明的父关系、过浅或无法查询的历史均为 **UNVERIFIABLE**，元数据 job 失败。不会用当前 main 替换事件 base。
身份回执为 `ci-scope-subject-<run>-<attempt>`，总是明确 `checks=NOT_RUN, merge_authorized=false`；SUPERSEDED 的计划 job 为 **skipped**，无计划产物、无产品或合并通过结论。**不要把分类或计划 job 设置为必需门禁**，Actions 的 skipped 可计绿色。
[最终合并核验](../../docs/development/workflow.md#merge-evidence)仍要求最新远端 base/head、同一候选的实际测试、独立审核及落地树复核。重跑同一旧事件不能提供最新候选证据。

If the exact-candidate diff fails Git's whitespace check, its original exit code
still fails the advisory job. The log includes only counts, up to 16 reviewed
source-path groups already tracked by the base (the whitelist is in
`whitespace.py`), and at most eight affected line numbers per group.
`CRLF-added` counts diagnostics whose offending added line explicitly ends in CRLF;
it is not a count of every CRLF in the file. New or unsafe paths are withheld.
Only the first 128 KiB of diagnostics are examined (reported as partial when
capped); raw excerpts and Git stderr are not printed or uploaded. A stale or
unverifiable subject stops *before* the whitespace check and is not classified
as a product regression.


### 调度与审计基线（2026-12-26，UTC+8 12:30 截止的 24h）

- 升级前：556 次 workflow；135 次 failure、242 success、79 cancelled、91 skipped、4 in progress、5 action required。上一窗口 274 次中 62 次 failure。按事件与仓库身份筛选的 main push 是 7 成功、1 取消、0 失败；不能将 fork 的同名 main 当作上游 main。
- 106/135 次失败集中在 #266、#261、#265 三条候选线上。26 次 advisory 红包含 22 次事件/实际双亲不一致、2 次 main 后续移动，另 2 次未归因。旧说明不证明每一个 parent mismatch 都能取到双份一号父链证据。预期最多可重分类这 24 次；若缺失/过深/不相关/checkout 或 head 错误，仍红。此数不是修复后的实测速率。
- 一个拆分后的 advisory MATCH 多一个宿主 job/checkout 和一份短期身份回执；不启动额外模拟器。91 次历史 watch 跳过不是 91 次设备开销节省。仅把并发取消的键改用真实 PR 合并 ref/分支 ref，同一 PR 连推仍会取消旧轮；不同 fork 同名分支、push 和 PR 不再误取消。后两者测试对象可能不同，不能只凭名称复用产物。
- 本轮不把所有 Draft 直接降为 L1。现有合并前最新 main/PR head 串行核验是维护约定，不能假设已是强制门禁；GitHub 的路径过滤、空/跳过 job、历史审核分支的 base 与合并树并不总等价。等候选身份、就绪触发、实际套件证据和合并门均受验证后，再试行：Draft L1+宿主；Ready、显式候选、公共/未知影响按完整相关矩阵；base/head 变动必须重新验收，发布不走 Draft 捷径。预检最多三条，合并始终串行。
- 评估上线后同一个 24h 窗口：分开报告真实 main push/PR/schedule、元数据 SUPERSEDED/UNVERIFIABLE、设备判定及未执行、重复诊断、runner 秒数与真实账单分钟（取不到记未知）。本地测试不能当成线上运行或真机通过。
