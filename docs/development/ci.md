# 云端 CI 与自动化测试体系（ci）

> 什么时候读：改 `.github/workflows/`、加/删测试、判断一次 CI 失败属于哪类问题、或需要向用户交付测试结果时。
> 相关文档：[testing.md](testing.md)（测试策略/覆盖率/未覆盖风险）、[commands.md](commands.md)（本地命令）、[environment.md](environment.md)（工具链版本）。

## 1. 这套 CI 解决什么问题

改造前（main = `cd3f5e4` 时期）只有一条 `build` 链：checkout → JDK 17 → 准备 SDK → `assembleDebug` → 上传 APK。
tag 推送时同一 workflow 再跑 `release`。它保证了「能编译、能发版」，但没有：

- 仓库规范/文档链接/测试不变量检查；
- 任何 JVM 单元测试（仓库没有 `app/src/test/`）；
- 测试报告与失败用例定位；
- 编译失败与测试失败的清晰分离；
- 对「Audio Focus 设计」「第三方源安全上限」这类业务红线的自动回归保护。

本次增量为 `checks` 与 `unit-test` 两个 job；`build` 不变，`release` 保留原发布动作并新增 P0 门禁。

## 2. Workflow 结构（`.github/workflows/ci.yml`）

```text
checks     规范与环境检查        只读脚本，不编译
build      Debug 编译            产物 app-debug.apk
unit-test  JVM 单元测试           JUnit XML + HTML 报告
lint-report 仅 PR 的 Debug lint 报告（非严格检查）
site-test  仅 PR 的下载页与控制台离线检查
ui-prepare 生成 UI 设备矩阵        PR 按候选选择 / main 2 台 / 定时或手动 4 台
ui-smoke   多屏幕 UI 冒烟          AVD + 安装 APK + UiSmokeTest + 截图/日志/报告
cache-pilot 部分 PR 的离线缓存试点
release    仅可信仓库 v* tag 创建型 push   既有发布链（未迁入独立签名控制器）
deploy-site   tag 创建型 push 的 Release 成功（每 4 个 release）/ main 手动勾选 deploy_netlify
pages-deploy  tag 创建型 push 的 Release 成功 / main 手动勾选 deploy_pages
```

> **安全止血说明（2026-12-31 返修）**：当前 PR 只做最小源码止血，不提供新的发布特权入口。`test-apk` 已从通用 `CI` 移除；同 tag 补发与回滚暂无可靠授权入口，旧 tag 手动 dispatch 路径已排除且发现既有 Release 直接失败；完整独立签名/发布/部署控制器仍待设计审核。以下 `if` 条件只是防误触，不能阻止有写权限者修改 workflow 读取仓库级 secrets——真实隔离依赖受保护 Environment、Ruleset 与 secrets 迁移，尚未配置。

| Job | 触发 | 超时 | 关键动作 | 失败意味着 |
|---|---|---|---|---|
| `checks` | 全部触发 | 15m | `check-env.sh`、`check-repo.sh`、`check-links.sh`、`validate-ci.sh`、`check-tests.sh` | 规范/链接/CI 配置/测试不变量被破坏 |
| `build` | 全部触发 | 30m | `./gradlew :app:assembleDebug --stacktrace` | 编译失败（环境或代码） |
| `unit-test` | 全部触发 | 25m | `./gradlew :app:testDebugUnitTest --stacktrace`；汇总 XML；上传报告 | 测试失败（真实代码缺陷或测试代码缺陷） |
| `lint-report` | PR | 25m | `:app:lintReportDebug`、汇总、上传 XML 与 HTML | 扫描或报告处理失败。发现问题在 Summary 中单列 |
| `site-test` | PR | 5m | `node --test scripts/test-site.mjs`、`node scripts/test-console.mjs` | 下载链接、快照提示或控制台离线断言失败 |
| `ui-prepare` | 非 tag | 5m | 按事件生成 AVD 矩阵（PR 圆屏+小屏；main 标准+方屏；schedule/dispatch 全部） | 矩阵脚本/事件分支错误 |
| `ui-smoke` | 矩阵非空 | 40m/设备 | 独占 runner+AVD；安装 build artifact；执行 `UiSmokeTest`；上传截图/Logcat/XML/HTML/差异 | UI 失败或模拟器基础设施失败（报告区分） |
| `release` | 仅可信仓库 `v*` tag 的创建型 `push`（排除手动 tag dispatch/强制更新/删除） | 45m | 前置校验（tag/versionCode/secrets）→ 签名注入 → `assembleRelease` → 签名+versionCode 校验 → 资源冒烟 → GitHub Release → `update.json` | 发布链失败；任一日常 job 失败或 tag 条件不符会阻止发布；同 tag 已有 Release 直接失败 |
| `deploy-site` | 可信仓库 tag 创建型 push 且 Release 成功 / 可信 main 手动勾选 `deploy_netlify` | 20m | 读线上 `deploy-manifest.json` → `scripts/site/should-deploy.sh` 判断 → `scripts/site/assemble.sh` → `netlify deploy --prod` → 回读 manifest 校验 | 到了部署节奏但 Netlify 部署失败（secrets 缺失/额度耗尽） |
| `pages-deploy` | 可信仓库 tag 创建型 push 且 Release 成功 / 可信 main 手动勾选 `deploy_pages` | 15m | `gh release download update.json` → `assemble.sh pages` → `upload-pages-artifact` → `deploy-pages` | Pages 未启用（Settings → Pages）、或产物组装失败 |

`build` 与 `unit-test` **并行**、互不 `needs`：编译失败与测试失败在 Actions 页面上是两条独立结果，
不会因为其中一个失败而看不到另一个的真实状态。`release` 现为 `needs: [build, checks, unit-test]`：任一日常 job 失败，release 不会执行。

### 2.1 触发面

- `push` → `main`：完整日常 CI。
- `push` → tag `v*`：日常 CI + 既有发布链；只有可信仓库的创建型 tag push 能满足 `release`/部署 job 的源码级条件（这不是真实权限执法）。
- `pull_request` → `main` 的 opened、reopened、synchronize 对所有路径运行规范、Debug、JVM 与 lint 报告。纯 Markdown 只有通过同仓、单提交、双亲与树、文件类型及白名单等检查，且未申请手表回归时，才对原先被过滤的变更标记 UI `NOT_REQUIRED`。这不代表设备通过。站点及未知文档不能使用该例外，站点离线检查对所有 PR 运行，不覆盖真实浏览器、代理及部署。普通代码保留原设备路由。Ready 和转 Draft 额外触发的是 advisory，不能替代真实检查。
- `check-tests.sh` 原主 CI 检查仍阻塞。新增的全工作流 YAML 检查默认告警，独立运行 `./scripts/check-tests.sh --strict-workflows` 将发现或无法验证的配置返回为失败。JVM 和设备测试中的 Ignore 文本命中均需人工复核。
- `schedule`（周日 18:00 UTC）：完整 4 设备 UI 矩阵；独立 concurrency group，不被 main push 取消。
- `workflow_dispatch`：手动启动 `CI` 只做无凭据回归（`ui_devices` 筛 UI 设备），**不再包含签名测试包 `test-apk`**；tag dispatch 不进入 `release`。`deploy_netlify`/`deploy_pages` 仅允许可信 `main` 上的手动部署（保留紧急刷新文案能力）。
- 同 tag 补发/回滚：旧 `workflow_dispatch` tag 重发路径已排除；同 tag 已有 Release 时 `release` 直接失败；**暂无受支持的补发/回滚入口**，待独立授权控制器与受保护 Environment 迁移后再启用。
- 私密签名可覆盖 QA：继续由独立 `qa/*` 分支固定 commit/tree/branch + 官方 signer 核验 + 加密 `.cms` 工作流交付，不产出公开 APK artifact，不依赖 `ci.yml` 的 `test-apk`。

