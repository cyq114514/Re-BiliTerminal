# CI 2.1 P3 · 剩余构建产物复用审计与边界验证报告（2027-01-01）

> 基线：`main @ 26456baac`（已包含 `#341` Short-video、`#358` Settings、`#359` Recommendation、`#366` 触发/守卫补齐及 `#350` Release shadow）。
> 性质：**只读审计、真实 Actions 耗时度量、变体边界证明与可复现负例控制**。
> 本候选不修改任何 `.github/workflows/*.yml`、不修改 `scripts/ci_pair/apk_pair.py` / `scripts/short-video-ci/pair.py` 生产逻辑、不引入跨工作流缓存。

## 1. 核心结论（先说事实）

1. **全仓库已无“同工作流内多设备 lane 重复编译”的剩余通道**：
   - 在 `#341`（Short-video）、`#358`（Settings）、`#359`（Recommendation）合入后，其余全部多设备工作流（`ci.yml`、`animeko-playback-acceptance.yml`、`indexed-dash-compat.yml`、`legacy-resource-compat.yml`、`watch-video-picker.yml`）在架构上**原本就已是单 `build`/`pair` job → 多设备复用**；
   - 剩余两个未拆 producer 的工作流（`kitkat-pull-refresh.yml`、`myspace-kitkat.yml`）均为**单设备 1 job**，拆成 producer + consumer 不会减少一次编译，反而增加上传/下载/二次校验开销，属于净负收益。
2. **Animeko、Standard、Indexed DASH、Legacy 之间不存在可直接复用的等价 APK 组合**（见 §2 源码级证明）：
   - 4 条通道分属不同的 Gradle `-P*` 变体、不同的 `testInstrumentationRunner`、不同的 `multiDexKeepProguard`（`hiwear-main-dex.pro`）或不同的测试 APK 内置素材（`owned-episode.ts`），且分属不同 GitHub Actions workflow run 与不同的一次性 debug keystore；
   - 任何跨提交、跨配置、跨签名身份、跨工作流缓存复用的尝试都直接违背 P3 安全红线。
3. **P3 下一阶段真正有价值的工程收益不在“再砍构建次数”，而在“同次运行 provenance 补强”**：
   - `ci.yml`（`build → ui-smoke`）、`animeko-playback-acceptance.yml`（`build → playback`）、`indexed-dash-compat.yml`（`build → device`）、`watch-video-picker.yml`（`build → picker`）目前均走裸按名 `actions/download-artifact@v4`，缺少 immutable `artifact_id`、下载前 archive SHA256/size、`subject.json`（源码/工具链/signer/ABI/packaged-members）及 producer 失败防 `skipped` 假绿守卫；
   - 对 `ci.yml` 尤其关键：在即将并行的圆屏 3 分片验证中，复用现有 `scripts/ci_pair` 协议把 `build → ui-smoke` / 影子分片纳入严格 provenance，可保证整套与 3 分片严格消费同一份已验构建产物。

## 2. 全仓库 14 个工作流构建变体隔离矩阵（依据 `app/build.gradle`）

`app/build.gradle` 定义了严格隔离的 6 类构建产物（Debug / KitKat Watch UI / KitKat IJK / Picker / MySpace / Unsigned vs Signed Release）：

