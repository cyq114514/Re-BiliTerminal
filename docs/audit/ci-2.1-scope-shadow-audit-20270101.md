# CI 2.1 P2 · Scope Planner 影子风险调度审计、漏测报告与分阶段启用方案（2027-01-01）

> 审计基线：`main @ 310d0a8a968cbe1131efcd785463b38ce2418982`（含 #366）。
> 性质：**纯影子审计与最小 fail-closed 规则加固（`suppress_jobs=false`、`merge_authorized=false`）**。
> 本候选不修改任何生产触发器或设备测试门禁，不绕过 #352（L1 补齐）及既有门禁；未执行云端 Android 作业（见本地验证说明）。

## 1. 审计范围与核查对象

本次在不重写 Planner 的前提下，完整核查了以下源码与真实历史运行数据：

1. **现有 Scope Planner 与影子工具**：[`scripts/ci_scope/plan.py`](../../scripts/ci_scope/plan.py)、[`scripts/ci_scope/risk.py`](../../scripts/ci_scope/risk.py)、[`scripts/ci_scope/shadow_compare.py`](../../scripts/ci_scope/shadow_compare.py)、[`scripts/ci_scope/host_policy.py`](../../scripts/ci_scope/host_policy.py)、[`scripts/ci_scope/candidate_audit.py`](../../scripts/ci_scope/candidate_audit.py)、[`scripts/ui/prepare-matrix.py`](../../scripts/ui/prepare-matrix.py)、[`scripts/ui/cache_pilot.py`](../../scripts/ui/cache_pilot.py)。
2. **全部 14 个 GitHub Actions Workflow 触发条件**：`.github/workflows/*.yml` 的 `on.pull_request.{branches,paths,paths-ignore,types}`、`push`、`schedule`、`workflow_dispatch`。
3. **全仓 2,533 个受控文件逐一分类扫描** + **Java/`androidTest` 跨包引用核对**。
4. **21 个代表性历史案例**（20 个真实合并 PR + 1 个纯站点提交 `8f24d3585e`），完整机器可读回放数据见 [`ci-2.1-scope-cohort-20270101.json`](ci-2.1-scope-cohort-20270101.json)。

## 2. 本次在 Scope Planner 中发现并修复的 5 项真实缺陷

在全仓扫描与反例构造中，原 `scripts/ci_scope/` 存在以下 5 项可复现的错误缩小范围或漏判风险，本候选已做最小 fail-closed 修复并补充离线负例测试：

