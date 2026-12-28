# 网络与 API（手写 OkHttp 封装 + Cookie/签名/媒体头）

> 什么时候读：加/改接口、改请求头与 Cookie 逻辑、排查登录态异常（-101/-111）、短链跳转失败、WBI 签名 403、老设备 TLS 问题时。
> 路径约定：Java 路径省略前缀 `app/src/main/java/com/RobinNotBad/BiliClient/`。

## 先读

| 文件 | 关键位置 | 为什么先读 |
| --- | --- | --- |
| `util/NetWorkUtil.java`（871 行） | 单例与拦截器 `:63-141`；请求方法族 `:264-368`；重试 `:379-419`；Cookie 写回 `:571-659`；域白名单 `:661-690`；请求头表 `:735-800`；TLS `:146-230` | 全部网络请求的唯一底座：单例 OkHttp + 手写跟跳 + Cookie 拦截器 + 超时 + 重试 + 脱敏 |
| `api/ConfInfoApi.java` | `WBI_KEY_TTL_MS:32`、`signWBI:62-92`、参数过滤/排序 `:96-120` | 所有 `wbi/*` 接口的签名；mixin key 缓存 30 分钟、`synchronized` |
| `api/PlayerApi.java` | `mediaHeadersFor:288-299`、`buildMediaCandidates:213-262` | 媒体请求头的**唯一出口**；可信域才带 Cookie，PCDN 一律不带 |
| `util/CookieGenerator.java` | `ensureCookies:24`、`getCookieString:53-75`、`generateBiliTicket:104`（HMAC 在 `:107`） | 设备 Cookie（buvid3/4/fp、bili_ticket），补登态与媒体头都依赖它 |
| `api/CookieRefreshApi.java` + `api/CookieRefreshResult.java` | 分类 `:102-112` / 枚举 `:24-56` | `-111` 是可重试的 csrf 失败、只有 `-101` 才是凭证失效，决定是否 `resetLogin` |
| `util/CookieRefresher.java` | `startPeriodicCheck:183-190`、`resetLogin:206` | 每小时检查；瞬时失败绝不 `resetLogin`（`:132-145`） |
| `api/CookiesApi.java` | `genBiliTicket:116` | 设备票据生成，改签名输入会影响所有域 |

## 允许改动

- 单个 api 类的新增/修正：URL、query 拼接、JSON 解析、错误提示文案。
- 重试次数/间隔的**设置项默认值**（不改语义）；日志级别与脱敏正则的补充（`:551-560`）。
- 新的只读 GET 接口（走 `getJson`，自动带 Cookie/重试）。
- 媒体候选的**日志与诊断**（不改 `buildMediaCandidates` 排序规则）。

## 禁止 / 慎改（红线）

1. **拦截器顺序与跟跳策略**（`:80-136`）：放宽 host 校验 = 带 Cookie 的请求可被任意域收取；收紧 = `b23.tv` 短链、Opus 网页抓取失效。
2. **`isBilibiliHost:661` / `isApiHost:680` 白名单**：把 CDN 域放进 `isApiHost`，被劫持的 CDN 返回 `Set-Cookie: SESSDATA=…` 就能整体覆盖登录态；Akamai 必须精确主机名（`:664-676` 注释）。
3. **WBI 签名与 mixin 缓存**（`ConfInfoApi:31-92`）：改参数过滤/编码/TTL → 全部 `wbi/*` 返回 `-403`，表现为"推荐/搜索/取流全空"；`calc_str` 含用户查询与密钥，不得打印（`:88`）。
4. **`webHeaders` 的 volatile copy-on-write 结构**（`:735-800`）：在 OkHttp 线程调 `refreshHeaders()` 会嵌套网络请求、递归占请求线程，拖慢所有接口。
5. **Cookie/csrf 同步**（`:643-649`）：去掉 = 所有写操作 `-111`；写错键 = `csrf` 与 Cookie 长期不一致。
6. **全局 TLS 栈**（`setOkHttpSsl:146-165`）：证书校验必须用系统 TrustManager，**不得 trust-all**（历史上就是这么漏的）；Conscrypt 只挂崩溃上报通道（`:186-230`），不做全局 `insertProviderAt`。
7. **日志**：URL/body 进日志前必须 `maskSensitiveData:554`；Cookie 只打印键名（`:616,640`），完整 Cookie 串不得落日志。
8. **`accountGeneration` 语义**（`:565-571`）：删掉或改成非原子自增，切号瞬间在途响应会把旧账号凭证合进新会话（TOCTOU，`:582-587`）。

## 必查回归清单（按波及面排序）