| 变体类别 | Gradle 命令与参数 | `applicationId` / ABI | `testInstrumentationRunner` 与特殊注入 | 签名身份 | 使用方工作流 | 是否可互换 |
| --- | --- | --- | --- | --- | --- | --- |
| **1. Standard Debug** | `:app:assembleDebug :app:assembleDebugAndroidTest` | `.re.test` / `armeabi-v7a, x86` | `androidx.test.runner.AndroidJUnitRunner`（无 `hiwear-main-dex.pro`） | 一次性 Debug key | `ci.yml`、`watch-acceptance.yml` | 仅同 run 内 `ui-smoke` + `cache-pilot`（+ 未来影子分片） |
| **2. KitKat Watch UI Debug** | `-PkitkatWatchUiTest :app:assembleDebug :app:assembleDebugAndroidTest` | `.re.test` / `armeabi-v7a, x86` | `KitkatWatchUiDeviceTest` + **`hiwear-main-dex.pro` 主 dex 保留** | 一次性 Debug key（Settings 要求 baseline `96639cf3d` 与 candidate 共用同一把 key） | `short-video-legacy.yml`、`settings-acceptance.yml`、`recommend-card-layout.yml`、`legacy-resource-compat.yml`、`kitkat-pull-refresh.yml` | 与 Standard/IJK/Picker/MySpace **不等价**；同参数工作流分属不同 run 与不同一次性 debug key，**禁止跨工作流复用** |
| **3a. KitKat IJK Debug（DASH）** | `-PkitkatIjkTest :app:testDebugUnitTest :app:assembleRelease :app:assembleDebug :app:assembleDebugAndroidTest` | Debug `.re.test`（`v7a, x86`）+ Unsigned Release `.re`（`v7a`） | `LegacyIjkPlaybackTest`（无 `owned-episode.ts`） | Debug 一次性 key；Release 未签名（`test ! -e local.properties`） | `indexed-dash-compat.yml` | 与 Animeko **不等价**（无 `owned-episode.ts`），与 Standard/Legacy **不等价** |
| **3b. KitKat IJK Debug（Animeko）** | 先 `ffmpeg` 生成 `app/src/androidTest/assets/owned-episode.ts`，再 `-PkitkatIjkTest :app:assembleDebug :app:assembleDebugAndroidTest` | `.re.test` / `armeabi-v7a, x86` | `LegacyIjkPlaybackTest` + **`owned-episode.ts` 内置夹具资产** | 一次性 Debug key | `animeko-playback-acceptance.yml` | 与 Indexed DASH **字节不等价**（测试 APK 内置资产不同）；严禁混用 |
| **4. Watch Video Picker Debug** | `-PwatchVideoPickerTest :app:assembleDebug :app:assembleDebugAndroidTest` | `.re.test` / `armeabi-v7a, x86` | `WatchVideoPickerRunner` | 一次性 Debug key | `watch-video-picker.yml` | 独立 runner，不可与任何其他通道互换 |
| **5. MySpace Grid Debug** | `-PmySpaceGridTest :app:assembleDebug :app:assembleDebugAndroidTest` | `.re.test` / `armeabi-v7a, x86` | `MySpaceGridAcceptance` | 一次性 Debug key | `myspace-kitkat.yml` | 独立 runner，单设备 1 job |
| **6a. Unsigned Release** | 无 `local.properties` 执行 `:app:assembleRelease` | `.re` / 仅 `armeabi-v7a` | 无测试 APK、无签名、无业务凭据 | **未签名** | `indexed-dash-compat.yml` | 仅打包/IJK ABI 冒烟，**严禁冒充 Signed Release 或 Debug** |
| **6b. Signed Release** | 仅 `push tag v*` 创建型事件注入 `KEYSTORE_B64` 等 secrets 后执行 `:app:assembleRelease` | `.re` / 仅 `armeabi-v7a` | 禁用 Gradle 缓存；强校验官方证书指纹 `8557d314...e9e75`、minSdk 19、targetSdk 26、6/6 教程插图 | **官方正式发布证书** | `ci.yml` (`release` job) | **绝对隔离，严禁与任何 PR/Unsigned/Debug 产物互通** |

> 另注：`ci-scope-advisory.yml` 与 `visual-contract-selftest.yml` 不编译 APK；`watch-acceptance.yml` 与 `qookie-159.yml` 为特定历史分支专用临时工作流，不参与普通 PR 门禁。

## 3. 真实 Actions 实测样本（单次/少量运行观测，不外推长期稳定收益）

所有数据均直接采集自 `cyq114514/Re-BiliTerminal` 真实成功 GitHub Actions run 的 `/actions/runs/{id}/jobs`；以下对比仅反映对应样本运行的实测值，不外推为长期稳定收益或保证的加速比：

### 3.1 已合并复用通道的前后实测样本对照

| 工作流 | 改造前实测基线样本 | 改造后实测成功 Run 样本 | 构建次数变化 | 样本累计 Job 秒数对照 | 样本端到端 Wall Clock 对照 | 样本消费端下载+校验开销 |
| --- | --- | --- | --- | --- | --- | --- |
| **`short-video-legacy.yml`**（`#341`） | Run `52917482041`：3 次构建步共 `333s`（87+119+127），累计 job `850s`，wall `348s` | Run `53119064915`（`pair` `117s` + 3 设备 `187/258/144s`） | 3 → 1 | `850s → 706s`（样本差值 `-16.9%`） | `348s → 400s`（样本 `+52s` 串行 producer 代价） | 每路 `download 2~3s + stage 4~12s`（共 6~15s） |
| **`settings-acceptance.yml`**（`#358`/`#366`） | Runs `52856767493` / `52443890928` / `52520123815`：4×双构建 `488~588s`，累计 job `1330~1492s`，wall `408~450s` | Run `53110087754`（`pair` `225s` + 4 设备 `180/201/285/255s`） | 4×2 → 1×2 | `1330~1492s → 1146s`（样本差值 `-13.8% ~ -23.2%`） | `408~450s → 518s`（样本 `+68 ~ +110s` 串行 producer 代价） | 每路 `download 2~3s + stage 6~17s`（共 9~19s） |
| **`recommend-card-layout.yml`**（`#359`/`#366`） | Runs `52951110994` / `52938170049`：2 次构建 `216~245s`，累计 job `570~613s`，wall `312~336s` | Run `53119064930`（`pair` `154s` + 2 设备 `174/197s`） | 2 → 1 | `570~613s → 525s`（样本差值 `-7.9% ~ -14.4%`） | `312~336s → 428s`（样本 `+92 ~ +116s` 串行 producer 代价） | 每路 `download 3~4s + stage 10s`（共 13~14s） |

