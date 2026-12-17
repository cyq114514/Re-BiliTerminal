# 哔哩经典播放器实验：源码与构建边界

- 基线 [Re-BiliTerminal afa9a9d](https://github.com/cyq114514/Re-BiliTerminal/commit/afa9a9d87f3e066576b41e62b4cd763941f9516a)。
- 直接复用 [BiliClassic d91aa33](https://github.com/AktuelleKamera/BiliClassic/tree/d91aa33dd921f7f58dc981187d9e1ba8097443d3)，修改者一只毛子球，感谢其上游 RobinNotBad、luern0313 和相关贡献者。原上游文件声明 GPL v3 或更高版本，许可证全文见 COPYING；本实验的适配、脚本与对应修改亦按 GPL v3 或更高版本提供。
- Android Studio / Gradle 需 Python 3.10+、Git、JDK 17 和原项目 Android 编译工具链。首次构建从公开仓库按完整 SHA 拉取，只取文件，不执行对方构建脚本；后续使用核过 SHA 和状态的独立缓存。离线时可将相同的干净 Git 检出放在根目录 .gradle/biliclassic-加上完整 SHA。可运行 python3 classic-port/materialize.py --source 指定本地上游检出来审阅生成结果。所有导入源均可在 .gradle/classic-player/java、res 下阅读。
- 模块直接导入原 BiliPlayerActivity、PlayerApi、ConfInfoApi、VideoInfoApi、BangumiApi、原画质与选轨、播放器控件、LocalStreamProxy、DashTsProxy、TsMuxer、原字幕弹幕、IJK Java 层和原始动态库。资源使用 bcx_ 前缀，保留原引用；两处以 attr 当作 parent 的老式拖动条样式改为 API 33 AAPT2 可解析的 Widget.SeekBar。弹幕绘制层重定位到 tv.biliclassic.dfm，与 Re 非实验页隔离；共享 Re 的 tv.cjump.jni 入口。
- 原生库直接取自上游 player/src/main/jniLibs，不另行编译或混搭 Re 的旧 IJK。适用于 armeabi-v7a、arm64-v8a、x86；三架构分别验证 libijkffmpeg、libijkplayer、libijksdl 的 SHA-256，见 native.sha256。以最终包内字节为准；不假设上游库对应到某个未核实的 FFmpeg 源码提交。IJK 等其他组件仍按其各自许可发布。
- 不继承上游应用安装包、签名、外置无 VFP 插件安装流程、公开代理服务、无验证 TLS、HTTP 降级、独立登录与 SD 卡账号存储。使用 Re 实验包自己的应用沙箱和会话，在官方 API 的 HTTPS 请求按需读取登录态。媒体请求和跨站重定向不发送登录凭据，代理仅监听 127.0.0.1。日志只接收白名单结构化指标，不收原始请求、响应文本和签名链接。
- 只读播放器不发弹幕、不屏蔽用户，不主动向服务器写入播放历史。评论区保留查看和跳转，账号写操作留在 Re 主业务中。外部播放器、局域网转码、NFC 同步与上游其他非播放页面未作为实验入口。
