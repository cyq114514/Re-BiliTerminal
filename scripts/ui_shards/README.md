# Phase 2 UI 分片执行与证据汇集适配器（`scripts/ui_shards`）

> 性质：**独立离线/影子分片执行与证据汇集适配层**（`shadow_only=true`、`merge_authorized=false`、`replace_existing_gate=false`）。
> 基于 `#371`（`scripts/ci_verdict/sharded_verdict.py`）v2 分片结果协议；**不修改任何现有生产 Workflow、不修改 `scripts/ui/run-on-device.sh`、不减少任何测试类/方法/后置门禁**。

## 模块职责

- [`plan.py`](plan.py)：源码绑定整类分片规划器。独立声明 `round-watch` API 30 整套真值（21 类 / 10 项后置门禁 / 14 项必需原始证据，含 `guest_identity`），扫描真实 `app/src/androidTest/java/` 源码与 [`round-watch-api30.json`](../ui/contracts/round-watch-api30.json)（99 个 `@Test` 方法、42 个必测方法、1 个合法跳过 `UiSmokeTest#rotationSmoke`），提供 `3shard`（65 / 6 / 28）与 `4shard`（35 / 30 / 6 / 28）整类不拆类拓扑并输出 `#371` v2 `policy.json` 与分片级 `method-contract.json`。
- [`safe_io.py`](safe_io.py)：受约束根目录逐层 `openat` + `O_NOFOLLOW | O_DIRECTORY | O_CLOEXEC` 安全读取器与完整 ISO BMFF MP4 容器解析/生成器（含 `mdhd`/`minf`/`vmhd`/`dinf`/`stbl`/`stsd`/`stts`/`stsc`/`stsz`/`stco` 与可解码 384×384 Baseline JPEG 帧）。拒绝父目录/叶节点软链接、路径穿越、硬链接（`st_nlink != 1`）、非普通文件、超限文件及写入竞态，并将已验真的内存字节封存进私有临时快照供既有权威校验器读取，消除 TOCTOU 窗口。
- [`executor.py`](executor.py)：独立分片执行适配器。
  - Guest 生命周期身份（`derive_guest_identity`）**仅绑定真实内核 `boot_id` UUID**（不混入可选 `host_process_id`、`lane`、`execution`、`preflight_sha256` 或裸 `serial`），每次执行落盘 `schema=2` 的原始 `guest-identity.json`（含 `evidence_origin`、`REBILI_GUEST_EXIT=0` 退出见证及全生命周期检查点），缺失或非法时 fail-closed；
  - **真实 AVD 前后身份一致性**：`AdbShardBackend` 在 `pre_install`、`post_instrument`、`post_gates` 三个节点逐项复核 `get-serialno`、`emu avd name`、`ro.kernel.qemu=1`、`sdk`、`abi`、`boot_id`（含退出见证）及 `host_process_id`（零默认回填），任意节点探针失败或身份漂移立即 fail-closed（`avd-identity-drift:*`）；
  - `AdbShardBackend` 严格检查所有设备属性、APK badging、安装、清理、隔离 prefs、无线/电量/动画、夹具与后置门禁，预检/隔离完成前不预建 `screenshots/` 或 `logcat/`，仅当经 `preflight.failure_receipt()` 独立验真装包前基础设施失败且具备真实宿主 `guest_provisioner` 时允许至多 1 次全新 Guest 重试并保留 `attempt-1`；
  - `ShardExecutor` 无生产绕过开关，非法重放仅存在于模拟故障注入辅助函数 `inject_simulated_illegal_replay`。
- [`collector.py`](collector.py)：fail-closed 证据汇集与 `#371` v2 协议适配器。
  - **严格区分本地结构校验与真实设备验证（离线候选冻结规则）**：`structural_evidence_valid` 仅表示原始文件格式、仓库权威校验器与 `#371` 协议闭合；外部 `trusted_witness` JSON 在**尚未接通独立验签或受信任只读服务端采集器**（`INDEPENDENT_WITNESS_AUTHORITY_WIRED = False`）前，**仅能证明 `witness_structure_matched`（外部 JSON 与受约束原始产物结构/摘要匹配）**，`trusted_witness_verified`、`real_android_verified`、`ready_for_maintainer_review` **恒为 `False`**；
  - **默认严格隔离模拟证据（`allow_simulated=False`）**：`real-avd` 强制要求真实非模拟 `host_process_id`（拒绝缺失或 `sim-`/`fake-`/`mock-` 前缀）与完整正向耗时证据（`duration_seconds > 0` 且与 `started_at`/`finished_at` 一致）；默认直接拒绝 `simulated-local`（`simulated-evidence-rejected-in-real-mode`），任何混用真实与模拟分片/轮次的集合即使开启 `allow_simulated=True` 也一律 fail-closed（`mixed-real-and-simulated-evidence`）；
  - 独立复核 `guest-identity.json` 的全部三段 AVD 检查点（`pre_install` / `post_instrument` / `post_gates`）前后一致，并跨分片/跨 attempt 检测 `raw boot_id` 与 `host_process_id` 碰撞；
  - 全部磁盘读取经 `ConfinedRoot` 受约束遍历，**直接调用既有仓库权威校验器**复核真实原始证据（`junit_evidence.read_reports`、`preflight.failure_receipt`、`verify-watch-later-standard.py::verify_standard`、`legacy-resources/evidence.py::verify_hiwear_files / verify_account_files / screenshot`、`hiwear_fixture_ime_host.py` schema v2、`inspect_mp4_container` + 宿主机 `ffprobe`、`offline-cache-fixture.sha256` + `offline-feed-path-audit.json`、`menu-glyphs` XML + 4 张 PNG、`external-mp4` 日志 + PNG），拒绝一切仅凭文本标记或 JSON 声明的假绿，以及跨 attempt / 跨 run / 跨 SHA 的伪造收据。
