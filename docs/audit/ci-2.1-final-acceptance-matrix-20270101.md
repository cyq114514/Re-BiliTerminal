# CI 2.1 最终验收矩阵、十轮同构稳定性与故障注入执行计划（2027-01-01，R2）

> 基线：`main @ 26456baac3ecb382517065da8b6629bf3e91c78e`（对照 Phase 0 基线 [`docs/audit/ci-2.1-baseline-20261231.md`](ci-2.1-baseline-20261231.md) `@ 88fffb55`）。
> 性质：**最终验收执行顺序、十轮结构校验与全维度测试映射方案（真实 Actions 设备验收尚未执行）**。
> 本次仅将 M6 独有离线文件重放到 `main @ 7bede43589f4dff8167f613f77af7253ac594077`；M5 基础校验函数已存在（#380），M3/R7 分片影子对照（#383）是未来 Stage C 的依赖任务，并非本离线校验器的运行依赖。任何阶段的真实放行须由受信任执行器验证；本文件及离线脚本不能授权进入后续阶段。
> **指标口径红线**：普通 PR `10~15` 分钟、高风险 PR `20~30` 分钟、长期基础设施失败率 `< 2%`、必要证据完整率 `100%` 均是 **CI 2.1 目标（TARGET），不是已达成指标**；所有云端实测未执行前一律标记 `NOT RUN`。

> R4 独立复核重组基线：`bf9df820d0ea450f5b9f4a8f67c65ab2618d7aaa`。原 #386 即使十轮同 run、或全部设备证据共用 APK producer artifact ID 后重绑逻辑 URI，亦得到 STRUCTURAL_MATCH；本候选修复结构误判，未增加真实来源验证或任何权限。
> 现有 Standard profile 以 `prepare-matrix.py` 为准：small-phone 为 Nexus One、standard-phone 为 pixel_2。专用播放器/Legacy 验收仍是规划标签，不能用静态模型宣称已完成实际设备矩阵。

## 1. 验收执行总顺序（Stage A → E，严格串行放行）

| 阶段 | 目标与执行内容 | 凭据要求 | 放行门槛（不满足禁止进入下一阶段） |
| --- | --- | --- | --- |
| **Stage A：候选冻结与宿主机全量自检** | 串行集成并锁定验收候选 `(commit_sha, tree_sha)`；跑通全量离线单测（`ci_scope`、`ci_verdict`、`ci_pair`、`ci_release_guard`、`ci_required_verdict`、`ci_acceptance`、`test_ci_stopgap_contract`、`test_release_lookup`）与 6 个仓库只读脚本 | 无凭据 | 离线自检 100% PASS，无工作区污染、无未登记漂移 |
| **Stage B：同一可验证构建产物十轮核心设备稳定性** | 仅构建 1 份冻结的 Debug/测试 APK pair，固定不可变 `(pair_artifact_id, archive_sha256, app_sha256, test_sha256)`；连续跑满 **10 轮**核心设备并进行 `evaluate_ten_round_stability()` 离线结构核验；另需实际服务器来源、设备及原始结果证明 | 无凭据 | 10 轮编号严格 `{1..10}` 无重复；共用同一 APK pair；全部 AVD `guest` 与 `job_id` 唯一；每件原始证据经规范 GitHub API URI 与真实字节 SHA-256 核验；零 `PRODUCT_FAIL`/`FLAKY`/`FIXTURE_FAIL`/`UNKNOWN` |
| **Stage C：全设备×形态×缩放×功能回归矩阵 + 整套与 R7 分片并行等价（未来依赖）** | 跑全量 API（19/21/26/28/29/30）、形态（圆屏/方屏/小屏/标准手机）、倍速（1.0x/1.5x/1.8x）及全部 **19 项**核心功能（含 MySpace、图片/视频选择器、推荐卡、设置升级、评论/回复、通知、收藏/订阅、稍后再看等）；圆屏并行跑原整套与 R7 3 分片并核对影子 `EQUIVALENT_PASS`（仍须实际设备证据，不能授权） | 无凭据 | 零缩域；圆屏 98 方法（41 必测 + 1 绑定原始理由/证据的允许跳过）与全部原始必需证据双侧独立可核验 |
| **Stage D：8 大类故障注入 + Scope Planner 无漏测影子对照** | 在隔离分支/离线夹具逐项注入 8 类故障验证 fail-closed；对照至少 30 个历史/近期真实 PR 核对 Scope Planner 影子零漏测与 Stage-2 `CI / Required Verdict` 零 `VERDICT_MISSED_LEGACY_FAILURE` | 无凭据 | 8/8 故障注入按预期阻断（0 假绿）；Scope 漏测数 = 0；Required Verdict 漏拦旧门禁红灯数 = 0 |
| **Stage E：发布/签名权限隔离审计 + 完整 RC 验收 + 基线量化** | 维护者审批后核验 Protected Environments、Rulesets、Secrets 迁移、私有加密 `.cms` 可覆盖 QA 与完整无删减 RC；对照 Phase 0 基线产出最终量化报告 | **需维护者显式批准** | 官方证书指纹、包名/SDK/versionCode、6/6 资源冒烟、原子 Draft 发布与官网节奏全项闭环 |

