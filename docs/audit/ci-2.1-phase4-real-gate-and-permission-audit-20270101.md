# CI 2.1 Phase 4：真实门禁与发布权限审核（2027-01-01）

> 基线：本地 `ci/2.1-m5-trusted-gate-and-isolation-20270101 @ adcac51d8`（含 `#350` Release shadow 与 M5 影子判定），远端 `origin/main @ 29aba4c46`（审核后远端 main 又推进到 `a1d2b884`，见 §2.4/§8）。
> 修订（2027-01-01 复核后）：采纳 D-1C（业务构建与签名两段隔离，保留功能与覆盖安装）；实现只读 `server_collect.py` 与协议 v2（不发布 check-run）；按 `#372` 更新文档 PR 触发设计；新增修改 CI 自身的受控可信验证路径；撤回「绑定 GitHub Actions App `integration_id: 15368` 即安全」的说法；暂不创建 App、不迁移 secrets、不启用 Ruleset。
> 修订 R2（2027-01-01 复核后）：采集器协议升级为 `ci21-required-verdict-v2-readonly-r2`——拒绝 closed/merged PR、核验当前 base ref 与候选身份（并做采集后二次核验）、拒绝任何百分号编码路径（含 `%2e`/`%2f`/`%5c`）；新增受信任证据适配层 `evidence_adapters.py`（`junit_xml`、`debug_pair`）与允许的安全 artifact 302 下载；仍恒不放行、不发布 check-run、不启用真实门禁。
> 修订 R3（2027-01-01 复核反例后）：协议升级为 `ci21-required-verdict-v2-readonly-r3`——补齐真实 Job/attempt/run 身份绑定、artifact 过期时间（`expires_at`）与上传步骤时间窗绑定、受信任 JVM 完整测试清单（`jvm_unit_test_inventory.json`，2030 方法）与 `device_report` 设备证据适配器；两个内部 `SHADOW_READY` 反例已修复；仍恒不放行、不发布 check-run、不启用真实门禁。
> 修订 R4（2027-01-01 独立审查返修）：协议升级为 `ci21-required-verdict-v2-readonly-r4`——修复多 workflow run 选中后误用循环最后 run 时间的假红（并修正 `run.updated_at` 滞后于 job 完成时间的假红）；直接绑定 PR `head.ref` 与 base/head repo 身份；按可信设备矩阵校验 API/ABI/形态/preflight 语义（拒绝 null/矛盾 ABI）；新增 job 日志 checkout 与 upload 绑定、`checks_job` 适配器、JVM checkout merge 绑定；`#372` 已合入 main，Stage 3 仍关闭。
> 修订 R5（2027-01-01 复核攻击复现后）：协议升级为 `ci21-required-verdict-v2-readonly-r5`——整段 job 日志末端身份校验（任何后段 `HEAD is now at` 与 merge 不一致/分支切换/非 PR ref 的 checkout 均拒绝）；`checks_job` 必须提供六项受保护脚本的完整执行完成凭据（不是步骤状态+非空日志）；新增 `protected_paths` base/merge 树路径+模式+blob 比对，候选修改报告脚本/测试夹具/校验脚本即禁用全部适配器证据；使用含 `#342` 的最新 main 真实样本验证设备 ABI 矩阵通过；Stage 3 仍关闭。
> 性质：**只读审计 + 配置清单 + 离线/只读实现与测试**。本轮未修改仓库权限、分支保护、Ruleset、Environment、secrets、工作流或任何正式发布/部署；文中所有服务端配置项均为「待维护者批准后执行」。
> 结论先行：**当前仓库没有任何服务端强制门禁**；M5 影子判定与协议 v2 R3 只读采集器都只输出 `merge_authorized:false`/`publish_check_run:false`。R3 即使证据适配器与绑定全部通过，顶层也因常量 `shadow_readonly_stage_no_authorization` 强制阻塞；Stage 2/3 不能宣称已启用。

## 1. 只读现状实测（2027-01-01T14:31–14:33Z，`gh api`）

| 检查项 | 实测结果 |
| --- | --- |
| `GET /repos/cyq114514/Re-BiliTerminal/branches/main` | `protected: false`；`GET .../rules/branches/main` 返回 `[]` |
| `GET .../rulesets` + `/rulesets/28765020` | 仅 1 条规则集「保护」，`enforcement: "disabled"`，`target: "branch"`，`bypass_actors: []`，规则只有 `deletion`、`non_fast_forward`；`conditions.ref_name` 为 `~DEFAULT_BRANCH` + `~ALL` |
| `GET .../actions/permissions` | `enabled: true`，`allowed_actions: "all"`，`sha_pinning_required: false` |
| `GET .../actions/permissions/workflow` | `default_workflow_permissions: "read"`，`can_approve_pull_request_reviews: false` |
| `GET .../environments` | `total_count: 1`，仅 `github-pages`：`can_admins_bypass: true`，`branch_policy`，`custom_branch_policies: true` |
| `GET .../actions/secrets` | 10 个**仓库级** secrets：`ALIAS_NAME`、`ALIAS_PASSWORD`、`BGM_PROXY_AUTH`、`BGM_RB_SECRET`、`DANDAN_APP_ID`、`DANDAN_APP_SECRET`、`KEYSTORE_B64`、`KEY_PASSWORD`、`NETLIFY_AUTH_TOKEN`、`NETLIFY_SITE_ID` |
| 工作流静态统计 | 14 个 workflow；`uses:` 共 109 处，其中 **97 处浮动 tag**、12 处 40 位 SHA 固定；`pull_request_target` 0 处；`secrets.*` 只出现在 `ci.yml` 的 `release`（8 个）与 `deploy-site`（2 个） |
| 新门禁工作流 | 不存在任何 `ci21-*.yml`；M5 的 `scripts/ci_required_verdict/` 仅离线求值器与测试，未被任何 workflow 调用 |

实际影响：

1. **无强制 Required Checks**：`protected=false` 且规则集 disabled，任何人都可走普通合并；当前「只有维护者串行合并」仍只是约定而非服务端强制。
2. **仓库级 secrets 暴露面过大**：`release` 在 tag job 中检出 tag 源码并执行 Gradle，同时把 8 个 secrets 写入 `local.properties`；普通写权限协作者可推送新分支上的修改后 workflow（任意 `on: push` 分支或对分支 ref 的 `workflow_dispatch`）读取全部仓库级 secrets；当前 `ci.yml` 的 `workflow_dispatch` 与环境部署输入就是既有入口。这是需要先迁移环境密钥、再谈「真实门禁」的原因。
3. **tag 无保护**：`refs/tags/v*` 可被更新/删除/重建，`release` 仅靠 YAML `if` 防误触，不防有写权限者移动 tag 后重新触发。
4. **Actions 供应链未收紧**：97 处浮动 tag、`allowed_actions=all`、`sha_pinning_required=false`。
5. **`github-pages` 是唯一 Environment，且管理员可绕过**；不存在 `release-signing`、`production-release`、`private-signed-qa`、`netlify-production`。

### 1.1 单维护者公开仓库的防绕过边界（必须先说清）

- 本仓库是用户个人公开仓库，只有 1 名 admin/owner；**任何拥有写权限的协作者或 owner 都能修改/删除 Ruleset、Environment、secrets、workflow 并读取仓库级秘密**。服务端规则能防的是：外部 fork PR、误操作/直接推送、旧 SHA 绿灯残留、跳过/取消/未运行被当成通过、同名伪造检查；**不能防恶意 owner 或恶意写权限协作者**。
- 独立审批（`required_approving_review_count >= 1`、Environment `required reviewers`、`prevent_self_review`）需要**第二个人**。当前单人维护下开启独立审批会把自己锁死；M5 清单里「独立审核」应如实标注为「待第二维护者加入后才可启用」，不能用自审冒充独立审核。
- **同名 Check 不是靠绑定 App 就能解决**：PR 修改自身 workflow 后仍以 GitHub Actions App（app id 15368）身份发布 check-run；Ruleset 的 `integration_id: 15368` 无法区分「受信任门禁 workflow」和「候选自建 workflow」。专用 GitHub App 的身份、私钥存放与控制器边界需要另行设计（见 §2.4 G3），在此之前同名检查伪造是 Stage 3 的未解决阻断项。
- 因此真实门禁的**现实目标**是：把「普通 PR 合并」与「生产权限」收敛到 fail-closed 的受信任路径，并让所有绕过尝试留下可核验失败；不是宣称已具备组织级人员隔离。

## 2. 真实 Required Verdict 服务端接入设计

### 2.1 信任根与触发

| 组件 | 设计（待实现） | 关键约束 |
| --- | --- | --- |
| 求值器 | 复用 M5 `scripts/ci_required_verdict/required_verdict.py`，从**受保护 main 的固定提交**检出执行 | 不检出、不 import、不执行 PR head/merge 树里的任何脚本或配置；`GITHUB_SHA` 为默认分支最新提交 |
| 采集器 | 已实现只读脚本 [`scripts/ci_required_verdict/server_collect.py`](../../scripts/ci_required_verdict/server_collect.py)（协议 v2 R3，见 §2.6）与 [`scripts/ci_required_verdict/evidence_adapters.py`](../../scripts/ci_required_verdict/evidence_adapters.py)：只通过 GitHub REST API **GET** 读取 `pulls`、`git/ref`、`git/commits`、`actions/workflows`、`contents`（workflow blob 基准与 merge 树、受信任清单/契约）、`actions/runs`/attempts/jobs、`check-runs`、`artifacts`（允许单次 302 到 GitHub 存储域名下载并校验归档）；拒绝重定向 API、拒绝写动词、不打印 token | 只评估 open 且 `merged=false` 的 PR；初始与采集后各核验一次当前 base ref、PR 身份与 merge 提交；拒绝编码路径；不信任 PR 提交里的 policy/snapshot/receipts；未解析/冲突/缺失一律阻塞；证据适配覆盖 `junit_xml`/`debug_pair`/`device_report` 与部分检查（含真实 Job/attempt/上传步骤时间窗绑定），**顶层恒定阻塞且绝不发布 check-run** |
| 门禁工作流 | **尚未新增**（待 Stage 2 批准后实现 `ci21-required-verdict.yml`），计划触发 `workflow_run: workflows: [CI, Indexed DASH compat, Legacy resource compat, ...], types: [completed]`，`workflow_dispatch` 只允许 main | **不使用 `pull_request_target`**；`workflow_run` 执行的是默认分支上的 workflow 定义，PR 改不了它；显式 `permissions: {contents: read, actions: read, checks: write, pull-requests: read}`，无 secrets、无 Environment，`runs-on: ubuntu-latest` |
| 文档 PR 触发 | `#372` 已合入 main（用户 2027-01-01 确认；当前远端 main 已推进到 `d3b37ac2`）：`ci.yml` 的 `pull_request` 触发移除 `paths-ignore`，所有 PR 运行基础组（规范/Debug/JVM/lint/site），纯文档 PR 也有 `workflow_run` 父运行 | 已不再是 Stage 3 前置阻断；仍不得退回「门禁 job 被 paths 过滤/跳过」——GitHub 把 required check 的 `skipped` 当满足；若需对文档-only 豁免设备 lane，必须在策略中以明确证据角色记录，不能空必需列表 |
| 发布器 | **尚未实现**；计划在 merge SHA 上提交 check-run：仅 `evidence_complete_and_green == true` 且 `verdict == SHADOW_READY` 时 conclusion=`success`，其余一律 `failure`；**绝不发 `neutral`/`skipped`** | check-run 绑定当前 `refs/pull/<n>/merge` 解析出的精确 `merge_sha`，禁止发到 `head_sha`；base 前进后 merge SHA 变化、新 SHA 无 check-run，配合 Ruleset `strict_required_status_checks_policy: true` 阻塞直到重新评估；**同名 check 伪造阻断项（G3）未解决前不得进入 Stage 3** |