- [`shadow_compare.py`](shadow_compare.py)：原始证据重算型分片影子对照与多轮队列聚合器（`shadow_only=true`、`merge_authorized=false`、`replace_existing_gate=false`）。
  - **绝不信任外部传入的汇总布尔值或结论**：`aggregate_shadow_rounds()` 强制要求固定 `policy`、`policy_sha256` 与 `now_utc`，对每一轮原始受约束目录重新走完整 `collect_and_evaluate()` 与 `#371` 重算；无原始目录的纯汇总字典（含重复 10 次的空壳 `real-avd`/`EQUIVALENT_PASS` 报告）直接 fail-closed；
  - **本地结构验证与正式验收就绪分离 + 真实验收硬下限固定 10 轮（`MIN_REAL_ACCEPTANCE_ROUNDS = 10`）**：`structural_cohort_valid` 仅校验结构与跨轮绑定（候选 SHA/tree、冻结构建 APK 对内容、`policy_sha256`、跨轮唯一 `(run, run_attempt)` / job / `round_id` / 规范目录 / `inventory_sha256`、三段检查点、跨轮唯一 `boot_id` 与 `host_process_id`、正向耗时）；缺少外部独立 `trusted_witness`、模拟证据、或轮次 / `required_rounds < 10`（仅输出诊断 `diagnostic_only=True`）时，`real_android_verified` 与 `ready_for_maintainer_review` 恒为 `False`；CLI `--trusted-witness` 禁止放在产物目录内自证。
- [`sim_evidence.py`](sim_evidence.py)：仅用于本地模拟与故障注入的权威格式原始产物生成器（生成可通过上述全部真实校验器的合法 PNG、MP4、Watch Later/HiWear 原始流与收据）。
- [`cli.py`](cli.py) & [`test_ui_shards.py`](test_ui_shards.py)：统一 CLI（`plan`、`run-shard`、`collect`、`shadow-compare`、`fault-inject`）与完整单元/安全/反例/身份一致性/隔离/影子对照回归集。

## 本地常用命令

```bash
# 运行完整单元测试、安全边界、身份一致性、模拟隔离与影子对照回归
python3 -B -m unittest discover -s scripts/ui_shards -p 'test_*.py' -v

# 生成源码绑定分片计划与 #371 v2 policy（含整套对照）
python3 -B scripts/ui_shards/cli.py plan --topology 3shard --include-monolithic
python3 -B scripts/ui_shards/cli.py plan --topology 4shard --include-monolithic

# 运行端到端本地故障注入矩阵（24 场景，显式 simulated-local 模式）
python3 -B scripts/ui_shards/cli.py fault-inject --topology 3shard
python3 -B scripts/ui_shards/cli.py fault-inject --topology 4shard

# 运行分片影子对照（默认仅接受 real-avd；本地模拟需显式 --allow-simulated）
python3 -B scripts/ui_shards/cli.py shadow-compare \
  --policy <policy.json> --round-dir <round-01> --round-dir <round-02> \
  --required-rounds 10 --out-dir <out-dir>
```

## 边界说明

- 本模块当前处于本地实现与宿主故障注入阶段，**真实 GitHub Actions Android 模拟器上的分片执行、真实设备耗时、真实 HiWear/Clannad/Watch Later/OfflineFeed 设备产物采集与 10 轮同构稳定性对照均为 `NOT RUN`**；
- 生产 `.github/workflows/ci.yml` 及原整套 `round-watch` 门禁保持完全不变。

十轮真实试验的[冻结产物、独立消费、测量与阻塞清单](TEN_ROUND_PILOT.md)。旁路输入核对不接入现有门禁，匹配不代表已运行设备。