| 编号 | 位置 | 修复前缺陷（可复现反例） | 影响 | 最小修复 |
| --- | --- | --- | --- | --- |
| D1 | `plan.py`、`risk.py` | (a) `docs/ci-visual-contract.md`、`DESIGN.md`、`CODENAMES.md`、`app/AGENTS.md` 被 `documentation` 或未知分支不完整覆盖；(b) R1 中 `docs/AGENTS.md`、`docs/ops/AGENTS.md`、`docs/agents.md` 被 `plan.path_scope()` 判为 `ALL`，但 `risk.policy()` 仍按 `docs/*.md` 输出 `LIGHT`（0 设备/0 专项）；`site/AGENTS.md` 被 `site/` 分支抢先归类为 `site-checks` | 视觉契约与治理文件被错误缩域，且 `plan.py` 与 `risk.py` 出现 `ALL` vs `LIGHT` 自相矛盾 | 在 `plan.py` 统一 `is_governance_path()` 与 `is_plain_doc_path()`，治理文件（含任意目录 `AGENTS.md`/`CONTRIBUTING.md`/`DESIGN.md`/`CODENAMES.md`、`docs/ci-visual-contract.md` 及 `.github/`/`.codebuddy/`）严格优先于 `site/` 与普通 Markdown 规则；`risk.policy()` 直接消费同一分类并硬约束：**任何 `ALL` 计划均不得输出 `LIGHT` 或 `TARGETED`** |
| D2 | `plan.py`、`risk.py` | 未校验路径规范性：`docs/../AGENTS.md`、`site/../app/build.gradle`、`activity/search/../../util/NetWorkUtil.java`、`docs/./ci-visual-contract.md`、`docs/CI-VISUAL-CONTRACT.MD`、`docs/a\x00b.md`、`docs\..\AGENTS.md` 均绕过 `ALL`/`FULL`，分别落入 `LIGHT`/`site`/`content` | 歧义或对抗路径可把高风险/构建/治理变更错判为低风险 | 新增 `plan.is_canonical_path()`，拒绝空路径、前导/尾随 `/`、`//`、`\`、`.`/`..` 段、NUL 与控制字符；任何非规范路径在 `plan.py` 记 `ambiguous-path` → `ALL`，在 `risk.py` 强制 `FULL`；`ci-visual-contract.md` 改大小写不敏感排除 |
| D3 | `risk.py`、`shadow_compare.py` | `SPECIAL` 仅列 9 个专项工作流，遗漏 `settings-acceptance` | `risk.policy()` 在 `FULL` 下少列 1 个专项；`shadow_compare.compare()` 校验 `FULL` 完整性时放行缺失 `settings-acceptance.yml` 的计划 | 将 `settings-acceptance` 加入 `SPECIAL`（对齐全部 10 个 PR 专项工作流），`shadow_compare` 自动拒绝缺项的 `FULL` 计划 |
| D4 | `risk.py`、`plan.py` | `TARGET_DOMAINS` 将 10 个类归为单域叶子（仅选 2 台 Standard 设备 + `legacy-resource-compat`），但实测源码引用证明其中 6 个并非单域叶子：`ReplyFragment` 被 `ShortVideoShellAdapter`、`VideoInfoActivity`、`DynamicInfoActivity`、`OpusInfoActivity`、`BaseActivity:819` 及 4 形态 `UiSmokeTest` 共用（71 处外部引用）；`ReplyInfoActivity` 绑定 `RotaryScrollHelper` 与 4 形态 `UiSmokeTest`；`WriteReplyActivity` 由 4 形态 `UiSmokeTest` 3 项契约直接校验；`SearchFragment` 是 6 个搜索子类的基类；`SearchMovieFragment` 被 4 形态必测 `P2LifecycleDeviceTest#movieSearchTabFollowsBangumiAndOpensMovieResults` 直接断言；`SearchVideoFragment` 被 `WatchVisualAuditDeviceTest`（圆+方双表）反射校验 | 未来一旦启用真实缩域，这 6 个文件会真实漏测 `square-watch`、`standard-phone` 及 `short-video-legacy.yml` | 从 `TARGET_DOMAINS` 移除上述 6 个非叶子/跨设备类，仅保留经核实无跨形态契约的 4 个纯搜索叶子（`SearchArticleFragment`、`SearchBangumiFragment`、`SearchLiveFragment`、`SearchUserFragment`）；同时在 `plan.py` 将 `ReplyFragment.java` 提升为 `shared` → `ALL` |
| D5 | `risk.py`、`shadow_compare.py` | (a) `from_event` 对 `LIGHT` 未做树模式/删除核查，删除文档或提交符号链接 `120000` 仍判 `LIGHT`；对 `TARGETED` 仅查 `--name-only`，提交符号链接/可执行权限 `100755` 仍判 `TARGETED`；(b) Workflow 扫描跳过 `pull_request_target`，且未显式守卫 `paths-ignore`、空/含 `..` 的畸形 glob 与已删除 fork（`head.repo=null`）；(c) `shadow_compare` 将未预测专项静默放入 `other_workflow_rows`，且 R1 的 `coverage_audit` 误把 `skipped` 的 Standard Job 当作漏选执行、未将 `HEAD_ONLY` 专项与已绑定 checkout 的候选执行区分开 | 文档删除/符号链接绕过 `FULL`；`pull_request_target` 专项漏计；影子对照混淆“跳过”“未绑定观察”与“候选执行” | (a) 用 `ls-tree -rz` 校验精确 `100644 blob` 模式，`TARGETED` 要求双侧均存在且为 `100644 blob`，`LIGHT` 禁止删除与非 `100644` 模式；(b) 纳入 `pull_request_target`、`paths-ignore` 与畸形 glob 保守加入 `specialized_workflows`，显式拒绝 `head.repo` 非字典；(c) 在 `shadow_compare.compare()` 的 `coverage_audit` 严格区分 4 类状态：`NOT_RUN`、`SELECTED_BUT_SKIPPED`、`HEAD_ONLY_NOT_COVERAGE`（仅记为待核验信号，绝不当作候选覆盖证据）与 `CANDIDATE_BOUND_METADATA_ONLY`（仍标注 `candidate_coverage_attested=false`、`product_evidence=NOT_RUN`） |