建议的门禁作业骨架（示意，不含真实实现、也不发布 check-run）：

```yaml
on:
  workflow_run:
    workflows: [CI, "Indexed DASH compat", "Legacy resource compat"]  # 每个纳入证据的 workflow 列名
    types: [completed]
permissions:
  contents: read
  actions: read
  checks: write
  pull-requests: read
jobs:
  verdict:
    runs-on: ubuntu-latest
    timeout-minutes: 15
    steps:
      - uses: actions/checkout@<40-hex>   # 默认分支受信任提交，不传 PR ref
        with: {persist-credentials: false}
      - run: python3 -B scripts/ci_required_verdict/server_collect.py ...  # 只读 API + 调用求值器；不发布
```

### 2.2 评估输入的可信构造（针对现有 API 的硬要求）

1. **候选身份**：从 `workflow_run.head_sha` 反查 PR，再重新 `GET pulls/{n}` 取得权威 `base.sha`、`head.sha`、`merge_commit_sha`、`draft`；要求 `event == pull_request`、`head.sha` 与父运行一致、`merge_commit_sha` 非空且其父提交严格等于 `[base.sha, head.sha]`；任一不符写 `BLOCKED_STALE_OR_DRIFT`。`workflow_run.pull_requests` 可能为空（含 fork / 合并提交情形），不能为空就放行或推断。
2. **工作流定义可信**：对每条必需检查锁定生产 workflow 在**受信任基准（PR base 树）**的 git blob SHA，作为 policy 的 `expected_workflow_sha`。采集器读取 merge 树中的 workflow blob 与之比较，不同即不采信该 producer（`BLOCKED_UNTRUSTED_PRODUCER`）。**修改 CI 自身的 PR 不会、也不能通过自改 pin 取得绿灯**；其受控可信验证路径见 §2.5，pin 由 base 树自动推导，合入后原子成为下一 PR 的新基线，不依赖人工“先无门禁合并再更新 pin”。
3. **证据采集**：只按数值 `workflow_id`、`run_id`、`run_attempt`（1 或 2）、`job_id`、artifact `id` 取数；下载 zip 先核对 API 返回的 `artifact.digest`（`sha256:...`）与下载字节，再按安全路径逐条读取内容并计算条目 SHA-256，绝不调用会覆盖路径的解压方式（M5 求值器已拒绝 `..` 与非法路径，但采集端仍需限制体积/条目数）。**已实测的关键事实**：`GET actions/runs?event=pull_request` 的 `head_sha` 是 PR head 提交（如 `#350` 的 `2c6844af`），不是 merge 提交；`pull_requests` 数组可能为空；check-runs 同时挂在 head 与 merge SHA 上（`#350` 两个 SHA 分别有 16 与 10 条，且 merge SHA 上混入 push main 的 check-run）。因此仅靠 REST 元数据**无法证明 job 实际检出的 merge 提交/ref**；R3 仅对带 `ci-debug-subject.json`（`debug_pair`）或 UI `status.json`/preflight（`device_report`）身份证明的适配器建立绑定，JUnit 等证据仍需受信任绑定来源。另外 PR 合并后 API 的 `merge_commit_sha` 是最终合并提交，而运行期 `GITHUB_SHA` 是当时生成的合成 merge 提交（`#350` 实测合成 `b0d4db62` 与最终 `26456baac` 树/双亲相同但 SHA 不同），这也是必须拒绝 merged PR 并只按运行期精确 merge SHA 绑定的原因。
4. **只评估 open PR + 身份重新核验（R2）**：PR 必须 `state=="open"` 且 `merged==false`，否则 `pr-closed-or-merged`；初始读取当前 base ref（`GET git/ref/heads/<branch>`）必须等于候选 `base`（`candidate-base-ref-mismatch`）；采集结束后再次读取 PR、当前 base ref 与 merge 提交，任一变化分别给出 `candidate-identity-changed-during-collection` / `base-ref-changed-during-collection` 并阻塞，避免 TOCTOU 竞态下用旧候选证据放行。
5. **离线摘要定位符 ≠ 在线取证**：M5 输出固定标注 `online_server_fetch="NOT_RUN"`、`uri_check_scope="offline-logical-locator-only"`。v2 采集器把「实际执行了哪些只读 GET 请求、响应体摘要、在线/离线标志」写入 `collection` 与 `requests`，但不把在线读取等同于证据已核验：只有受信任证据适配器验证归档原始字节并产出 manifest/receipt 后，该检查才可能变成 `PASS`；**且顶层仍因只读阶段恒定阻塞**，不把 `online_server_fetch` 字符串改成非 `NOT_RUN` 当作取证。
5. **收据适配器**：继续复用既有 `scripts/junit_evidence.py` 与 Legacy/专项 provenance 校验器生成规范化收据，不重写 XML/zip 解析器；每个必需 lane 声明证据角色与 `max_age_seconds`，过期/缺失/重复/冲突全部阻塞。

### 2.3 三阶段门禁切换（当前仍在 Stage 1 之前）

| 阶段 | 内容 | 准入门槛 | 回滚 |
| --- | --- | --- | --- |
| Stage 1（现状 + 离线反例/只读采集） | M5 影子求值器 + `test_anti_bypass.py` + 协议 v2 `server_collect.py`（只读、恒阻塞、不发布 check-run）与 `test_server_collect.py`；无任何生产 workflow 调用 | 全部宿主离线测试通过 + 至少 1 个真实只读样本（§2.6） | 删除 `scripts/ci_required_verdict/` 与测试，零生产影响 |
| Stage 2（并行对照） | 门禁工作流只发**非必需**影子 context（如 `CI / Required Verdict (shadow)`），调用 `compare_with_legacy_checks()` 记录四类对照；现有必需检查不变 | 连续 ≥30 个真实 PR（含文档、纯测试、CI 改动、fork、冲突、draft→ready、base 前进）0 次 `VERDICT_MISSED_LEGACY_FAILURE`，证据完整率 100%，零未知证据 | 删除 Stage 2 workflow 与其 check-run；分支保护从未改动 |
| Stage 3（强制切换） | 维护者批准后，在 Ruleset 中把 `CI / Required Verdict` 设为必需，收口旧检查 | Stage 2 条件满足 + 维护者对 §3 清单逐项签字 | 把 Ruleset 切回 `Evaluate`/`Disabled` 并恢复旧必需检查（分钟级，零代码改动） |

### 2.4 接入前必须解决的设计缺口（不得跳过）

| 编号 | 缺口 | 现状证据 | 处理建议（待批准） |
| --- | --- | --- | --- |
| G1 | 服务端采集器与协议 v2 | **已实现 R6 只读版本**（协议 `ci21-required-verdict-v2-readonly-r6`）：PR/base 身份、多 workflow run 选择、Job/attempt/upload_step/过期时间、job 日志 checkout/upload 生产者绑定、整段日志末端身份、强制 `protected_paths`（基线 29 项、缺失/不完整阻断、base/merge 树模式+blob 比对）；`debug_pair`/`device_report` 具独立产物内容绑定可作为证据；`junit_xml`/`checks_job` 因仅日志派生执行证据明确标记 `UNAUTHENTICATED_LOG_ONLY` 并保持 `UNKNOWN`；真实 main 样本（含 `#342`）ABI 验证通过；失败根因分类、`attempt=2` 首轮收据、发布器仍未实现；R6 恒不绿灯 | 补齐独立执行证据（如 JUnit/checks 产物 subject 或受信任控制器）、失败根因/attempt2 与发布器后再谈 Stage 2；此前不得发布 check-run |
| G2 | 纯文档 PR 无父运行 / 空必需列表 | `#372` 已合入 main 并移除 `ci.yml` PR 触发面的 `paths-ignore`，所有 PR 都跑基础组并产生 `workflow_run`；文档-only 可用非空基础证据策略 | 已解决；不依赖 signal workflow；仍禁止 `paths-ignore`/draft 跳过 required workflow（GitHub 把 `skipped` 当满足）；若需对文档-only 豁免设备 lane，必须在策略中以明确证据角色记录“不适用”，不能空必需列表 |
| G3 | 同名检查伪造（未解决阻断） | Ruleset required check 只能按 context 名 + `integration_id` 绑定；PR 修改自己 workflow 仍以 GitHub Actions（app 15368）发布同名 check-run。**绑定 `integration_id: 15368` 不能宣称安全**；专用 App 的私钥/凭据不能放进可被候选 workflow 读取的 Actions 仓库 secret（写权限协作者可自建分支 workflow 读取），控制器边界未设计 | 维持 Stage 3 阻断项：在专用 verifier 的凭据与控制器边界（独立签发/不可被候选 workflow 盗用）另行设计并验证前，不把同名检查视为已防；采集器继续做重复冲突检测（只能审计，不能替代服务端绑定）。本轮不创建 App |
| G4 | 单维护者无法独立审批 | 仓库仅 owner 一人；现状也无任何 Environment/reviewer | 先以「无 bypass 的必需门禁 + 串行/冻结窗口 + 审计留痕」落地；独立审批项保持 `NOT_RUN`，待第二维护者加入再开启 |
| G5 | 发布构建期业务 secrets | 已由复核确认采用 **D-1C**：受保护业务构建 job 只持业务凭据输出经核验 unsigned APK；独立签名 job 只持签名密钥、不执行 Gradle；保留功能与覆盖安装（见 §4.1） | 设计已定，新 workflow 尚未实现；按 §6 迁移与 §7 测试后再切换 |

### 2.5 修改 CI 自身的 PR：受控可信验证路径（不依赖“先无门禁合并再更新 pin”）

问题：PR 若修改 `.github/workflows/**` 或 `scripts/ci_required_verdict/**`，其 `pull_request` 运行使用的是 PR merge 树里的新 workflow 定义；若要求它按 base pin 产出可信证据，它就永远无法通过；若允许先合并再更新 pin，则等于给 CI 变更开一条无门禁合并通道。设计如下（**待实现，本轮只定方案**）：