### 2.2 并发、缓存、权限

- `concurrency.group = ci-${{ github.ref }}`：同一 ref 连推时取消旧任务；**tag 发布不取消**（`cancel-in-progress` 对 tag 为 false），避免两条发布链互相覆盖。
- `actions/setup-java@v4` 的 `cache: gradle` 复用 `~/.gradle/caches`；SDK 由 runner 预装 + `scripts/ci-prepare-sdk.sh` 补齐 platform 33。
- 顶层 `permissions: contents: read`；只有 tag 发布专用 `release` job 单独申请 `contents: write`，`pages-deploy` 单独申请 `pages: write` + `id-token: write`（其余 job 仍只读）。
- 普通 PR/main/手动回归的测试 job 不引用 secrets；签名与业务凭据仍只存在于 `release` job，部署 secrets 仅存在于 `deploy-site`/`pages-deploy` job。所有 checkout 均设置 `persist-credentials: false`。
- **未解决风险**：`release` 仍在 Gradle 构建阶段持有 keystore/签名 secrets，且未接入完整 RC 证据/受保护 Environment；普通 CI 与发布仍处于同一 workflow。完整迁移方案见 `docs/audit/ci-2.1-stopgap-and-controller-20261231.md`，在迁移前不得将当前发布路径视为已授权的生产发布控制。

### 2.3 产物与日志

| 产物/位置 | 内容 | 保留 |
|---|---|---|
| Actions Job Summary | 测试总数/失败数/耗时/失败用例名与消息 | 与 run 同生命周期 |
| artifact `unit-test-results` | `app/build/test-results/testDebugUnitTest/`（XML）+ `app/build/reports/tests/testDebugUnitTest/`（HTML） | 14 天 |
| artifact `Re-BiliTerminal-debug` | Debug APK | 7 天 |
| Job 日志 | Gradle `--stacktrace` 输出；失败测试的完整堆栈 | 与 run 同生命周期 |

失败定位顺序：先看 Job Summary（测试类/用例/消息）→ 再下载 `unit-test-results` 的 HTML/XML → 最后看 Gradle 日志。
编译失败没有 XML，`scripts/summarize-tests.py` 会明确打印 **NOT RUN** 并以退出码 2 结束，不会把「没跑」误报成 PASS。

### 2.4 专项工作流在同一 run 内复用 Debug APK

部分专项的多个设备 Job 原本各自重复构建同一份 Debug APK。`KitKat short-video playback`
（`short-video-legacy.yml`，PR #341）、`Settings upgrade and watch UI`
（`settings-acceptance.yml`）与 `Recommendation card layout on small screens`
（`recommend-card-layout.yml`）改为由一个 `pair` Job 构建一次并上传，设备 Job 按
**不可变 artifact ID** 下载，在打开 ZIP 之前核对 GitHub 的 run / producer attempt / Job /
上传步骤与归档摘要，再逐项复核 APK 的角色、来源提交、配方、工具链、签名者与版本，通过后
才放回原安装路径。producer 失败时设备 Job 必须失败，不会变成 skipped 的绿灯；没有跨 run
或缓存回退；Debug 密钥与 `local.properties`、正式签名、业务凭据都不进入产物。
协议、绑定字段与宿主测试见 [`scripts/short-video-ci/README.md`](../../scripts/short-video-ci/README.md)
与 [`scripts/ci_pair/README.md`](../../scripts/ci_pair/README.md)；
复用带来的串行 producer 阶段会增加墙钟时间，取舍需按真实 Actions 数据评估。

## 3. 状态标记与失败分类

统一使用以下状态（报告、交接、Issue 都按此写）：

| 状态 | 含义 |
|---|---|
| `PASS` | 实际执行且通过 |
| `FAIL` | 实际执行但失败 |
| `PARTIAL` | 部分执行/部分覆盖 |
| `BLOCKED` | 受环境/权限/依赖限制无法执行 |
| `NOT RUN` | 没有执行（**不得写成 PASS**） |

一次 CI 失败先归类，再修：

| 现象 | 类别 | 处理 |
|---|---|---|
| `checks` 失败（脚本输出 `[FAIL]`） | 仓库规范/CI 配置/测试不变量 | 按脚本定位修文件；不要改脚本让它变绿 |
| `build` 在 `compileDebugJavaWithJavac`/资源阶段失败 | 代码编译/资源错误 | 本地 `:app:compileDebugJavaWithJavac` + `assembleDebug` 复现 |
| `build` 在依赖解析/SDK 阶段失败 | CI 环境问题 | 看是否 `GITHUB_ACTIONS` 镜像/网络问题；不要删 `settings.gradle` 的镜像分支 |
| `unit-test` 有 XML 与 failure | 代码缺陷或测试代码缺陷 | 看失败用例名与断言；先判断预期行为是否被改坏 |
| `unit-test` 无 XML（脚本报 NOT RUN） | 编译/环境问题 | 修编译；不可能用「没有测试结果」当 PASS |
| 同一测试偶发失败 | 测试不稳定 | 找出共享状态/时间/随机/线程依赖；不允许用 `@Ignore` 或放宽断言掩盖 |

### 3.1 不允许的行为

- 用 `continue-on-error`、`|| true`、删除/跳过测试让门禁变绿；
- 把未执行的测试写成 PASS；
- 在测试里访问真实 B 站/Supabase、真实账号、私人 Cookie、真实第三方源；
- 为了让测试通过而放宽 `UrlGuard`/`RuleLimits`/`SafeRegex`/HLS 代理的安全校验；
- 给 `AudioPlayerService` 加 Audio Focus（会破坏「收藏夹音频与视频并行」的设计）。

`scripts/check-tests.sh` 已把其中可自动检查的部分变成 `checks` job 的硬失败项。

### 3.2 KitKat 启动基础设施的一次自动重试

`indexed-dash-compat.yml` 的 API19 AU/CORE 分片由 `scripts/dash-core-qa/kitkat-os-retry.py` 执行。
只有当前分片产物里存在逐字节匹配的 `OS_INFRA_FAILURE: android.process.acore` 标记时
（AOSP KitKat ContactsProvider 的 PhotoStore 目录创建竞态，发生在 APK 安装之前），
才把失败分片归档到 `dash-core-qa-device/kitkat-os-retry/<shard>-attempt1`，并在同一步内
对同一端口换一个全新 guest（`-wipe-data`）重试恰好一次。第二次仍失败、没有该标记或
标记内容不符时按原失败结束；最终门禁仍要求 AU/CORE 都 success。该例外只覆盖这个
环境崩溃，不适用于业务断言失败，也不允许 `continue-on-error` 或扩大重试次数。

## 4. 多屏幕 UI 冒烟（已接入）

