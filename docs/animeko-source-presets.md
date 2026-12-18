# 内置 Animeko 订阅

在「数据源管理 → 导入订阅 → 选择内置订阅」中选一个发布者，才会下载公开的 HTTPS 规则 JSON。不会在启动时联网或自动导入额外订阅。已有源按现有 ID 或搜索主机（忽略 `www.`）去重，不替换、移动或重新启用用户现有设置；订阅之间的覆盖可能重叠。手动地址和粘贴 JSON 两条通用路径不变。

## 上游与范围

- 默认离线快照核对基线：[MajoSissi/animeko-source](https://github.com/MajoSissi/animeko-source/tree/fb2248db009ce9a8c7dfb1a90a347c66ca1ad77c) 的 `dist/online.json`。与原快照对比，常规规则没有可同步的内容变更。本次不收录明确标记的成人专用项，并移除一个旧版导入本来就按同名 ID 覆盖掉的重复条目；59 个常规默认项。不会从已安装用户的本地列表删除或关闭已有条目。
- 四个可选入口由 [MajoSissi](https://github.com/MajoSissi/animeko-source)、[cxay666](https://github.com/cxay666/ani-yuan)、[Nier4ever](https://github.com/Nier4ever/ani-sub) 和 [saber-yz](https://github.com/saber-yz/Animeko-Source) 维护。代码仅保存订阅地址和审核用的普通来源搜索主机；不把新增发布者的规则写进安装包。前两个附加发布者的部分规则已在聚合源内；独立发布者可提供不同选择。
- 预设只导入 `web-selector` v2。新出现的未审核搜索主机不会自动纳入，兼容筛选通过不代表站点目前可播放。使用发布者 GitHub 原链，保留 TLS 及 URL 校验。若设备网络无法访问原链，保留本机默认快照和通用手动导入入口。

仅调整目录和导入体验。订阅可读取、搜索页能列出条目和点选剧集后可播放是三件事；本次不宣称修复 1.5.2 的手动解析失败，也未对外部播放站点做端到端验证。