- [ ] 未登录 / 已登录 / 掉登录：`-101` 才登出；`-111` 只重试 + 刷新 csrf，不得清凭据（`CookieRefreshResult:30-36`）。
- [ ] 弱网/软失败：把 `API_RETRY_MAX_TIMES` 设 1 与 5 各试一次，返回 `text/html` 时仍能重试恢复。
- [ ] 短链 `b23.tv` 跳转（普通分享链接 + Opus 抓取）；跨域跳转在第二跳被拦截。
- [ ] 媒体头出域：播一个 PCDN 地址（`*.edge.mountaintoys.cn` / `*.mcdn.bilivideo.cn`），确认请求不带 Cookie；官方 CDN 带 Cookie。
- [ ] Cookie 轮换后写操作：点赞/投币/收藏/评论/发弹幕（-111 回归），切账号后旧请求不污染新会话。
- [ ] API≤22 设备 HTTPS（TLS1.1/1.2 + 系统信任）；崩溃上报 TLS 走 Conscrypt 且不影响 B 站 API。
- [ ] 日志脱敏：URL 里的 `csrf`/`wbi`、body 里的 `access_key/refresh_token`、`Set-Cookie` 内容。
- [ ] 断网冷启动：`isNetworkAvailable` 走本地判断，不因超时干等 8+16s（`:778`）。

## 结构要点（数据流）

1. 单例 `INSTANCE`（`:63`，`AtomicReference` 双检）一次构建：`followRedirects(false)`（`:81`）+ 手动跟跳拦截器（`:86-136`）+ `CookieSaveInterceptor`（`:137`，实现在 `:861-870`）+ `Inet4Selector`（`:65-77`）+ 8s 连接 / 16s 读 / 8s ping（`:139-141`）。
2. 跟跳只允许 https 且目标属于 `isBilibiliHost`（`:120`）；`b23.tv` 不跟，只回传 location 给调用方（`:111-115`）。
3. 请求入口：`getJson/getJsonNoCookie/getJsonPrivacy` 对连接 I/O 异常和识别为 doctype 的响应共用一份总尝试预算（含首次请求）；不调用自带重试的原始 `get`。原始 `get` 保持已有恢复行为并返回原响应体；`post/postJson` 不重试。
4. 重试参数来自设置项：`API_RETRY_MAX_TIMES`（默认 5）/`API_RETRY_INTERVAL_SECONDS`（默认 0.1s）；JSON 可指定较小的总尝试次数。
5. Cookie 写入域：有 `Domain` 属性时必须 `bilibili.com` 后缀匹配；无 `Domain` 时来源必须 `isApiHost`（`:680`）——CDN 域（hdslb/bilivideo/akamai）只用于媒体头与跟跳，**不许写会话**（`:597-610`）。
6. `bili_jct` 轮换时同步 SP `csrf`，与 Cookie 同锁写入（`:643-649`），否则写操作一律 `-111`。
7. 切号代际：请求发出时打 `accountGeneration` tag，回写前校验，丢弃旧账号的迟到 `Set-Cookie`（`:565-587`）。
8. 请求头表 `webHeaders` 是 volatile copy-on-write List（`:735-760`）；网络请求前用 `refreshHeaders()`（`:762`，含嵌套网络请求），**拦截器线程只能用 `updateWebHeaders()`**（`:794`）。

## 常见坑

- 1.2.4 事故：`-111` 被当成凭证失效，一次抖动就清空 `refresh_token` → 被迫重新扫码；现在归类 `CSRF_MISMATCH`（可重试）。
- 1.3.7：裁剪 ROM 拿不出 TLS1.2+AEAD，`SSLSocketFactoryCompat` 只能开协议开关救不了 → Conscrypt 只挂崩溃通道，别顺手加到全局 client。
- 拦截器里调 `ensureCookies` 会触发嵌套网络请求（`updateWebHeaders:794` 的上方注释 `:789-793`），这是"所有接口变慢"的隐蔽来源。
- 域名常量散落在各 api 类（无集中表），改域名要全仓搜 `api.bilibili.com` 等字面量。

## HTTP 请求追踪与日志脱敏（2026-12-18）