`ui-smoke` 已接入云端 AVD：圆屏手表 / 小屏手机 / 标准手机 / 方屏手表，真实运行
`UiSmokeTest` 并收集截图、Logcat、JUnit XML/HTML 与视觉差异。设备配置、触发矩阵、
覆盖页面、报告结构和安全隔离详见 [ui-testing.md](ui-testing.md)。

- PR 只跑圆屏+小屏，main 跑标准+方屏，schedule/workflow_dispatch 跑全部；
- `ui-smoke` 不在 `release.needs` 中，UI 失败不阻断正式发版；
- 现有 `TlsBackportInstrumentedTest` 仍**不纳入** UI 冒烟（会真实联网并写线上 Supabase）。

## 5. 发布链（P0 门禁）

- `release` job 仅当可信仓库、`push` 事件、`ref_type == tag`、`refs/tags/v*`、`created == true`、`forced == false`、`deleted == false` 全部满足时才可能执行；普通 PR/main push 拿不到写权限与 secrets。**这些是 YAML 条件，不是真实权限执法**。
- `release` 依赖 `[build, checks, unit-test]`：任一日常 job 失败，发布不执行。
- 发版前置校验 `scripts/check-release.sh`（任一 FAIL 即中止）：
  - tag 必须严格等于 `v<versionName>`（历史 `-fix`/`fix` tag 白名单放行，base 版本仍需一致）；
  - 新 tag 的 `versionCode` 必须大于当前最新 Release；`latest-release` 与前版 `versionCode` 查询严格 fail-closed，仅当 `latest-release` 明确返回可信 404（`none`）并传入 `ALLOW_INITIAL_RELEASE=true` 时允许首个 Release 跳过递增校验；
  - 同 tag 已有 Release 或草稿 Release（`exists`/`draft_exists`）时直接失败：旧同 tag 静默补发路径已停用，补发需独立授权控制器（尚未提供）；
  - 签名 4 个 secrets 必须齐全，正式 tag **禁止 unsigned 发布**。
- 构建后额外硬校验：断言产物目录恰好 1 个 APK，以 SHA-256 贯穿验签→资源冒烟→上传；`apksigner verify` 固定校验官方证书 SHA-256 指纹，核对 `applicationId=com.RobinNotBad.BiliClient.re`、`minSdk=19`、`targetSdk=26`、APK `versionCode` 与 `versionName` 均与 `app/build.gradle` 一致；release 资源冒烟（教程插图 ≥6）保留；**不再上传原始签名 APK artifact**（仅附加到 GitHub Release）；`release` job 不保存 Gradle 缓存，并以 `always()` 清理 `local.properties`、`update.json`、`$HOME/release.jks` 与 `/tmp` 临时 APK。
- **同 tag 拒绝与 Draft 原子发布均 fail-closed**：`scripts/release-lookup.py` 仅把可信 JSON 404 且分页扫描 `/releases` 无同 tag 草稿视为 `absent`，403/429/5xx/超时/畸形响应/重复键/NaN/分页截断一律失败；显式拒绝所有重定向（300/301/302/303/305/306/307/308），请求前校验 canonical `https://api.github.com/repos/cyq114514/Re-BiliTerminal/...` 路径、响应 URL 必须与请求一致，tag ref/annotated tag 身份及 SHA 类型与精确 40 位格式严格绑定；`发版前置校验` 与 `附加到 GitHub Release` 都拒绝非 `absent`；真正创建前再次核验 `GITHUB_REPOSITORY`、`ref`、`git rev-parse HEAD == GITHUB_SHA`、远端 `tag-commit == GITHUB_SHA` 与已验签 APK SHA-256，拒绝 unsigned APK 与 `versionCode:-0` 回退；采用 **Draft 原子发布**（`gh release create --draft --verify-tag --target "$GITHUB_SHA"` → 生成并校验 `update.json` → 无覆盖上传 `update.json` 并写入元数据注释 → 核验草稿资产清单与字节大小一致 → `gh release edit --draft=false` 原子公开），避免中途失败对外暴露半成品 Release；`release`/`deploy-site`/`pages-deploy` 配置串行非取消 `concurrency` 防止跨 tag 并发竞态。
- 8 个 secrets（签名 4 键 + `BGM_RB_SECRET`（新通道 `/rbp` enroll 密钥）+ `BGM_PROXY_AUTH`（旧通道降级）+ `DANDAN_APP_ID/SECRET`）仅由 tag `release` job 使用；普通 `checks`/`build`/`unit-test`/`ui-smoke`/`cache-pilot` 不需要它们。手动 `test-apk` 已移除。
- `versionCode` 严格取自已验签 APK 的 `aapt2 dump badging`（拒绝回退为 0）；`update.json` 校验字段一致后上传；签名缺失直接失败。
- **未解决迁移阻塞（不得当作已授权生产发布控制）**：当前 `release` 仍在 Gradle 构建阶段持有 keystore/签名 secrets、未强制同 SHA 完整 RC 回归证据；受保护 Environment、Ruleset、secrets 迁移与独立签名/发布/部署控制器设计见 [../audit/ci-2.1-stopgap-and-controller-20261231.md](../audit/ci-2.1-stopgap-and-controller-20261231.md)，需维护者明确批准后另行实施。
- **不要**在普通测试 job 里执行发布动作，也不要把 release secrets 提升到 workflow 级 `env`。

> 关于 `BuildConfig` 里的静态凭据：`DANDAN_APP_ID`/`DANDAN_APP_SECRET`/`BGM_PROXY_AUTH`/`BGM_RB_SECRET` 都会打进 APK，
> 对 APK 用户**不是秘密**（`BGM_RB_SECRET` 与旧 Basic 头同级：只挡裸 curl 与随手脚本，真正的闸门是服务端 IP 限速 + 只统计有真实业务请求的 tid）。
> 2026-11-29 起新通道 `/rbp` 用 `BGM_RB_SECRET` 做 enroll 签名，**尚无任何正式包**携带它——第一个带它的 release 才算切换生效。CI 只保证「普通 PR 不接触 secrets、日志不打印明文」。

### 5.1 官网部署节奏（Netlify 每 4 个 release / Pages 每次发版）

| 站点 | 频率 | 判断依据 |
|---|---|---|
| Netlify（主站） | 距上次部署累积满 4 个 release（含当前，即中间隔 3 次） | 线上 `deploy-manifest.json` 里的 `releaseTag` |
| GitHub Pages（备用站） | 每次 tag 发版都部署 | 不做闸门（Pages 不消耗 Netlify 额度） |

- **记录器**：每次部署成功，产物里写入 `deploy-manifest.json`（`releaseTag` / `pending` / `target` / `deployedAt`）。
  下次发版先 `curl "$SITE_URL/deploy-manifest.json?v=<run_id>"` 读它，再由 `scripts/site/should-deploy.sh`
  判断「比它更新的 release 数（含当前）是否 ≥ 4」。
- **为什么不用 release 总数取模**：撤销/删除 Release 会让总数前移，节奏会整体错位（本项目 2026-11-21 撤销过 v1.4.0）。
- **保守分支**：读不到 manifest，或记录里的 tag 已不在 release 列表（被撤销）→ 照常部署。宁可多花一次额度，也不让官网停在旧文案。
- **同 tag 补发**：`LAST_TAG == TAG` 直接跳过，不重复消耗额度；要同步文案就在可信 `main` 手动运行 `CI` 并勾选 `deploy_netlify`（旧 Release tag 源码不用于手动刷新）。
- **降频不影响版本号**：`/api/update.json` 是 Functions 运行时回源 `releases/latest`（`netlify/functions/update.mjs`），
  与站点文案新旧无关；页面上的版本号与下载链接永远是最新 Release。
