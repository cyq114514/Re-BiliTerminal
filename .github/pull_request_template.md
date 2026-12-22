# 修改说明

> 一个 PR 只做一件事；未执行的检查**不得**标为通过（用 `NOT RUN` / `BLOCKED` / `PARTIAL` 并写原因）。
> 规则与验证矩阵见 [`AGENTS.md`](../AGENTS.md)、[`docs/development/workflow.md`](../docs/development/workflow.md)。

## 1. 目标

<!-- 要解决什么问题？对应 Issue/用户反馈/崩溃？ -->

## 2. 改动范围

- 涉及模块：`app` / `ijkplayer-java` / `DanmakuFlameMaster` / `brotlij` / `docs` / `.github`（选填）
- 主要文件：
- 明确**不**包含的改动（如版本号/签名/包名/ABI/用户数据）：

## 3. 实现要点

<!-- 根因与修法；有取舍时写为什么这么做。不要贴大段代码。 -->

## 4. 验证

| 检查 | 命令/方式 | 结果 | 备注 |
|---|---|---|---|
| 静态检查 | `git diff --check` | | |
| 仓库自检 | `./scripts/check-repo.sh` | | |
| Debug 构建 | `./gradlew :app:assembleDebug`（ARM64 加 aapt2 override） | | |
| CI 构建 | GitHub Actions（push/PR） | | 未推送或未触发写 `NOT RUN`；已触发但结果不可读写 `BLOCKED` |
| Release 等价 | CI tag 构建（R8 + 资源收缩 + 资源冒烟） | | 通常 `NOT RUN` |
| 设备行为 | 指定离线套件、设备/API、形状及缩放 | | 不运行全量联网用例；列出从哪个用户入口操作、得到什么结果 |
| 真机回归 | 按模块文档的回归清单 | | 无设备时 `NOT RUN` |

结果取值：`PASS` / `FAIL` / `PARTIAL` / `BLOCKED` / `NOT RUN`。按需填写；纯文档可以只列实际自检，不必编 APK。

- 测试基线 `base` / 候选 `head` / 实际测试的提交及 tree（只测了 head 就注明，不能当作最新合并结果）：
- Actions run 链接及 attempt；应跑哪些、实跑哪些、通过/失败/跳过数和未覆盖项（证据不全写原因，不按 0 计）：
- Bug 修复：旧版失败 → 修复后成功的行为证据；不可自动化时列操作步骤、预期结果和待测设备：

## 5. 未验证项

<!-- 逐条写：没验证什么、为什么、建议谁在什么环境补验。 -->

## 6. 风险与回滚

- 风险：
- 回滚：`git revert <commit>` / 恢复某文件 / 关闭某开关

## 7. 文档变化

- [ ] 不需要（普通 Bug 修复）
- [ ] 已同步：`docs/architecture/**`、`docs/modules/**`、`docs/更新日志.md`（列出）

## 8. 敏感配置与发布

- [ ] 本 PR **没有**新增凭据、token、keystore、`local.properties` 内容
- [ ] 本 PR **没有**修改 `applicationId`/versionCode/versionName/签名/tag 触发规则
- [ ] 本 PR **没有**创建 tag 或 Release
- [ ] 若涉及 secrets/CI 权限变化，已在描述中说明并等待维护者确认

## 9. Agent 交接（可选）

- 状态、当前负责人、是否可接手：
- 远程分支、完整 Commit SHA、同 SHA CI / 产物：
- 待处理事项、阻塞、下一步：
- 参见[交接指南](../docs/development/agent-handoff.md)。

## 10. Checklist

- [ ] 改动范围与描述一致，没有夹带格式化/重命名
- [ ] 完整 diff 已自查（无意外删除）；独立复核者、审查的 SHA 和结论：
- [ ] 已对照当前 base/head 复核[合并证据](../docs/development/workflow.md#merge-evidence)；如涉及功能删除、默认值、最低 SDK、重大架构/流程、权限或收费，在此链接维护者的明确批准：
- [ ] 未执行的检查已如实标注
- [ ] 与相关 Issue 已关联
