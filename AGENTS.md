# AGENTS.md — Re：哔哩终端（Re-BiliTerminal）

> 给所有 Coding Agent 的入口：先读本文件，再按任务读专项文档，**不要一次读完所有文档**。
> 本文件只放导航与硬规则；架构、数据流、模块细节在 `docs/`。人类开发者同样适用。

## 1. 项目是什么

- **Re：哔哩终端（BiliTerminal）**：哔哩终端（BiliClient）的**非官方**二次开发分支，轻量第三方 B 站 Android 客户端；GPL-3.0。
- 本项目**绝大部分改动由 AI 生成**（见 `readme.md` 的 Vibe Coding 声明）：注释与实现可能不完全对应，遇到矛盾以代码为准，改动取最小必要。
- 规模（2026-12-12 实测，随代码演进会变）：`app/src/main/java` 523 个 Java 文件 / 113,245 行，`app/src/main/res` 393 个资源文件（含 174 个布局）；4 个 Gradle 模块；128 个 Activity 类、25 个 Fragment 类。
- 版本：1.5.2 / versionCode 20261214（`app/build.gradle`）；应用包名 `com.RobinNotBad.BiliClient.re`（debug 变体再加 `.test`）。

## 2. 技术栈与构建

- Java + XML（**无 Kotlin、无 Compose**）；minSdk 19 / targetSdk 26 / compileSdk 33；AGP 8.10.0、Gradle Wrapper 8.14.3、JDK 17 构建（source/target Java 11）。
- 环境与命令：`docs/development/environment.md`、`docs/development/commands.md`。
- **本机构建能力以 `./scripts/check-env.sh` 实跑结果为准**：当前开发机为 macOS（arm64）+ 完整 Android SDK，`:app:assembleDebug` 可直接运行（2026-12-12 实测通过），不需要 aapt2 override；历史上的 ARM64 Linux / PRoot 环境只能做 Debug 且需 `-Pandroid.aapt2FromMavenOverride`（见 `readme.md` 构建章节）。
- Release（R8 + 资源收缩）、签名、发布、仪器化测试**仍以 GitHub Actions 为准**：本地 `assembleRelease` 不等价于 CI 产物。

## 3. 目录地图

```text
app/                        唯一业务模块（全部 UI/网络/播放/下载）
  src/main/java/com/RobinNotBad/BiliClient/
    BiliTerminal.java        Application：启动编排 + 全局静态 Context
    activity/                页面，13 个子包（按业务域）
    api/                     50 个静态 API 类（HTTP 拼接 + JSON 解析一体）
    adapter/ model/ service/ 列表适配器 / 数据模型 / 4 个 Service
    source/                  第三方番剧源子系统（规则、WebView 嗅探、本地 HLS 代理）
    ui/                      theme（主题/强调色）+ widget（自绘控件）
    util/ helper/ event/     工具类、Glide/MediaSession/SQL、EventBus 事件
  src/main/res/              布局与资源（颜色/圆角/字号 token 规则见 DESIGN.md）
  src/test/                  JVM 单元测试（JUnit4 + Robolectric，无需设备）
  src/androidTest/           云端 UI 冒烟（UiSmokeTest/UiReportListener）+ 历史 TLS 测试（后者不纳入 CI）
  libs/                      10 个预编译 .so（不可重建）
ijkplayer-java/              第三方播放器 Java 封装（原样，勿改）
DanmakuFlameMaster/          弹幕引擎（**已 fork**：6 个上游文件 + 1 个 Bili* 类被本项目改过）
brotlij/                     Brotli JNI（原样，勿改）
docs/ site/ netlify/         文档 / 官网 / Netlify Functions
scripts/                     只读自检脚本与 CI 辅助脚本（改动前先看 commands.md）
```

## 4. 按任务读什么

**一级**（每次）：本文件 + `docs/README.md` + `docs/architecture/overview.md`。

**二级**（按任务，读对应一份即可）：

| 任务 | 必读 |
|---|---|
| 播放器 / 弹幕 / 媒体 | `docs/modules/player.md`、`docs/architecture/risk-map.md` |
| 番剧 / 进度 / 番剧缓存 | `docs/modules/anime.md` |
| 网络 / API / 登录态 / 反代 | `docs/modules/network.md` |
| 下载 / 缓存 / 音频 | `docs/modules/download.md` |
| 设置 / 主题 / 持久化 | `docs/modules/settings.md`；界面同时读 `DESIGN.md` |
| 构建 / 发布 / CI | `docs/development/environment.md`、`docs/development/ci.md`、`.github/workflows/ci.yml` |
| 写/改测试、看 CI 结果 | `docs/development/testing.md`、`docs/development/ci.md` |
| 改 UI/布局、看多屏幕 UI 冒烟/截图 | `docs/development/ui-testing.md` |
| 改包结构 / 找模块归属 | `docs/architecture/module-map.md`、`dependency-map.md` |

