# CI 2.1 P4 · 统一可信门禁与发布权限隔离方案及维护者配置清单（2027-01-01）

> 基线：`main @ 26456baac3ecb382517065da8b6629bf3e91c78e`（已合入 `#350` Release shadow、`#355`/`#363` Stopgap 与 `#366` APK Pair 守卫）。
> 性质：**纯离线影子设计、无凭据本地模拟与维护者审批清单**。
> **红线声明**：本候选**不**创建任何真实签名/发布/部署入口，**不**运行含凭据工作流，**不**改动分支保护、Ruleset、Protected Environments 或 secrets；所有需要维护者权限的配置步骤仅列于 §5 清单，未经维护者明确批准不得实施。

> **后续设计覆注（不是执行授权）**：§3、§5 A/B 所列“签名环境同时存业务键”、在仓库级恢复 secrets 的旧草案不再作为迁移或回滚指导。以 [D-1C 与独立执行证据边界](ci-2.1-phase4-independent-execution-contract-20270102.md) 和 [Phase 4 权限审计](ci-2.1-phase4-real-gate-and-permission-audit-20270101.md) 为后续评审依据；无任何管理员配置已因此完成。

## 1. 与既有成果的分工衔接（零重复造轮子）

| 模块 / PR | 已有职责 | P4（本候选）补齐内容 |
| --- | --- | --- |
| [`scripts/ci_verdict/shadow.py`](../../scripts/ci_verdict/shadow.py)（v1）与 M3 R3 `sharded_verdict.py`（v2） | 单设备/分片组粒度的 9 态分类、单次装包前 `INFRA_FAIL` 重试与原始证据校验 | 保持不动，作为上游细粒度设备证据层 |
| [`scripts/ci_release_guard/shadow.py`](../../scripts/ci_release_guard/shadow.py)（`#350`） | 下游特权域（`qa` / `new` / `repair` / `pages` / `netlify`）的影子边界比对与 `approval_binding` | 保持不动，通过 `verdict_digest -> rc.gate_digest` 与本候选无缝联动 |
| `.github/workflows/ci.yml` + `scripts/release-lookup.py`（`#355`/`#363`） | 现网止血（移除 `test-apk`、原子 Draft 发布、官方证书指纹校验、fail-closed lookup） | 保持不动，作为现网生产基线直到维护者分阶段切换 |
| **新增 [`scripts/ci_required_verdict/required_verdict.py`](../../scripts/ci_required_verdict/required_verdict.py)** | — | **PR 合并面统一可信门禁 `CI / Required Verdict` 离线影子聚合器**、7 类防伪/漂移/冲突/跨 attempt 校验与 Stage-2 旧门禁并行对照器 |

## 2. 统一可信门禁 `CI / Required Verdict` 设计与防伪机制

### 2.1 Fail-Closed 门禁语义
- **阻断一切非终端绿灯**：必需检查出现缺失（`BLOCKED_MISSING`）、`SKIPPED`、`NOT_RUN`、`NOT_REQUIRED`、`IN_PROGRESS`、`CANCELLED`、`TIMEOUT`、`INFRA_FAIL`、`PRODUCT_FAIL`、`FIXTURE_FAIL`、`FLAKY`、`UNKNOWN`、证据不全/摘要失配、或重试后仍失败，一律拒绝 `SHADOW_READY`。
- **有限重试纪律**：仅策略显式允许的设备检查（`allow_infra_retry=true`）允许单次装包前 `INFRA_FAIL` 重试并保留首败记录；`PRODUCT_FAIL` 经重跑变绿强制升格为 `FLAKY`（`BLOCKED_FLAKY`）并阻断合并。