> **样本观察结论**：在以上实测样本中，同次运行复用减少了累计 Runner 秒数，单消费端 `ci_pair` 验签/落盘耗时约 `6~19s`；但串行 `pair` 阶段使样本端到端 wall clock 均有所增加（`+52 ~ +116s`）。长期稳定统计收益须在多轮连续运行后单独度量，此处不作外推。

### 3.2 其余工作流真实运行现状与复用/加固判定

| 工作流 | 真实参考 Run | Build/Pair Job 实测 | 下游设备数与实测耗时 | Wall / Sum Jobs | 现状判定与下一步建议 |
| --- | --- | --- | --- | --- | --- |
| **`ci.yml`** | `53114812470` | `编译自检（Debug）` `105s`（Gradle `74s`） | `ui-smoke` 2 路（`838s` / `1678s`）+ `cache-pilot`（按需） | `1785s / 2923s` | **已单构建**；`cache-pilot` 有 `ci-debug-subject.json` 校验，但 `ui-smoke` 为裸按名 `download-artifact`。**推荐 P3 优先补强**：接入 `ci_pair` 级 provenance，同时服务未来圆屏 3 分片 |
| **`indexed-dash-compat.yml`** | `53110460140` | `build` `369s`（单测+Release+Debug 步 `247s`） | `device` 3 路（`641s / 703s / 1302s`） | `1673s / 3015s` | **已单构建**；但为裸按名 `download-artifact` 且缺 producer 失败守卫。**建议补强 `ci_pair` provenance**，保持 `-PkitkatIjkTest` 与 Unsigned Release 边界不变 |
| **`animeko-playback-acceptance.yml`** | `53119064898` | `build` `98s`（ffmpeg `10s` + Gradle `69s`） | `playback` 5 路（`95~132s`） | `233s / 811s` | **已单构建**；与 Indexed DASH 不等价（内置 `owned-episode.ts`）。**建议补强同 run `ci_pair` provenance**；另观测到独立 `jvm` job 耗时 `192s` 重复跑了全量 `:app:testDebugUnitTest`（留待 P2 调度统一评估，严禁跨工作流缓存） |
| **`legacy-resource-compat.yml`** | `53114816443` | `pair` `108s`（Gradle+主dex检查 `97s`） | `device` 3 路（`1339s / 752s / 933s`） | `1464s / 3132s` | **已单构建**，且已有 `scripts/legacy-resources/evidence.py`（绑定 `artifact_id/subject_sha256/merge/tree`）；后续可按需向 `ci_pair` 统一工具链/signer/下载前 archive 预检（低优先级） |
| **`watch-video-picker.yml`** | `53119064991` | `build` `100s`（Gradle `89s`） | `picker` 3 路（`101s / 119s / 84s`） | `281s / 404s` | **已单构建**；独立 runner；裸按名 `download-artifact`。可按需补强 `ci_pair` provenance（低优先级） |
| **`kitkat-pull-refresh.yml`** | `53119064901` | 单 job `api19` `224s`（Gradle `117s`） | 1 台（同 job） | `224s / 224s` | **不拆分**（仅 1 台设备，拆 producer 净负收益） |
| **`myspace-kitkat.yml`** | `53119064952` | 单 job `square` `237s`（Gradle `124s`） | 1 台（同 job） | `237s / 237s` | **不拆分**（仅 1 台设备，拆 producer 净负收益） |

## 4. 可复现负例控制清单（复用 `scripts/ci_pair` / `scripts/short-video-ci`）

新增 [`scripts/ci_pair/test_p3_reuse_boundaries.py`](../../scripts/ci_pair/test_p3_reuse_boundaries.py)，在不改任何生产协议的前提下，端到端复现 P3 要求的全部 6 类负例与 2 类仓库边界守卫：

1. **错误产物 / 跨变体混用**（`test_1_wrong_artifact_cross_variant_and_release_mixups_rejected`）：
   - Standard Debug（`AndroidJUnitRunner`）冒充 KitKat Watch UI → 拒绝；
   - KitKat IJK（`LegacyIjkPlaybackTest`）冒充 KitKat Watch UI → 拒绝；
   - Unsigned Release（`com.RobinNotBad.BiliClient.re` 无 `.test` 后缀、单 ABI `armeabi-v7a`）冒充 Debug → 拒绝；
   - Signed Release 官方证书指纹（`8557d314...e9e75`）冒充一次性 Debug 证书 → 拒绝；
   - APK 字节 1-bit 篡改 → 拒绝。
