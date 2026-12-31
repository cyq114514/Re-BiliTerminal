# CI 2.1 P0 止血返修与独立发布控制器设计（2026-12-31）

基线：`27417abe3b878675666ee38f01a672382b5148e0`（含 #353）。PR #355 保留原分支历史；本返修不新增任何发布/补发/回滚特权入口，不修改仓库权限、Environment、Ruleset、secrets 或真实发布/部署。

## 1. 对第一版 #355 的处理

第一版 #355 新增的 `release.yml`、`deploy-site.yml`、`release-authorized.yml` 与 `scripts/release/*` 被审核确认存在权限不匹配、祖先判断反向、reissue 绕过 admin gate、回滚即改线上 Latest、候选回归证据不足、签名 APK 原始上传、发布非原子、部署可信源不足、静态契约变异漏拦等问题。本返修**整体撤回**这些新增文件与新增门禁，不将其作为已授权功能保留；原历史保留在原提交中供审计。

## 2. 最小源代码止血（本次 PR 最终差异）

| 文件 | 变更 |
|---|---|
| `.github/workflows/ci.yml` | 删除 `test-apk` Job（不再存在通用 `workflow_dispatch` 签名测试包路径，也不上传原始签名测试 APK）；`release` 仅在可信仓库 `push`、`ref_type=tag`、`refs/tags/v*`、`created=true`、`forced=false`、`deleted=false` 同时满足时可能执行；前置与最终写入均通过 `scripts/release-lookup.py` 严格区分可信 404 与 403/429/5xx/超时/畸形响应，发现同 tag 已有 Release 直接失败；最终写入前重新核验精确 tag/SHA（`git rev-parse HEAD` + `tag-commit`）、拒绝 unsigned APK、使用 `gh release create --verify-tag`，移除全部覆盖/上传 `--clobber` 分支，仅无覆盖上传 `update.json`；删除 `release` 的原始签名 APK artifact 上传且关闭该 job 的 Gradle 缓存保存；`deploy-site`/`pages-deploy` 自动路径绑定可信仓库创建型 tag push + 成功的 `release`，手动路径仅允许可信 `main` 且显式输入 `deploy_netlify`/`deploy_pages`；全部 checkout `persist-credentials: false`；`release` 增加 `always()` 临时凭据清理；其余既有测试矩阵、断言与发布/部署合法路径保持不变。 |
| `scripts/release-lookup.py` | 只读 GitHub Release/tag 查询小工具：仅输出 `absent`/`exists`/40 位 SHA；显式 `urllib` opener + 拒绝 300/301/302/303/305/306/307/308 的 handler（先拒绝、不跟随重定向）；携带 Authorization 前核实精确 `https://api.github.com`、canonical repository、规范路径且无 query/fragment，响应 URL 必须与原请求完全一致；tag ref 和 annotated tag 查询只接受 HTTP 200；仅 Release 查询可用 404 判定不存在，在 urllib 包装 HTTP 错误前核对响应 URL，404 仅接受无重复键、无 NaN/Infinity 的合法 JSON `{"message":"Not Found"}`；tag ref 必须精确 `refs/tags/<tag>`、object SHA 必须为字符串且 40 位小写十六进制，annotated tag 仅允许单层且外层 `tag`/`sha`/内层 commit 严格匹配，拒绝循环/嵌套 tag；403/429/5xx、超时、传输异常、畸形响应均 fail-closed，不打印响应体、headers 或 token。 |
| `scripts/ui/test_cache_pilot.py` | 移除 `test-apk` 后，缓存试点上传断言的分段边界改用 `release:`，不改变测试语义。 |
| `scripts/ui/test_ci_stopgap_contract.py` | 语义离线契约：解析并求值真实 YAML `if` 表达式，枚举 13 个位维度的 **8192 个 bit-vector**（对应 **2048 个独特上下文类**；不对应 8192 个独立真实事件，也不是完整 GitHub Actions 表达式语义证明），按 YAML 计算 workflow/job 有效权限与继承，检查真实可执行命令行（含前置赋值后仍是 echo 的伪执行）；原候选变异字典有 36 类，本轮扩至 **40 类运行时语义变异反例**（其中 4 类为本轮新增漏报：普通 job 的 `github['token']`、带前置赋值的 echo 冒充 check-release、大小写变形 `Actions/Upload-Artifact@v4`、`actions/cache/save@v4`），覆盖 release/Netlify/Pages 条件追加 `\|\| true`、移除 tag prefix、缺少 Pages needs、deploy 输入默认 true、额外 `contents:write`/write-all、`toJSON(secrets)`/bracket secret、保留关键词但换成 echo、cleanup `always() && false`、隐藏原始 artifact/cache、额外 PR/push targets、手动 tag dispatch、forced 更新、release `always()`、跳过已存在 Release、删除 `--verify-tag`、deploy `\|\| true`、手动部署脱离 main、always 绕过成功依赖、checkout 凭据持久化、删除部署 needs、手动输入映射错误等。 |
| `scripts/ui/test_release_lookup.py` | `release-lookup.py` 离线单元测试（12 组）：全部经由真实 CPython urllib `OpenerDirector`/redirect pipeline 与纯内存合成 HTTPS handler（无网络、无真实 token）验证 300/301/302/303/307/308 跨域与同域重定向均不产生第二次请求、Authorization 不转发；响应 URL 不一致、可信/畸形 404、声明长度与响应体不符、JSON status 与 404 冲突、重复键/NaN/Infinity、403/429/5xx、超时/传输异常、错误 tag ref 身份、annotated tag 身份/嵌套/循环、40 位十进制整数 SHA、错误配置均 fail-closed；200 既有 Release payload 身份匹配。 |
| `docs/development/ci.md`、`docs/development/agent-handoff.md` | 同步最小止血后的实际触发/条件/阻塞状态，删除旧 `test-apk` 描述。 |