**三级**（只在追历史/排查根因时）：`docs/更新日志.md`（按版本检索，**不要通读**）、`docs/audit/**`（历史审计，**不代表当前状态**）、`docs/decisions-*.md`。

## 5. 开发规则（红线）

- 先理解现有实现再改；最小必要修改，不夹带格式化/重命名/无关重构。
- 不擅自改变业务行为；不删除用途未确认的代码。
- 不引入未经评估的依赖，不升级 AGP/Gradle/JDK/SDK/compileSdk。
- **禁止擅自改动**：`applicationId`/namespace、versionCode/versionName、签名配置、`local.properties` 注入方式、Release 资产命名、`update.json` 机制、tag 触发规则。
- 第三方边界：`ijkplayer-java`、`brotlij` 原样；`DanmakuFlameMaster` 已 fork（改前查 git 历史与上游语义）；`app/libs/*.so` 不可重建，不要"顺手清理"。
- 用户数据兼容：SP key 的类型与含义、`download.db` 版本/列语义不可随意变更。
- 不得通过删除检查、测试或日志来掩盖错误。
- **不覆盖或丢弃用户尚未提交的修改**：不以 `checkout -- .`、`restore .`、`clean -fd` 等方式清理工作区；确实需要时先征得用户同意。

## 6. 自动验证（未执行不得标 PASS）

**每完成一个独立、完整的修改（提交前）必须自行执行下列适用验证**，不适用的要在汇报里写明原因，不得静默跳过：

1. **编译与构建**：`./gradlew :app:assembleDebug`（本机可直接跑；PRoot 环境加 aapt2 override）。
2. **单元测试与相关功能测试**：`./gradlew :app:testDebugUnitTest --stacktrace`；改动涉及测试体系时再跑 `./scripts/check-tests.sh`。
3. **静态检查**：`git diff --check` + 人工审 diff；仓库自检 `./scripts/check-repo.sh`、`check-env.sh`、`project-info.sh`、`validate-ci.sh`；改文档加跑 `check-links.sh`。
4. **UI 布局与兼容性**：改布局/样式时按 `DESIGN.md` 与 `docs/development/ui-testing.md` 检查多形态（圆屏/方屏手表、小屏/标准手机、横竖屏）；本机无模拟器时 UI 冒烟写 `NOT RUN`，不得用 JVM 测试冒充。
5. **Git diff 自查**：确认没有无关改动、调试残留（临时日志/注释掉的代码）、密钥与本地路径。

验证矩阵：

| 级别 | 命令/方式 | 说明 |
|---|---|---|
| 静态 | `git diff --check` + 人工审 diff | 每次必做 |
| 仓库自检 | `./scripts/check-env.sh`、`check-repo.sh`、`project-info.sh`、`validate-ci.sh`、`check-links.sh`、`check-tests.sh` | 6 个只读脚本，详见 `docs/development/commands.md` §1.1 |
| 文档链接 | `./scripts/check-links.sh` | 改文档后运行；出现失效链接即失败 |
| 编译 | `./gradlew :app:assembleDebug` | 本机可行；PRoot 需 aapt2 override |
| JVM 单元测试（本地） | `./gradlew :app:testDebugUnitTest --stacktrace` | 首次会下载 Robolectric `android-all`；未跑写 NOT RUN |
| JVM 单元测试（CI） | Actions `unit-test` job（Job Summary + `unit-test-results` artifact） | **只能以真实 Actions 结果为准**；不得用本地编译/本地测试代替 |
| UI 冒烟（CI/AVD） | Actions `ui-smoke` matrix（圆屏/方屏手表、小屏/标准手机） | 本机无 x86 模拟器时**只能云端**；截图/Logcat/XML 见 `docs/development/ui-testing.md` |
| Release 等价 | CI tag 构建（R8 + `shrinkResources` + 资源冒烟） | 本地**无法**等价验证 |
| 历史 TLS 仪器化 | `./gradlew -PemuArm64 connectedDebugAndroidTest` | 需设备/模拟器；**不纳入 CI**；本机 NOT RUN |
| 真机回归 | 按模块文档的回归清单 | 本机无设备时 NOT RUN |

未执行写 `NOT RUN`；无法执行写 `BLOCKED` / `PARTIAL` 并说明原因（如无 gh/无设备/无凭据）。
**验证失败先修，不得提交已知有问题的代码**；也不得用 `continue-on-error`、删除/跳过测试让检查变绿。

- **测试/CI 的硬规则（Agent）**：必须等**真实 CI 结果**才能声称「CI 通过」；不得只凭本地编译或本地单测通过就写 CI 通过，不得伪造 Actions 结果、运行链接或日志。
- 本机没有 `gh`/CI 凭据时：CI 状态写 `NOT RUN` / `BLOCKED`，如实告知用户并请其贴回 Actions 链接与失败日志；**不得假装验证过**。
- 改动尚未推送时：CI 状态一律 `NOT RUN`（本地单元测试 PASS 也不等于 CI PASS）。