## 2. 同一可验证构建产物十轮核心设备稳定性方案（Stage B，R3 强回执门禁）

[`scripts/ci_acceptance/acceptance_matrix.py`](../../scripts/ci_acceptance/acceptance_matrix.py) 的 `evaluate_ten_round_stability()` 与 M5 R4 共用一致的强证据校验规则，**绝不接受布尔 `evidence_complete` 自证，也绝不相信输入 bundle 自报的必需证据范围**：

1. **独立固定策略与唯一性硬校验**：
   - `target_device` 配置与不可删减的 `required_evidence` 必须来自独立固定策略表 `TEN_ROUND_DEVICE_POLICIES`（将输入 `required_evidence` 缩减为仅 `["preflight"]` 直接以 `reduced-or-mismatched-required-evidence-policy` 阻断）；
   - `candidate` 严格 40-hex `base`/`head`/`merge`/`tree` 与有序双亲 `[base, head]`；
   - `build_pair` 严格整数 `pair_artifact_id`（拒绝 `bool`/字符串/负数）与 3 个两两互异的非全零 64-hex 摘要（`archive_sha256`/`app_sha256`/`test_sha256`），10 轮必须完全一致；
   - 轮次编号 `round` 必须为严格整数且恰好覆盖 `{1..N}`（`N >= 10`），零重复、零跳号；每轮绑定唯一 workflow run、唯一 `job_id` 与唯一全新 64-hex `guest_sha256`（含首轮失败 guest）；同轮符合规则的 retry 保留 run 谱系。
2. **真实回执与离线逻辑定位符边界**：
   - 每轮 `receipt_sha256` 绑定不可变原始回执，并要求严格单调时钟 `first_observed_at < observed_at <= collected_at <= now < expires_at`；
   - 每项必需原始证据均须在 `evidence_manifest` 中绑定规范 GitHub Actions API 逻辑定位符（`https://api.github.com/repos/<repo>/actions/runs/<run>/attempts/<attempt>/jobs/<job>/artifacts/<artifact_id>/<path>`），并由评估器对 `evidence_contents` 所提供的原始字节重算长度与 SHA-256；同 artifact ID 只允许绑定同一生产者的不同规范成员，不得跨 job、run 或 attempt 重绑，更不能拿冻结 APK 产物充当设备证据；
   - **诚实边界**：GitHub URI 仅为离线逻辑定位符，不等于证实已在线从服务器取得产物。十轮数据即便结构完整，也只输出 `STRUCTURAL_MATCH` 与 `structure_matches=true`；`ready_for_acceptance`、门禁/合并/发布授权始终为 `false`，真实设备与服务器采集固定为 `NOT_RUN`。离线输入计算出的完整率或基础设施失败率仅是该 bundle 内数据，实际测量指标为空。