**明确不宣称：** YAML `if` 只是防误触，不是真实权限隔离；有写权限者仍可通过其他 ref 修改 workflow 读取仓库级 secrets。既有 `release` Job 仍存在以下**未解决阻塞**：在 Gradle 构建阶段持有 keystore/签名 secrets、未强制同 SHA 完整 RC 证据、`gh release create` 与后续 `edit`/`update.json` 上传仍是多步非原子写入（中途失败会留下部分 Release，且无覆盖入口需人工清理）、缺少 signer/applicationId/SDK 完整校验；既有部署 Job 仍从 tag 检出站点脚本（可变 tag 源码执行风险）；这些须在第二阶段独立控制器与真实 GitHub 权限执法中解决，当前不得将其视为已授权生产发布控制。

## 3. 独立签名/发布/部署控制器（设计，仅设计未实现）

### 3.1 信任边界

1. **不可信构建面**：PR/main 普通 CI 只产出无签名 Debug/unsigned Release 候选与测试证据，不接触任何签名/业务/部署 secrets。
2. **可信控制器面**：仅从受保护的 `main`（工作流文件 SHA 固定、仅维护者可改）运行，使用受保护 Environment（required reviewers、仅受保护 ref），通过 `workflow_dispatch` 显式输入一次性审批令牌/批准记录 ID，并核对 GitHub 侧批准的 issue/PR 评论或 Environment approval；不得通过普通 tag push 隐式获得签名权限。
3. **签名/发布/部署三者 secrets 分 Environment 隔离**：签名密钥只存在 release-signing Environment；Netlify token 只存在 site-netlify Environment；Pages 只用 OIDC 且仅 deploy-pages Environment；仓库级 secrets 迁移后不再对普通 workflow 可见。

### 3.2 已批准候选与完整 RC 证据

控制器只接受显式绑定的候选：`repository`、`base_sha`、`head_sha`、`merge_sha`、`tree_sha`、build run `id/attempt`、artifact `id` 与归档/SHA256 digest；要求**同一已批准候选**在最近一次可验证尝试中：
- Standard 四设备（圆屏/方屏/小屏/标准手机：方法契约、后置证据完整、无 unapproved skip/cancel/unknown）；
- Indexed DASH API19/21/28（AU/CORE 全终态，含 KitKat 系统崩溃独立证据与有限恢复规则）；
- Legacy API19/21/28 全部终端回归；
- 播放/DASH/MP4/IJK/缓存/断点续传与截图/时钟/触摸证据通过；
- checks、Debug build、JVM tests 成功；较新失败/取消/未完成 run 必须阻塞，不允许历史绿色覆盖新失败。
证据采集器独立于候选代码，校验 workflow 数值 ID、run/attempt/head SHA/tree、checkout 合成提交与作业最终结论；证据缺失、重复、冲突、截断、错误结果或异常终止均 fail closed。证据不足记 `UNKNOWN/UNVERIFIED`，不得记为 PASS/INFRA。

### 3.3 离线签名与严格产物校验