## 3. 静态策略基准对照（21 案例）与已绑定 checkout 归档回放（#341/#342）

**证明口径说明（严格区分三层证据，不得混为一谈）：**

1. **静态策略下限基准（21 案例）**：[`ci-2.1-scope-cohort-20270101.json`](ci-2.1-scope-cohort-20270101.json)（`mode=STATIC_POLICY_BENCHMARK_ONLY`）运行 `plan.scope()`、`risk.policy()` 与 `cache_pilot.select()`，对照已合入提交的文件列表、人工核定的领域最小下限及 PR head 运行摘要。它**仅证明该 21 个静态样本未低于标注下限且满足 `ALL -> FULL` 与 `cache_pilot_required` 规则，不构成 21 次完整 checkout 绑定的 `from_event()` + `shadow_compare.compare()` 真实影子执行**。
2. **已绑定 checkout 的归档影子对照（2 案例）**：`test_checkout_verified_archived_census_shadow_compare` 直接对既有归档 census [`ci-2.1-scope-census-20261231.json`](ci-2.1-scope-census-20261231.json)（`#341`、`#342`，均具完整有序双亲与 `checkout == merge` 记录）执行真实 `shadow_compare.compare()`，核实 4 类状态区分、`candidate_coverage_attested=false` 及 `has_under_selection_signal=false`。
3. **真实深度 2 Git 树 `from_event()` 负例**：`test_all_plan_never_narrows_and_real_git_from_event_governance_and_modes` 在真实双亲合并提交的 `--depth=2` 临时仓库上直接调用 `risk.from_event()`，验证 `docs/AGENTS.md`、`docs/ops/AGENTS.md`、`docs/agents.md`、`site/AGENTS.md`、文档删除、符号链接 `120000` 均强制输出 `FULL`，仅常规 `100644` 普通文档编辑输出 `LIGHT`。

离线复现命令：

```sh
(cd scripts/ci_scope && python3 -B -m unittest -v test_plan.ScopeTests test_host_workflow.ValidatorTests test_whitespace.WhitespaceTests test_risk test_shadow_compare)
```

> 说明：下表“预测范围”由加固后的 `plan.scope()` + `risk.policy()` + `cache_pilot.select()` 静态计算；“实际 PR 执行”取自对应 PR head 的 GitHub Actions `pull_request` attempt 1 摘要（非逐 run checkout 重验）；“实际应覆盖下限”按源码依赖与必测契约独立核定。21/21 静态样本满足 `ALL -> FULL`、100% 包含 L1、未低于人工标注下限与观察摘要，`suppress_jobs = false`。