- **Pages 没有 Functions**：产物里的 `api/update.json` 是部署时从当前 Release 资产复制来的静态快照，
  所以 `site/assets/site.js` 用相对路径 `api/update.json` 取数据（Netlify 根路径下行为等价，`_redirects` 仍命中函数）。
- **本地自测闸门**（不联网）：

  ```bash
  printf 'v1.4.4fix\nv1.4.4\nv1.4.3\nv1.4.2\nv1.4.1\n' > /tmp/tags.txt
  TAG=v1.4.9 LAST_TAG=v1.4.1 RELEASES_FILE=/tmp/tags.txt ./scripts/site/should-deploy.sh   # should=true pending=4
  TAG=v1.4.9 LAST_TAG=v1.4.2 RELEASES_FILE=/tmp/tags.txt ./scripts/site/should-deploy.sh   # should=false pending=3
  ```

## 6. 维护手册

### 改 workflow 后

```bash
./scripts/validate-ci.sh     # 静态检查 permissions/concurrency/timeout/缓存/retention/tag 收口
./scripts/check-tests.sh     # 测试不变量：CI 是否真的跑测试、是否 continue-on-error、音频焦点红线
```

### 加/改测试后

1. 本地跑对应测试（见 [testing.md](testing.md) §2）；
2. 跑 `./scripts/check-tests.sh`；
3. 确认 `:app:testDebugUnitTest` 全绿，XML 中有新增用例；
4. 推送后**必须等真实 CI 结果**再声明通过（Agent 不得替代 CI 结果，见根目录 `AGENTS.md` §6）。

### 新增 Job 的红线

- 任何新 job 必须有 `timeout-minutes`；
- 不得在 workflow 级申请 `contents: write`；
- 需要 secrets 的 job 必须用 tag/环境保护条件收口；
- 第三方 action 目前使用 major tag（`validate-ci.sh` 有 WARN）。后续可逐步 pin 到 commit SHA，但必须一次只改一个并验证 CI。

## 7. 当前局限

- **PR lint 仅报告**。AGP 的 `:app:lintReportDebug` 执行 Debug 分析并生成报告。查看 Summary 和 `android-lint-debug`（14 天）。作业成功仅证明报告生成与汇总完成，不能证明严格 `:app:lintDebug` 通过。无新增 baseline，发布依赖不变。
- **不跑 release 编译**（日常）：Release（R8 + `shrinkResources` + 签名）仍只在 tag 发布时验证，本地无法等价复现。
- **UI 冒烟只跑 JVM/模拟器可覆盖的页面骨架**：IJKPlayer/Surface/Service/真实播放链路仍靠真机回归（见 §4 与 `ui-testing.md`）。
- **Docker/自托管 runner**：未使用；全部 job 使用 GitHub 托管 `ubuntu-latest`，不要求用户电脑/手机在线。
- **action pin**：10+ 个 action（含 UI matrix）仍是 major tag（validate-ci WARN），供应链加固留作后续小步改进。
- **GitHub Pages 备用站不提供 Functions**：`/api/update.json` 反代与崩溃反代（`.netlify/functions/crash`）只在 Netlify。
  备用站给的是静态页面 + 部署时的版本快照；App 端的更新检查与崩溃上报仍然打 Netlify 域名（失败后已有 GitHub 直连/镜像、Supabase 直连兜底）。

## 8. 本次交付验证记录（2026-11-21）

> 只记录实际执行过的命令与输出；未执行项明确写 NOT RUN。