1. **基线派生不自引用**：`expected_workflow_sha`、`workflow_id` 与受信任脚本 pin 一律从 PR 的 **base 树**（受保护 main）读取并计算，不由 PR 提交的配置声明，也不需要人工维护单独的 pin 文件。合入后 base 树前进，下一 PR 自动使用新基线；不存在“改 CI 的 PR 先自己改 pin”的自证路径。
2. **PR 内改 workflow 的运行不产生可信证据**：采集器按 merge 树 blob 比对，发现与 base pin 不同即 `BLOCKED_UNTRUSTED_PRODUCER`（已由 `test_workflow_blob_changed_in_pr_fails_base_pin` 覆盖）。
3. **受控验证通道（CI 变更专用策略 profile `ci-change`）**：由 **base 树的受信任 main 控制器**（`workflow_run`/`workflow_dispatch`，执行默认分支固定 workflow 定义）对 PR merge SHA 做两类验证，且**不执行 PR 里的 workflow YAML**：
   - **受信任测试/构建**：用 base 树的受信任 harness（固定脚本/固定版本工具链、只读 token、无 secrets）检出 merge SHA 运行构建与测试（如 lint/构建/JVM/规范），产出绑定 PR merge/tree 的只读证据；仍走与普通 PR 相同严格性的政策（失败/取消/缺失同样阻塞）。
   - **静态与策略验证**：由受信任 main 的静态校验器读取变更后的 workflow 文件作为**数据**（绝不执行），检查权限收紧、无新 secrets 引用、无 `pull_request_target`、无未固定 action、`if` 条件不引入跳过/绕过、必需检查与 job 名称未被顶替等；复用既有 `test_ci_stopgap_contract.py` 思路并保留失败输出。
   - **强制人工审核**：CI/门禁脚本路径需要独立 review（CODEOWNERS 或维护者明确审查），单人维护下如实记录为残余风险（见 G4）。
4. **门禁判定**：`ci-change` profile 的必需 check 必须由受信任控制器在上述通道产出（其 producer 以 base 的控制器 workflow 固定 pin 校验，而不是以 PR 里的新 workflow），并绑定 `ci_change=true`、变更文件清单摘要、静态验证结果与受信任测试结果。普通 profile 的必需检查在 CI 变更 PR 上不适用，不能拿旧 profile 的绿灯放行新 workflow。
5. **实现前默认阻塞**：该受控通道落地前，修改 CI/门禁本身的 PR 在 Stage 3 不得获得 `SHADOW_READY`；需要合并时只能由维护者显式走受审计的例外流程并记录原因，**不得通过“先合并 CI 再更新 pin”绕过**。Stage 2 的 30 PR 连续对照样本应包含至少若干 CI 修改 PR 在该通道下的记录。

### 2.6 协议 v2 R4：只读采集器、真实 Job/日志绑定、完整清单、设备矩阵与真实样本（不发布 check-run）

实现：`server_collect.py`（`PROTOCOL = "ci21-required-verdict-v2-readonly-r4"`）、`evidence_adapters.py`、`policy_spec.example.json`（spec v2）、可信清单 `jvm_unit_test_inventory.json`（2030 方法）与 `required_verdict.py` 的 `job_log` 证据源扩展；测试 `test_server_collect.py`、`test_evidence_adapters.py`、`test_anti_bypass.py`。spec v1 仍兼容。边界：

| 项 | 实现 |
| --- | --- |
| 网络与只读边界 | JSON API 仅 `GET`、只允许 `https://api.github.com`、API 3xx 拒绝、响应大小/请求预算上限、响应 URL 精确匹配；类上无 post/put/patch/delete；唯一例外：artifact zip 与 job 日志下载先带 token `GET` 到 API，只接受 302 且 `Location` 必须 `https` 且主机为白名单 GitHub 存储域（`*.blob.core.windows.net` / `*.actions.githubusercontent.com`，无 userinfo/端口/fragment），再**不带 Authorization/API 头**请求签名 URL；请求记录只留 `method/path/status/body_sha256/storage_host`；token 不打印不写入输出 |
| PR 与身份门禁 | 拒绝 `state!="open"` 或 `merged!=false`（`pr-closed-or-merged`）；初始与采集结束各核验一次当前 base ref、PR 身份（含 `head.ref` 与 base/head repo id/full_name）与 merge 提交，变化分别报 `candidate-base-ref-mismatch` / `base-ref-changed-during-collection` / `candidate-identity-changed-during-collection`；路径拒绝任何 `%`（含 `%2e`/`%2f`/`%5c`/`%25`）、反斜杠、`//`、`#`、控制字符、`.`/`..` 段、未知/重复 query 键 |
| 直接绑定 PR head ref/repo（R4） | run 必须匹配所选候选：`event=="pull_request"`、`head_sha==PR head sha`、**`head_branch==PR head.ref`**（`run-head-ref-mismatch`）、**`repository.id==PR base repo id`**（`run-repository-mismatch`）、**`head_repository.id/full_name==PR head repo id/full_name`**（`run-head-repository-mismatch`）；artifact 的 `workflow_run` 再绑定 run 的 `id/head_sha/head_branch/repository_id/head_repository_id`。把 run 与 artifact 的分支同时改成别的分支不再通过 |
| 多 run / 多 workflow 选择（R4 修复） | 对每个工作流路径按 `(created_at, id, run_attempt)` 选择最新 run，并把**该被选中 run 自己的** `created_at/updated_at` 保存用于其 job 校验，不再误用遍历时最后一个 run 的时间窗；`test_multiple_workflow_runs_select_latest_regardless_of_order`、`test_multiple_workflows_and_interleaved_runs_select_latest_per_workflow` 覆盖新旧 run 顺序置换与两工作流交错。只要求 `run.created_at <= job.started_at <= job.completed_at <= now`，不要求 `job.completed_at <= run.updated_at`（真实 `#376` 观察到 `run.updated_at` 滞后于已完成 job） |
| 工作流 pin 与运行条件 | `workflow_id` 由 `actions/workflows` 解析且 active；`expected_workflow_sha` 取 base 树 blob，producer `workflow_sha` 取 merge 树 blob；PR 改 workflow 时 `untrusted-workflow-sha` 且**不运行适配器**（`workflow-modified-in-pr-blocks-evidence`）；适配器仅在 `completed/success`、`run_attempt==1`、`producer_basic_ok`（app=github-actions 且 check-run 与 job 状态/结论一致）且 workflow 未被 PR 改动时运行；任一适配器失败该检查回 `UNKNOWN`、不保留半套证据 |
| 真实 Job/attempt/上传步骤/过期时间绑定（R3/R4） | job 必须 `run_id`、`run_attempt`、`head_sha==PR head`、`workflow_name==run.name`；artifact 必须带合法 `created_at/updated_at/expires_at` 且 `created_at<=updated_at<=expires_at`、`expired=false`、`now<expires_at`（`artifact-expired` / `artifact-expired-by-time`）；必须恰好一个名为配置 `upload_step` 的 `completed/success` 步骤且 `job.started_at <= step.started_at <= artifact.created_at <= artifact.updated_at <= step.completed_at <= job.completed_at` |
| 生产者绑定：job 日志 checkout + upload（R4） | **不再仅凭上传时间窗推断生产者**。按选中 job 精确 ID 下载该 job 日志（`GET .../actions/jobs/<job_id>/logs`，302 白名单、不转发 token、32MiB 上限），解析带时间戳行并限定在对应步骤时间窗：① checkout 步骤（`检出代码`）日志必须含 `refs/remotes/pull/<pr>/merge` 检出命令、完整 merge SHA 绑定到 `pull/<pr>/merge`（fetch refspec / `[new ref]` 行，且不得出现其他 SHA）以及 `HEAD is now at <prefix>` 与 merge SHA 前缀一致（`checkout-log-*` 拒绝）；通过后为所有适配器（含 JUnit/checks）提供 merge/tree/run/attempt/job 绑定。② artifact 适配器的 upload 步骤日志必须出现该 artifact 精确名称与 `Artifact ID <id>`、`SHA256 digest of uploaded artifact zip is <digest>`、`Final size is <size> bytes` 及最后累进 `Uploaded bytes <size>`（累计进度行允许 ≤size），全部落在该步骤时间窗并与 artifact 元数据一致（`upload-log-*` 拒绝）。真实 `#350` 四类 job 日志与三类 artifact 上传日志均已只读探测通过 |
| 证据清单扩展（R4） | `evidence_adapters` 继续产出 artifact 清单条目；新增 `job_log` 来源条目（固定字段含 `source_kind="job_log"`、`artifact_entry_path="job-log.txt"`、`content_type="text/plain"`、`source_uri` 精确等于 `https://api.github.com/repos/<repo>/actions/runs/<run>/attempts/<attempt>/jobs/<job>/logs`），`required_verdict.py` 对 `job_log` 条目校验精确 schema/URI/字节摘要，原 artifact 条目 schema 不变 |
| 适配器 `checks_job`（R4/R5/R6） | 配置精确 `adapter role required_step`；无 artifact，要求 job steps 中恰好一个同名 `required_step` 为 `completed/success`；必须在该步骤日志中依次验证六项受保护脚本的完整执行凭据：`./scripts/check-env.sh`→`环境可用。下一步：scripts/check-repo.sh 检查仓库规范。`、`./scripts/check-repo.sh`→`仓库规范检查通过。`、`./scripts/check-links.sh`→`相对链接检查通过。`、`./scripts/validate-ci.sh`→`CI 配置静态检查通过。`、`./scripts/check-tests.sh`→`测试体系不变量检查通过。`、`python3 -B -m unittest discover -s scripts/ui -p 'test_*.py'`→`Ran N tests in Xs`（N>0）后跟 `OK`；缺失命令/完成标记或顺序不符即 `check-script-command-missing`/`check-script-completion-missing`/`check-unittest-*` 拒绝（仅 `hello` 不再通过）。以完整 job 日志原文作为 `job_log` 审计证据（`repo_checks`）；**R6 明确：日志无法排除静默改树，因此该执行证据标记为 `execution_authentication:"UNAUTHENTICATED_LOG_ONLY"`，追加 `evidence-unauthenticated:checks_job`，该检查保持 `UNKNOWN`、永不据此判 `PASS`/`SHADOW_READY`**。`checks_job` 不得与 artifact 适配器混用（`checks-job-adapter-must-be-sole`） |
| 整段日志末端身份与未认证边界（R5/R6） | `verify_log_end_identity` 扫描整个 job 日志（不只 checkout 步骤）：任何 `HEAD is now at <sha前缀>` 必须匹配候选 merge SHA（后段出现 `HEAD is now at fffffff different tree` 即 `log-head-changed-from-merge` 拒绝）；出现 `Switched to branch`/`Previous HEAD position was`、`[command]` 行的 `git reset --hard/--merge`、以及 `[command]` 行非 `refs/remotes/pull/<pr>/merge` 的 `git checkout/switch` 一律拒绝；真实 checkout 提示行（如 `git switch -c <new-branch-name>`）不作为命令。**R6 明确：日志时间窗、命令完成标记与末端日志行只能作为辅助/拒绝条件，无法排除静默改树，不能作为已认证执行证据；只有带独立产物内容绑定（subject 的 sha/tree 或 status/preflight 的 commit/run/attempt + 上传日志 artifact ID/digest/size）的 `debug_pair`/`device_report` 才可作为已认证证据；纯日志派生的 checks_job 与 JUnit checkout 绑定保留为未认证证据，不判 `PASS`** |
| 受保护路径完整性（R5/R6） | **v2 spec 强制必填 `protected_paths`**（安全相对文件或目录前缀，拒绝 `..`/`%`/绝对路径/反斜杠）；可信代码固定基线 `TRUSTED_PROTECTED_PATHS` 共 29 项（含 `.github/workflows/`、`gradlew`、`gradlew.bat`、`gradle/`、`settings.gradle(.kts)`、`build.gradle(.kts)`、`gradle.properties`、`app/build.gradle(.kts)`、五项 `scripts/check-*.sh`/`validate-ci.sh`、`scripts/junit_evidence.py`、`scripts/ui/`、`scripts/ci_scope/`、`scripts/ci_verdict/`、`scripts/ci_required_verdict/`、`scripts/ci_emulator/`、`scripts/short-video-ci/`、`scripts/ci_pair/`、`scripts/legacy-resources/`、`scripts/ijk-api19/`、`scripts/ci-prepare-sdk.sh`、`app/src/test/`、`app/src/androidTest/`）；spec 缺失即 `protected-paths-missing`，任一基线未被覆盖即 `protected-paths-incomplete:<entry>` 阻断，且实际比较集合始终并入基线（spec 不能收窄）。采集器读取 base/merge 递归 git tree（`truncated=false`），对路径+模式+blob sha 做 diff；修改/新增/删除即 `protected-path-modified:<首路径>` 与 `protected-path-modified-count:N`，**全局禁用全部适配器证据**，各检查保持 `UNKNOWN` |
| 适配器 `junit_xml` + JVM 完整清单/merge 绑定（R3/R4/R6） | `entry_prefix` 下至少一个 `TEST-*.xml`，拒绝其它 `.xml`/DOCTYPE/ENTITY/非 UTF-8，复用 `junit_evidence.read_reports`，要求所有用例 PASS；从 base 树读取 `inventory_path`（git blob SHA-1 校验 + 512KB 上限 + 缓存），`check_contract(required=True)` 强制 2030 个清单方法全部执行（缺任一 `junit-contract-failed`，新增额外测试允许）；每个 XML 原文作为证据条目；merge 绑定来自同 job 的 checkout 日志，**R6 因该绑定纯日志派生且无法排除静默改树，保留为 `UNAUTHENTICATED_LOG_ONLY` 证据，追加 `evidence-unauthenticated:junit_xml`，该检查保持 `UNKNOWN`，直至有独立产物内容绑定（如 unit-test 产出 subject/tree 证明）** |
| 适配器 `debug_pair` | 归档成员精确、subject 严格 schema、run/attempt/APK SHA-256 与候选 merge/tree 绑定；限制：不重跑 Android 签名者/ABI/IJK 校验 |
| 适配器 `device_report` + 可信设备矩阵（R3/R4） | 目标 artifact 名 `artifact_prefix + run_number`；配置必须与内置可信矩阵 `TRUSTED_DEVICES`（与 `prepare-matrix.py`/`standard.py` 同步：4 个设备的 api/abi=x86/arch/target/profile/round/shape/avd/label/watch 标志）完全一致（device_id/api/prefix/contract_path 任一不符拒绝）。`device-info.json` 必须匹配矩阵全部身份字段、`characteristics` 的 watch 标志、`wm_size` 形状（手表 round/square 必须正方形；手机必须非正方形）、`wm_density` 格式与 `user_rotation`；`method-contract.json` 必须与 base 树 `contract_path` 规范化 JSON 相等并由 `check_contract` 验证；`preflight` 严格 18 字段 schema：`preflight_only=true`、`device_checks="NOT_RUN"`、`preflight="READY_FOR_FENCE"`、`category="NONE"`、`phase="complete"`、`rc=0`、`retries=[]`、`merge_authorized=false`、serial/run/attempt/sha 匹配，且 **`expected_api==observed_api==matrix.api`、`expected_abi==observed_abi==matrix.abi`（`null`、错误或相互矛盾 ABI 一律 `preflight-abi-mismatch`/`preflight-api-mismatch` 拒绝）**；`status.json` 严格 26 字段 schema（`PASS`/`COMPLETE`/`EXECUTED`、计数与 JUnit 一致、`device` 与 device-info 相等、`commit==merge`、`run_url` 精确、`skipped_methods` 与契约一致、`generated_at` 带时区）；证据角色为 `preflight_role`/`junit_role`，绑定由 checkout/upload 日志与 status/preflight 共同确认。限制：不重跑设备测试，不验截图/录屏/logcat；`#342` 合入后的 main 已导出 `CI_EXPECTED_ABI`，真实 main 样本（run `53154147671` 的方屏手表 artifact `ui-report-square-watch-api30-1654`）preflight 为 `expected_abi=observed_abi=x86`、API 30 且通过矩阵/契约/ABI 校验；`#342` 之前或未导出 ABI 的旧 artifact（如 `#350` 本地样本）preflight ABI 为 null，按规则 `preflight-abi-mismatch` 拒绝（不放宽） |
| 恒不放行 | 固定 `collector_reasons` 含 `shadow_readonly_stage_no_authorization`；`evidence_complete_and_green=false`、`merge_authorized/publish_check_run/check_run_published=false`；即使 v1 输出 `SHADOW_READY`，顶层降级为 `BLOCKED_SHADOW_READONLY_STAGE`（`verdict_v1` 保留调试）；无发布器代码 |