### 2.2 七类防伪与防绕过约束（R3 硬化，已由离线负例逐项复现）
1. **防伪造生产者与错误 `workflow_sha`**：策略为每项必需检查锁定精确 `expected_workflow_sha`（40 位 hex），强制校验 `app_slug == "github-actions"`、精确数值 `workflow_id`、规范 `workflow_path`、`workflow_sha == expected_workflow_sha`、精确事件 `pull_request` 与精确 `ref == refs/pull/<pr>/merge`；拒绝第三方 check-run、个人 token 状态、`push`/`workflow_dispatch` 伪造 PR 门禁，或由未锁定提交执行的工作流。
2. **防候选漂移**：每条观测与 raw 回执均须精确匹配 `repository/pr/base/head/merge/tree` 及有序双亲 `[base, head]`，阻断 PR synchronize 后残留的旧提交绿灯。
3. **防过期绿灯与时钟倒流**：强制 `latest_for_candidate == true`，并强制严格单调时序链 `first_observed_at < observed_at <= collected_at <= now < expires_at`（`observed_at` 晚于快照 `collected_at` 直接以 `observed-after-snapshot-collection` 阻断），且不超过 `max_age_seconds`。
4. **防工作流/Job 名称冲突**：同一 `check_id` 或同一 `check_name` 出现多条观测（如 PR 在分支内新增同名 workflow/job 试图顶替正式门禁）一律 `BLOCKED_CONFLICT`，绝不“有绿即过”。
5. **防外部假来源 URI、任意伪造 64 位摘要与重复回执（R3/R4 硬化）**：`snapshot.evidence_manifest` 的每条记录精确绑定 `repository`、`run_id`、`run_attempt`、`producer_job_id`、`artifact_id` 与安全相对路径 `artifact_entry_path`，且 `source_uri` 必须字节级等于规范 GitHub Actions API 逻辑定位符（`https://api.github.com/repos/<repo>/actions/runs/<run>/attempts/<attempt>/jobs/<job>/artifacts/<artifact_id>/<path>`）；评估器对 `receipts.evidence_contents` 真实原始字节重算长度与 `sha256`。**诚实边界**：该 GitHub URI 仅作为离线逻辑定位符格式约束，不等于证实已在线从服务器取得产物；真实服务器取证处于 `NOT_RUN`（输出固定标注 `online_server_fetch="NOT_RUN"`、`shadow_only=true`）。
6. **防异常重试次数（如第 99 次运行）与首轮证明虚构/空壳 INFRA 洗绿（R3/R4 硬化）**：全局 `run_attempt` 硬限制为 `1` 或 `2`；`attempts == 1` 强制 `run_attempt == 1`；`attempts == 2` 强制提供独立 `first_attempt_receipt_sha256` 指向真实首轮失败回执，**实际解析验证** `pre_apk_infra_failure` 原始 JSON 载荷内容，并将全部 5 项 `pre_apk_proofs` 摘要强制要求两两互异且**经由同一套 `verify_evidence_items()` 证据验证器逐项核验原始字节与受信任来源定位符**；产品失败重试一律判 `BLOCKED_FLAKY`。
7. **防快照篡改**：策略与快照均由外部独立 `policy_sha256`/`snapshot_sha256` 锁定，每条观测均与 `receipts.entries[receipt_sha256]` 逐字段字节比对。

### 2.3 三阶段渐进切换方案（当前仅在 Stage 1 离线）
1. **Stage 1（纯影子离线 + 宿主自测）**：仅在独立离线/只读影子检查运行 `required_verdict.py`；始终输出 `shadow_only=true`、`merge_authorized=false`、`replace_existing_checks=false`；不修改任何分支保护规则。
2. **Stage 2（与原必需检查并行对照）**：保留全部现有分支保护必需检查不变；在可信 `main` 只读采集器上并行计算 `CI / Required Verdict`，并调用 `compare_with_legacy_checks()` 逐 PR 记录 4 类对照结果：
   - `CONCORDANT_PASS` / `CONCORDANT_BLOCK`（双侧一致）；
   - `VERDICT_STRICTER_THAN_LEGACY`（新门禁捕获旧门禁遗漏的跳过/过期/漂移/证据缺口）；
   - `VERDICT_MISSED_LEGACY_FAILURE`（**硬阻断切换信号**：一旦出现旧门禁阻断而新门禁判绿，立即中止切换并修补采集器/策略）。
   - 切换准入门槛：连续至少 30 个真实 PR（含全量与高风险变更）达到 **0 次 `VERDICT_MISSED_LEGACY_FAILURE`** 且证据完整率 100%。
3. **Stage 3（维护者审批切换）**：仅在 Stage 2 零漏测证据闭环后，由维护者按 §5 清单在分支保护/Ruleset 中启用 `CI / Required Verdict`，再按需收口旧静态检查列表。

## 3. 六域职责与最小权限隔离架构

