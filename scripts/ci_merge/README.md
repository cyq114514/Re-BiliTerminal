# 合并前只读证据复核（可选）

`check_readiness.py` 只回答：**独立审核人指定的这些测试，是否真的作用于当前 PR 与最新 main 的同一合并候选？** 不自动选范围、不批准 PR、不发布、不更改规则、不合并。它不是 GitHub Required Check，也没有默认产品 lane。一次 READY 不保证稍后 main 或 PR 仍然不变。

## 如何用

1. 维护者先根据真实 diff 和间接依赖确定必测范围并完成独立审查。在**不受 PR 作者控制**的位置保存 `policy.json`，固定当前候选、可信工作流及必测 job、断言和用例，不使用待审 PR 提供的 policy 或本工具的待审版本。工作流及其调用的脚本、测试和外部 action 必须独立核验；工作流 SHA 本身不能证明这些依赖或产品行为。严禁用全绿总数代替必测项。
2. 填写 `selection.json` 中实际 run ID 和 attempt（仅定位，不接受其中声明“成功”）。若检查要求产物，将 GitHub **原始未解包 ZIP** 保存为 `<artifact-id>.zip`；仅使用脱敏的测试证据，不保存生产凭据或业务日志。无新凭据要求，复用现有只读 gh 授权。不要从 PR checkout/不可信 PATH 启动。
3. 在可信 checkout 运行（Python 3 / gh；仅发往本仓库的 GitHub API GET）：

   ```sh
   python3 -B scripts/ci_merge/check_readiness.py policy.json selection.json --archives ./ci-evidence
   python3 -B -m unittest discover -s scripts/ci_merge -p 'test_*.py' -v
   ```

4. 看结构化结果。只有 READY 返回 0，且 `merge_authorized` 始终为 false。发布/敏感行为、独立审核、真机待测仍由维护者判断。只有约定的串行合并者可以在再次核对 base/head 候选后按授权合并；马上核对 **实际落地 tree**。期间 main 变化，后一个 PR 必须重新组合并重跑必要测试；该工具不是原子锁。

## 输入与产物格式

以下字段值是**虚构示例**，不暗示仓库已有同名 job、必需检查或报告。所有 SHA 填实际 40 位值；`workflow_blob` 是**经批准 workflow 文件的 Git blob SHA**，不是 commit SHA。每条 trusted lane 独立指定 workflow ID + path + blob；如需多 job，将其分别放进同一 lane 的 `jobs`。

```json
{"schema":1,"scope":"product","subject":{"repo":"cyq114514/Re-BiliTerminal","pr":123,"base":"<base SHA>","head":"<head SHA>","merge":"<synthetic merge SHA>","tree":"<merge tree SHA>"},"lanes":[{"kind":"product","workflow_id":101,"path":".github/workflows/fixture.yml","workflow_blob":"<trusted workflow file SHA>","jobs":[{"name":"Behavior","steps":["Run fixture"],"artifact_prefix":"qa","cases":["comment.reply","volume.gain"]}]}]}
```

`selection.json`：`{"lanes":[{"workflow_id":101,"run_id":123,"attempt":1}]}`。不同 workflow 分别选最新适用的 run/attempt。重复/缺失/额外选择都不接受。

**实际证据**：必测断言步骤由 GitHub jobs API 核对；产品 job 还需真实执行用例的可信证据生产者，不能仅自己写 `PASSED` 标记。以下只是本工具可识别的一种**可选的归一化报告**，不是要求改写现有工作流。精确名称 `qa-123-1-456` 对应 prefix/run/attempt/job。ZIP 内只有一个 `evidence.json`：`{"schema":"test-evidence-v1","subject":{...},"workflow_id":101,"run_id":123,"attempt":1,"job_id":456,"cases":{"comment.reply":"PASSED","volume.gain":"PASSED"}}`。subject 与 policy 一致，必须为生产者实测的 checkout（含 tree）；机器人汇总状态或规划 manifest 不是测试报告。GitHub archive digest 证明字节来源吻合，**不是**对断言或源码可信性的签名。

**纯 host 验证**可用 `scope:"host-only"` + `kind:"host"`；不指定 archive 时，工作流必须已有精确的 `Verified checkout: <merge SHA>` 完成步骤，且经独立审查确认其命令验证实际 checkout 而不是仅显示名称，另有独立必测断言步骤。无产物的路径还要求 GitHub run 明确关联该 PR；GitHub 返回空关联列表时，同一 head/候选不能替代 PR 编号证明。此路径不产生产品行为证据。既有 lane 无法提供本工具理解的精确证据时，保留 UNVERIFIABLE，按照项目已有人工核验流程对照可信原始 job 日志和报告；**不要为了得到 READY 杜撰 case 或改弱 policy**。

## 失败语义和边界

- **STALE**：base、head、真实有序双父、候选 tree 或最新 run/attempt 变化。更新 policy 需重新审查；仅重跑旧 run 不保证换了 checkout。
- **NOT_READY**：草稿/已关闭/冲突，实际 workflow/job/断言跳过或失败，报告缺了必测用例或用例未通过。
- **UNVERIFIABLE**：缺 API 权限、工作流身份/来源意外、缺 job/checkout 证明、缺或混用产物、GitHub 尚未算出候选等。诊断从第一个阻断点开始；未检查的后续 lane 不是通过。
- GitHub 的 PR run `head_sha` 往往是**作者 head**，故还要核对候选有序父、tree 和实际执行证据。旧 base 上两个 PR 都绿，合并 A 后 B 的旧结果就是 STALE。测试夹具演示 A/B 分别通过→A 落地→B 过期→旧证据混入新候选被拒→B 新组合新 run 通过。
- 故意保守：仅普通 `pull_request` 事件、新鲜完整 job 列表（一次响应最多 100 条）、当前 attempt、已启用且基线和候选均匹配审查 blob 的 workflow；仅解读有限大小的 JSON/ZIP（1 MiB）。重用旧 attempt 的同名 job、跨 PR 复用同一 head 的更多 run、超限或其他尚不支持的证明格式一律不放行。scope advisory 及其 NOT_RUN 计划不能计作通过。
- 改变 mandatory checks、保护规则、资源费用或合并流程仍须维护者另行批准。本工具没有这种权限，也不轮询、不发起构建。