| 案例 | 领域 | 文件数 | 预测风险 / Standard 设备 / 专项数 | 实际 PR 执行（Run ID / 设备 / 专项） | 实际应覆盖下限 | 漏测 / 差异结论 |
| --- | --- | ---: | --- | --- | --- | --- |
| `#366` | CI 脚本（APK 复用守卫） | 3 | `FULL` / 4 设备 / 10 专项 / cache=N | `ci.yml` `53110087705`（圆+小）；`recommend` + `settings` | 圆+小；`recommend` + `settings` | Planner 0 漏测；PR 仅跑 2/4 设备 |
| `#365` | CI / UI 证据脚本 | 18 | `FULL` / 4 设备 / 10 专项 / cache=N | `ci.yml` `53097010125`（4 设备）；`legacy` | 4 设备；`legacy` | Planner 0 漏测；完全一致 |
| `#363` | CI 发布门禁 | 6 | `FULL` / 4 设备 / 10 专项 / cache=Y | `ci.yml` `53026148258`（4 设备 + cache） | 4 设备 + cache | Planner 0 漏测 |
| `#358` | Gradle + Settings CI | 7 | `FULL` / 4 设备 / 10 专项 / cache=Y | `ci.yml` `53007132609`（圆+小 + cache）；`settings` + `short-video` | 圆+小 + cache；`settings` + `short-video` | Planner 0 漏测 |
| `#354` | DASH / IJK `.so` | 27 | `FULL` / 4 设备 / 10 专项 / cache=Y | `ci.yml` `52993837061`（圆+小 + cache）；`indexed-dash` | 圆+小 + cache；`indexed-dash` | Planner 0 漏测 |
| `#353` | 播放器 + DASH | 4 | `FULL` / 4 设备 / 10 专项 / cache=Y | `ci.yml` `52981455221`（圆+小 + cache）；`indexed-dash` | 圆+小 + cache；`indexed-dash` | Planner 0 漏测 |
| `#346` | Planner 配置自改 | 5 | `FULL` / 4 设备 / 10 专项 / cache=Y | `ci-scope-advisory` 宿主自检 | 4 设备 + 完整自测 | Planner 0 漏测（自改强制 `FULL`） |
| `#341` | Gradle + Short-video | 5 | `FULL` / 4 设备 / 10 专项 / cache=Y | `ci.yml` `52938806651`（圆+小 + cache）；`short-video` | 圆+小 + cache；`short-video` | Planner 0 漏测 |
| `#340` | 纯普通文档 | 2 | `LIGHT` / 0 设备 / 0 专项 / L1=必选 | **未启动 `ci.yml`**（被 `paths-ignore` 跳过，仅 advisory） | L1（无设备） | **生产 Workflow 漏跑 L1**（待 #352 修复） |
| `#336` | 网络与缓存写入边界 | 9 | `FULL` / 4 设备 / 10 专项 / cache=Y | `ci.yml` `52886440306`（圆+小 + cache）；**0 专项** | 圆+小 + cache；`indexed-dash` | **生产 Workflow 缺口**：`DownloadActivity`/`AudioCacheWriteBoundary` 未触发 `indexed-dash` |
| `#320` | 播放器 DASH 中断续播 | 14 | `FULL` / 4 设备 / 10 专项 / cache=Y | `ci.yml` `52629802214`（圆+小 + cache）；`indexed-dash` | 圆+小 + cache；`indexed-dash` | Planner 0 漏测 |
| `#319` | 治理文档（`AGENTS.md`） | 1 | `FULL` / 4 设备 / 10 专项 / L1=必选 | **未启动 `ci.yml`**（被 `paths-ignore` 跳过） | L1 + 治理核验 | **生产 Workflow 漏跑 L1**（待 #352 修复） |
| `#317` | UI / `ReplyFragment` / 动态 | 17 | `FULL` / 4 设备 / 10 专项 / cache=Y | `ci.yml` `52557985286`（4 设备 + cache）；`legacy` | 4 设备；`legacy` | Planner 0 漏测；验证 D4 必要性 |
| `#308` | 资源 + Clannad 彩蛋 + 设置 | 26 | `FULL` / 4 设备 / 10 专项 / cache=Y | `ci.yml` `52379265745`（4 设备 + cache）；`legacy` | 4 设备；`legacy` + `settings` | **生产 Workflow 缺口**：`settings-acceptance` 未触发 |
| `#306` | 设置适配器 | 2 | `FULL` / 4 设备 / 10 专项 / cache=N | `ci.yml` `52332874927`（圆+小）；**0 专项** | 圆+小；`settings` | **生产 Workflow 缺口**：`SettingsAdapter` 未触发 `settings-acceptance` |
| `#305` | DASH 核心预读 | 4 | `FULL` / 4 设备 / 10 专项 / cache=Y | `ci.yml` `52350827678`（圆+小 + cache）；`indexed-dash` | 圆+小 + cache；`indexed-dash` | Planner 0 漏测 |
| `#288` | 资源 + 主题 + 设置 + Qookie | 17 | `FULL` / 4 设备 / 10 专项 / cache=Y | `ci.yml` `52204446465`（圆+小 + cache）；`legacy` | 圆+小；`legacy` + `settings` | **生产 Workflow 缺口**：`settings-acceptance` 未触发 |
| `#281` | `AndroidManifest` + 音乐 + 菜单 | 13 | `FULL` / 4 设备 / 10 专项 / cache=Y | `ci.yml` `52005146825`（att1 圆屏红，att2 绿）；`legacy` | 圆+小 + cache；`legacy` + `indexed-dash` | **生产 Workflow 缺口**：`MusicHomeActivity` 未触发 `indexed-dash` |
| `#267` | 外部 fork 单文件音频播放 | 1 | `FULL` / 4 设备 / 10 专项 / cache=Y | 外源 PR（无独立重跑记录） | 4 设备；`indexed-dash` | 外源 PR 强制 `FULL`，0 漏测 |
| `#169` | 治理 + PR 模板 + 文档 | 5 | `FULL` / 4 设备 / 10 专项 / L1=必选 | **未启动 `ci.yml`**（被 `paths-ignore` 跳过） | L1 + 治理核验 | **生产 Workflow 漏跑 L1**（待 #352 修复） |
| `8f24d358` | 纯网站 JS/HTML（历史提交） | 3 | `FULL` / 4 设备 / 10 专项 / `site-checks` | 无 PR Workflow（`ci.yml` 过滤 `site/**`） | L1 + `site` 控制台测试 | **生产 Workflow 缺口**：`site/**` 含可执行 JS，未跑 `scripts/test-console.mjs` |