## 7. 自动本地提交

- 每完成一项**独立**修改且验证通过后，**立即创建本地 commit**，不需要用户额外确认。
- 原子性：一个 commit 对应一个明确的修改目的；不得把多个无关任务混进同一个 commit。
- 提交前检查暂存区：`git status` + `git diff --cached`，不得误提交用户已有的无关修改或其他会话/工具产生的文件。
- 提交信息用 Conventional Commits：`feat:` / `fix:` / `docs:` / `chore:` / `perf:` / `refactor:` / `test:` / `build:` / `ci:`；正文写清**根因与修法**（本仓库惯例）。
- 禁止空泛信息：`update`、`fix bug`、`changes`、`优化` 之类无法定位目的的标题。
- 验证未通过不提交；不得为了能提交而跳过或弱化检查。
- 已推送的提交不改写（见 §9）；未推送的本地提交可用 `--amend` / rebase 整理，但不得借此吞掉他人的改动。

## 8. 推送与 PR 策略

本地 commit 默认自动执行；**远程 push 仅在用户要求推送、或任务明确包含推送时执行**。推送前先 `git fetch` 检查远程状态，确认无冲突且符合分支保护规则。

**小型改动：可直接推送到 `main`**（用户要求推送时）：

- 简单 Bug 修复；
- 局部 UI 调整；
- 文档更新；
- 小范围性能优化；
- 不涉及核心架构的代码清理；
- 低风险配置修改。

**大型改动：走独立分支 + Pull Request**：

- 新增重要功能；
- 核心模块重构；
- 大范围 UI 或交互逻辑变更；
- 项目架构及目录结构的大规模调整；
- API、数据结构及重大依赖变更；
- 可能影响兼容性或稳定性的修改。

大型改动应在**开始实施前**创建独立分支（`feature/*`、`fix/*`、`chore/*`），完成修改、验证与本地提交后推送分支并创建 PR。

PR 必须写明：**修改内容、修改原因、验证结果、潜在风险、兼容性影响**。默认**不得自行合并 PR**（含"CI 绿了就自动合并"），需用户明确授权。

**所有 PR 一律以用户本人名义上传**：必须使用用户本人 GitHub 账号（`qqcumber100`）的令牌认证，从其个人 fork（`qqcumber100/Re-BiliTerminal`）发起，确保 PR 作者归属用户本人、能被 @提及并正常收到通知；不得以任何第三方账号、匿名或其他身份代提 PR。提交前先确认当前认证身份确为目标账号。

规模按影响范围、风险与复杂度综合判断，不按代码行数机械划线；**无法确定时优先采用 PR**。

- 用户授权推送代码**不等于**授权创建 tag / 发 Release；发版仍走独立授权。
- 推送后仍要等真实 CI 结果再声明状态；未运行写 `NOT RUN`，失败写 `FAIL` 并附失败 job 与日志位置。

## 9. Git 安全红线

- **禁止 force push**（含 `--force`、`--force-with-lease`），除非用户明确要求。
- **禁止擅自改写已有提交历史**（对已推送提交做 rebase、amend、filter-branch 等）。
- **禁止擅自删除远程分支**；删除需用户明确授权，且删除前确认目标分支已全部合入。
- **禁止使用可能导致用户修改丢失的 Git 操作**：`git checkout -- .`、`git restore .`、`git clean -fd`、`git reset --hard`、`git stash drop` 等。
- **不得绕过分支保护与 CI 检查**：不用 `--no-verify`、不改 workflow 让检查恒过、不删测试。
- **不得提交密钥、Token、密码及其他敏感信息**（含 `local.properties`、keystore、CI secrets 的真实值）；提交前扫一眼 diff 与暂存区。

## 10. 任务执行与汇报

Agent 应主动完成修改、验证、修复与本地提交，减少不必要的人工确认；遇到需要产品取舍、破坏性操作或权限不足时再停下来问。

每次任务结束后汇报（简洁中文，不写冗长免责声明）：

- 已完成的修改（按模块列文件与要点）；
- 实际验证结果（**命令 + 实际输出**；未执行写 `NOT RUN` 及原因）；
- 每个 commit 的 hash 与标题；
- 当前分支与工作区状态（是否干净、是否有他人未提交改动）；
- 远程推送状态或 PR 链接；CI 结果以真实 Actions 为准；
- 尚未解决的问题与未验证项（写清复测方法）。

## 11. 其他 Agent 工具

`.codebuddy/agents/code explorer.md` 是 **CodeBuddy 工具的私有 agent 定义**，不属于本项目规范；若你在其中看到规则，以本文件与 `docs/` 为准。该文件已归一为单段 frontmatter，请勿在其中追加项目规则。

## 12. 文档维护

架构、模块边界、构建配置或重要业务行为变化时，同步更新对应文档；普通 Bug 修复不必改架构文档；不生成重复开发日志；推测不得写成事实。细则见 `docs/development/workflow.md`。文档总索引：`docs/README.md`。