| 项 | 状态 | 证据 |
|---|---|---|
| 本地 JVM 单元测试（全部） | **PASS** | `./gradlew clean :app:testDebugUnitTest :app:assembleDebug -Pandroid.aapt2FromMavenOverride=...` → `BUILD SUCCESSFUL`；XML 汇总 **211 tests / 0 failures / 0 errors / 0 skipped**（19 个测试类，含基础设施冒烟） |
| 本地 Debug 编译 | **PASS** | 同一次 Gradle 调用产出 `app/build/outputs/apk/debug/app-debug.apk`（约 22.0 MB，构建时间 2026-11-21 03:03（本地）） |
| 仓库自检脚本 | **PASS** | `check-env`（FAIL 0 / WARN 1：本机 aapt2 override 提示）、`check-repo`（FAIL 0 / WARN 2：工作区未提交、tag 版本提示）、`check-links`（FAIL 0）、`validate-ci`（FAIL 0 / WARN 1：action 未 pin SHA）、`check-tests`（FAIL 0 / WARN 0） |
| GitHub Actions 真实运行 | **PASS** | 最终交付提交 [run 44842783655](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/44842783655)（`main` @ `d706c40`）：`规范与环境检查` / `编译自检（Debug）` / `JVM 单元测试` success，`发布（tag）` skipped（非 tag，符合预期）；artifact `unit-test-results`（XML+HTML，约 58KB）与 `Re-BiliTerminal-debug`（约 16.7MB）上传成功。此前 [44839324416](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/44839324416)、[44838407423](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/44838407423) 也全绿；同代码本地 clean 跑出 **211 tests / 0 failures / 0 errors / 0 skipped**，CI 该 job 同提交 success（运行期 android-all 下载已改为本地目录，日志抓取受本机网络限制未拉取，状态以 Actions job conclusion 为准） |
| Android Emulator 集成测试 | **NOT RUN / NOT ADOPTED** | 见 §4 评估；现有仪器化测试会写线上数据，未接入 |
| 发版链模拟（临时 tag，已清理） | **PASS** | 临时 tag `v1.3.9-ci-dryrun` @ `b64a17e` 触发 [run 44854878742](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/44854878742)：`checks`/`build`/`unit-test`/`release` 全 success。真实 secrets 签名成功（证书 `CN=BiliTerminal`），APK `versionCode=20261120`/`versionName=1.3.9`/`armeabi-v7a`；教程插图 **6/6**；Release 自动创建并上传 `Re-BiliTerminal-v1.3.9-ci-dryrun-release.apk`(7,685,189B) + `update.json`(717B)，`update.json` 的 versionCode/sha256/size/fileName/htmlUrl 与 APK 一致。验证后已删除测试 Release、tag（API 404、本地 tag 已删），**未递增 versionCode、未发正式版本**；该 Actions run 保留作审计 |
| P0 发版门禁云测（临时 tag，已清理） | **PASS** | 临时 tag `v1.3.10-dryrun` @ `ed22718` 触发 [run 44856939788](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/44856939788)：`release` 前置校验日志 `最新 Release v1.3.9 的 versionCode=20261120` → `[OK] versionCode 递增 20261120 -> 20261121`、tag 严格一致；全部 4 个 job success。构建后 `apksigner` 校验真实证书 `CN=BiliTerminal`，`APK versionCode=20261121` 与 build.gradle 一致，教程插图 6/6；Release + `update.json` 字段与 APK sha256/size 一致（`versionCode=20261121`）。验证后删除测试 Release、tag、临时分支；`check-release.sh` 的错 tag/未递增/缺签名 3 类失败路径已在本机用例覆盖 |
| 真实版本 Release（首次正式发版，已被同 tag 补发撤销） | **PASS** | tag `v1.4.0` @ `9c03c98` 触发 [run 44900294301](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/44900294301)：`规范与环境检查`/`编译自检（Debug）`/`JVM 单元测试`/`发布（tag）` 全 success。产物 `Re-BiliTerminal-v1.4.0-release.apk`（7,703,009B），`versionCode=20261121`/`versionName=1.4.0`/`armeabi-v7a`，`apksigner` 证书 `CN=BiliTerminal`；`update.json` 的 versionCode/sha256/size/fileName 与 APK 一致（sha256 `62ff7f3d…`）。`官网部署（tag）` 首跑因未配置 `NETLIFY_AUTH_TOKEN`/`NETLIFY_SITE_ID` failure；2026-11-21 补齐两条 secret、Netlify `stop_builds=true` 后重跑 success（Netlify deploy `6b0187548fa5916de17103d5`，11:58Z；线上 `/api/update.json` 已返回 1.4.0）。当天下午因反馈修复需同版本补发，该 Release 与 tag 已显式撤销 |
| 真实版本 Release（v1.4.0 同 tag 补发） | **PASS** | 撤销原 Release/tag 后，`v1.4.0` 指向修复提交 `2213384`，[run 44911394384](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/44911394384)：`规范与环境检查`/`编译自检（Debug）`/`JVM 单元测试`/`发布（tag）`/`官网部署（tag）` 全 success。新产物 `Re-BiliTerminal-v1.4.0-release.apk`（7,704,756B），`versionCode=20261121`/`versionName=1.4.0`/`armeabi-v7a`，证书 `CN=BiliTerminal`；sha256 `e7cac240…`，`update.json` 字段与 APK 一致，Release 说明已改为应用内 1.4.0 更新日志并保留 `ReBiliTerminal-update` 元数据注释。补发前本地干净 worktree：24 套件 / 231 用例通过，新增 `MenuBadgeRefreshTest` / `PlayerLayoutRegressionTest` |
| 真实版本 Release（v1.4.1） | **PASS** | tag `v1.4.1` @ `8e86eef` 触发 [run 44934122748](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/44934122748)：`规范与环境检查`/`编译自检（Debug）`/`JVM 单元测试`/`发布（tag）`/`官网部署（tag）` 全 success（`生成 UI 设备矩阵`/`UI 冒烟` 按事件 skipped，符合预期）。同提交 `main` push [run 44934104467](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/44934104467) success。产物 `Re-BiliTerminal-v1.4.1-release.apk`（7,716,889B），`versionCode=20261122`/`versionName=1.4.1`/`armeabi-v7a`，`apksigner` 证书 `CN=BiliTerminal` / SHA-256 `8557d314…ae9e75`；下载后实测 sha256 `411eaff4bcbdc6cd022298e40272cb2515152067b2b755ffd07683fffa009f4d`，与 `update.json` 的 versionCode/size/sha256 完全一致。本版合并了 main 的 v1.4.0 补发（`2213384`），播放器取线上形态，删除已被取代的 `PlayerSymmetricLayoutTest`，本地 232 用例 0 失败 |
| 真实版本 Release（v1.4.2） | **PASS** | tag `v1.4.2` @ `baf82cc` 触发 [run 44991883629](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/44991883629)，整体结论 success。产物 `Re-BiliTerminal-v1.4.2-release.apk`（7,721,162B），`versionCode=20261123`/`versionName=1.4.2`；`update.json` 的 versionCode/size/sha256（`1d8d58d5…`）与 Release 产物一致。同提交 `main` push [run 44991993693](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/44991993693) 在发版时仍在跑。本地 `assembleRelease` + 覆盖安装（同签名 `8557d314…`）启动无崩溃，`testDebugUnitTest` 232 用例 0 失败 |
| 真实版本 Release（v1.4.3） | **PASS（发布链）/ BLOCKED（官网）** | tag `v1.4.3` @ `b15db47` 触发 [run 46190304257](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/46190304257)：`规范与环境检查`/`编译自检（Debug）`/`JVM 单元测试`/`发布（tag）` 全 success，`官网部署（tag）` **failure**（整体 `conclusion=failure` 仅由该 job 导致）。产物 `Re-BiliTerminal-v1.4.3-release.apk`（7,973,701B），`versionCode=20261129`/`versionName=1.4.3`/`armeabi-v7a`，`apksigner` 证书 `CN=BiliTerminal` / SHA-256 `8557d314…ae9e75`（与 v1.4.2 一致）；下载实测 sha256 `52701400…69781f`、size 7,973,701 与 `update.json` 完全一致，`notes` 为 1.4.3 用户说明（612 字符）。同提交 `main` push [run 46190290312](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/46190290312) success（含 UI 冒烟标准手机/方屏手表）。本地 325 用例 0 失败、`assembleRelease` 验签、覆盖安装数据保留。官网失败原因：Netlify API 403 `Account credit usage exceeded - new deploys are blocked until credits are added`（额度用尽）；官网 `/api/update.json` 暂不可用，客户端回退 GitHub `releases/latest/download/update.json`（实测 `20261129 / 1.4.3`） |

| 真实版本 Release（v1.4.4） | **PASS（发布链）/ BLOCKED（官网）** | tag `v1.4.4` @ `359a234` 触发 [run 46236931425](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/46236931425)：`规范与环境检查`/`编译自检（Debug）`/`JVM 单元测试`/`发布（tag）` 全 success，`官网部署（tag）` **failure**（整体 `conclusion=failure` 仅由该 job 导致）。产物 `Re-BiliTerminal-v1.4.4-release.apk`（7,977,558B），`versionCode=20261130`/`versionName=1.4.4`/`armeabi-v7a`，`apksigner` 证书 `CN=BiliTerminal` / SHA-256 `8557d314…ae9e75`（与 1.4.3 一致）；下载实测 sha256 `55a148eb…baa5a8`、size 与 `update.json` 完全一致（versionCode/versionName/fileName/size/notes 均对得上，notes 为用户说明 486 字符），教程插图 6/6。首发 Release 说明由 `--generate-notes` 生成为 Full Changelog；发版后已 PATCH 为用户说明（保留 `ReBiliTerminal-update` 元数据）并对 tag 触发 [workflow_dispatch run 46238210340](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/46238210340)：`发布（tag）` success、`update.json` 重新生成（1,545B，notes 为用户说明）。同提交 `main` push [run 46236917665](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/46236917665) success（含 UI 冒烟标准手机/方屏手表）。本地 329 用例 0 失败、`assembleRelease` 验签且 `versionCode=20261130`。官网失败原因同 1.4.3：Netlify 额度 403 |