真实只读验证（无任何写请求、无 check-run）：

1. **R6 真实 open PR 样本（`#378`，`evaluated_at=2027-01-01T16:48:44Z`）**：候选 `base=e4ba9a63...`、`head=191f6890...`、`merge=295cf4b4...`、`tree=f50fc20e...`；15 个只读 GET 全 200。该 PR 修改了受保护路径 4 个（含 `.github/workflows/ci.yml` 等），触发 `protected-path-modified-count:4` / `protected-path-modified:.github/workflows/ci.yml`；全部适配器被禁用，`build`/`checks`/`unit-test` 均为 `UNKNOWN`、`ui-round` 为 `IN_PROGRESS`（不被认证），v1 因 workflow 被修改判 `BLOCKED_UNTRUSTED_PRODUCER`，顶层 `evidence_complete_and_green=false`、`publish_check_run=false`。样本保存于 `docs/audit/ci-2.1-phase4-readonly-sample-20270101.json`（7852 字节，SHA-256 `5a7fe0a8d82db09cdc3a2856261de35ac7f87f3f08428f272afd7b69f665266d`）。
2. **R5/R6 攻击复现与收口**：初始 checkout 正确、随后 checks 步骤输出 `HEAD is now at fffffff different tree` + `hello` 的日志被 `log-head-changed-from-merge` 拒绝；仅 `hello` 被 `check-script-command-missing` 拒绝；缺六项脚本标记被 `check-script-completion-missing` 拒绝；`git switch`/非 PR ref checkout/hard reset 被末端身份拒绝；候选修改 `scripts/ui/make-report.py`、添加 `app/src/test/` 文件或删除 `scripts/check-tests.sh` 均触发 `protected-path-modified` 并将适配器证据降为 `UNKNOWN`；受保护树 `truncated=true` fail-closed；v2 spec 删除 `protected_paths` 被 `protected-paths-missing` 拒绝，缺少 `gradlew`/`gradle/`/`app/build.gradle`/`scripts/ci_scope/`/`scripts/ci_emulator/` 任一覆盖被 `protected-paths-incomplete:<entry>` 拒绝，示例 spec 覆盖全部 29 项基线。即使六项检查凭据或 JUnit 证据/日志绑定全部验证通过，也因纯日志无法排除静默改树而标记 `UNAUTHENTICATED_LOG_ONLY` 并保持 `UNKNOWN`（不再内部 `SHADOW_READY`）。
3. **含 `#342` 的最新 main 样本验证 ABI（不修改 workflow）**：只读拉取 main run `53154147671`（`head=a1d2b884`，含 `#342`）的方屏手表 artifact `ui-report-square-watch-api30-1654`（id 18408252392，13989306 字节，经 302 白名单下载并校验 digest），`preflight` 的 `expected_abi/observed_abi` 均为 `x86`、`expected_api/observed_api` 均为 `30`；`device_report` 使用 `square-watch` 矩阵与 base 树契约通过（68 个 UI 用例、66 通过、2 个契约允许跳过），产出 checkout/upload 日志外的 `status.json`/preflight 绑定摘要；证明新设备 ABI 规则可由当前 main 产物满足，无需修改工作流。
4. **真实 `#350` 日志与 checks 凭据探测**：四个 job checkout 绑定全部通过；`checks_job` 对真实 `规范与环境检查` 日志（49731 字节）验证六项脚本完成凭据通过（`scripts_verified=6`、`ui_unit_tests_passed=215`、`required_step_lines=468`）；unit-test/debug/ui-round 三个 artifact 的 upload 日志绑定通过；真实 `#350` 旧 UI artifact（`#342` 前）preflight ABI 为 null，按 `preflight-abi-mismatch` 拒绝；`unit-test-results` 402 XML/2030 用例满足 2030 方法可信清单。

## 3. 配置清单（全部未实施，维护者逐项执行；每项可回滚）

> 执行前先确认批准记录与回滚路径；建议在配置后用只读 `gh api` 复核并保存输出。清单项命名供测试矩阵引用。

### 3.1 分支与标签 Rulesets（Settings → Rules → Rulesets）

| 编号 | 配置 | 参数/要点 | 回滚 |
| --- | --- | --- | --- |
| CFG-R1 | 规则集 `protect-main-history`（target `branch`，`refs/heads/main`，`enforcement: active`） | 规则：`deletion`、`non_fast_forward`；`bypass_actors: []`（若 owner 需要应急：明确记录为已知例外，不写进规则集） | 切换为 `disabled`；不影响门禁规则集 |
| CFG-R2 | 规则集 `protect-main-gate`（target `branch`，`refs/heads/main`，`enforcement: active`；Stage 2 先 `evaluate`/仅记录） | 规则：`pull_request`（`required_approving_review_count: 0`，`required_review_thread_resolution: true`，`dismiss_stale_reviews_on_push: true`，`require_last_push_approval: false`，`allowed_merge_methods: [squash, merge]`）；`required_status_checks`：`strict_required_status_checks_policy: true`，`do_not_enforce_on_create: false`，`required_status_checks: [{context: "CI / Required Verdict", integration_id: <待专用 verifier 设计确定>}]`。**Stage 3 前置：G3 未解决前不得把 `integration_id: 15368` 当作安全绑定** | Stage 3 回滚：改回旧必需检查清单或把规则集切 `disabled`；R1 保持 active，历史保护不丢 |
| CFG-R3 | 规则集 `protect-release-tags`（target `tag`，`refs/tags/v*`，`enforcement: active`） | 规则：`creation`、`update`、`deletion`、`non_fast_forward`；`bypass_actors` 仅允许 owner 用户（或明确批准的人工角色），**不加入 GitHub Actions 集成**（防止任意 workflow 用 `GITHUB_TOKEN` 建 tag）；具体 bypass 语义需在沙箱按 T-TAG-01 实测确认 | 切 `disabled` |
| CFG-R4 | 既有规则集 `28765020`「保护」 | 当前 disabled 且条件过宽（`~DEFAULT_BRANCH`+`~ALL`）；CFG-R1 生效后将其删除或保持 disabled，避免两个规则集口径漂移 | 无需回滚（原已 disabled） |