3. **重试与失败分类硬边界**：
   - `PRODUCT_FAIL` 即使重跑通过也立即判 `FLAKY` 并阻断整批 10 轮；
   - `INFRA_FAIL` 重试必须提供独立真实 `first_attempt_receipt_sha256`、首轮全新不同 `guest_sha256`，其 `pre_apk_infra_failure` 原始证据必须经 JSON 解析确认真实分类字段，且**全部 5 项 `pre_apk_proofs` 摘要必须两两互异并逐项通过共用证据验证器核验真实原始字节与来源定位符**；
   - **独立运行证据口径**：M6 的 STRUCTURAL_MATCH 可包含在离线 bundle 内满足首败凭据结构的 INFRA retry；不计作十轮无中断首过。分别输出 `offline_bundle_uninterrupted_first_pass_rounds`、`reported_first_failures`（输入声称而非真实测量）。Phase 2 独立 pilot 的首次 attempt/实际见证要求不得被该输出替代。跨轮以及整套与 R7 分片之间不要求同名证据字节摘要相同，但每件证据的角色、来源、原始内容和实际 SHA-256 摘要必须可独立核验；
   - **矩阵组合覆盖**：`validate_matrix_completeness()` 除核验磁盘文件存在外，强制按 `REQUIRED_COMBINATIONS` 逐条验证具体 `(api, shape, scale, feature)` 组合在同一具体 lane 内同时满足，不以各维度全局并集冒充覆盖；
   - **统计学边界**：10 轮通过仅为最低准入门禁，不直接等同于“长期基础设施失败率 `< 2%`”（后者须在连续 `>= 50` 窗口上持续度量）。

## 3. 全维度回归矩阵：设备 × 形态 × 缩放 × 功能 → 实际验收映射（Stage C）

以下全部 14 个通道引用的 workflow、脚本与 `.java` 测试类均由 `test_acceptance_matrix.py` 核验存在于仓库磁盘：

