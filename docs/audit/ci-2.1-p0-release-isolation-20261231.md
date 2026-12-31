# CI 2.1 P0：发布/签名/部署安全隔离（2026-12-31）

基线：`970cfea11202c7262b4a63624ab09cc4a5665085`。本轮只做源代码级止血；**不代表**真实 GitHub 权限或密钥边界已执法，后者仍需维护者批准的受保护 Environment、Ruleset 与 secrets 迁移。

## 1. 根因

原 `ci.yml` 把普通 PR/main/手动回归 CI、`workflow_dispatch` 签名测试包（`test-apk`）、正式 Release 与官网部署混在同一 workflow：

- `test-apk` 只判断 `github.event_name == 'workflow_dispatch'`，任意 ref 被有写权限者选中即可注入正式签名 4 键与业务凭据，并把签名 Release APK 上传为 artifact（历史运行 50590395443、50530879735 实际使用过该路径；未见凭据泄露证据）。
- `release` 由任意 `v*` tag 的 push（含强制更新；手动 tag dispatch 也进入）触发，同 tag 存在 Release 时静默跳过 versionCode 递增；发布前置只要求同轮 build/checks/JVM，没有要求同 SHA 的完整四设备候选回归。
- 官网部署与签名 Release 共用 `ci.yml`，普通 CI 文件同时包含签名 secrets 引用；checkout 默认持久化 token；Netlify CLI 安装在注入 `NETLIFY_AUTH_TOKEN` 的同一 step；Release artifact 保留 7 天。

## 2. 最小源代码治理

| 文件 | 变更 |
|---|---|
| `.github/workflows/ci.yml` | 仅保留无凭据 CI（checks/build/unit-test/ui-prepare/ui-smoke/cache-pilot）；移除 `test-apk`、`release`、`deploy-site`、`pages-deploy`、tag push 触发与 `deploy_*` 输入；不引用任何 secrets/`github.token`；所有 checkout `persist-credentials: false`；checks 额外运行 `scripts/release` 离线测试。 |
| `.github/workflows/release.yml` | 仅 `push tags v*` 或经显式授权的 `workflow_call(mode=reissue)`。`preflight` 只读调用 `scripts/release/release_gate.py`：可信仓库、创建型 tag push（`created=true/forced=false/deleted=false`）、tag 格式与 ref→commit 解析、main 祖先、无既有 Release（新发）、同 SHA 完整候选回归（checks/Debug/JVM/四个 UI profile）。`checks`/`unit-test` 与 `release` 均 checkout 已核验 `tag_sha`；仅 `release` job 申请 `contents: write` 并引用签名/业务 secrets；预解析 Gradle 依赖先于 secrets 写入；artifact 仅 Release APK 且保留 1 天；`always()` 清理 `local.properties`、keystore 与 `/tmp` 临时文件。 |
| `.github/workflows/deploy-site.yml` | 独立部署 workflow（无签名/业务 secrets）。`workflow_run` 只绑定成功的 `Release` 工作流（`push` + tag），并再次用 `gh release view` 核验目标是非 draft 的已发布 Release；手动部署只允许 `main` 且显式勾选 `deploy_netlify`/`deploy_pages`，可选 `target_tag`。保留 `scripts/site/should-deploy.sh` 的每 4 release 节奏与 Pages 每次 release；`npm install netlify-cli` 在注入部署 secrets 之前；只使用 `NETLIFY_*` 部署 secrets 与只读 `github.token`。 |
| `.github/workflows/release-authorized.yml` | 同 tag 补发/回滚的独立显式入口：仅 `main` 上 `workflow_dispatch`，必须填 `action`、`tag`、`confirm_tag`（完全一致）与 `reason`；`authorize` 只读调用 `release_gate.py admin` 核验既有保留 Release、main 可达性与同 SHA 候选回归；`reissue` 经 `workflow_call` 进入 `release.yml`，`rollback` 仅执行 `gh release edit --tag --latest`。 |
| `scripts/release/release_gate.py` 与 `test_release_gate.py` | 纯标准库只读 GitHub API 门禁；对错误仓库、PR/分支、手动 tag、强制更新、删除、非法 tag、tag 与 SHA 不一致、既有 Release、非 main 祖先、缺失/跳过/失败/取消/重复 Job、API 403/429/5xx/超时全部 fail-closed。18 个离线用例覆盖。 |
| `scripts/release/validate_workflows.py` 与 `test_workflow_security.py` | 离线工作流权限/secrets/触发面真值矩阵与反例（ci.yml 加 tag/secrets/test-apk/write/token/continue-on-error、release 加 workflow_dispatch/错误 checkout ref/错误 secret 作用域/顺序/retention/缺校验、deploy 加签名 secret/错误条件、authorized 缺确认/直接 secret 等）。 |
| `scripts/validate-ci.sh` | 对新发布/部署控制 workflow 免除 Android Gradle 检查，其余权限/并发/超时/action 检查保留。 |
| `scripts/ui/test_cache_pilot.py` | 缓存试点上传断言改为在移除 `test-apk` 后仍能正确截取 `cache-pilot` 段。 |
| `docs/development/ci.md`、`docs/development/agent-handoff.md` | 同步新四 workflow 架构、触发面、权限边界与私密 QA 流程说明。 |

## 3. 私密签名 QA 能力核实与保留

未修改任何旧的 `qa/*` / `test/*` 分支工作流。已核对 `origin/qa/private-dash-diag-eabd1a7d-20261231:.github/workflows/qa-private-dash-diag-20261231.yml`：固定 branch/commit/tree/parent，业务凭据仅用于无签名 Release 构建，签名后与官方 v1.6.1 证书 SHA-256 比对，再用收件人证书 CMS 加密，只上传 `.cms` artifact（1 天），不产出公开 APK。`ci.yml` 移除了通用签名测试包入口，但该独立加密覆盖安装 QA 交付方式保持不变。

## 4. 下一阶段真实权限执法清单（等待维护者明确授权，本轮不执行）

1. 启用 `main` 分支保护/Ruleset：要求至少 `规范与环境检查`、`编译自检（Debug）`、`JVM 单元测试`、必要的 UI/专项检查与独立复核；禁止 force push/删除；限制直接推送。
2. 为 `release`、`release-authorized` 与私密 QA 建立受保护 Environment（required reviewers、只允许受保护 tag/main、部署分支策略），把签名/业务 secrets 迁移到 Environment secrets（或仅 Environment 可读的仓库 secrets），并禁止普通分支/workflow 引用。
3. 在仓库 Settings 启用 Actions SHA pinning（`sha_pinning_required=true`），把 97 处浮动 major tag 逐个固定到已验证 commit SHA；收紧 `allowed_actions`。
4. 迁移 `NETLIFY_AUTH_TOKEN`/`NETLIFY_SITE_ID` 至仅供 `Deploy site` 的受保护环境；确认 Pages environment 仍仅允许 `main` 与 `v*` tag。
5. 对 `Release authorization` 增加 Environment required reviewers；在真实授权演练前禁止实际发布、签名 QA 或部署；所有门禁与交接保留原红/限制说明。
