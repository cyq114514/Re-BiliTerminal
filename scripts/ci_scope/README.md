# CI 2.0 · 范围建议（试运行）

`CI 2.0 advisory scope / Scope plan (advisory only)` 对每个指向 main 的
`pull_request` 计算建议范围，包括纯文档及站点变更。它不是 Required Check，
不触发任何产品测试、不启动模拟器，也不接触签名、账号或发布流程。
查看 Job Summary；同次 artifact `ci-scope-plan-<run_id>-<attempt>`（7 天）
提供等价机器可读证据。绿色仅表示本次补丁空白格式、离线 Markdown 相对链接、分类器自测、候选核验及计划生成成功（轻量步骤单列于 `observed_host_checks`）。

- 核对事件 base/head SHA 及实际 checkout 的合并 SHA、两位有序父提交。
  对 base → 合并候选使用 NUL 分隔的树差异；删除和重命名两侧都计入。
  缺少提交、缺少历史或父关系改变直接失败，不降级为通过。有冲突且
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

先固定检出 `github.sha`，再核对该 checkout 的两个有序父提交、事件 base/head
及只读查询观察到的远端 main。GitHub 事件与新合并树不一致或 main 已前移时，
记录 **STALE**，没有双亲或无法核实远端时记录 **UNVERIFIABLE**，均不执行 diff、
不产出通过结论；详情见 Job Summary 和同次 `ci-scope-unverified-<run>-<attempt>`。
不会在深度 2 的检出中先引用可能不存在的旧 base，也不自动用新 base 替代旧事件。
私有仓库若不允许无凭据读取 main，此版本会如实记未验证，不扩大 token 权限。
已有准确候选无需 rebase；过期证据应在最新 base/head 组合触发新的 PR 检查。
单纯重跑同一旧事件不一定会刷新其 base。合并前仍须再次核对远端两个 SHA。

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