注意：Ruleset 的 `bypass_actors` 为空时，任何被列入者都可跳过**整条规则集**的规则（含 required checks），因此不得把 Maintain/Admin、GitHub App、Claude 等协作 App 加进 R2 的 bypass；Classic Branch Protection 的等价做法是 `enforce_admins: true` + `required_status_checks.strict: true` + `checks[].app_id` 指向经另行设计的专用 verifier（不是 GitHub Actions app 15368）。

### 3.2 受保护 Environments（Settings → Environments）

| 编号 | Environment | Required reviewers | 分支策略 | `can_admins_bypass` | 绑定的 secrets（迁移后） |
| --- | --- | --- | --- | --- | --- |
| CFG-E1 | `release-signing` | 维护者（≥1；`prevent_self_review` 在当前单人下无法开启，标注 `NOT_RUN`） | 仅受保护分支 `main`（custom policy 只写 `main`） | `false` | **仅签名 4 键**：`KEYSTORE_B64`、`KEY_PASSWORD`、`ALIAS_NAME`、`ALIAS_PASSWORD`（不持业务凭据；见 D-1C） |
| CFG-E2 | `production-release` | 维护者 | 仅 `main` | `false` | 无密钥（只授予发布审批边界；发布步骤的 `contents: write` 最小化在该 job） |
| CFG-E3 | `private-signed-qa` | 维护者 | 仅 `main`（若保留 `qa/*` 固定源码分支，则 custom policy 明确列受保护模式；不得放 `**`） | `false` | **仅签名 4 键 + 收件人公钥**；业务凭据放独立 QA 业务构建 Environment（如 `private-qa-build`，参照 CFG-E6），不得混入签名 Environment。当前仓库 secrets 列表中**不存在** QA 收件人密钥，需另行建立 |
| CFG-E4 | `netlify-production` | 维护者（可设可选） | 仅 `main` | `false` | `NETLIFY_AUTH_TOKEN`、`NETLIFY_SITE_ID` |
| CFG-E5 | `github-pages`（已存在） | 保留现状（Pages 部署环境由 GitHub 管理，保护规则能力有限，实测为 branch_policy + `can_admins_bypass: true`） | 仅 `main` | 现状 `true`（如可改则改 `false`；不可改则记录为已知限制，依赖 OIDC + 部署 workflow 固定） | 无长期密钥（OIDC） |
| CFG-E6 | `release-build`（D-1C 新增） | 维护者（≥1） | 仅受保护分支 `main` | `false` | **仅业务 4 键**：`BGM_PROXY_AUTH`、`BGM_RB_SECRET`、`DANDAN_APP_ID`、`DANDAN_APP_SECRET`（不持 keystore/签名口令）；输出经核验的 unsigned Release APK 供 `release-signing` 消费 |

回滚：删除对应 Environment 前先确认新路径暂停使用；未删除仓库级 secrets 前，旧 `ci.yml` 仍可回退。注意 Environment secret 只在该 job 声明 `environment:` 且审批通过后才注入；PR 分支 job 引用受保护 Environment 会因 branch policy 无法启动/拿不到 secret。

### 3.3 Actions 全局设置（Settings → Actions → General）

| 编号 | 配置 | 现状 | 前置条件 | 回滚 |
| --- | --- | --- | --- | --- |
| CFG-A1 | 先单独 PR 把全部 workflow 的 `uses:` 改为 40 位 SHA（97 处浮动引用），再开启 `sha_pinning_required=true` | 97 浮动 / 12 固定；`sha_pinning_required=false` | 固定 SHA 的 PR 单独审核合并，不与业务 PR 混合 | 临时关闭开关或更新固定 SHA；不放松默认 token 权限 |
| CFG-A2 | `allowed_actions: selected` + `github_owned_allowed: true` + `verified_allowed: false`，仅把现有非 GitHub 动作（如 `reactivecircus/android-emulator-runner`）加白名单 | `allowed_actions: all` | 与 CFG-A1 同批；白名单条目需逐项核对维护者/发布者 | 改回 `all` |
| CFG-A3 | 保持 `default_workflow_permissions: read`、`can_approve_pull_request_reviews: false` | 已满足 | 无 | 不适用（已满足） |
| CFG-A4 | 外部协作者 fork PR 运行需审批：Settings → Actions → General → Fork pull request workflows：选「Require approval for all external contributors」 | 现状未核验（API 字段待确认，见 §7） | 需确认对现有贡献流程影响 | 改回仅首次贡献者需审批 |
| CFG-A5 | 禁止/不新增 `pull_request_target`；任何新 workflow 不得在写 token 事件中检出候选代码 | 当前 0 处 | 后续每个 workflow PR 审核项 | 不适用 |

### 3.4 必需检查切换（Stage 2 → Stage 3）

| 编号 | 步骤 | 验证 | 回滚 |
| --- | --- | --- | --- |
| CFG-C1 | Stage 2：新增 Stage 2 workflow 仅在 PR 上发布非必需 `CI / Required Verdict (shadow)`，保留现有必需检查不动 | 连续 ≥30 PR 统计 `VERDICT_MISSED_LEGACY_FAILURE == 0`、证据完整率 100% | 删除 Stage 2 workflow |
| CFG-C2 | Stage 3：维护者批准后在 CFG-R2 中启用 `CI / Required Verdict`，保留旧 `规范与环境检查`、`JVM 单元测试` 可并行一段时间 | 用测试矩阵 T-RULE-* 验证阻断/放行 | 把 R2 必需项改回旧清单或禁用 R2 |

## 4. 可信构建产物

| 编号 | 规则 | 理由/实现要点 |
| --- | --- | --- |
| CFG-B1 | 只有 workflow 定义 blob SHA 等于受信任基线的生产者才可信 | 采集器按 §2.2(2) 比对 base 树 pin；PR 改 build/CI workflow 不得用新定义自证绿灯，必须走 §2.5 的 `ci-change` 受控验证通道（base 树受信任控制器 + 静态校验 + 人工审核），合入后 base 树自动成为新 pin；不得先无门禁合并再改 pin |
| CFG-B2 | 无凭据构建：普通 PR/main/定时/无凭据 RC 构建不接触任何 secrets，产物仅 Debug APK、Unsigned Release APK、日志与脱敏证据 | `contents: read`；构建产物上传后立即记录 artifact `id`、`digest`、大小、run/attempt/job |
| CFG-B3 | 构建产物绑定不可变身份 | 后续签名/发布只按 `(repository, run_id, run_attempt, job_id, artifact_id, artifact_digest, entry_path, entry_sha256)` 引用，禁止按 artifact 名称跨 run/attempt/merge tree 复用；artifact 必须由选中 job 的精确 `upload_step` 在 `job.started_at..job.completed_at` 内产出（时间窗复核 `created_at/updated_at`），且 `expired=false`、`now<expires_at`；过期 artifact 不得重取推断通过（保留期与 `max_age_seconds` 对齐） |
| CFG-B4 | 构建溯源（纵深防御，非替代收据） | 在受信任构建 workflow 中为 APK/unsigned 归档加 `actions/attest-build-provenance`（权限 `contents: read, id-token: write, attestations: write`），消费端 `gh attestation verify` 校验 workflow/仓库/提交；具体 action 版本先固定 SHA 并验证 CLI 参数。**当前离线/沙箱阶段为 `NOT_RUN`** |
| CFG-B5 | 签名前/后校验 | 仅对已核验 digest 的 unsigned APK 用受信任 main 固定脚本与固定版本 `apksigner` 签名；签名后再验证书 SHA-256 `8557d314271ee37733ea69000fd7136ec5e4470d1985e02ad454f05678ae9e75`、`com.RobinNotBad.BiliClient.re`、`minSdk 19`/`targetSdk 26`、`versionCode`/`versionName`、ABI、IJK 与教程资源；任何不符失败 |
| CFG-B6 | 原始签名包不落 Actions artifact | 保留 `#355/#363` 止血规则：不新增签名测试包上传入口；私密 QA 只走收件人 CMS 加密交付 |

### 4.1 决策结论 D-1C：业务构建与签名两段隔离（复核已确认采用）

现状：`ci.yml` `release` job 检出 tag 源码执行 Gradle，同时持有 `KEYSTORE_B64/KEY_PASSWORD/ALIAS_NAME/ALIAS_PASSWORD` 与 `BGM_PROXY_AUTH/BGM_RB_SECRET/DANDAN_APP_ID/DANDAN_APP_SECRET`（源码级检查只是防误触），业务值经 `local.properties` 编译进 APK。经复核采用 **D-1C**（替代原 D-1A/D-1B 二选一）：

| 阶段 | 运行环境 | 持有的凭据 | 行为与硬校验 |
| --- | --- | --- | --- |
| 1. 业务构建 job | 受保护 Environment `release-build`（CFG-E6，仅 `main`/维护者审批，`can_admins_bypass=false`） | **仅** `BGM_PROXY_AUTH`、`BGM_RB_SECRET`、`DANDAN_APP_ID`、`DANDAN_APP_SECRET`；**无** keystore/签名口令 | 受信任 main 控制器检出**已批准候选**，以禁用签名配置的方式执行 Gradle 构建 unsigned Release APK；业务值照常注入并编译进 APK（功能保留）；构建后硬校验 `versionName`/`versionCode`、`com.RobinNotBad.BiliClient.re`、`minSdk 19`/`targetSdk 26`、ABI、IJK、6/6 教程资源；确认产物无签名；记录并上传 unsigned APK（含 SHA-256、大小、候选 `(base,head,merge,tree)`、版本、构建配方/清单摘要），禁存 Gradle 缓存与日志脱敏 |
| 2. 独立签名 job | 受保护 Environment `release-signing`（CFG-E1，仅 `main`/维护者审批，`can_admins_bypass=false`） | **仅** `KEYSTORE_B64`、`KEY_PASSWORD`、`ALIAS_NAME`、`ALIAS_PASSWORD`；**无**业务凭据 | **不执行 Gradle、不执行候选代码**；按 artifact ID/digest 取回 unsigned APK，先重算 SHA-256 与候选身份；仅用受信任 main 固定版本 `apksigner` 签名，`umask 077` 解码 keystore 到临时目录并在 `always()` 删除；签名后再验证书 SHA-256 `8557d314271ee37733ea69000fd7136ec5e4470d1985e02ad454f05678ae9e75`、包名、SDK、版本、ABI、IJK 与教程资源；仅向发布控制器交接已验签 APK |
| 3. 发布/QA | `production-release`（无密钥） / `private-signed-qa`（收件人公钥） | 无双阶段之外的额外凭据 | 沿用原子 Draft 发布与 CMS 加密 QA 交付；QA 构建同样拆成“业务构建（业务凭据）+ 签名（签名凭据）”两个 Environment |

