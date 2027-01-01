# CI 2.1 Phase 2 · 实际 UI 分片执行与证据汇集适配器（2027-01-01，R7 离线候选冻结）

> 基线：基于 `#371`（`ci/ci21-sharded-verdict-m3-20270101 @ 15ce0be46`，父提交 `origin/main @ 29aba4c46`）、R1（`14e2e8a7e`）、R2（`e0fe075c7`）、R3（`4afa8f34b`）、R4（`68e9d58cf`）、R5（`38568e7e7`）与 R6（`d69f01fff`）。
> 性质：**独立分片执行层、证据汇集适配器与原始证据重算型分片影子对照层（离线候选冻结，`shadow_only=true`、`merge_authorized=false`、`replace_existing_gate=false`、`INDEPENDENT_WITNESS_AUTHORITY_WIRED=false`）**。
> 约束：不修改 `.github/workflows/*.yml`、不修改 `scripts/ui/run-on-device.sh` / `make-report.py`、不修改 `#371` 协议正文、不减少任何测试类/方法/后置门禁。

## 1. 背景与 R6/R7 最终收口（离线候选冻结）

R6（`d69f01fff`）完成了十轮硬下限与外部 witness 校验，但外部 JSON 仍可由调用者本地构造。R7 做最后一项收口并冻结离线候选：

1. **未接通独立验签/受信任只读采集器前，真实验证与 READY 恒为 `False`（`collector.py`、`shadow_compare.py`、`cli.py`）**：
   - 新增模块级不变量 `INDEPENDENT_WITNESS_AUTHORITY_WIRED = False`；外部 JSON 通过 `verify_trusted_round_witness()` 后**仅置 `witness_structure_matched = True`**（证明外部 JSON 与受约束原始目录树/run/job/APK 对/AVD 宿主进程结构匹配），同时显式记录 `unverified-witness-authority:offline-json-cannot-prove-real-device`。
   - `trusted_witness_verified`、`real_android_verified`、`ready_for_maintainer_review` 在本离线候选中**恒为 `False`**，不另造临时权限体系，待后续接入真实 CI 独立验签或只读服务端采集器后由专门变更解锁。
2. **保留十轮真实验收硬下限与全部既有防线（`shadow_compare.py`、`collector.py`、`safe_io.py`、`executor.py`）**：
   - `MIN_REAL_ACCEPTANCE_ROUNDS = 10` 硬下限保持不变（`< 10` 轮强制 `diagnostic_only = True`，仅输出诊断）；CLI 拒绝目录内自证文件。
   - 完整保留原始目录重算零信任汇总、逐层 `O_NOFOLLOW` `ConfinedRoot`、仓库权威校验器复用、Clannad 真实可解码 MP4、内核 `boot_id` 唯一身份、三段 AVD 生命周期检查点、强制真实非模拟 `host_process_id`、正向时间窗口校验及真实/模拟强隔离。

## 2. 整类分片拓扑（保留 21 类 / 98 方法 / 41 必测 / 1 跳过 / 10 门禁）

独立整套真值由 [`plan.py`](../../scripts/ui_shards/plan.py) 独立声明，并由 [`test_ui_shards.py`](../../scripts/ui_shards/test_ui_shards.py) 直接解析 `scripts/ui/run-on-device.sh` 守护漂移：

| 拓扑 | 分片 | 类数 | `@Test` 方法数 | 必测方法 | 合法跳过 | 单片超时预算 |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| 整套基线 | `round-watch-monolithic` | 21 | 98 | 41 | 1（`UiSmokeTest#rotationSmoke`） | 1650s |
| `3shard`（对齐 `#371` R4） | `round-core` / `round-hiwear` / `round-media` | 11 / 3 / 7 | 64 / 6 / 28 | 29 / 6 / 6 | 1 / 0 / 0 | 1050s / 600s / 600s |
| `4shard`（平衡墙钟） | `round-smoke` / `round-ui` / `round-hiwear` / `round-media` | 1 / 10 / 3 / 7 | 34 / 30 / 6 / 28 | 16 / 13 / 6 / 6 | 1 / 0 / 0 / 0 | 720s / 660s / 600s / 600s |

## 3. 未执行与真实 Android 边界（显式 `NOT RUN`）

以下内容在本机**完全未执行（`NOT RUN`）**，不得由宿主单测或模拟故障注入替代：

- 真实 GitHub Actions Android 30 `wearos_small_round`（`x86`）AVD 启动、真实内核 `boot_id` 采集、真实 `scripts/ci-isolate-emulator.sh` iptables 出站隔离验证；
- 真实 APK 编译/签名对下发、真实设备 21 类 / 98 方法 `am instrument` 运行、真实 `ffprobe` 对设备 `screenrecord` MP4 的实测、真实 HiWear/Watch Later/Menu Glyphs/External MP4 帧采集与 OfflineFeed 实时 logcat 窗口捕获；
- 同一冻结构建上整套 vs 分片连续 10 轮真实云端并行对照（`EQUIVALENT_PASS`、墙钟与总 Runner 秒数对比）。