| 真实版本 Release（v1.4.4fix） | **PASS（发布链）/ BLOCKED（官网）** | tag `v1.4.4fix` @ `4ffe6b8` 触发 [run 46242926951](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/46242926951)：`规范与环境检查`/`编译自检（Debug）`/`JVM 单元测试`/`发布（tag）` 全 success，`官网部署（tag）` **failure**（整体 `conclusion=failure` 仅由该 job 导致；`生成 UI 设备矩阵`/`UI 冒烟` 对 tag 按事件 skipped）。产物 `Re-BiliTerminal-v1.4.4fix-release.apk`（7,978,136B），`versionCode=20261201`/`versionName=1.4.4fix`/`armeabi-v7a`，`apksigner` 证书 `CN=BiliTerminal` / SHA-256 `8557d314…ae9e75`；下载实测 sha256 `b4a29a6a…`、size 与 `update.json` 完全一致（notes 为用户说明 249 字符，sha256/versionCode/fileName 全部对得上；APK dex 内 `DENSITY_DEVICE_STABLE` field 引用 0 处，线上 1.4.4 为 1 处）。首发 Release 说明为 `--generate-notes` 的 Full Changelog；已 PATCH 为用户说明并对 tag 触发 [workflow_dispatch run 46243672367](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/46243672367)：`发布（tag）` success、`update.json` 重新生成（859B）。同提交 `main` push [run 46242926456](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/46242926456) success（含 UI 冒烟标准手机/方屏手表），本地 335 例中 3 例 Robolectric 环境失败（云端全绿）、`assembleRelease` 验签。官网失败原因同 1.4.3/1.4.4：Netlify 额度 403 |
| 真实版本 Release（v1.4.5） | **PASS（发布链）/ BLOCKED（Netlify）** | tag `v1.4.5` @ `6e825d1f` 触发 [run 47493551652](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/47493551652)：`规范与环境检查`/`编译自检（Debug）`/`JVM 单元测试`（348 例 0 失败）/`发布（tag）` 全 success；`官网部署（Netlify）` failure（额度 403，连续第 4 次），`备用官网（GitHub Pages）` failure（environment 规则不允许 tag，见 §8.1 第 11 条，当日已放行）。产物 `Re-BiliTerminal-v1.4.5-release.apk`（8,083,936B），`versionCode=20261205`/`versionName=1.4.5`/`armeabi-v7a`，`apksigner` 证书 `CN=BiliTerminal` / SHA-256 `8557d314…ae9e75`；教程插图 6/6。首发说明为 `--generate-notes` 的 Full Changelog；已 PATCH 为用户说明并对 tag 触发 [workflow_dispatch run 47494339480](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/47494339480)：`发布（tag）` success、`update.json` 重新生成（1,939B，notes 684 字符，sha256 `4a5e5c99…` 与重上传 APK 一致），`备用官网（GitHub Pages）` **success**（站点 4 个端点 200、manifest `releaseTag=v1.4.5`）。同提交 `main` push [run 47493547422](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/47493547422) success（含 UI 冒烟标准手机/方屏手表）。本地 348 例 0 失败、`assembleRelease` 验签、PJZ110 覆盖安装 `firstInstallTime` 未变 |
| 真实版本 Release（v1.4.6） | **PASS（发布链，事后撤销）/ BLOCKED（Netlify）** | tag `v1.4.6` @ `a64b6bc3` 触发 [run 47503318499](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/47503318499)：`规范与环境检查`/`编译自检（Debug）`/`JVM 单元测试`（350 例 0 失败）/`发布（tag）` 全 success；`官网部署（Netlify）` failure（额度 403，连续第 5 次），`备用官网（GitHub Pages）` **success**（manifest `releaseTag=v1.4.6`，`/api/update.json` = 20261206 / 1.4.6）。产物 `Re-BiliTerminal-v1.4.6-release.apk`（8,083,977B），`versionCode=20261206`/`versionName=1.4.6`/`armeabi-v7a`，`apksigner` 证书 `CN=BiliTerminal` / SHA-256 `8557d314…ae9e75`（与 1.4.5 一致）；教程插图 6/6。首发说明为 `--generate-notes` 的 Full Changelog；已 PATCH 为用户说明并对 tag 重跑 [workflow_dispatch run 47503911918](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/47503911918)：`发布（tag）`/`备用官网（GitHub Pages）` success，`update.json` 重新生成（768B，notes 197 字符，sha256 `d2eed7aa…` 与重上传 APK 一致）。同提交 `main` push [run 47503315954](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/47503315954) success（含 UI 冒烟标准手机/方屏手表）。本地 350 例 0 失败（新增 `CardRippleGuardTest` 2 例，修复前 FAIL / 修复后 PASS）、`assembleRelease` 验签、Android 9 手表真机复测 PASS。2026-12-05 该 Release 与 tag `v1.4.6` 已按仓库所有者要求**撤销**（`releases/tags/v1.4.6` 与 `git/ref/tags/v1.4.6` 均 404，GitHub latest 回到 v1.4.5）；main 保留 1.4.6 / 20261206 提交，待同版本重发。 |
| 真实版本 Release（v1.4.7） | **PASS（发布链）/ BLOCKED（Netlify）** | tag `v1.4.7` @ `dbdae7eb` 触发 [run 47611378919](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/47611378919)：`规范与环境检查`/`编译自检（Debug）`/`JVM 单元测试`（422 例 0 失败）/`发布（tag）` 全 success；`官网部署（Netlify）` failure（额度 403，连续第 6 次），`备用官网（GitHub Pages）` **success**。产物 `Re-BiliTerminal-v1.4.7-release.apk`（8,133,200B），`versionCode=20261207`/`versionName=1.4.7`/`armeabi-v7a`，`apksigner` 证书 `CN=BiliTerminal` / SHA-256 `8557d314…ae9e75`（与 1.4.6 一致，可覆盖安装）。首发说明为 `--generate-notes` 的 Full Changelog（内容落在 PR #9，与本次改动无关）；已 PATCH 为用户说明并对 tag 重跑 [workflow_dispatch run 47612017155](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/47612017155)：`发布（tag）`/`备用官网（GitHub Pages）`/`测试包（手动）` success，`update.json` 重新生成（notes 为用户说明，sha256 `91f0dcf2…bb3259` 与重上传 APK 一致）。同提交 `main` push [run 47611351647](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/47611351647) success。本地 422 例 0 失败、`assembleDebug` + `aapt2 badging` 核对 `20261207 / 1.4.7`；真机与圆表视觉/下载回归 NOT RUN。 |
| 真实版本 Release（v1.4.8） | **PASS（发布链）/ BLOCKED（Netlify）** | tag `v1.4.8` @ `3101e3ca` 触发 [run 47614152323](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/47614152323)：`规范与环境检查`/`编译自检（Debug）`/`JVM 单元测试`（422 例 0 失败）/`发布（tag）` 全 success；`官网部署（Netlify）` failure（额度 403，连续第 7 次），`备用官网（GitHub Pages）` **success**。产物 `Re-BiliTerminal-v1.4.8-release.apk`（8,133,354B），`versionCode=20261208`/`versionName=1.4.8`/`armeabi-v7a`，`apksigner` 证书 `CN=BiliTerminal` / SHA-256 `8557d314…ae9e75`（与 1.4.7 一致）。首发说明只有 `--generate-notes` 的对比链接（1.4.8 无可收录的 PR）；已 PATCH 为用户说明并对 tag 重跑 [workflow_dispatch run 47614666445](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/47614666445)：`发布（tag）`/`备用官网（GitHub Pages）`/`测试包（手动）` success，`update.json` 重新生成（919B，notes 为用户说明，sha256 `e02fc2fa…ab349` 与重上传 APK 一致）。同提交 `main` push [run 47614150191](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/47614150191) success。本地 422 例 0 失败、`assembleDebug` + `aapt2 badging` 核对 `20261208 / 1.4.8`；真机 NOT RUN。 |
| 真实版本 Release（v1.4.9） | **PASS（发布链）/ BLOCKED（Netlify）** | tag `v1.4.9` @ `ecc9de70` 触发 [run 47620726531](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/47620726531)：`规范与环境检查`/`编译自检（Debug）`/`JVM 单元测试`（422 例 0 失败）/`发布（tag）` 全 success；`官网部署（Netlify）` failure（额度 403，连续第 8 次），`备用官网（GitHub Pages）` **success**（首发一次 `Deployment failed, try again later.`，整跑重试后 success）。首发 release job 因 Maven Central `429 Too Many Requests`（`error_prone_annotations` / `listenablefuture`）失败于 `:app:mergeReleaseNativeLibs`，`rerun-failed-jobs` 后 success——属依赖源限流，非代码问题。产物 `Re-BiliTerminal-v1.4.9-release.apk`（8,133,665B），`versionCode=20261209`/`versionName=1.4.9`/`armeabi-v7a`，`apksigner` 证书 `CN=BiliTerminal` / SHA-256 `8557d314…ae9e75`（与 1.4.8 相同，可覆盖安装）；下载实测 sha256 `6ed6cefe…a6ff`，size/versionCode/notes 与 `update.json` 一致。首发说明为 `--generate-notes` 对比链接；已 PATCH 为用户说明并整跑重试：`update.json` 986B（notes 为用户说明）。同提交 `main` push [run 47620726575](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/47620726575) success（含 UI 冒烟标准手机/方屏手表）。本地 422 例 0 失败、`assembleDebug` + `aapt2 badging` 核对 `20261209 / 1.4.9`；华为 Watch 4 真机复测 PASS。 |