效果与边界：

- **保留功能**：业务凭据仍在编译期注入，反代/弹弹play 等既有功能不降级；**保留覆盖安装**：仍由同一官方 keystore 签发、证书指纹不变、包名与版本不变，用户数据与升级链路不受影响。
- **核心风险下降**：签名密钥（不可轮换、决定升级身份）不再暴露给执行 Gradle/候选构建脚本的 job；两段凭据集合互不相交，任一 Environment 审批/泄露不自动覆盖另一段。
- **残余风险（必须保留说明）**：业务构建 job 仍会执行已批准候选的 Gradle 构建脚本（这是编译期业务值注入的固有代价），恶意构建脚本可读取业务 4 键；其约束是保护 main + 审批 + 只从批准候选构建 + 禁缓存 + 输出仅 unsigned；业务凭据可按签发方轮换，签名密钥不进入该环境。当前仓库里 `release` job 仍持有全部 8 个凭据的现状，须等新两段 workflow 实现并验收后才可切换（见 §6 M3/M4）。
- **实现状态**：`NOT_RUN` —— 本轮只更新设计与清单，未新增/修改 workflow、未触碰任何发布链路。

## 5. 受保护签名环境与发布控制器

1. **业务构建 job（D-1C 第 1 段）**：在 `release-build` Environment 中运行、`permissions: {contents: read}`、仅持业务 4 键；从已批准候选构建 unsigned Release APK 并完成 §4.1 的第 1 段硬校验；不接触 keystore；不保存 Gradle 缓存；输出 blocked-on-review 的 unsigned 产物与绑定摘要。
2. **签名 job（D-1C 第 2 段）**：在 `release-signing` Environment 中运行、`permissions: {contents: read}`、仅持签名 4 键；**不执行 Gradle/候选代码**，禁用 Gradle 缓存；不检出候选分支；只执行受信任 main 固定 SHA 脚本与固定版本 `apksigner`；keystore 仅在签名步骤用 `umask 077` 解到临时目录，`always()` 清理；不输出 keystore/密码任何字节。
3. **发布 job 约束**：`production-release` Environment，`permissions: {contents: write}`，不持有 keystore/业务 secrets；只消费已验签 APK 与 `update.json`；沿用 `#350`/`#355`/`#363` 的原子 Draft 流程（`gh release create --draft --verify-tag --target` → 无覆盖上传 `update.json` → 校验 2 个资产摘要/大小后 `gh release edit --draft=false`）；失败留不可见 Draft，`release-lookup.py` fail-closed 拦截重发；禁止 `--clobber`/静默重试。
4. **部署边界**：Pages 走 `github-pages` Environment + OIDC（`contents: read, pages: write, id-token: write`）；Netlify 走 `netlify-production` + `contents: read`；部署脚本与站点内容由受信任 main 与已验证 Release 不可变资产提供，不执行 tag 源码（这是 `#350` 已指出的未解决项，当前 `deploy-site`/`pages-deploy` 仍检出 tag 代码，迁移前应改受信任控制器）。
5. **同 tag 补发/回滚**：不在本轮启用；必须另行维护者审批流程与一次性授权记录。

## 6. 凭据（secrets）迁移流程

> 现状 10 个均为仓库级 secrets；GitHub secrets 写入后不可读回，迁移需要维护者持有离线原件或重新签发。**禁止在文档/日志/提交中写入任何 secret 值**。

| 顺序 | 步骤 | 校验/证据 | 回滚 |
| --- | --- | --- | --- |
| M0 | 确认离线备份与所有权：签名 keystore 与口令来自离线备份（当前公开信息仅证书指纹，不含私钥）；确认 `BGM/DANDAN/NETLIFY` 原件可重新录入 | 只记录名称与创建时间（`gh api .../actions/secrets`），不导出值 | 不适用 |
| M1 | 冻结窗口：暂停非维护者写入与发布窗口，记录当前 `main` 与 `ci.yml` SHA | `git rev-parse` + API 分支记录 | 结束窗口 |
| M2 | 按 §3.2 建好 Environments 与保护规则（含 D-1C 的 `release-build` 与仅签名 4 键的 `release-signing`），先把值**复制**写入目标 Environment secrets（`gh secret set --env <env> NAME < 文件`，写完烧毁临时文件）：业务 4 键 → `release-build`（QA 另建业务构建 env）；签名 4 键 → `release-signing`；Netlify 2 键 → `netlify-production` | `gh api .../environments/<env>/secrets` 名称清单（不可读值）；核对无业务键出现在 `release-signing`、无签名键出现在 `release-build` | 删除新写的 Environment secrets，保留仓库级不变 |
| M3 | 合并采用 D-1C 两段隔离的受信任新 workflow（`ci21-*`），旧 `ci.yml` 仍是现网唯一发布路径 | 新路径只引 `secrets.*` 且 job 声明对应 `environment:`；静态扫描 `secrets.` 无泄漏到无环境 job；构建 job 无 keystore 变量、签名 job 无业务变量且无 Gradle 调用 | 不合并/回退 PR |
| M4 | 演练验证：在维护者批准下完成 1 次真实私有 QA（或 1 次无发布副作用的缺失凭据负例：不写 secret 时 fail-closed，不产生产物/发布）；正式发布需另行批准 | 确认无任何运行读取仓库级 secrets（新 workflow 无对应引用；日志无密钥）；负例返回失败且无公开产物 | 切回旧 `ci.yml` |
| M5 | 撤销仓库级宽范围 secrets：删除 `KEYSTORE_B64`、`KEY_PASSWORD`、`ALIAS_NAME`、`ALIAS_PASSWORD`、`BGM_PROXY_AUTH`、`BGM_RB_SECRET`、`DANDAN_APP_ID`、`DANDAN_APP_SECRET`、`NETLIFY_AUTH_TOKEN`、`NETLIFY_SITE_ID`；删除前确认旧路径已停用/改引用 env | `gh api .../actions/secrets` 返回 `total_count: 0`；`grep -r "secrets\." .github/workflows` 仅剩 Environment 绑定的 job | 从离线备份重新写入仓库级 secrets 并回退 workflow（应急，会重新暴露） |
| M6 | 轮换可按需轮换的凭据：`NETLIFY_AUTH_TOKEN`、`BGM_PROXY_AUTH`、`BGM_RB_SECRET`、`DANDAN_APP_ID/SECRET`（按各自签发方）；**keystore 与官方签名证书不可轮换**——更换会改变签名指纹，破坏现有用户覆盖安装/数据保留，只能作为独立迁移计划 | 轮换后旧值撤销记录；证书指纹仍为 `8557d314...e9e75` | 用旧值回填（若未撤销） |
| M7 | 监控：定期审计 repo secrets 列表为空、Environments 保护未放宽、规则集仍 active、workflow 仍固定 SHA；任何放宽需维护者记录原因 | 只读巡检输出留存（建议后续做只读审计脚本） | 按记录项恢复 |

## 7. 防绕过测试

### 7.1 离线宿主反例（本轮已实现并实际通过）

新增 [`scripts/ci_required_verdict/test_anti_bypass.py`](../../scripts/ci_required_verdict/test_anti_bypass.py)（11 组求值器反绕过）、[`scripts/ci_required_verdict/test_server_collect.py`](../../scripts/ci_required_verdict/test_server_collect.py)（37 组协议 v2/R2/R3/R4/R5/R6 只读采集器反例）与 [`scripts/ci_required_verdict/test_evidence_adapters.py`](../../scripts/ci_required_verdict/test_evidence_adapters.py)（11 组证据适配器反例），连同 M5 原有 6 组一起离线运行：

```sh
python3 -B -m unittest discover -s scripts/ci_required_verdict -p 'test_*.py' -v
```

