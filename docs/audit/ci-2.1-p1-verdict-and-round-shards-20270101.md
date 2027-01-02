# CI 2.1 P1 · 统一失败分类协议 v2 与分片证据聚合方案（2027-01-01，R3）

> 基线：`main @ 310d0a8a968cbe1131efcd785463b38ce2418982`（含 `#366`）。
> 性质：**纯离线影子聚合器、统一失败分类协议与负例测试（`shadow_only=true`、`replace_existing_gate=false`、`merge_authorized=false`）**。
> 本候选不改动 `.github/workflows/ci.yml`、`scripts/ui/run-on-device.sh`、`scripts/ui/make-report.py` 或任何既有门禁。

## 1. 定位与边界（R2 收敛）

- **不重造第二套分片规划器**：Dot 已持有严格的 R4 源码绑定圆屏分片规划（以真实源码清单、98 方法与原整套门禁为准）；R2 已移除此前重复造轮子的 `scripts/ui/round_shards.py` 及自推式整套门禁定义。
- **聚焦 v2 证据聚合与失败分类**：保留 [`scripts/ci_verdict/shadow.py`](../../scripts/ci_verdict/shadow.py)（v1）原样不动，通过 [`scripts/ci_verdict/sharded_verdict.py`](../../scripts/ci_verdict/sharded_verdict.py)（v2）复用 v1 全部基础校验原语，并以**外部独立可信输入**的形式消费 R4 源码清单、98 方法、原始门禁及分片组契约。
- 面向 P1 全量要求，v2 在 v1 基础上补齐 5 类结构能力：
  1. 绑定 `workflow`、`device_id`、`abi`、`shard`；
  2. 原始证据摘要清单（`evidence.digests`）与时效窗口校验（`observed_at`/`expires_at`/`expired`）；
  3. 实际 `SKIP` 强绑定原始理由与原始证据摘要（`skip_details.{reason,evidence_key,evidence_sha256}`）；
  4. 强制且不可绕过的 `shard_groups` 跨分片完整性与隔离聚合校验；
  5. 外部独立整套门禁 vs 外部 R4 分片组的对照器 `compare_monolithic_and_sharded()`（绝不从分片反推整套门禁）。

## 2. 统一结果协议 v2 硬约束

1. **完整 9 态 + `UNKNOWN` 兜底**：`PASS`、`PRODUCT_FAIL`、`INFRA_FAIL`、`FIXTURE_FAIL`、`TIMEOUT`、`FLAKY`、`NOT_RUN`、`NOT_REQUIRED`、`CANCELLED`；任何缺失、冲突、过期、未绑定、策略绕过或未知状态一律 `UNKNOWN`（阻塞）。
2. **每条记录必绑字段**：候选 `repository/pr/base/head/merge/tree/parents`、构建 `pair`（`subject/variant/recipe_sha256/producer_run/producer_attempt/producer_job/artifact_id/archive_sha256/app_sha256/test_sha256`）、执行 `workflow/run/run_attempt/job/runner/device_id/api/abi/shard/guest/execution`、精确全量方法清单 `expected_methods`、必测方法 `methods`、逐项豁免 `allowed_skips`、实际跳过证据 `skip_details`、后置门禁 `gates`、原始证据摘要 `evidence.{observed_at,expires_at,expired,digests}` 与连续尝试序列 `attempts`。
3. **实际 `SKIP` 强证据绑定（R2 硬化）**：
   - `raw["skip_details"]` 的键集合必须与 `raw["methods"]` 中状态为 `SKIP` 的方法集合完全一致（缺项、多余项均拒绝）；
   - 每项必须包含精确三元组 `reason`、`evidence_key`、`evidence_sha256`，且 `evidence_key` 必须存在于 `raw["evidence"]["digests"]` 且摘要字节一致；
   - 终端 `PASS` 路径下，`reason` 必须与策略 `allowed_skips[method]` 字节级完全一致，杜绝仅核对方法名而篡改/省略跳过原因或脱离原始日志证据。
