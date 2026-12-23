# 离线视觉证据契约（可选，非设备验收门禁）

现有 `scripts/ui/visual-diff.py` 继续做探索性截图报告。本工具只面向**少量有明确判据、能稳定重现**的控件。它不下载截图、不更新基线、不启动 AVD、不访问 B 站，也不判断点击是否生效。测试得到相同像素，不代表按钮能点；使用者还必须单列真实坐标点击和业务结果测试。

## 固定输入

* 契约必须从**独立评审过的基线**读取，不接受候选 PR 在本次运行临时自批一份契约。按页登记必须出现的测试、全屏像素预算、每个重点控件范围和预算；没有批准过的截图时，`baseline` 和每页 `sha256` 都为 `null`。严格模式不可能因此通过。
* 每次实际设备任务在可信、私有的**全新空目录**安全解包/采集（禁止绝对路径、`..`、链接、特殊文件及超额输出；使用物理路径，不允许目录祖先含软链接，验收期间不可并发修改）。采集 `results.xml`（UTF-8 JUnit）、`<capture-id>.png`（不透明 RGB/RGBA 原始整帧）和 `evidence.json`。截图要在对应动作成功后，由同一个可信采集器直接记录文件名和字节摘要，不得由验收代理推测、补造 XML 或从绿色 job 反推。只登记应该不同的业务状态；重复帧按不同页名上交会失败。一次对比使用一台设备和一个缩放，不能把同个目录复制作为对照。
* API、ABI、实际屏幕形状/尺寸/密度、应用和系统字体缩放、镜像修订、locale 须由运行时采样。API 19 的应用强制圆屏和 Wear 原生圆屏是两个不同的身份。固定测试内容、动画状态与主题并纳入版本化 `fixture`，从受信任的 Actions 元数据独立取得 **checkout SHA、run ID、attempt、数值 job ID 及采样组 ID**（PR 可能是合并测试提交而不是 head）。受信任采集步骤在 job summary/可信输出另存整个 `evidence.json` 的 SHA-256；该收据同时绑定实际 `results.xml` 的 SHA-256、同一 attempt/job/sample 的每张 PNG。不得重新从候选文件本身计算“预期”收据摘要。基线图片逐页固定 SHA-256，引用产生它们的运行和独立审核记录；维护者或审核者审阅实际截图后才能变更。候选摘要用于检查采集后调包；**不证明**一个不可信的生成者没有自己伪造图片、设备属性或 JUnit，不能把候选代码当作信任根。
* 没有真机反馈素材或硬件解码/表冠证据时标为未验证。不要上传账号、消息、日志原文；只使用受控离线数据。

目录最小结构：`base/{results.xml,evidence.json,reply.png}` 与 `current/{results.xml,evidence.json,reply.png}`。下面展示未批准基线的**格式**，不是实测基线：

```json
{
  "schema": 1, "baseline": null,
  "device": {"profile":"wearos_small_round","api":30,"abi":"x86","shape":"native-round",
    "width":240,"height":240,"dpi":160,"ui_scale":150,"font_scale":100,"locale":"zh-CN",
    "system_image":"<observed revision/fingerprint>","fixture":"offline-reply-v1"},
  "pages": {"reply": {"sha256":null,"test":"example.OfflineCommentTest#tapReplyOpensComposer",
    "tolerance":3,"max_changed":30,
    "controls":{"reply-button":{"rect":[45,82,98,102],"max_changed":2}},
    "masks":[{"rect":[103,13,127,22],"reason":"fixture state clock only"}]}}
}
```

已审批的 `baseline` 取代 `null`：`{"sha":"<40 hex>","run":"123","attempt":1,"job":"456","sample":"round-morning","receipt_sha256":"<64 hex>"}`。`evidence.json` 包含 `schema:1`、相同类型的 `sha/run/attempt/job/sample`、`junit_sha256`、`device` 和 `captures`（按页名保存 PNG SHA-256）。JUnit 方言是 `UiReportListener` 的单套件 XML：必须给出一致的 tests/failures/errors/skipped，按实际 testcase 计数；不识别的状态、setup 错误、unsupported 方言不能作通过。方框是原始帧内左上包含、右下不包含的像素坐标。遮罩须说明原因、合计不超过全屏 10%，不能与受保护控件相交。每像素取 RGB **最大单通道差值**，大于 tolerance 才计作变化；全帧和每个控件分别判断绝对变化像素数。先重复采同一 SHA（独立 run）测量噪声，再定预算，无需给整屏设宽松统一比例。

```sh
python3 -B scripts/ui/visual_contract_selftest.py -v
python3 scripts/ui/visual-contract.py --contract approved.json --baseline base \
  --candidate current --head "$CHECKED_OUT_SHA" --run "$RUN_ID" --attempt "$ATTEMPT" \
  --job "$JOB_ID" --sample "$SAMPLE" --receipt-sha256 "$TRUSTED_RECEIPT_SHA256" --mode required
```

报告输出 JSON。`required` 只有证据完整、身份可比且像素在批准预算内才 `PASS`（退出 0）；缺图/坏图/重复图或测试未运行、跳过、失败、缺 Pillow、无基线、身份不符及超预算均非零。未批准/缺少基线时也会先检查候选证据。`report` 是诊断通道（总是 `gate=NOT_REQUIRED`，不得设为 Required Check）。自测使用纯合成图，必须用已有的 Pillow 安装，不代表 app 有真截图门禁。

## 接入顺序

1. 先保存同一固定控件在独立设备任务上的重复采样、截图、运行时身份与行为测例 XML，以两人可复查的 PR 记录来源和原因。可从评论正常模式/长按模式各自的一条闭环入手，但**本改动没有新增该设备测试**。
2. 检查正常帧能匹配；用旧坏版本/已知回归复跑，或者单独注明的受控图片变异，验证 ROI 会报差异。两者不是同一证据。截图基线不能自动从被测分支晋升。
3. 先在同配置 lane 报告，不复用过期/混跑产物；试跑稳定且获得维护者同意后才讨论设必需状态。真机、签名 Release、系统升级等单独列出。

### CI 图像依赖及边界

专用宿主自测只开放给命中本工具路径的 PR，使用无凭据、只读、限时 3 分钟的 Linux runner；仅处理自测生成的固定尺寸 PNG，不下载 PR 附件，不把依赖打入 APK。按 [PyPI 13.0.0 发布元数据](https://pypi.org/pypi/pillow/13.0.0/json) 固定 CPython 3.12/Linux x86_64 wheel 及 SHA-256。2026-12-22 核对 [Pillow 官方发布](https://github.com/python-pillow/Pillow/releases/tag/13.0.0) 与 [GHSA-rr9w-vmjp-9cg9](https://github.com/advisories/GHSA-rr9w-vmjp-9cg9)：最新正式版 13.0.0 仍在已知影响范围，无官方已修复版本。该公告所述 ImageMath 整数运算不在本程序路径；限定输入和最小权限降低暴露，但不证明依赖没有其他风险。仅对可信来源的离线 app 截图使用比较器；如需处理公众上传的任意媒体，或扩大 CI 权限，先另做安全审核。维护者升级到修补版时重新查验官方 wheel 哈希并跑全套自测。