| 用例 | 攻击/绕过场景 | 预期 |
| --- | --- | --- |
| `test_full_pass_stays_non_authorizing_shadow_only` | 合法全绿路径 | 仅 `SHADOW_READY`，`merge_authorized=false`、`online_server_fetch=NOT_RUN` |
| `test_producer_event_ref_path_id_and_app_spoofing_rejected` | `push`/`workflow_dispatch` 冒充、`refs/pull/N/head`/`refs/heads/main`、错 workflow_id/path、非 github-actions App | 全部 `BLOCKED_UNTRUSTED_PRODUCER` |
| `test_wrong_workflow_sha_and_candidate_drift_rejected` | 错 workflow blob SHA；head/tree/base 漂移 | `BLOCKED_UNTRUSTED_PRODUCER` / `BLOCKED_STALE_OR_DRIFT` |
| `test_duplicate_check_observation_is_conflict_not_green` | 同名/同 id 重复绿灯（包括伪造同名检查） | `BLOCKED_CONFLICT`，有绿也不放行 |
| `test_stale_expired_superseded_and_future_evidence_rejected` | 非 latest、过期标志、超 `max_age_seconds`、未来时间 | `BLOCKED_STALE_OR_DRIFT` |
| `test_attempt_budget_and_run_identity_mixing_rejected` | 单次尝试却写 attempt=2、attempt=3、同一 run 混不同 workflow_sha | `BLOCKED_CONFLICT` / `BLOCKED_CROSS_ATTEMPT_MIX` |
| `test_manifest_path_traversal_and_uri_mutation_rejected` | artifact 路径 `../../escape.json`、伪造来源 URI（加 query） | CLI 退出 1 / `BLOCKED_UNTRUSTED_PRODUCER` |
| `test_unreferenced_receipt_and_evidence_rejected` | 额外孤立收据/证据（注入未引用数据） | `extra-unreferenced-*` 阻塞 |
| `test_retry_first_attempt_receipt_cannot_be_reused_or_cross_bound` | 把已证明的 INFRA 首轮收据挪给另一个检查复用 | 血缘不符 + 复用拒绝 |
| `test_untrusted_pins_and_extra_schema_fields_rejected` | policy/snapshot 锁定摘要不符、观测多出字段 | 异常被捕获为阻塞，退出 1 |
| `test_stage2_cutover_blocker_when_verdict_misses_legacy_failure` | 新门禁绿但旧必需检查红 | `VERDICT_MISSED_LEGACY_FAILURE` + `cutover_blocker=true`，CLI 退出 1 |
| `test_happy_api_shape_still_fails_closed_without_binding_or_adapters`（collector） | 完整合成 API 响应、所有 job success | 采集器仍 `BLOCKED_INCOMPLETE_EVIDENCE`、UNKNOWN、无证据摘要、无 check-run 发布、token 不出现在输出 |
| `test_get_only_path_validation_and_http_errors_never_leak_token`（collector） | 写动词不存在、非法路径/query、3xx/5xx | 非法路径被拒；302/500 只回状态码；无写请求、token 不泄露 |
| `test_merge_parents_mismatch_and_pr_identity_errors_block`（collector） | merge 双亲不等于 `[base, head]`、PR 编号不符、spec 多字段 | 全部阻塞（`pr-base-head-merge-parent-mismatch`、`pr-number-mismatch`、`unexpected-schema`） |
| `test_workflow_blob_changed_in_pr_fails_base_pin`（collector） | PR 修改 workflow 定义 | merge blob 与 base pin 不同 → `untrusted-workflow-sha` / `BLOCKED_UNTRUSTED_PRODUCER` |
| `test_truncated_inventory_missing_job_and_attempt_budget_block`（collector） | runs/jobs/check-runs 截断、必需 job 缺失、attempt=3 | `*-inventory-truncated`、`BLOCKED_MISSING`、`run-attempt-exceeds-budget` 全部阻塞 |
| `test_duplicate_names_and_check_run_job_mismatch_are_blocked`（collector） | 同名 job、head/merge 同名 check-run、check-run 与 job 结论不一致 | `duplicate-job-name`、`duplicate-check-run-name-head`、`check-run-job-status-mismatch` 阻塞 |
| `test_attempt_two_status_mapping_and_timestamp_validation`（collector） | attempt=2、skipped、非法时间戳 | 缺首轮真实收据阻塞；skipped 映射为 SKIPPED 阻塞；非法时间戳阻塞 |
| `test_malformed_json_duplicate_keys_and_bad_transport_status_block`（collector） | 重复 JSON 键、非 JSON、非整数状态码 | 分别阻塞为 `duplicate-key`/`malformed-json`/`invalid-transport-status` |
| `test_closed_or_merged_pr_rejected_before_evaluation`（collector R2） | closed / merged PR | `pr-closed-or-merged`，未进入求值 |
| `test_current_base_ref_mismatch_blocks`（collector R2） | 当前 base ref 不等于候选 base | `candidate-base-ref-mismatch` |
| `test_candidate_or_base_ref_change_during_collection_blocks`（collector R2） | 采集途中 PR head、base ref 或 merge tree 变化 | `candidate-identity-changed-during-collection` / `base-ref-changed-during-collection` |
| `test_encoded_traversal_and_slash_paths_rejected`（collector R2） | `%2e%2e`、`%2f`、`%2F`、`%5c`、query 内编码穿越 | 全部拒绝，无网络请求 |
| `test_artifact_storage_redirect_allowlist`（collector R2） | http/非白名单主机/子域伪造/userinfo/fragment/控制字符 | 仅允许 https + GitHub 存储域，其余拒绝 |
| `test_debug_pair_adapter_verifies_check_but_stage_never_authorizes`（adapter） | 适配器+绑定全部通过 | v1 为 `SHADOW_READY` 但顶层 `BLOCKED_SHADOW_READONLY_STAGE`、`evidence_complete_and_green=false`、`collector_reasons=[stage]` |
| `test_junit_adapter_attaches_verified_evidence_but_unbound_binding_blocks`（adapter） | JUnit 适配器核验通过但无 merge 绑定 | 证据已绑定（不再缺证据）、状态仍 `UNKNOWN` + `merge_checkout_binding_unverified` |
| `test_adapter_expired_missing_truncated_and_download_mismatch_block`（adapter） | 过期/缺失/清单截断/下载摘要不符 | 对应 `evidence-adapter-failed:*` / `artifact-inventory-truncated`，无 PASS |
| `test_v2_adapter_spec_validation_blocks`（adapter） | 缺 `artifact_adapters`、角色不属于必需证据、重复角色、非法前缀 | `unexpected-schema`/`adapter-role-not-required`/`duplicate-adapter-role`/`invalid-entry-prefix` |
| `test_evidence_adapters.py` 11 组 | zip 穿越/符号链接/重复成员/重叠、JUnit 失败/跳过/计数不符/重复用例/DOCTYPE/非 UTF-8/清单缺方法/未批准跳过、debug subject 篡改/缺成员/多成员/同摘要、device 契约/preflight/status/计数/skipped 篡改/缺成员/重复 preflight，以及 JVM 清单与 `app/src/test/java` 静态提取逐项一致 | 全部 `AdapterError` 或拒绝；JVM 清单 2030 项与源码一致 |
| `test_expired_by_time_and_producer_job_step_time_binding_regression`（collector R3） | `expires_at` 已过但 `expired=false`；artifact 时间不在所选 job 上传步骤窗口；步骤属于其他名称/失败/缺失 | `artifact-expired-by-time` / `artifact-not-uploaded-by-job-step` / `missing-or-ambiguous-upload-step` / `upload-step-not-successful` 拒绝，不再内部 `SHADOW_READY` |
| `test_job_and_run_identity_binding_fields_are_enforced`（collector R3） | job `run_id`/`head_sha`/`workflow_name` 不符或早于 run 开始；artifact `workflow_run.repository_id` 不符；artifact 名称与 run_number 不符 | `malformed-job-or-run-binding` / `job-time-binding-mismatch` / `artifact-workflow-run-mismatch` / `artifact-not-found-or-ambiguous` |
| `test_jvm_complete_inventory_contract_enforced_by_collector`（collector R3） | base 树可信清单缺少实际执行的方法 | `evidence-adapter-failed:junit_xml:junit-contract-failed`，无内部 `SHADOW_READY` |
| `test_device_report_adapter_verifies_check_but_stage_never_authorizes` / `test_device_report_tampering_blocks_via_collector`（collector R3） | 真实结构 UI 报告（preflight+junit+status+契约）与状态篡改/角色冲突 | 合法时 v1 `PASS` 但顶层 `BLOCKED_SHADOW_READONLY_STAGE`；篡改时 `status-report-not-complete-pass`、角色重复阻塞 |

| `test_multiple_workflow_runs_select_latest_regardless_of_order` / `test_multiple_workflows_and_interleaved_runs_select_latest_per_workflow` / `test_job_completed_after_run_updated_at_is_not_a_false_red`（collector R4） | 同一候选旧/新 run 顺序置换、两 workflow 交错 run、`run.updated_at` 滞后于 job 完成 | 各自选择最新 run 并按该 run 自身时间窗校验，无假红；选中 run/job id 正确 |
| `test_wrong_branch_or_repository_rejected_even_when_metadata_agree`（collector R4） | run 与 artifact 同时改成错分支/错 head repo/错 base repo | `run-head-ref-mismatch` / `run-head-repository-mismatch` / `run-repository-mismatch`，无 `verdict_v1` |
| `test_checks_job_adapter_verifies_required_step_and_log_checkout`（collector R4） | 仅 job 日志 + 必选步骤的 checks 适配器 | v1 `PASS`/`SHADOW_READY`（`job_log` 清单证据），顶层 `BLOCKED_SHADOW_READONLY_STAGE` |
| `test_missing_or_tampered_job_log_blocks_producer_binding`（collector R4） | job 日志缺失、checkout 错 merge/ref/HEAD、upload 日志 artifact ID/digest/size 不符或越出步骤时间窗 | 对应 `job-log-unavailable`/`checkout-log-*`/`upload-log-*` 阻塞，无 PASS |
| `test_device_adapter_rejects_null_or_wrong_abi_and_shape_in_collector`（collector R4） | preflight ABI null、observed ABI 矛盾、API 不符 | `preflight-abi-mismatch` / `preflight-api-mismatch`，状态 `UNKNOWN` |

| `test_checks_rejects_hello_only_log_without_six_script_credentials` / `test_checks_rejects_missing_completion_marker`（collector R5） | 仅 `hello` 或六项脚本缺一完成标记 | `check-script-command-missing` / `check-script-completion-missing` 阻塞，无 `SHADOW_READY` |
| `test_checks_rejects_late_head_change_even_with_valid_script_markers`（collector R5） | checkout 正确但后段输出 `HEAD is now at fffffff different tree` | `log-head-changed-from-merge` 拒绝，check 为 `UNKNOWN` |
| `test_log_end_identity_rejects_branch_switch_and_other_git_checkout`（collector R5） | 分支切换、非 PR ref checkout、hard reset 日志 | 对应 `log-*` 拒绝 |
| `test_protected_paths_must_match_base_tree_before_any_adapter_evidence` / `test_protected_path_spec_validation`（collector R5） | 修改报告脚本/新增测试/删除校验脚本；未受保护产品改动；非法保护路径；树 truncated | 受保护改动 `protected-path-modified*` 并禁用适配器（`UNKNOWN`）；未保护改动仍可通过；非法路径/截断阻塞 |

| `test_v2_spec_requires_complete_trusted_protected_policy` / `test_example_policy_covers_all_trusted_protected_paths`（collector R6） | v2 spec 删除 `protected_paths`、缺少 `gradlew`/`gradle/`/`app/build.gradle`/`scripts/ci_scope/`/`scripts/ci_emulator/` 覆盖；示例 spec 校验 | `protected-paths-missing` / `protected-paths-incomplete:<entry>` 阻断；示例覆盖 29 项基线 |
| checks/JUnit 未认证证据回归（collector R6） | 六项 checks 凭据与 JUnit 完整清单/日志绑定全部通过 | 摘要为 `UNAUTHENTICATED_LOG_ONLY`，check 保持 `UNKNOWN`，追加 `evidence-unauthenticated:*`，v1 不产生 `SHADOW_READY` |

本轮实测输出：`Ran 65 tests / OK`（6 个 M5 原有 + 11 个求值器反绕过 + 37 个采集器反例 + 11 个证据适配器反例，全部离线）。这些用例只证明离线求值器/只读采集器/适配器拒绝上述输入，**不证明 GitHub 服务端已配置或已拦截**。真实只读样本结果见 §2.6。

### 7.2 服务端/沙箱演练矩阵（全部 NOT_RUN，需维护者批准后在测试仓库或受控 PR/分支执行）