1. 候选构建由无 secrets 的 trusted-main 控制器触发（或仅重用已验证的 unsigned artifact ID/SHA），下载后先校验 archive digest、文件清单与候选身份。
2. **签名步骤不再执行候选的任意构建代码**：只对已验证的 unsigned APK 运行固定版本 `apksigner`（脚本来自受信任 main 固定 SHA，不执行候选 Gradle 插件/依赖/测试代码）；keystore 仅在签名步骤解密到临时目录（`umask 077`），签名后立即校验并删除。
3. 输出硬校验：官方证书 pin（SHA-256 `8557d314271ee37733ea69000fd7136ec5e4470d1985e02ad454f05678ae9e75`，不在此写入密钥）、applicationId `com.RobinNotBad.BiliClient.re`、versionName/versionCode 与候选源码一致、minSdk 19 / targetSdk 26、ABI `armeabi-v7a`（Debug 测试包规则不变）、IJK 打包校验、资源冒烟；任一不符失败。
4. 产物限制：正式 Release APK 仅作为 GitHub Release 资产公开；Actions artifact 不保留原始签名测试包；签名日志脱敏、无 keystore/password 输出；Gradle 缓存不跨到含秘密的签名 job；post-job/临时文件清理纳入 `always()`；私密 QA 继续走独立 `qa/*` 分支固定源码 + 官方 signer 核验 + CMS 加密 `.cms` 流程，不新增公开 APK 入口。

### 3.4 原子发布与防重放

- 控制器先将 tag 精确解析到已批准的 commit SHA 并校验 tag 尚不存在、无同版本 Release、versionCode 严格递增；所有可变 ref 解析在签名前完成并冻结 `tag_sha`。
- 先创建 draft Release，上传 APK 与 `update.json`（不使用 `--clobber`；上传前确认资产不存在），校验两者摘要/大小/versionCode/sha256 一致后再原子发布 draft（或失败时删除 draft，不留下部分公开状态）；`gh release` 调用带 `--verify-tag`，禁止覆盖既有 Release/资产。
- 一次性审批记录绑定候选 SHA/tree、tag、run ID 与批准者；同一批准 ID 只能产生一次发布，重放/并发请求拒绝。同 tag 补发/回滚只能由其独立审批流程发放新的一次性批准，不允许删除重建 tag 绕过。

### 3.5 独立官网部署

- 部署 workflow 与签名完全分离，使用独立部署 Environment；自动触发只接受已成功完成的 **Release 控制器精确 workflow ID + run ID/attempt + commit SHA + tag 剥离后身份 + GitHub Release/资产 SHA 匹配** 的 Release，不接受仅靠 workflow 名称/前缀/仓库推断。
- 在注入 Netlify token 或 Pages OIDC 之前，**不执行待部署 tag 的可变源码/脚本**：部署脚本来自受信任 main 的固定 SHA，站点内容来自已验证 Release 的不可变资产（解包校验 SHA），网页更新通过资产发布而非候选脚本执行。
- 保留节奏：Netlify 每 4 个 release（线上 `deploy-manifest.json` 记录器 + `should-deploy.sh`），Pages 每次 release；手动刷新仅允许受保护 `main` 的显式输入，用于紧急同步当前 main 文案/站点资产，不执行旧 tag 源码。部署前再次核对当前 latest Release/资产对应关系与 manifest。

### 3.6 真实 GitHub 权限执法（等待维护者明确批准后配置，本轮未做）

1. 受保护 Environment：`release-signing`、`release-control`、`site-netlify`、`github-pages`、private-qa；配置 required reviewers、仅允许受保护分支/tag，禁止普通分支引用环境 secrets；迁移签名/业务/部署 secrets 为 Environment secrets，撤销仓库级宽范围可用性。
2. Ruleset/分支保护：`main` 禁止 force push/删除、限制直接推送、要求必需检查与独立复核；tag `v*` 禁止更新/删除（仅控制器或受保护 main 创建）。
3. Actions 设置：开启 `sha_pinning_required=true`，将现有 97 处浮动 action 固定到已验证 SHA，收紧 `allowed_actions`；启用 Actions 审计与 Environment 审批记录。
4. 受保护部署工作流：限制 `Deploy`/`Release` 入口为维护者审批；验证真实限制后再启用同 tag 补发/回滚控制器，禁止在未审批前创建真实 Release/正式 tag/部署/回滚。

## 4. 验证与未验证项

- 本地离线：`test_ci_stopgap_contract.py`（8192 个 bit-vector / 2048 个独特上下文类 + 40 类运行时语义变异）、`test_release_lookup.py`（12 组真实 urllib 合成传输/身份/异常用例）与 `test_cache_pilot.py` 实际执行；A/B 变异反例与旧 `ci.yml`/旧 `release-lookup.py` 违规对照记录见交付报告与测试断言。上述仅覆盖预期条件行为，不代表真实 GitHub Actions 运行或完整表达式语义证明。
- 未执行：任何真实发布、正式 tag、回滚、部署、含真实凭据的 workflow、仓库/Environment/Ruleset/secrets 修改；新控制器仅为设计，未实现（NOT_RUN）。
- 已移除的第一版 `release_gate`/`validate_workflows` 安全声明不再存在于候选；旧 `ci.yml` 的发布路径阻塞项保持未解决，需维护者批准第二阶段实施。