| 通道 ID | Workflow | API | 形态 | 缩放 | 覆盖功能域 | 绑定的真实脚本与核心 Java 测试类 |
| --- | --- | --- | --- | --- | --- | --- |
| `standard-round-api30` | `ci.yml` | 30 | 圆屏 | 1.0x / 1.8x | MP4、DASH、播控、HiWear、短视频、彩蛋、内置图片选择器、收藏/订阅、稍后再看、评论 | `run-on-device.sh`、`verify-watch-later-standard.py`、`run-menu-glyph-fixture.sh`、`external-mp4-fixture/run.sh`；`UiSmokeTest`、`RoundLayoutDeviceTest`、`BuiltinImagePickerDeviceTest`、`FavoriteSubscriptionScrollContract`、`WatchLaterMenuContract`、`Hiwear*DeviceTest`、`VersionCodenameDeviceTest`、`PlayerResumeDeviceTest`、`ShortVideoLoadDeviceTest`、`OfflineFeedPlaybackDeviceTest`、`DownloadDashMergeDeviceTest`（**十轮核心 + R7 3 分片影子并行**） |
| `standard-square-api30` | `ci.yml` | 30 | 方屏 | 1.0x / 1.8x | MP4、播控、HiWear、彩蛋、图片/壁纸选择器、收藏/订阅、稍后再看 | `run-on-device.sh`、`run-wallpaper-picker-fixture.sh`、`verify-watch-later-standard.py`；`UiSmokeTest`、`BuiltinImagePickerDeviceTest`、`WallpaperPickerRoundTripDeviceTest`、`HiwearAccountDeviceTest`、`VersionCodenameDeviceTest`（**十轮核心**） |
| `standard-small-phone-api26` | `ci.yml` | 26 | 小屏手机 | 1.0x | MP4、播控、短视频、彩蛋、收藏/订阅、评论/回复、稍后再看 | `run-on-device.sh`；`UiSmokeTest`、`PlayerResumeDeviceTest`、`ReplyComposerTouchContract`、`ReplyPreferencesDeviceContract`、`ShortVideoLoadDeviceTest`（**十轮核心**） |
| `standard-phone-api29` | `ci.yml` | 29 | 标准手机 | 1.0x | MP4、播控、彩蛋、图片/壁纸选择器、收藏/订阅 | `run-on-device.sh`、`run-wallpaper-picker-fixture.sh`；`UiSmokeTest`、`BuiltinImagePickerDeviceTest`、`WallpaperPickerRoundTripDeviceTest`（**十轮核心**） |
| `cache-pilot-api26` | `ci.yml` | 26 | 小屏手机 | 1.0x | 断点续传（Range Resume）、缓存与网络、DASH、MP4 | `cache_pilot.py`、`run-long-cache-acceptance.sh`、`make-long-cache-fixture.sh`；`DownloadCacheAcceptanceDeviceTest`、`CacheRangeEvidence` |
| `indexed-dash-api19-21-28` | `indexed-dash-compat.yml` | 19 / 21 / 28 | 方屏 / 圆屏 / 手机 | 1.0x | DASH、IJK、播控/排序、音频缓存预算与归属、短视频、Unsigned Release 冒烟 | `dash-core-qa/run-device.sh`、`kitkat-os-retry.py`、`kitkat-shards.py`；`LegacyIjkPlaybackTest`、`DashPlaybackTest`、`MusicDeviceAcceptance`、`AudioCacheBudgetDeviceAcceptance`、`AudioCacheOwnershipDeviceAcceptance`、`PlayerMoreSortTouch`（**十轮核心**） |
| `legacy-resources-api19-21-28` | `legacy-resource-compat.yml` | 19 / 21 / 28 | 方屏 / 圆屏 | 1.0x / 1.8x | HiWear、Vinland/Clannad 彩蛋、评论分页、通知与通知设置、稍后再看、图片缓存、播控排序、历史资源 | `legacy-resources/device.sh`、`evidence.py`、`notification-evidence.py`；`KitkatWatchUiDeviceTest`、`LegacyResourcesAcceptance`、`LegacyCommentPagingAcceptance`、`NotificationAcceptance`、`NotificationSettingsDeviceContract`、`WatchLaterMenuContract`、`WatchLaterFilterDrag`、`CodenameAcceptance`、`LegacyImageCacheBudgetAcceptance`、`PlayerMoreSortTouch`（**十轮核心**） |
| `short-video-legacy-api19-21-28` | `short-video-legacy.yml` | 19 / 21 / 28 | 方屏 / 圆屏 | 1.0x | 短视频、IJK、MP4、离线缓存与隐私日志 | `short-video-ci/pair.py`、`prepare-offline-feed-fixtures.sh`、`check_offline_feed_log.py`；`KitkatWatchUiDeviceTest`、`ShortVideoLoadDeviceTest`、`OfflineFeedPlaybackDeviceTest` |
| `myspace-kitkat-api19` | `myspace-kitkat.yml` | 19 | 方屏 | 1.0x | MySpace 网格布局与交互 | `myspace-kitkat.sh`；`MySpaceGridAcceptance` |
| `watch-video-picker-api19-21-28` | `watch-video-picker.yml` | 19 / 21 / 28 | 方屏 / 圆屏 | 1.0x | 手表本地视频选择器 | `watch-video-picker.sh`；`WatchVideoPickerRunner` |
| `recommend-cards-api19-30` | `recommend-card-layout.yml` | 19 / 30 | 方屏 / 圆屏 | 1.0x / 1.5x / 1.8x | 推荐卡小屏布局与详情稳定性 | `ci_pair/apk_pair.py`、`recommend-cards.sh`；`RecommendCardsAcceptance`、`RecommendDetailStability` |
| `settings-upgrade-api19-21-28-30` | `settings-acceptance.yml` | 19 / 21 / 28 / 30 | 方屏 / 圆屏 / 手机 | 1.0x / 1.5x / 1.8x | 设置覆盖升级与多形态布局 | `ci_pair/apk_pair.py`、`settings-acceptance.sh`；`SettingsAcceptance`、`SettingsUpgradeConsentFixture` |
| `kitkat-pull-refresh-api19` | `kitkat-pull-refresh.yml` | 19 | 方屏 | 1.0x / 1.5x / 1.8x | API19 紧凑下拉刷新 | `ci-isolate-emulator.sh`；`KitkatPullRefreshAcceptance`、`KitkatWatchUiDeviceTest` |
| `animeko-playback-api19-21-28` | `animeko-playback-acceptance.yml` | 19 / 21 / 28 | 方屏 / 圆屏 / 手机 | 1.0x | 第三方番剧源播放、目录恢复与 IJK | `animeko-qa/run-device.sh`、`window-guard.py`；`EpisodeFrameAcceptance`、`SourceCatalogRestoreDeviceTest`、`LegacyIjkPlaybackTest` |

## 4. 八大类故障注入验收清单（Stage D）

