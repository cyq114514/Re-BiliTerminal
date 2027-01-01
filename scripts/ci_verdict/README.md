# CI 2.1：离线影子证据协议 v1

`shadow.py` 只判断一份**已独立核实**的 PR 测试证据集合是否自洽。它不采集 GitHub 数据，不解释原始日志，不修改测试范围，不发起重试，也不能授权合并。尚未接入任何 Workflow、Required Check、签名或发布链路。命令退出 0 只表示影子检查认为所给证据齐全且绿；所有输出都有 `merge_authorized:false`。

## 输入的信任来源

1. **policy.json**：可信基线策略对当前准确候选生成的版本 1 清单。包括仓库、PR、base/head/merge/tree 和有序双亲；每条 lane 的 profile、API、必需方法、逐项豁免原因、后置 gate、APK 变体/构建配方摘要和既定重试策略。非必需 lane 也必须列出，并写明原因。运行前独立固定此清单的摘要。
2. **inventory.json**：独立采集器对同一候选和 policy 的完整时间顺序清单（同样独立固定摘要），不能从候选提交自行提供的产物推导“全部 attempt”。包括每个 job 的**最终平台结论**，测试步骤/内部尝试的终态、run/attempt/job/runner、每次实际 guest 的身份、已验证的生产者/工作配方和 APK 对、规范化收据摘要及每项分类依据的原始证据摘要。应核对所配置 Workflow、GitHub Job ID 和预期 profile，确认真实终态、跳过条件及后置步骤。无法独立获取/验证的记录用 UNKNOWN，不迎合结果。若普通 PR 可改变清单、两枚摘要、采集器或运行这个解释器的代码，此通道不可信。**自算散列不是认证，不防伪造；不应作为门禁**。新 main、新 head、不同执行或构建配方均应重新建立清单。
3. **receipts.json**：可不可信的规范化收据集合，以实际内容的规范 SHA256 查找；列举的每条观察必须一对一匹配，拒绝额外/缺失/重复收据、未知字段及重复 JSON 键。 同一已固定仓库/候选的 artifact ID 在所有 lane 和 attempt 间只能对应同一完整身份（候选、变体、构建配方、生产者 run/attempt/job、归档及两个 APK 摘要）；所有 job ID（含 producer）只能绑定同一 run/attempt。互相矛盾的 lane 阻塞并保留原始观察；不同 artifact ID 可合法指向不同 APK 对。上游应继续使用 `scripts/junit_evidence.py` 核实真实 JUnit 方法/计数，使用现有 Legacy/专项 provenance 校验器核对实际归档和 APK，不要另写 XML 或 zip 解析器。不能拿单独的 `status.json`、仅 Gradle 成功、跳过的设备测试或资产名字当收据。v1 不认证 raw XML/zip 的来源，不处理未证实的业务断言失败；只有被独立证据明确归因的失败才归为 PRODUCT_FAIL、FIXTURE_FAIL 或 INFRA_FAIL。

本目录的 `test_shadow.py` 中 `Example` 是输入结构的可运行示例。输入只允许规范化字段和摘要，不收集设备日志、URL 参数、凭据或私钥。SHA256 是对 UTF-8 的规范 JSON（排序键、ASCII 转义、紧凑分隔符）计算的十六进制摘要，不是带换行文件的摘要。APK archive/app/test SHA256 仍为对应实际文件字节的摘要。输入文件必须是有大小限制的本地常规文件。

```sh
python3 -B -m unittest discover -s scripts/ci_verdict -p 'test_*.py'
python3 -B scripts/ci_verdict/shadow.py --policy policy.json --inventory inventory.json \
  --receipts receipts.json --policy-sha256 "$TRUSTED_POLICY_SHA" \
  --inventory-sha256 "$TRUSTED_INVENTORY_SHA"
```

## 状态与边界

* 明确已运行的所有必测方法及声明方法、计数、后置检查与平台 job 均成功才可 PASS；仅未运行的**非必需** lane 才可 NOT_REQUIRED。真实失败、取消、超时、应跑未跑、夹具失败或证据不明均阻塞。根因未知保持 UNKNOWN；历史 `INFRA_FAILED` 文本不是已证实 INFRA_FAIL。
* v1 仅支持策略显式允许的当前 API19 **安装产品前的 acore/core-boot** 一种有限恢复模式，且独立取证器须核实系统崩溃原日志、未安装/未运行产品和完整首失败留存；不同物理或虚拟 guest 身份应来自可验证的生命周期而不是仅换名字。有 APK 对的 lane 还需证明两次使用同一对；v1 不认证只有最后一次平台重跑的历史。仅同一 run/平台 attempt/job/runner 可更换为可证实的新 guest 一次。首红和最终结果在输出中同时保留。第一轮验证到产品失败、第二轮通过时为 FLAKY，仍阻塞。超时、证据缺失或回放不能洗绿。仅凭声明的字符串或目录不存在不得构造这份证明。
* Shadow 不会把单个 job 的成功推广至 main、夜间矩阵、Release 或真机。v1 只覆盖可信 PR 双亲候选、带确定方法契约的测试 lane；不支持的调度、代码签名、真实认证源或无适配器的 lane 必须标未验证。在未来独立可信 collector、完整历史与原证据适配器投入工作前没有任何生产级门禁保证。回滚只需删除本目录，不影响现有 CI。