- 开关：实验室「HTTP 请求追踪」（SP key `dev_http_trace`，默认关闭；`NetWorkUtil.HTTP_TRACE`，运行期热切换）。关闭时最外层 `HttpTraceInterceptor` 只做一次 `volatile boolean` 判断后直接放行。
- 记录：`HTTP type=API/VIDEO_FETCH/DASH/CDN/THIRD_PARTY/OTHER id=<链路ID> #<重试序号> 方法 源站 -> status/ERR/CANCELED time=..ms dns/tcp/tls/firstHeaders=..ms redirects=N chain=[...] final=<最终源站> err=<异常类型>`。
- 覆盖：`NetWorkUtil` 全局客户端（API/视频取流/音频 CDN）、DASH（`IndexedTransport`/`DashPlaybackProxy`）、第三方源（`SourceHttp`/`LocalHlsProxy`/`HlsDownloader`）。同一请求的重试共享链路 ID，重定向次数/链路由跟跳拦截器写入同一追踪上下文（不改变跟跳/重试/Cookie 行为）。
- 隐私边界：不读取任何请求或响应正文；仅记源站，不记录路径、查询、片段及异常消息。未观测的耗时或重定向数记为 n/a，而不是 0。
- 脱敏：`LogSanitizer` 是唯一真相（`NetWorkUtil.maskSensitiveData` 也委托给它）；覆盖 `key=value`、`key%3Dvalue`、JSON `"key":"value"`、`Cookie/Set-Cookie/Authorization` 整行、`Bearer/Basic`、裸手机号；敏感键含 SESSDATA/bili_jct/csrf/access_key/refresh_token/token/sign/upsig/uparams/w_rid/appkey/Authorization 等，噪音键（WBI 指纹）替换为 `…`；URL 另做 userinfo/长度限制。
- 有界缓存：`Logu` 仅结构化 HTTP 事件进入可导出内存环，保留至多 400 行 / 64KB（脱敏后入环），逐出最旧；`app-log.txt` 仍 1MB 重建；单行最多 4000 字符。
- 导出：实验室「导出诊断日志」（`LogExportActivity`）把 `Logu.ringSnapshot()` 写 cache/terminal 临时文件经 FileProvider 分享，或退回纯文本分享；不自动上传。日志进入环/文件/logcat 之前统一脱敏。
- 回归：`LogSanitizerTest`、`HttpTraceTest`、`HttpTraceInterceptorTest`（正常/失败/取消/302/媒体不读 body/开关关闭无操作）。

## HiWear 手动只读公告（#264 拆分第一阶段）

- 来源是 HiWear 的公开公告帖，保留 Q100（@qqcumber100）的公告模板、字段和作者名单（原始账号名精确匹配；正文自报署名仅作展示）。手动入口在「关于 → 手动查看 HiWear 公告」；进入页面不会联网，必须点击加载或刷新。此匿名读取流程没有启动检查、自动弹窗、登录要求、点赞、附件自动下载、自动打开链接或会话保存。
- 专用匿名 HTTPS 客户端：只发送指定主题的 `getThread` 读取请求，使用 `CookieJar.NO_COOKIES`，不共享 B 站凭据或请求头，不跟随重定向，不重试拒绝，也不修改全局 TLS 信任。老系统如果不信任服务端证书，显示普通加载失败而不是降低校验强度。真实旧系统远端握手需单独验证。
- 每次最多一个元数据请求 + 三个尾部分页，每页 20 楼；每响应解压后最多 128 KiB，每条正文最多 8192 字符，展示最多 6 条。存在扫描/展示上限时明确提示有限范围；不是完整论坛档案。拒绝、无效响应和超限响应不会伪装成成功。只展示纯文本。
- 同一时间一个在途加载。退出或进入后台会取消当前加载、废弃回调；取消网络传输在现有后台线程池进行。有限超时，无常驻新线程、自动刷新、凭据、日志内容或全文 Intent。
- 合成回归使用本地内存拦截器，验证请求边界、拒绝、取消、方圆屏手动点击、返回、滚动和高缩放。真实论坛内容、登录和附件不在本阶段自动化范围。

## HiWear 账号与公告附件（#264 拆分第二阶段）

- 匿名阅读不变。「HiWear 账号与已保存附件」是独立入口，进入不会发起远端请求。只有显式登录、查看个人资料、点赞、取消赞或操作附件才使用账号专用客户端，绝不携带 B 站 Cookie。密码和验证码仅用于当前交互；「记住登录」与「信任此设备」是两个单独的、默认关闭的选项，不自动选择二步验证方式。
- 符合条件且明确授权保存的会话只放在应用私有的 `no_backup` 区域。设置的普通备份、完整备份及导入均排除 HiWear 身份；退出账号清除本机会话。不会报告未确认的远端退出或替换会话的成功回调。
- 「查看公告附件」只接受同一论坛公告身份（原帖、楼层、作者、公告编号）与论坛原生附件元数据。每次由用户选择查询或下载；单项最多 128 MiB。完成的文件保存在应用私有目录中，可在历史记录中手动另存或分享；原文件不会因另存取消或目标提交失败被删除。不自动安装 APK、打开文件或申请额外权限。
- 附件名以保留后缀 `.part` 结尾时，新下载改用 `.part.download`（超出文件名长度上限则回退至附件编号）。已有未完成文件仍不列入历史，也不会被改名或覆盖。另存只接受可由本用户的包管理器确认归属的外部文件提供方；同应用、同 UID、带用户前缀、编码歧义或无法解析的目标一律拒绝，原件保留。
- 回归使用合成论坛响应和本机文件/回环；API 19/21/28 与 Standard 设备套件要求真实控件、备份过滤、取消、独立测试 APK 的文件提供方及原始截图。截图记录系统识别的物理屏形和用户选择的布局，圆形设备即便强制方形也必须验证文字四角和触点均在物理圆内。**设备能力是否实际通过以对应提交的 CI 为准**；这不证明真实服务、账号、外部存储提供方或 OEM 分享目标可用。