| 编号 | 故障类别 | 注入方式与复现手段 | 期望分类与阻断结果 |
| --- | --- | --- | --- |
| `FI-01` | 系统基础设施故障 | 模拟/复现 API19 装包前 `android.process.acore` 崩溃（无应用安装、无产品执行） | `INFRA_FAIL`；仅允许全新 guest 重试 1 次且保留经解析验证的首败原始回执；未恢复则阻断 |
| `FI-02` | 产品断言失败 | 注入产品 UI/播放断言失败（并测试重跑变绿场景） | 首次 `PRODUCT_FAIL`；重跑变绿升级 `FLAKY`（`BLOCKED_FLAKY`），绝不洗绿 |
| `FI-03` | 夹具失败 | 注入本地 HTTP/HTTPS/FFmpeg/IME 夹具构建或隔离失败 | `FIXTURE_FAIL`，不可重试洗绿 |
| `FI-04` | 缺失原始证据 | 整套增项 `extra_original_receipt` 分片未采集；或删除分片成员执行/必需证据摘要 | `INCOMPLETE_EVIDENCE` / `UNKNOWN`，强制阻断 |
| `FI-05` | 重复/伪造证据 | 外部假 `source_uri`、仅挂角色名无真实分类内容的 INFRA 证据、错 `workflow_sha`、`run_attempt=99`、`observed_at > collected_at`、任意伪造 64 位 hex、同名检查冲突、跨检查复用回执 | 全部由 `scripts/ci_required_verdict/required_verdict.py` 与 `acceptance_matrix.py` 拒绝 |
| `FI-06` | 有限重试违规 | 同 guest 重试、超过 1 次重试、重试前后切换 APK pair、无首轮原始回执的 INFRA 重试、关闭 `require_distinct_guests`/`require_same_pair`、删除 `shard_groups` | 全部由 `sharded_verdict.py` / `required_verdict.py` / `acceptance_matrix.py` 拒绝 |
| `FI-07` | 错误构建产物 | Standard/IJK/Unsigned Release/Signed Release 跨变体混用、缺成员、重名成员、过期 artifact、`../`/symlink 路径穿越 | 全部由 `scripts/ci_pair/apk_pair.py` 与 `test_p3_reuse_boundaries.py` 拒绝 |
| `FI-08` | 发布与权限隔离变异 | `release if \|\| true`、`actions/cache/save@v4`、普通 job 方括号 `secrets['...']`、过期/未审批发布 grant | 全部由 `test_ci_stopgap_contract.py` 与 `scripts/ci_release_guard/shadow.py` 拒绝 |

## 5. Phase 0 基线对照与最终量化看板模板（Stage E 实测填入）

| 维度 | Phase 0 基线实测（`88fffb55`，50 次 Standard） | CI 2.1 目标（TARGET，非已实现） | 验收实测值（Dot 填报） |
| --- | --- | --- | --- |
| 普通 PR 端到端墙钟（P50 / P90） | `31m31s / 32m24s` | `10~15 min` | `NOT RUN` |
| 高风险 PR 端到端墙钟（P50 / P90） | Standard 32m + 专项（示例合计 12,260 Runner 秒） | `20~30 min` | `NOT RUN` |
| Standard 圆屏单项耗时（P50 / P90） | `1750s / 1800s`（29.2m / 30.0m） | 并行分片等价验证后评估 | `NOT RUN` |
| 长期基础设施失败率 | 50 次 Standard 26 红（21.42% 失败 job 时间占比；含产品与基建混合） | `< 2%`（连续 `>= 50` 窗口） | `NOT RUN` |
| 必要证据完整率 | 历史超时/中断存在缺证据与受限 artifact | `100%` | `NOT RUN` |
| 重复构建次数（已合并 3 专项实测样本） | Short-video 3→1、Settings 4×2→1×2、Recommend 2→1（样本省 job 秒数、增 wall 52~116s，不外推） | 补齐 Standard/DASH/Animeko 同 run provenance，零跨工作流缓存 | `NOT RUN` |
| Scope Planner 漏测率（影子对照） | Phase 0 尚无实际调度 | `0%`（0 例漏测，高风险与 L1 保守兜底） | `NOT RUN` |
| 签名与发布权限隔离状态 | 仓库级 secrets 未迁移，Protected Env/Ruleset 未启用 | 维护者按 P4 清单审批落地并通过 `#350` 审计 | `NOT RUN` |
