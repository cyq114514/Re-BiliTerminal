# HiWear 公告交接与验收

源自 Q100（@qqcumber100）[原提案 #264](https://github.com/cyq114514/Re-BiliTerminal/pull/264)，对照 d8d7d800。阶段三基于 [#272](https://github.com/cyq114514/Re-BiliTerminal/pull/272) 的 88bd00e53765cfb354fc7843697fad4e3f764fdf 只读快照。仅移植该提交之后的阶段三差异。合并阶段二后必须重新核对最新 main 和完整 CI。

| #264 源码和行为 | [#265](https://github.com/cyq114514/Re-BiliTerminal/pull/265) d5bfd4cc | #272 快照 | 本阶段 |
|---|---|---|---|
| AnnouncementManager、MenuActivity、RecommendActivity 自动检查 | 无 | 无 | 两个首页恢复焦点时检查。公告页单独授权，默认关闭，不继承旧开关。成功间隔 6 小时，失败冷却 30 分钟，连续五次暂停。失焦取消且丢弃回执，取消保留本次尝试时间 |
| AnnouncementAdapter、ReadState 列表与已读 | 手动匿名近期纯文本 | 增加逐条附件入口 | 首条预览和本页历史列表。仅点击加载或翻页，每批最多 60 层。兼容旧单键和换行键集合。仅详情窗口获得焦点且正文可见后记读。自动仅提示最新一条有效未读，已结束仍可手动阅读 |
| AnnouncementTextZoom 和 AnnouncementViews | 无交互链接 | 附件入口 | 全屏滚动详情、双指、放大、缩小、恢复、查看原文。原文只用固定 HTTPS 论坛地址与数字帖子 ID。不会将正文 URL 交给浏览器 |
| Auth、ProfileActivity、CookieJar | 无账号 | 手动登录、二步验证、退出、独立记住与信任选择、备份隔离 | 继续使用原会话。公告页左滑打开账号，快捷面板开启时保留原面板手势。详情可明确按当前用户名匿名查询公开资料，不跟随服务端头像链接。点击查询点赞状态后才能提交。每次提交先核验当前账号、楼层、作者、编号与旧状态。只发一次 likePost 或 unlikePost，响应必须确认结果、方向和数量。失败或切换账号需重新查询，不缓存跨账号点赞状态 |
| AttachmentViews、AttachmentDownloader | 无下载 | 已验证附件、私有目录、历史、另存和分享、取消 | 正文 BBCode 或裸链接最多八个。仅 HTTPS 443 精确 bbs.hiwear.net 附件或 github.com、gitee.com 发布文件路径。初始地址拒绝查询串、用户信息与片段。仅同源同路径或 GitHub 指定发布资产主机路径可跳转。所有正文请求零 Cookie，继承 128 MiB 上限、格式检查、取消与临时文件清理。显示百分比、平均速度、已下载和总量。未知长度明确标示。无自动打开、安装或额外权限 |

沿用 #265 关于页入口，未改写全局菜单、启动目的地与快捷面板配置。用明确刷新按钮替代下拉联网，不增加首次进入登录弹窗。网盘分享页面、任意后缀、HTTP、任意 CDN、旧登录态导入和启动强制联网均不启用。官方附件仍需在账号页明确查询，登录会话仅限既有第一方规则。自动弹窗或匿名阅读不打开账号存储。自动检查授权和节流使用独立本地偏好，已读集合仅保存公告编号。手动刷新成功刷新间隔，失败不增加自动失败计数。

## 验收

在隔离的无账号 240×240 API 19、21、28 模拟器中分别安装普通 Debug 和 AndroidTest APK，使用 AndroidJUnitRunner。运行以下独立入口，避免运行会访问生产端的其他套件。

```sh
adb shell am instrument -w -e class com.RobinNotBad.BiliClient.activity.announcement.HiwearCompleteDeviceTest com.RobinNotBad.BiliClient.re.test.test/androidx.test.runner.AndroidJUnitRunner
adb shell run-as com.RobinNotBad.BiliClient.re.test ls files
```

保存每台设备 files/notice-*.png 原始窗口截图和 instrumentation 输出。测试注入匿名与模拟账号响应，实际点击开关、加载、未读行、放大、点赞和取消、拒绝后重查、匿名保存与关闭，检查双指、表冠事件、冷却、五次暂停、宿主暂停时的迟到响应与成功弹窗。它使用公告页作为有焦点的检查宿主，不代替两个真实首页的启动、前后台、窗口遮挡与过期回执检查。还需单独验证真实硬件表冠、未知长度与中途取消、完成后历史和导出。现有推荐卡工作流仅能给出编译和推荐页回归证据。现有阶段二设备脚本未修改，不会自动运行此新增类。严禁据此宣称真机或线上服务已验收。