| 流水线域 | 触发来源与可执行源码 | 最小 GitHub Token 权限 | 绑定 Protected Environment | 允许访问的 Secrets | 产物与交付边界 |
| --- | --- | --- | --- | --- | --- |
| **1. 普通 PR / `main` CI** | `pull_request` / `push main`；候选代码仅在无凭据 runner 执行 | `contents: read`（`ci_pair` 消费端仅加 `actions: read`） | 无 | **0 个** | 仅 Debug APK、测试日志、脱敏证据；永不接触签名/业务/部署凭据 |
| **2. 定时完整回归** | `schedule`（`main`）；永远跑完整 4 设备矩阵 + 专项全集 | `contents: read` | 无 | **0 个** | 完整回归证据；不受 Scope Planner 缩域影响 |
| **3. 无凭据 RC** | 受保护 `main` 显式触发（`workflow_dispatch`） | `contents: read` | 无 | **0 个** | 产出不可变 Unsigned Release APK + `FULL_RC_PASS` 全套多设备证据回执（`gate_digest`） |
| **4. 私有签名测试包（保留现有能力）** | 独立 `qa/*` 分支固定源码或受保护 `main` 控制器 + 维护者审批 | `contents: read` | `private-signed-qa`（需维护者审批） | 仅签名 4 键 + 业务 4 键 + 收件人公钥（**非仓库级**） | 保留当前私密、官方证书签发（可覆盖安装保数据）、收件人 CMS 加密 `.cms` 交付；**零公开 APK、零明文 Actions artifact** |
| **5. 正式 Release** | 仅受保护 `main` 可信控制器 + 维护者审批 + 一次性 grant（经 `#350` `ci_release_guard` 校验） | `contents: write`（仅发布步骤；签名步骤 `contents: read`） | `release-signing`（签名）→ `production-release`（发布） | `release-signing` 持签名+业务 secrets；`production-release` 仅发布权限，**不持 keystore** | 严格绑定完整 RC 证据、精确 `(sha, tree)`、tag、`com.RobinNotBad.BiliClient.re`、官方 signer `8557d314...e9e75`、minSdk 19 / targetSdk 26、`versionCode`/`versionName`、6/6 教程插图 |
| **6. 官网部署（Pages + Netlify）** | 自动：上游正式 Release 控制器成功 `workflow_run`；手动：仅受保护 `main` 显式勾选 | Pages: `contents: read, pages: write, id-token: write`；Netlify: `contents: read` | `github-pages` / `netlify-production` | Pages 仅 OIDC；Netlify 仅 `NETLIFY_AUTH_TOKEN` + `NETLIFY_SITE_ID` | **保留既有节奏**：Pages 每版部署，Netlify 按 `deploy-manifest.json` 每 4 个 release 部署；站点脚本来自受保护 `main`，版本数据来自已验证 Release 不可变 `update.json`（不执行 tag 源码） |

## 4. 正式发布非原子失败与安全恢复设计

1. **签名前冻结（只读阶段，零外部副作用）**：校验 `FULL_RC_PASS`、`tag` 指向精确 `target_sha`、`release-lookup.py release-state` 返回可信 `absent`、`versionCode` 严格大于最新正式 Release、一次性 grant 未被消费且未过期。任一失败直接退出，零状态残留。
2. **签名阶段隔离（无候选代码执行）**：在 `release-signing` Environment 中禁用 Gradle 缓存；仅对已核验 SHA-256 的 Unsigned Release APK 执行受信任 `main` 固定版本的 `apksigner`，随后校验官方证书指纹、`applicationId`、SDK、ABI、IJK 与 6/6 资源冒烟；`always()` 删除 keystore 与临时文件。
3. **原子 Draft 发布与故障恢复**：
   - 步骤 A：`gh release create <tag> <apk> --draft --verify-tag --target <target_sha>`；
   - 步骤 B：按已验签 APK 实际 `versionCode`/`sha256`/`size` 生成并校验 `update.json`，无覆盖上传（禁止 `--clobber`）；
   - 步骤 C：查询草稿 Release 精确核验 `draft == true`、资产数为 2（APK + `update.json`）且名称与字节大小完全匹配后，执行 `gh release edit <tag> --draft=false` 单步公开。
   - **半失败恢复规则**：若步骤 A/B/C 任一步失败，**绝不公开草稿、绝不静默重试覆盖**；残留的不可见 Draft 由 `release-lookup.py` 拦截后续重复发布（返回 `draft_exists`），由维护者核查原因后按一次性人工清理或独立 `repair-release` 审批流程处理。

## 5. 维护者权限配置与回滚清单（未实施，待批准）

> **注意**：以下 5 项均需仓库管理员/维护者权限，**本轮未做任何远端修改**。必须按序实施，且每一项均配有可立即执行的回滚路径。