## HiWear 公告列表与提醒（#283）

- 菜单和 Qookie 的「公告」打开近期列表。与关于页共享匿名读取通道及请求上限，每次最多扫描 60 楼，每页展示 6 条。仅手动点击「更早公告」才继续向前翻，最多覆盖 2000 楼。未读数按当前批次显示。即使已登录，也不会把 HiWear 或 B 站凭据发给公开查询。原文只在显式点击后按已验证的数字帖子 ID 生成论坛地址。
- 「设置 → 通知与后台 → 公告弹窗提醒」默认开启。进入推荐页和主菜单时检查，成功后等待 6 小时，失败后等待 30 分钟，忙碌及取消均不写入时间。切换页面撤销在途请求，关闭开关同时清除待弹内容。无定时后台任务。
- 仅最新未读的重要公告弹窗，次要公告显示入口提示。未知、空白或重复类型不弹窗。待展示内容最长保留 6 小时；关闭开关即清除。仅前台点击确认才按论坛发布账号和公告编号记读，提醒时间与阅读状态不随设置备份迁移。
- 列表左滑或点「我的」进入现役账号页。头像只允许论坛头像目录，匿名读取最多 256 KiB，核验图片类型及尺寸后显示。资料与详情点赞需要有效账号。点赞会先以当前会话核对该楼层身份及点赞状态，再提交一次指定方向的操作。换号、取消或离开后，旧回调无法向新页面提交结果。已发出的服务端操作无法保证撤回。
- 正文中的外部文件需单独点击才匿名下载。只允许校验通过的 HTTPS 文件直链，禁用代理和跳转，校验解析地址后复用私有附件保存流程。识别到的分享页只提供复制，直链也提供复制兜底（不在 App 内解析分享服务、跟随重定向或下载未知格式）。支持的直链保存还需匹配声明 MIME 和内容格式；ZIP 类文件检查有界中央目录及相应容器标记，不解压、不启动文件，格式检查不保证文件真实性。历史记录支持显式另存、分享，进度按已接收字节估速，已知总长时显示百分比。

历史公告可在当前批次逐页浏览、显式加载更早批次，并沿此前已访问的有界游标返回较新批次（保留页位置，不在手表内存缓存最多 2,000 楼的完整正文）。返回可能重新匿名请求同一楼层范围；失败保留现有列表，不清除已读。自动检查仍只扫描最近有界批次。白名单继续使用既有精确论坛作者；未经可信稳定账号身份核实，不把任意大小写拼写作为新可信身份。没有扩大系统/全局信任根，真实论坛与旧设备 TLS 握手待实机确认。

## 相关文档

- `../decisions-tls-backport.md`（TLS 回移决策与验证记录）
- `../architecture/risk-map.md`、`../architecture/data-flow.md`（登录态/更新/崩溃上报数据流）
- `../更新日志.md`（1.2.3 / 1.2.4 / 1.3.7 网络相关根因）

## HiWear 账号独立通道

「我的」沿用 Q100 原公告入口的显式登录/两步验证弹窗与退出确认；每条公告的附件页仍可使用原有页内账号控件。两者必须共同使用 `hiwear/HiwearForeground` → `HiwearSessions` 和同一个 `no_backup/hiwear/session-v1`，不能另建 Cookie 罐或从备份恢复凭据。用户名/邮箱、密码、两步验证码不进入 Activity 保存状态；退出页面或取消未确认登录时清除当次敏感输入。记住本机登录和两步验证后信任本机是独立可选项，初始均关闭。

仅显式账号的 login / logout / getUserInfo POST 沿用 Q100 的固定客户端标识、同源 Referer、HTTP/1.1 与 12s 连接、18s 读取、40s 总限。仍固定 HTTPS `bbs.hiwear.net/forumcopilot.php`，不恢复受信根扩展、IPv4-only 过滤、重定向、重复 POST、原始服务端错误文字或更大的响应上限；公开公告、附件和点赞请求策略不变。登录只接受严格成功标志、当前有效 Cookie 和服务端返回的用户名；服务端提供的合法用户 ID 可用于资料查询，但资料响应仍要与当前账号匹配。两步验证仅接受已提供的验证码方式；旧版省略 type 时仅识别 exact 已知验证码 ID，不把通行密钥、推送或未知方式当验证码。

真实 HiWear 服务、证书链、物理小屏及输入法仍需用合法测试账号在用户设备手动复验；普通 CI 不连接真实服务、不使用账号或凭据。