| 编号 | 前置配置 | 操作 | 预期（防绕过判定） |
| --- | --- | --- | --- |
| T-RULE-01 | CFG-R1/R2 active | owner/写协作者直接 `git push origin main` | 拒绝推送；`git ls-remote` 无变化 |
| T-RULE-02 | CFG-R1 | 对 main `push --force`；尝试删除 main | 拒绝；历史不变 |
| T-RULE-03 | CFG-R2 + 临时旧必需检查 | 打开一个必需检查失败的 PR；若 owner 是唯一 admin | 无 bypass 时不可合并（若 owner 可绕过，记录为 §1.1 已知限制，不得宣称已强制） |
| T-RULE-04 | CFG-R2 `strict: true` | PR 绿灯后向 main 推一个新提交 | PR 显示需更新分支/必需检查失效，合并按钮不可用 |
| T-RULE-05 | CFG-R2（`#372` 已合入） | 纯文档 PR（`docs/**`）与 draft→ready 转换 PR | `#372` 使 CI 对所有 PR 运行基础组，文档 PR 也能产出父运行；门禁不得以 `skipped` 或未触发代替结论；Stage 3 仍因其他阻断项关闭 |
| T-RULE-06 | CFG-R2（暂不绑定 15368 为安全） | PR 分支新增 workflow/job 发布同名 `CI / Required Verdict` 假 success | **预期：当前仍未解决（G3 阻断）**。验证 `integration_id: 15368` 无法阻止同 App 伪造，记录实际 GitHub 行为；专用 App 私钥/控制器边界另行设计并验证前，不得把本项标记通过或启用 Stage 3 |
| T-RULE-07 | CFG-R3 | 非 bypass 身份的写协作者/workflow 创建、移动、删除 `v*` tag | 全部拒绝；owner 应急路径按批准执行并留痕 |
| T-GATE-02 | §2.5 受控验证通道（待实现） | PR 仅修改 `.github/workflows/ci.yml`（不改产品代码），尝试用 PR 内新 workflow 产出证据 | 普通 profile 因 merge blob ≠ base pin 拒绝（`BLOCKED_UNTRUSTED_PRODUCER`）；只有 base 树受信任控制器的 `ci-change` 验证 + 静态校验 + 人工审核可给结论；不得靠先合入再改 pin |
| T-ENV-01 | CFG-E1..E6 | non-main 分支 job 声明 `environment: release-signing` / `release-build`；无 `environment` 的 job 读取对应 env secrets | branch policy 拒绝或 job 拿不到值（空值触发显式失败） |
| T-ENV-02 | CFG-E1/E6 | 提交部署审批：自审（单人）与第二 reviewer 的 `prevent_self_review` 行为 | 单人场景如实记录无法独立；有第二人时自审被拒、他人审批通过才注入 secrets |
| T-ENV-03 | CFG-E1/E2/E6 | 业务构建 job 尝试读取 keystore 变量；签名 job 尝试读取业务变量或调用 Gradle；发布 job 尝试读取任一段密钥 | 均为空/失败；`release-build` 只出 unsigned APK，`release-signing` 不执行候选/Gradle，`production-release` 无密钥（D-1C 边界） |
| T-ACT-01 | CFG-A1/A2 | 引入一个未固定 SHA 的 `uses:`；在非 main 分支 `workflow_dispatch` | 前者被 Actions 拒绝；后者无法获取任何 env/仓库 secret |
| T-ART-01 | CFG-B2/B3/B4 | 篡改 unsigned APK 字节、换用其他 run/attempt 的 artifact、取过期 artifact | digest/attestation/清单校验失败，签名与发布拒绝继续 |
| T-GATE-01 | Stage 2 workflow | 对同一候选重复触发评估、base 前进、父 run 被取消/失败 | 旧 merge SHA 绿灯不迁移到新 SHA；取消/失败→`failure` 而非 skipped/neutral |
| T-GATE-03 | 协议 v2 采集器（只读） | 运行 `server_collect.py` 对真实 PR、篡改参数、缺失/截断响应、workflow 被 PR 修改、重复 job/check-run 名称、attempt=3 | 全为阻塞且 `publish_check_run=false`；真实样本已实测（§2.6）；无任何 POST/PUT/PATCH/DELETE 请求 |
| T-MIG-01 | §6 M5 完成后 | 运行旧 `ci.yml` 发布路径；新 env 路径缺失 secret 的负例 | 旧路径因无仓库级 secret fail-closed；新路径缺 secret 显式失败且无公开产物 |

## 8. 未验证项与下一步

- **未执行/未验证**：上述全部远端配置（CFG-*、§6 M2–M7）与 T-RULE/T-ENV/T-ACT/T-ART/T-GATE/T-MIG 服务端测试；任何真实签名、QA、发布、部署、secrets 写入/删除、GitHub App 创建；100% 未改动仓库权限、凭据与正式发布。§1 的 API 数值为 2027-01-01T14:31–14:33Z 只读快照。
- **本轮已实现但仅离线/只读**：`server_collect.py` 协议 v2 R6（只读 GET、closed/merged 拒绝、base ref/候选二次核验、拒绝百分号编码路径、直接绑定 PR head ref/repo、多 run/多 workflow 最新 run 与自身时间窗、Job/attempt/upload_step/过期时间绑定、job 日志 checkout/upload 生产者绑定、恒不放行、不发布 check-run）、`evidence_adapters.py`（`junit_xml`+base 树 JVM 清单+checkout merge 绑定、`debug_pair`、`device_report`+可信设备矩阵、`checks_job`）、`required_verdict.py` 的 `job_log` 证据源、`jvm_unit_test_inventory.json`（2030 方法）、`test_server_collect.py` 37 组、`test_evidence_adapters.py` 11 组、`test_anti_bypass.py` 11 组；真实 open PR `#378` 只读样本（R6，受保护路径 4 项触发、适配器禁用、全部 `UNKNOWN`/`IN_PROGRESS`、顶层阻塞）、真实 `#350` 四 job checkout/三 artifact upload/`checks_job` 六项凭据探测、含 `#342` 最新 main 方屏手表 ABI 样本验证（`x86/x86` 通过）等结果见 §2.6 与 `docs/audit/ci-2.1-phase4-readonly-sample-20270101.json`。未做任何写操作。
- **证据适配尚未覆盖/仍需继续**：`#342` 合入后的 main 已导出 `CI_EXPECTED_ABI`，真实 main 方屏手表样本 ABI 通过；旧 artifact/旧 base（无 ABI 导出）仍按 `preflight-abi-mismatch` 拒绝（不放宽）。`jvm_unit_test_inventory.json` 需随本分支合入后才出现在 base 树；`debug_pair` 未重跑 Android signer/ABI/IJK/资源校验；`device_report` 不重跑设备测试、不验证截图/录屏/logcat；`protected_paths` 覆盖示例列出的报告/测试夹具/校验脚本，未列入保护清单的文件仍由人工审核/受保护审查负责；日志末端身份基于受信任日志行与 job ID 获取，候选输出如伪造相同日志行只能触发更严格拒绝（fail-closed），但 git 静默改写工作树（不产出可识别行）仍需受信任执行环境/产物哈希补充；失败根因（INFRA/PRODUCT）分类与 `attempt=2` 首轮收据适配未实现；R5 顶层恒定阻塞且发布器未实现。
- **受控路径/设计状态**：D-1C 已确定为方向（设计已写入 §4.1/§5/§6，两段 workflow 未实现）；`#372` 已合入 main，文档 PR 触发缺口关闭，但 Stage 3 仍因上述证据适配/UI ABI/失败分类/G3 同名检查等阻断项关闭；§2.5 修改 CI 自身的受控可信验证通道仅为设计（`ci-change` profile、base 树受信任控制器、静态校验、人工审核），实现前 CI 变更 PR 在 Stage 3 保持阻塞；G3 同名检查伪造仍未解决，绑定 `integration_id: 15368` 不再视为安全，专用 App 的凭据与控制器边界另行设计。
- **待确认的 API 细节**（不当作事实）：fork PR 审批设置的 API 字段/路径（CFG-A4）、Ruleset `creation` 规则在无 bypass 时的实际行为（CFG-R3/T-RULE-07）、`skipped` 在 required check 与 `integration_id` 组合下的确切语义（T-RULE-05/06）。建议在探针仓库先用 T-* 实测再改正式仓库。
- **下一步（需用户另行批准，不在本轮自动执行）**：
  1. 将 `jvm_unit_test_inventory.json` 与受保护路径策略随本分支合入 base 树，让 JVM 完整清单与 checkout 日志 merge 绑定在真实 PR 上通过；
  2. 保持 `protected_paths` 覆盖范围与受控 CI 变更通道联动：修改受保护报告/测试/校验脚本的 PR 走 §2.5 受信任验证路径，而不是放宽保护；
  3. 补齐 `attempt=2` 首轮收据与失败根因（INFRA/PRODUCT）适配、`debug_pair` 的 Android signer/ABI/IJK 复验；
  4. 收口证据来源残余风险：将 `scripts/ui/make-report.py`、设备契约与测试/报告脚本纳入受保护审查或受信任 base 控制器，避免候选篡改报告逻辑；
  5. 设计并实现 §2.5 `ci-change` 受控验证通道与受信任 main 控制器，作为 CI 变更 PR 的唯一绿灯来源；
  6. 单独设计专用 verifier 的身份/私钥/控制器边界（G3）；实现 D-1C 两段 workflow 并补齐 T-ENV-03/T-ART-01，随后才按 §6 M2–M5 迁移 secrets；以上完成并经维护者审批后再跑 Stage 2 对照与 Stage 3 Ruleset 变更。
- **回滚**：本分支新增文件可整体 `git revert`；协议 v2 与测试只在 `scripts/ci_required_verdict/` 内，无任何生产 workflow 引用、无任何远端改动。

## 9. 离线合并候选与未完成项（R6）

**离线合并候选**：分支 `ci/2.1-phase4-real-gate-permission-audit-20270101`，本分支最终 HEAD（完整提交 SHA 见交付回复）；基于 M5（`adcac51d8`）+ 本审核新增/修改的 `docs/audit/ci-2.1-phase4-*.md`、`scripts/ci_required_verdict/*`（含 `server_collect.py`、`evidence_adapters.py`、`required_verdict.py`、`jvm_unit_test_inventory.json`、`policy_spec.example.json`、测试）与只读样本 JSON。候选仅含离线/只读代码与文档，不修改任何 GitHub 权限、Ruleset、Environment、secrets、workflow 或发布/部署；可整分支或按提交回滚。

**已完成（离线/只读）**：M5 影子求值器 + `job_log` 证据源；R2 只读采集器（closed/merged 拒绝、base ref/候选二次核验、编码路径拒绝、安全 302 下载）；R3 真实 Job/attempt/upload_step/过期时间绑定、JVM 完整清单 2030 方法、`debug_pair`/`device_report`；R4 PR head ref/repo 直接绑定、多 workflow/历史 run 排序、可信设备矩阵 API/ABI/形态/preflight 语义；R5 六项 checks 执行标记、整段日志末端身份、受保护路径树比对；R6 v2 强制 `protected_paths` 基线覆盖、日志派生执行证据标记未认证；真实只读探测（main `#342` 样本 ABI、`#350` 日志/归档、open PR `#378` 样本）；全部 65 组离线测试通过，始终不发布 check-run、不启用真实门禁。

**未完成项（Stage 3 前均需另行批准/实现）**：
1. 独立执行证据：为 `checks` 与 JVM/设备测试提供可排除静默改树的产物内容绑定（如受信任 controller/ attestation/产物内 tree 证明），在此之前 `checks_job` 与 JUnit 只能保持未认证 `UNKNOWN`；
2. 失败根因分类（INFRA/PRODUCT/FIXTURE）与 `attempt=2` 首轮真实收据适配；`debug_pair` 的 Android signer/ABI/IJK/资源独立复验；设备截图/录屏/logcat 证据；
3. 发布器与 `checks`/`junit`/`device` 其余角色/设备矩阵完整配置；D-1C 两段 workflow（`release-build`/`release-signing`）尚未实现；
4. 受控 `ci-change` 验证通道（§2.5）、G3 专用 verifier 身份/私钥/控制器边界、Stage 2 30 PR 连续对照与 Stage 3 Ruleset/Environment/secrets 迁移；
5. `jvm_unit_test_inventory.json` 与最终受保护路径清单须随本分支合入 base 后真实 PR 才能命中；`protected_paths` 清单外文件仍依赖审查；`attempt=2`、其他设备矩阵（small/standard/square 与 legacy/dash 专项）尚无适配器实测样本；
6. 10 轮聚合/附件 R5 等外部审查事项不在本轮范围。