### 清单 A：创建 5 个受保护 GitHub Environments（Settings → Environments）
| Environment 名称 | 保护规则（Deployment branches & reviewers） | 绑定 Secrets / 权限 | 回滚方法 |
| --- | --- | --- | --- |
| `private-signed-qa` | Required reviewers（维护者）；仅受保护 `main`（或指定 `qa/*` 保护规则） | `KEYSTORE_B64`、`KEY_PASSWORD`、`ALIAS_NAME`、`ALIAS_PASSWORD`、`BGM_*`、`DANDAN_*`、`QA_RECIPIENT_CERT` | 保留旧仓库级 secrets 直至验收完；回滚时停用新 workflow 入口并删除该 Environment |
| `release-signing` | Required reviewers（维护者）；仅 `main` | `KEYSTORE_B64`、`KEY_PASSWORD`、`ALIAS_NAME`、`ALIAS_PASSWORD`、`BGM_PROXY_AUTH`、`BGM_RB_SECRET`、`DANDAN_APP_ID`、`DANDAN_APP_SECRET` | 同上；在未撤销旧 `ci.yml` 仓库级 secrets 前可零停机切回 |
| `production-release` | Required reviewers（维护者）；仅 `main` | 无签名密钥；仅授发布审批门禁 | 删除 Environment 绑定，回退至 `#355`/`#363` 止血版 `ci.yml` |
| `github-pages` | 仅 `main`（保留现有 Pages OIDC） | 无长效密钥（仅 OIDC） | 恢复现有 `ci.yml` `pages-deploy` 环境规则 |
| `netlify-production` | Required reviewers（可选）或仅 `main` | `NETLIFY_AUTH_TOKEN`、`NETLIFY_SITE_ID` | 在删除仓库级同名 secrets 前随时回切现有 `deploy-site` |

### 清单 B：Secrets 迁移顺序（零中断双轨迁移）
1. **复制而非剪切**：先把签名 4 键 + 业务 4 键写入 `release-signing`（及按需写入 `private-signed-qa`），把 Netlify 2 键写入 `netlify-production`。
2. **演练验证**：在新受保护控制器完成至少 1 次真实 RC + 私有 QA / 正式发布验收后，确认无任何路径再读取仓库级 secrets。
3. **撤销仓库级宽范围 secrets**：删除 Repository-level 的 `KEYSTORE_B64`、`KEY_PASSWORD`、`ALIAS_NAME`、`ALIAS_PASSWORD`、`BGM_*`、`DANDAN_*`、`NETLIFY_*`（使普通分支与任意 PR/workflow 彻底无法读取）。
4. **回滚方法**：维护者从离线安全备份重新写入对应 Repository secrets 并切回 `#363` 基线 `ci.yml`。

### 清单 C：Repository Rulesets（Settings → Rules → Rulesets）
1. **Branch Ruleset `protect-main`**（目标 `refs/heads/main`）：
   - 禁止删除（Restrict deletions）、禁止 force push（Block force pushes）、要求 Pull Request 与独立审批、要求最新同步提交通过必需检查（Stage 2 保持现有检查，Stage 3 切为 `CI / Required Verdict`）。
   - **回滚**：在 Rulesets 页面将 `protect-main` 切为 `Evaluate` 或 `Disabled`（保留禁止 force push）。
2. **Tag Ruleset `protect-release-tags`**（目标 `refs/tags/v*`）：
   - 禁止更新（Restrict updates / force-push tag）与禁止删除（Restrict deletions）；仅维护者 / 发布控制器 App 允许创建新 `v*` tag。
   - **回滚**：在 Rulesets 页面将 `protect-release-tags` 切为 `Disabled`。

### 清单 D：GitHub Actions SHA Pinning 与策略收紧（Settings → Actions → General）
1. **前置**：先提交单独 PR 将 `.github/workflows/*.yml` 中全部浮动 major tag（当前 `validate-ci.sh` 统计 13 个 workflow 存在浮动 tag）固定为经核验的 40 位 commit SHA。
2. **启用**：开启 `Require actions to be pinned to a full-length commit SHA`（`sha_pinning_required=true`），保持默认 `Workflow permissions = Read repository contents and packages permissions`。
3. **回滚**：若个别外部 action 紧急受阻，临时关闭 `sha_pinning_required` 或更新固定 SHA，不放宽默认 token 写权限。

### 清单 E：分支保护必需检查切换（Stage 2 → Stage 3）
1. **Stage 2 并行期**：保留现有必需检查列表，仅以非必需方式附加 `CI / Required Verdict (shadow)`，核对连续 30 次 PR 0 漏测（`VERDICT_MISSED_LEGACY_FAILURE == 0`）。
2. **Stage 3 切换**：维护者批准后，在 `protect-main` 中将必需检查切换为 `CI / Required Verdict`（并保留 `规范与环境检查` 与 `JVM 单元测试` 作为可选双保险）。
3. **回滚**：在 `protect-main` 中移除 `CI / Required Verdict` 并恢复原必需检查清单（约 1 分钟内生效，零代码变更）。