4. **有限重试边界**：最多 1 次重试，仅限策略显式允许的装包前基础设施失败（`kitkat-acore-pre-apk` 或 `pre-apk-emulator-infra`），必须满足无应用安装/无产品执行证明、同一 `workflow/run/run_attempt/job/runner/abi/shard`、同一验证 APK pair、**全新不同的 `guest` 摘要**，且输出必须保留 attempt 1 的 `INFRA_FAIL`。`PRODUCT_FAIL` 后重跑通过一律记 `FLAKY` 并阻塞；`FIXTURE_FAIL`/`TIMEOUT`/`CANCELLED`/`NOT_RUN`/`UNKNOWN` 均不允许洗绿。
5. **不可绕过的跨分片完整性约束（R2 硬化）**：
   - `require_same_pair` 与 `require_distinct_guests` **强制恒为 `true`**；任何策略将其设为 `false` 直接以 `same-pair-constraint-disabled` / `distinct-guests-constraint-disabled` 失败关闭（CLI 输出 `status="UNKNOWN"`、`evidence_complete_and_green=false`）；
   - 所有声明了 `shard != null` 的 lane **必须恰好归属一个独立且完整的分片组**（`len(shards) >= 2`）；删除 `shard_groups`、漏归组任何分片、同一分片重复归入多组、将非分片 lane 混入分片组、声明缺失成员策略或任意成员未执行（`attempts == []`）一律判定 `UNKNOWN` 且阻塞；
   - 分片组所有成员必须声明一致的非空 `pair_variant` 与 `recipe_sha256`，运行时必须共用完全相同的 1 份已验证 APK pair，且所有 attempt 的 `guest` 两两严格不同；
   - **原始必需证据并集与整套等价（R3/R4 硬化）**：`shard_groups` 强制声明 `expected_required_evidence`，校验各分片 `required_evidence` 并集严格匹配；运行态记录每项原始必需证据的归属分片与真实 SHA-256 digest（`observed_required_evidence`）；`compare_monolithic_and_sharded()` 同步校验整套门禁与分片组的原始必需证据集合及实际采集 digest 一致，禁止仅凭同名 gate 宣告 `EQUIVALENT_PASS`。明确口径：**整套与分片属不同独立 AVD 运行，各自生成的同名证据（如 `preflight`/`junit`/`watch_later`）不要求字节摘要相同，但每件证据的角色、来源（整套或具体 `shard_lane`）、原始内容和实际 SHA-256 摘要必须可独立核验**。

## 3. 外部 R4 分片与原整套门禁的独立对照（增量并行验证路径）

1. **阶段 1（当前，纯离线）**：保留原整套 `UI 冒烟（圆屏手表）` 门禁不变；由 [`scripts/ci_verdict/test_sharded_verdict.py`](../../scripts/ci_verdict/test_sharded_verdict.py) 验证全部 9 态、R2 三个假绿反例（关闭约束、删除/篡改 `shard_groups`）、`SKIP` 理由与原始证据摘要绑定，以及外部 R4 形态（64/6/28 共 98 方法、41 必测、1 跳过、12 项独立整套门禁）的等价与漂移负例。
2. **阶段 2（增量并行影子，待 Dot 集成 R4 规划与 `#342`/`#345` 后实施）**：在同一 `ci.yml` 运行中，复用同一 `Re-BiliTerminal-debug` 构建产物，保留原整套 `UI 冒烟（圆屏手表）` 作为必选门禁，额外并行运行 R4 独立 AVD 影子分片 job，将外部 R4 策略和原始整套门禁策略输入 `sharded_verdict.py --compare-monolithic ... --compare-shard-group ...`，输出 `EQUIVALENT_PASS`、`EQUIVALENT_BLOCKING`、`DIVERGENT_VERDICT` 或 `INCOMPLETE_EVIDENCE`（检测静态契约漂移、跨整套/分片 APK 错配、共享 guest、方法结果或跳过原因偏差）。
3. **阶段 3（十轮同构等价验证与维护者审批切换）**：在同一冻结构建上连续 10 轮并行复测，要求 10/10 为 `EQUIVALENT_PASS`、无漏方法、无额外跳过、所有后置门禁与证据完整率 100%，并量化墙钟与总 Runner 秒数对照后，方可经维护者批准评估是否由分片接管原整套圆屏门禁。