## 4. 影子对照暴露的 5 项现行生产 Workflow 缺口（暂不改动生产门禁）

本报告明确区分 **Planner 自身缺陷**（已在第 2 节修复）与 **现行 GitHub Actions 触发缺口**（需在后续独立 PR 中按增量方式补齐，本轮不绕过 #352，不触碰生产 Workflow）：

1. **L1 未覆盖全部 PR**：`ci.yml` 的 `paths-ignore: ['docs/**', '**.md', 'site/**']` 导致 `#340`、`#319`、`#169` 与纯 `site/**` PR 完全跳过 `checks`/`build`/`unit-test`（已有 #352 负责增量补齐 L1）。
2. **`site/**` 缺少宿主测试执行**：`site/console.html` 与 `site/assets/site.js` 是可执行前端代码，但尚无 Workflow 在 PR 中运行 `node scripts/test-console.mjs`。
3. **`settings-acceptance.yml` 路径过滤过窄**：仅监听 workflow 自身、`settings-acceptance.sh`、`test_settings_native_square.py` 与 `ci_pair`，导致 `#306`（`SettingsAdapter`）、`#288`（`ThemeColorActivity`/`SettingSwitch`/`activity_setting_ui.xml`）、`#308`（`AboutActivity`）均未触发。
4. **`indexed-dash-compat.yml` 对音频缓存/音乐入口存在路径盲区**：`#336`（`DownloadActivity`、`AudioCacheWriteBoundary`、`FileUtil`）与 `#281`（`MusicHomeActivity`）均未触发。
5. **常规业务 PR 默认仅运行 2/4 Standard 设备**：`prepare-matrix.py` 仅在触碰 `EVIDENCE_FILES` 或携带 `[watch-regression]` 时扩至 4 台；普通高风险 PR（如 `#353`、`#354`、`#320`、`#288`）依赖合入 `main` 后的 push 才跑 `square-watch` 与 `standard-phone`，因此在“冻结候选合并前”阶段存在 2 台设备的延迟覆盖窗口。

## 5. 边界条件与对抗输入覆盖清单