### 8.1 已知遗留/风险（本次未修）

1. **归一化死分支**：`PlayerProgressRules.normalizeProgress` 的“按秒自校准”分支在正数输入下数学上不可达（`raw > duration` 与 `raw*1000 <= duration` 互斥）。本次保持生产行为不变，测试锁定现状；若要修，必须单独评审并补真实服务端样例。
2. **`adoptLastPlayTime` 无上限**：超大异常值直接 `(int)` 截断（可能变负）。现有调用方对进度做了 `> 5` 判断才使用，风险有限；未在本轮改行为。
3. **AudioQueue 不过滤 `invalid`**：过滤责任在 `FavoriteVideoListActivity` 调用方；测试已锁定该契约并注释。是否下沉到队列需单独评审。
4. **未接入 lint / 覆盖率 / 模拟器**：见 §7 与 `testing.md` §6。
5. **CI checkout 行尾差异（已修并验证）**：Ubuntu runner 上 `eol=crlf` 文件会显示为 modified；`check-repo.sh` 已过滤「仅 CR/LF 差异」。第二次 CI 日志：`[ OK ] 工作区干净` + `[INFO] 已忽略 6 个仅行尾差异（CI checkout 的 eol=crlf 归一化）`；若再出现 dirty，说明是真实内容改动。
6. **PR 触发尚未单独实测**：本次是 main push 触发；PR 的同套 job 与 `paths-ignore` 由同一 workflow 定义，等首次 PR 再确认。
7. **`check-repo` 的 versionCode WARN 仍在**：本地检查仍会提示「HEAD 比 tag 多提交但 versionCode 未递增」；发版 job 现在会硬拦，但本地/PR 阶段仍只是告警。
8. **官网部署 secrets（已解决）**：v1.4.0 首跑因 `NETLIFY_AUTH_TOKEN` / `NETLIFY_SITE_ID` 缺失 failure；2026-11-21 已写入两条 secret、Netlify `stop_builds=true`，重跑 `官网部署（tag）` success（deploy `6b0187548fa5916de17103d5`）。普通 push 的自动构建仍被 `netlify.toml` 的 `ignore` 跳过（Netlify 记为 `Canceled build due to no content change`）。
9. **Netlify 额度阻断官网部署（2026-11-29，未解决）**：v1.4.3 的 `官网部署（tag）` 在 `netlify deploy` 收到 HTTP 403 `Account credit usage exceeded - new deploys are blocked until credits are added`。secrets 存在且能认证，属于 Netlify 账号额度问题，代码/CI 无法绕过；需充值或关闭自动额度后重跑该 job。期间客户端更新检查按设计回退 GitHub Releases 的 `update.json`，不影响应用内更新；Netlify 官网页面与 `/api/update.json` 仍停留在 v1.4.2（备用 Pages 站已更新到 v1.4.9）。1.4.4、1.4.4fix、1.4.5、1.4.6、1.4.7、1.4.8、1.4.9 七次发版的 `官网部署（tag）` 同样是同一 403，已连续八次；客户端侧回退通道实测正常（`20261130 / 1.4.4`、`20261201 / 1.4.4fix`、`20261205 / 1.4.5`、`20261206 / 1.4.6`、`20261207 / 1.4.7`、`20261208 / 1.4.8`、`20261209 / 1.4.9`）。
10. **本机 DNS 投毒导致 GitHub API/推送偶发 `SSL_ERROR_SYSCALL`（2026-11-29）**：v1.4.4 发版时 `api.github.com` 被解析到 `198.18.0.56`（保留网段），curl/git/python 全部 TLS 重置，CI 状态与 Release 操作一度无法确认。可用 `curl --resolve api.github.com:443:20.205.243.168`、`curl --resolve github.com:443:140.82.112.3` 绕过（SNI 不变），CI 本身在 GitHub 侧不受影响；推送在 DNS 正常窗口内完成即可，必要时重试 `git push`。
11. **备用官网被 environment 保护规则拒绝（2026-12-05，已解决）**：v1.4.5 是 `pages-deploy` 上线后第一次跑 tag，`备用官网（GitHub Pages）` 在排队阶段即 failure（job 无 step、日志 `BlobNotFound`），annotations 为 `Tag "v1.4.5" is not allowed to deploy to github-pages due to environment protection rules.`。原因：`github-pages` 环境的 deployment branch policy 只有 `main`（branch）。2026-12-05 已通过 API 增加 tag policy `v*`（policy id `69604041`，`main` 规则保留），并对 tag 重跑 `workflow_dispatch`（[run 47494339480](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/47494339480)）：`备用官网（GitHub Pages）` **success**，Pages 站点 `/`、`/faq.html`、`/api/update.json`、`/deploy-manifest.json` 全部 200，manifest `releaseTag=v1.4.5`。

### 8.2 真实 CI 失败与修复记录（过程，非最终状态）

1. **run 44839675340（`bb675c9`）`JVM 单元测试` FAIL**：
   - 现象：12 个 Robolectric 测试类全部 `Failed to fetch maven artifact org.robolectric:android-all-instrumented:13-robolectric-9030017-i7`（`FileNotFoundException`）。
   - 原因：Robolectric 用自己的 `MavenArtifactFetcher` 在测试运行期下载 android-all，不经过 Gradle 仓库/缓存、无重试；同一提交上一次 run 成功，属于外部网络偶发。
   - 修法：`app/build.gradle` 增加 `robolectricJars` 配置，由 Gradle 解析 `android-all-instrumented`（复用 Gradle 缓存），`prepareRobolectricJars` 复制到 build 目录，`robolectric.dependency.dir` 指向它；测试运行期不再联网。