2. **缺失成员**（`test_2_missing_member_rejected`）：依次删除 `subject.json`、`candidate-app-debug.apk`、`candidate-app-debug-androidTest.apk` → 全部拒绝。
3. **重复成员**（`test_3_duplicate_member_rejected`）：ZIP 写入双份同名 `candidate-app-debug.apk` → 拒绝。
4. **过期证据**（`test_4_expired_artifact_rejected_before_download`）：artifact 元数据 `expired=True` → 在发起任何存储下载请求前即拒绝。
5. **路径穿越与非法条目**（`test_5_path_traversal_absolute_nested_and_symlink_members_rejected`）：`../escape.apk`、`/tmp/escape.apk`、`sub/candidate-app-debug.apk`、POSIX symlink 条目 → 全部拒绝且不留目标目录。
6. **身份错配**（`test_6_identity_commit_toolchain_workflow_and_signer_mismatches_rejected`）：跨 `commit`/`head`/`tree`/`run`、跨 NDK/Gradle/JDK 工具链、跨 workflow（Settings 产物喂给 Recommendation）、跨签名证书 → 全部拒绝。
7. **宿主机跨平台观察（仅记录，不顺手改生产脚本）**：在 macOS 本地执行 `scripts/short-video-ci/test_pair.py` 时，27/28 通过，`test_selected_toolchain_and_native_cache` 因 macOS `/var -> /private/var` 符号链接导致 `pair.py:372` `Path(path).resolve().relative_to(sdk / "ndk")` 报 `ValueError`（Ubuntu hosted runner 无此差异，Actions 上全绿；此处按红线不顺手改已合并的 `pair.py`）。

## 5. 风险与回滚

- 本次仅新增离线审计文档与 `scripts/ci_pair/test_p3_reuse_boundaries.py`，不触碰任何 `.github/workflows/*.yml` 或生产脚本；回滚只需 `git revert` 单次提交。
- 后续若将 `ci.yml` / `indexed-dash-compat.yml` / `animeko-playback-acceptance.yml` 升级接入 `ci_pair` provenance，须作为独立 PR 经真实 Actions 双向 round-trip 验证后逐个合入，不得批量混改。

## 6. #417 后的实测补记（2027-01-02 UTC；不改变上文历史样本）

[#417](https://github.com/cyq114514/Re-BiliTerminal/pull/417) 的 PR head 为 `42925cb9e5da9679425edb8ff03470d842d09d2e`，base 为 `ee63a8b9aacfdf83a49502b42bc6504c146ba32a`。测试用合成 merge `fe1047a8b82208a2b51a63515bf766208240e239` 与实际合入 main 的 `85f8af5dffa16d9c189efd15c93b03bb6e2bc880` 不同，tree 同为 `c616cb8d6c398a79cccc085e47d9c8041651bf1f`。以下只描述 #417 自己的两条复用路径，不把它的绿灯转借给 #400。

| 工作流 / 首次运行 | 一次构建的产物（ID / archive SHA-256） | 同一 run 的真实消费作业（job ID） | 观测用时 |
| --- | --- | --- | --- |
| [Recommendation](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/53284276974)，3/3 jobs 成功 | producer `165013901220` → `recommend-debug-apks-1`，`18459708135` / `31930ae3103a10d746605ea59cf077df65235907e6c78b4c738630dea90abfd0` | API19 方屏 `165015211538`、API30 圆屏 `165015211454` | producer 首末日志约 125 秒；全组首末日志 10:26:11–10:32:54，约 403 秒 |
| [Settings](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/53284276987)，5/5 jobs 成功 | producer `165013901167` → `settings-debug-apks-1`（包含 baseline、candidate，不是只编一个变体），`18460960463` / `699cea4b8863e340b50d77dfaf7fb705e6fadbf9ae9324796b5a855f9b656b67` | API19 方屏 `165015559127`、API21 手机 `165015559159`、API28 圆屏 `165015559140`、API30 方屏 `165015559193` | producer 首末日志约 229 秒；全组首末日志 10:25:30–10:33:44，约 494 秒 |

六个设备 job 的绑定检查、按 ID 下载并校验归档，以及 APK 验证/暂存步骤均成功。日志时间取各组最早与最晚可读时间戳的跨度，**不是计费时间或纯构建时间**。没有同提交、同工具链、同矩阵的旧方案对照，不能据此估算提速，也未验证任何跨工作流复用、scope 省时或同产物十轮稳定性。Scope 审计的原始连续 30 个 PR 样本不追加、不重算；#400 旧候选自己的圆屏冒烟失败仍是失败，必须以新组合的完整必要设备 CI 验证，不能跳过或记为通过。