| 检查项 | 现状与加固后行为 | 对应离线测试 |
| --- | --- | --- |
| 错误缩小范围 | `docs/ci-visual-contract.md`、治理文件、6 个非叶子 `search/reply` 类均升为 `FULL`；`SPECIAL` 补齐 `settings-acceptance` | `test_plan.py`、`test_risk.py`、`test_shadow_compare.py` |
| 路径重命名 / 删除 / 非常规模式 | `git diff --no-renames -z` 同时计入重命名双侧；`ls-tree -rz` 拒绝 `TARGETED` 新增/删除/符号链接/可执行位，拒绝 `LIGHT` 文档删除与非 `100644` 模式 | `test_plan.py`、`test_risk.py` |
| 未知新增路径 | 未命中窄域白名单的新文件/新目录/未知根 `.md` 一律落入 `unknown` → `ALL` / `FULL` | `test_plan.py`、`test_risk.py` |
| 公共依赖 | `gradle/`、`*.gradle`、`AndroidManifest.xml`、`res/`、`util/`、`ui/`、`adapter/`、`base/`、`ReplyFragment`、测试代码一律 `ALL` / `FULL` | `test_plan.py`、`test_risk.py` |
| 浅克隆 / 缺失 diff / base 漂移 | `plan.verify_subject()` 在 depth=2 下核验有序双亲；base 漂移仅在远端 main 64 步一父链可证时记 `SUPERSEDED`（计划 `NOT_RUN`），否则 `UNVERIFIABLE` 失败；空 diff 记 `empty-diff` → `ALL` / `FULL` | `test_plan.py`、`test_risk.py` |
| 配置自身修改 | 修改 `.github/workflows/**` 或 `scripts/ci_scope/**` 一律 `FULL` + `cache_pilot=SELECTED`；删除或缩小已有 workflow 仍保留 base 侧专项要求 | `test_risk.py`、`test_shadow_compare.py`（`#346`） |
| 恶意或歧义输入 | 路径遍历（`..`）、`.` 段、`//`、`\`、NUL/换行/控制字符、大小写变体、已删除 fork（`head.repo=null`）、`pull_request_target`、`paths-ignore`、畸形 glob 模式全部 fail-closed | `test_plan.py`、`test_risk.py` |
| 定时回归与 RC | `schedule`（周日全量 4 设备）与 tag/RC 发布链不消费 `risk.py` 缩域输出，**永久保持完整矩阵** | `test_risk.py`（`test_workflow_transition_wires_and_unchanged_heavy_default`） |

## 6. 分阶段启用真实调度的方案（仅设计，当前未启用）

在以下前置条件未全部满足前，**严禁设置 `suppress_jobs=true` 或删除任何现有门禁**：

### 阶段 0：纯影子对照 + L1 全覆盖（当前阶段）
- 合入 #352，确保 100% PR 执行真实 L1（`checks`、`debug-build`、`unit-test`），仅对经严格证明的纯普通文档 PR 免新增模拟器。
- 持续在 `ci-scope-advisory.yml` 输出 `ci-scope-plan.json` 与 `ci-risk-plan.json`（`suppress_jobs=false`），并用 `shadow_compare.py` 的 `coverage_audit` 连续统计至少 **20 个连续真实 PR**（覆盖代码、资源、设置、媒体、文档、CI、外部 fork）。
- **准出硬标准**：连续窗口内 `has_under_selection_signal == false`（0 漏选信号），`UNVERIFIABLE` 归因明确，且第 4 节暴露的 `settings-acceptance` / `indexed-dash` / `site` 路径盲区已补齐或明确登记。

### 阶段 1：仅增量补漏（Additive-Only Dispatch）
- 仍不关闭任何现有 Job；仅允许可信调度器在检测到“生产 Workflow 路径过滤未触发，但 Planner 判定必需”的场景时，**额外补跑**缺失的宿主或专项检查（如纯 `site/**` 补跑 `node scripts/test-console.mjs`、`SettingsAdapter` 补跑 `settings-acceptance`）。
- 验证调度器身份绑定（精确 `base`/`head`/`merge`/`tree`、有序双亲、防重放），确认无额外误取消或跨 PR 污染。

### 阶段 2：条件式 Draft 延迟（需独立 Verdict 门禁与维护者批准）
- 仅在以下条件全部成立后才可评审启用：
  1. 统一的独立可信 Verdict 门禁（P4）已在生产主干以真实 Required Check 生效，能够强制拦截未运行的必选套件（`NOT_RUN` / `UNKNOWN` 一律阻塞合并）；
  2. 存在可靠的 `ready_for_review` 自动完整重跑机制，防止 Draft 阶段跳过的设备/专项在转 Ready 后漏跑；
  3. 仅限**同仓库内部、非高风险、常规 `100644` 模式修改**的 `LIGHT`（纯文档）或 `TARGETED`（经审计的 4 个纯搜索叶子）的 **Draft** 迭代，允许将 `square-watch`/`standard-phone` 延迟至 `FROZEN_REVIEW`（Ready 合并前仍必须补齐完整必测矩阵）。
- **永久豁免（永不缩域）**：外部 fork PR、任何 `FULL` 风险 PR、公共依赖/资源/设置/播放器/DASH/Manifest/Gradle/CI 配置变更、Ready 最终合并冻结候选、定时全量回归（`schedule`）、所有 RC 与发布前验收。

## 7. 整合补充（M1 R2 主线吸收 Phase 3 独立成果）

在完整保留 M1 R2 的 4 叶子白名单（绝不恢复已否决的 6 个非叶子类）、路径规范校验与严格 `tree_entries()` 报错语义的基础上，补充以下 4 项独立加固：

1. **18 项 `scope → 必需证据` 规划映射（`plan.SCOPE_EVIDENCE`）与 `FULL` 完整范围约束**：覆盖 `plan.ALL` 全部 18 个 scope；`plan.manifest()` 仅输出业务域建议 `advisory_domain_evidence`，`risk.policy()` / `risk.from_event()` 明确区分 `advisory_domain_scope`/`advisory_domain_evidence`（业务域建议证据，如 `SearchMovieFragment` 9/18、`AudioPlayerService` 13/18）与 `scope`/`required_evidence`（最终必需证据：**任何 `FULL` 策略，包括后置升格为 `FULL`，其 `required_evidence` 恒为完整 18/18 范围**，避免为未来 Verdict 门禁留下漏测歧义）。每条均显式标注 `execution_status="NOT_RUN"` 与 `automation_status`（`PLANNED_AUTOMATED_PARTIAL` / `PLANNED_METADATA_ONLY` / `UNAUTOMATED_MANUAL_REQUIRED`），其中 `android-lint-api`、`live-routes`、`player-performance`、`unsigned-release` 明确标为未自动化，绝不等同实际测试通过。
2. **`docs/development/**` 与范围配置自改纳入治理硬边界**：`is_governance_path()` 新增 `docs/development/**`（大小写不敏感）与 `scripts/{ci_scope,ci_verdict,ci_release_guard}/**`，与 `docs/AGENTS.md`、`app/AGENTS.md`、`DESIGN.md`、`CODENAMES.md`、`docs/ci-visual-contract.md` 统一收口为 `ci-or-governance` → `ALL` / `FULL`，杜绝治理文档落入 `LIGHT`。
3. **单提交、必检 `changed_files`、重命名/拷贝与严格 Git 树解析**：`risk.from_event()` 对非 `FULL` 候选强制核验单提交（`commits == 1`，缺失/`None`/非整数/非 1 升 `FULL`）、必检 `changed_files == len(paths)`（缺失/`None`/非整数/失配均升 `FULL`），以及基于 `git diff --no-ext-diff --name-status -z -M` 的严格重命名/拷贝/类型变更检测；`tree_entries()` 强制校验 40 位小写非零对象 SHA、6 位八进制模式、合法对象类型、路径唯一性、请求精确路径集合与完整末尾 NUL 分隔符，任意畸形一律 `raise ValueError`（fail-closed，无普通文件兼容回退）。
4. **媒体、缓存与构建/Manifest 风险路径显式覆盖**：补齐 `AudioPlayerService`/`IjkBackend`/`Dash*`/`Player*`/`video/local/**`/`util/audio/**`（`media`）、`DownloadService`/`DownloadActivity`/`AudioCache*`/`Glide*`/`helper/sql/**`（`cache-download` → `ALL`）及 `debug`/`androidTest` `AndroidManifest.xml`、`*.gradle.kts`、`app/proguard-rules.pro`、`BiliTerminal.java`（`shared` → `ALL`）。