2. **`AppSignTest` 偶发 `sign` 只有 31 位（本地复现）**：
   - 根因（真实生产缺陷）：`ToolsUtil.md5` 用 `for (i = 0; i < 32 - md5code.length(); i++)` 边插入边改长度，最多只补 1 个 0；MD5 首字节 <0x10 时会少 1~2 位，导致 B 站 `sign`/`w_rid` 随机失效。
   - 修法：改为 `while (hex.length() < 32) hex = "0" + hex;`，新增「首字节 0 的 MD5 已知向量」与「300 次批量签名定长 32 位」回归用例。
   - 验证：本地 `clean :app:testDebugUnitTest :app:assembleDebug` → BUILD SUCCESSFUL，**211 tests / 0 failures / 0 errors / 0 skipped**；最终 CI [run 44842783655](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/44842783655) 三个日常 job 全 success（`unit-test` 含 `prepareRobolectricJars`，无运行期下载失败）。

### 8.3 下一步（按顺序）

1. 首次真实 PR 后确认 PR 触发链路与 `paths-ignore`（本次只验证了 main push）。
2. 视需要补 P2 纯逻辑测试与增量 lint（见 `testing.md` §7）。
3. 满足 `ci.md` §4 的接入条件后再评估 Emulator nightly；真机回归仍按模块清单执行。


### Legacy 失败回执（不是 PASS 或重跑许可）

`Legacy resource and Vinland compatibility` 的设备 job 在已检出的候选上失败时，尽可能随原始产物保存 `legacy-evidence/triage.json`。它只记录经过校验的 SHA、run/attempt、API、固定阶段及分类，不收集远端响应、私密路径或额外系统日志。交接、下载、SDK/AVD、隔离和安装阶段未开始设备断言，记 **NOT_RUN**。设备断言开始后的错误（含截图、超时和清理）一律 **UNVERIFIED**，不可仅凭阶段名判为产品/夹具问题：需结合原始断言、截图和同一候选复核。取消、checkout/runner 强制结束或上传故障可能没有回执；缺失不是通过。不依靠异常文本猜测外部服务错误。
首次 ADB root 遇到已知启动期 transport closed 时，现有一次性重试保留脱敏的首错标记；其他错误不重试。无产品断言、安装、UI 测试或工作流因此自动重跑。任何诊断均不影响失败退出码。


### 共享模拟器预检（独立稳定性升级，宿主阶段）

`scripts/ci-isolate-emulator.sh` 使用 `scripts/ci_emulator/preflight.py` 统一 Standard、Legacy、Indexed DASH、Short、Animeko 五条主设备通道的**装包前**身份与传输检查。只允许 GitHub-hosted 的 disposable AVD；固定 serial、核对真实 get-state / QEMU / 启动状态 / SDK / 清洁包清单，root 仅延续原有离线 fence 权限，重连后重新确认 serial/QEMU/API/UID。API19 的 shell-v1 本地退出码不足以证明命令成功，固定远端退出见证和唯一字段均须满足；正规 CRLF/CRCRLF 可兼容，内部控制字符、重复/缺失见证或错误 SDK 均失败。旧机型和不同圆/方 screen 的真实像素、设备几何、触摸、截图仍由原对应验收断言承担，预检不证明屏幕形状、存储挂载、真实文件选择器/输入法、产品可用或真机。不统一授予存储/用户权限，不改 contacts/SELinux/TLS 或清除数据。各 lane 只在实际用到特定存储路由时按自己的 fixture 回执验证；旧系统外部存储等待不应全局加到无需 SD 卡的测试。

每次 probe 最长 10s；保留既有 root 15s、wait-for-device 30s 和 firewall 验收，不放宽 fence。仅两种**命令绑定的确切**瞬时传输故障（get-state 的 device offline、root 的 unable to connect/closed）可共享一次重试预算，记录原始确切短错误与两次 rc。未知 transport、权限失败或证据错误均不重试。回执为 `emulator-preflight-<serial>-attemptN.json`（Short 同名带 short-result 前缀），含 SHA/run/attempt、API、固定分类、原始安全故障信号；只能记 **READY_FOR_FENCE** 或 **FAILURE**，设备检查 **NOT_RUN**、不证明 egress fence 或合并。Standard 状态保留历史 `INFRA_FAILED`（证据不完整），新增 `failure_classification/device_execution`：只有同 SHA/API 且完整 preflight failure 回执才列明确装包前原因；真实断言失败保持红；未知/缺失/不合法记录一律 UNVERIFIED。

Indexed API19 原有 acore fresh guest 重跑机制只允许 clean pre-APK boot：精确 OS crash、真实命名/serial/geometry、清洁包清单、同轮预检回执且未消费传输 retry、未开始 APK 安装，缺一不可。第一轮 OS 原始证据仍独立归档；后一轮保持完整原 UI/播放验收；若安装后、实际行为/截图/证据阶段出错，即使也出现 acore marker，不重试整轮。第一次 retry guest 若再遇 transient ADB，预算已经用完。其他各 lane 不自动重跑其设备或产品断言。

正常额外消耗仅为少量只读 adb probes；受影响共用脚本改动需要扩大既有相关矩阵，不改变普通业务 PR 路由。旧版手表真实 boot/截图、实际 GitHub CPU/耗时及成本需本分支 Actions 验证，本地模拟 ADB 只能验证编排和失败边界。


全部 GitHub-hosted 入口必须有明确的预期 SDK：普通矩阵及历史手表/刷新/推荐/网页测试由其已有 API 参数提供；Cache Pilot 还保留 x86 约束（通用 baseline/candidate 调用须自行传 `CI_EXPECTED_API`，不能从实际 guest 反推期望值）。未提供或冲突均 fail closed。每条实际设备 lane 把 preflight 回执写入现有上传目录；历史 Qookie 仅另上传短期脱敏 JSON。不同 fixture 若共用 runner/serial，分别使用各自输出目录；Indexed 通过 attempt1/2 分开，Cache baseline/candidate 默认各自的目录。预检只做身份、传输、已有 root/fence 前置动作，不触碰 contacts、权限、实际测试内容。

标准报告和 Cache 的 NOT_RUN 诊断须匹配真实 `GITHUB_SHA`、`GITHUB_RUN_ID`、`GITHUB_RUN_ATTEMPT`、期望 API、指定 serial、唯一 filename、preflight attempt1 及固定 phase/category；Cache 还核对 x86，且无设备 verdict 或协议事件。旧 run 即使 SHA 相同、错误端口、重复或错名文件、错误阶段及缺失证据均不分类为已确认的装包前失败。Cache 仍只上传已有 `evidence.json` 的固定字段，不上传原始 preflight 或协议 trace。任何设备/断言红不因分类变通过。


装包前重启的最终许可只接受 hosted 环境中非空、非零 SHA 以及正数 run/attempt、四份完整且唯一的 boot-only 普通文件和成功完成的原 preflight 回执（完整 schema、phase=complete/rc=0）。任何额外阶段产物、重复 JSON 键、软链接或不存在的身份均拒绝，不凭缺失值相等确认重试。Standard 的 NOT_RUN 还要求无 cold-start 失败标志、目录里无实际执行的任何冲突证据；空/坏 XML、原始 instrumentation/stages、device info、截图目录等存在时如实为 UNVERIFIED，保留原 FAIL。
