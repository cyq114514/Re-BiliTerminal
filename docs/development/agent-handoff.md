# 多 Agent 交接与轻量开发

Mac 在线时在独立 worktree 开发；离线时让有独立 GitHub 授权的云端 Agent 从同一分支接手。GitHub 是任务和证据的共同来源，不共享凭据，也不依赖 Mac 在线完成 CI。项目规则以 [AGENTS.md](../../AGENTS.md) 为准；app 改动另读 [app/AGENTS.md](../../app/AGENTS.md)。

## 创建、认领、检查工作区

从主克隆执行，示例路径应不存在：

```bash
git fetch origin
git worktree list --porcelain
git worktree add -b fix/issue-123-example ../rebili-issue-123 origin/main
git -C ../rebili-issue-123 status --short --branch
```

接手已有分支：fetch 后用 `git worktree add --track -b <分支> <路径> origin/<分支>`；若本地分支已存在，先核对其历史和 worktree 所有者，不能强行重复检出。不同任务共用 Git 对象而不共用工作区、暂存区或分支。worktree 并非安全沙箱，第三方 Agent 仍须使用原生沙箱与逐命令确认，不开放泛化的 Git/终端权限。

清理前先确认有授权、负责人已释放、路径匹配。检查 `git worktree list --porcelain`、`git status --porcelain=v1 --untracked-files=all`、`git ls-files --others --ignored --exclude-standard`，fetch 后核查 `git log HEAD --not --remotes=origin` 不含仅本地提交。只有确认无需保留的任务 worktree 才用不带 `--force` 的 `git worktree remove <路径>`。这不等于删除分支；禁止批量清理，未提交、未推送、已锁定或用途不清的目录一律保留。

## 跨 Agent 交接

一个任务选一条主记录：未开 PR 用 Issue，开了用草稿 PR 描述并互链。状态使用 `认领 / 待交接 / 已接手 / 完成`。同一任务分支只允许一位写入负责人；有依赖的并行任务记录上下游分支或 PR。交接者按授权将可交接的改动提交、推送，核对远端 SHA 等于交接提交，再更新交接信息。断网或额度用完时，云端只能接到已经推上 GitHub 的快照；未同步的本地数据不能假定可恢复。接手者先核对已释放状态、最新远程 SHA 和 CI，再认领并沿原分支继续，不覆盖陌生提交、不强推。

```text
目标 / 验收条件：
状态 / 负责人 / 可否接手：
Issue 或草稿 PR / 远程分支 / 已推送完整 SHA：
范围 / 不改的文件：
已完成 / 未完成：
验证（PASS / FAIL / PARTIAL / BLOCKED / NOT RUN，设备与链接）：
关键技术决策 / 已知问题 / 下一步：
复核者 / 被审 SHA / 尚待复核：
已验 base、head、实际 checkout、run/attempt / 相关 diff、脱敏产物：
```

## GitHub 与 CI

本地先用官方 GitHub CLI 或经过验证的原生连接。分别在每个客户端自身的工具执行环境核查 `command -v git`、`command -v gh`、`gh auth status`、仓库/PR/CI 的访问；公开仓库读成功或系统终端通过，都不代表 Agent 已获授权。认证仅走官方交互流程；不打印 token、不拷贝本地凭据到云端。MCP 是可选补充，优先官方 OAuth 和只读工具集，不在配置里保存明文 token。

普通 PR 触发 CI；纯文档可能被过滤，此时记录未触发。播放器/取流改动核对 [Indexed DASH](../../.github/workflows/indexed-dash-compat.yml)，第三方番剧核对 [Animeko 验收](../../.github/workflows/animeko-playback-acceptance.yml)。普通 CI 的手动入口仅做无凭据回归（已移除签名测试包 `test-apk`）；私密可覆盖签名 QA 走独立分支固定 commit/tree/branch + 官方 signer 核验 + 加密 `.cms` 交付流程。专项缺失时应使用经审批且无签名、无部署、只读权限的隔离 QA 工作流；不能降低断言来放行，也不启用付费 runner。

`gh pr checks <PR>` 看状态；`gh run view <RUN_ID> --log-failed` 查失败；`gh run download <RUN_ID> -n <产物名> -D <新目录>` 下载指定的脱敏诊断产物。对照交接 SHA 和 checkout 日志；受控测试、模拟器和真机结果分开写。详见 [CI 指南](ci.md) 与 [UI 回归](ui-testing.md)。普通 PR 不得触发发版、部署或对真实账号写入。

## 验收顺序

用一次性分支和草稿 PR 记录实际 Agent 的命令结果与 SHA：本地推第一份快照 → 独立授权的云端 Agent 续一笔 → 本地同步反向续一笔。在隔离测试里制造一个无害且必然失败的断言，获取日志，再以新提交修好并下载报告。另用两个本地 Agent 的独立 worktree 验证分支、未提交文件、PR 互不串线。已验证的临时分支和草稿可按约定精确清理，不合并测试代码。实际 Agent 无法执行的步骤标 BLOCKED，不用系统终端或文档代替验收。
