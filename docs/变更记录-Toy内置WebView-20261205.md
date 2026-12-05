# 变更记录：Toy 走内置 WebView（2026-12-05）

## 背景

用户要求「参考 PiliPlus，用设备 WebView 游玩 Toy，不跳转浏览器」。

调研结论（PiliPlus `lib/pages/webview/view.dart`、`lib/utils/app_scheme.dart`、`lib/utils/login_utils.dart`）：

- PiliPlus 没有 Toy 专用代码。Toy 卡片（`LINK_CARD_TYPE_EVA3_TOY`）只取 `info.jump_uri`，
  交给 `PiliScheme.routePushFromUrl()`；不认识的 B 站路径最终落到通用 `/webview` 页。
- 通用 WebView 页用 `flutter_inappwebview`（底层就是系统 WebView），设置 JS / DOM storage /
  混合内容；登录时把账号 Cookie 逐条写进 WebView 的 `CookieManager`。
- 「不跳浏览器」的关键是注册 `WebViewClient`/`shouldOverrideUrlLoading`，只把非 http(s) 深链交给外部。

本仓库现状（改动前）：

- `OpusParagraph.analyzeLinkCard()` 没有 `LINK_CARD_TYPE_EVA3_TOY` 分支，Toy 卡片 `content=null`，
  段落被直接跳过（等于看不见）。
- 所有网页链接走 `LinkUrlUtil.handleWebURL()` → `Intent.ACTION_VIEW`，必定弹系统浏览器。
- 仅 `CaptchaWebViewActivity` 用过 WebView（极验，专用壳）。

## 改动

| 文件 | 改动 |
|---|---|
| `activity/WebViewActivity.java`（新增） | 通用内置网页页：顶栏返回、细进度条、加载失败重试、系统 WebView 不可用指引页、`target=_blank` 接回当前页、下载交给系统 |
| `res/layout/activity_webview.xml`（新增） | 顶栏（pageName + TextClock）+ FrameLayout（WebView / 进度条 / 错误文案） |
| `util/WebViewCookieSync.java`（新增） | 打开网页前把 `CookieGenerator.getCookieString()` 写到 `.bilibili.com`；退出登录/凭证失效时 `clear()` |
| `util/TerminalContext.java` | 新增 `enterWebViewPage(context, url[, title])` 集中跳转入口 |
| `util/LinkUrlUtil.java` | 新增 `isToyUrl()`；`handleWebURL()` 命中 Toy 地址时走内置 WebView |
| `model/OpusParagraph.java` | `LinkCard` 增 `linkCardType`；解析 `card.eva3_toy.info` 的 `title/poster/stat_text/up.name/jump_uri` |
| `adapter/article/OpusContentAdapter.java` | Toy 卡片点击进内置 WebView，其它卡片保持原跳转 |
| `activity/user/MySpaceActivity.java`、`util/CookieRefresher.java` | 退出登录 / 凭证失效时清 WebView Cookie |
| `AndroidManifest.xml` | 注册 `WebViewActivity`（`exported=false`、`Theme.NoSwipe.AppCompat`、硬件加速） |

## 关键实现点

1. **入口两条**：Toy URL 规则（`www`/`m`/裸 `bilibili.com` 且 path 以 `/toy/` 开头）覆盖评论、富文本、
   `b23.tv` 短链（重定向回调会再次进 `handleWebURL`）；Toy 卡片按类型直接进 WebView，不依赖 URL 形态。
2. **不跳浏览器 / 不退出内置页**：必须设 `WebViewClient`；`handleUrl()` 只放行 `http/https/about/data/blob` 留在 WebView；
   `intent://` 优先取内部 http(s) 或 `browser_fallback_url`，目标是 `tv.danmaku.bili` 且无网页兜底时只提示不跳走；
   `bilibili://browser?url=` 取内层地址，`bilibili://root` 视为登录/操作完成并回到原页面，
   `bilibili://login` 落到 passport 网页登录，video/space/live/toy 尽量还原成网页地址，其余深链只提示；
   已知 bug：初版把 `bilibili://` 统一交给系统，Toy 内点登录会被带到 B 站 App/浏览器（用户反馈「登录的时候会直接退出来」），已按上述分流修复。
3. **登录态**：WebView 的 Cookie 是独立存储，同步前 Toy 页会显示未登录。只写 B 站域，
   不把账号 Cookie 带给第三方页面；隐私模式下 `getCookieString()` 本就不带登录 Cookie。
4. **window.open**：`setSupportMultipleWindows(true)` + `onCreateWindow` 用临时 WebView 接住目标地址，
   再载入当前页，避免新窗口/浏览器。
5. **兜底**：系统 WebView 缺失（部分手表/精简 ROM）时显示指引页与「打开系统设置」，不闪退；
   该场景沿用 `CaptchaWebViewActivity.isWebViewAvailable()` 的探测口径。
6. **返回**：顶栏点击与 `onBackPressed` 都先退网页历史，再退页面；`back_disable` 仍作用于最后一级。

## 安全边界

- WebView 不开 `addJavascriptInterface`，关 `allowFileAccess/allowContentAccess/allowFileAccessFromFileURLs`。
- Cookie 只在 `bilibili.com` 域写入；`isToyUrl` 也限定 B 站域名，第三方 `/toy/` 不会进内置页。
- 外部 scheme 只通过显式 `ACTION_VIEW`/`Intent.parseUri` 打开，不自动放行任意深链。

## 验证

- `./gradlew :app:testDebugUnitTest`：**362 例 0 失败**（新增 12 例）
  - `OpusParagraphToyCardTest`（2）：Toy 卡片字段名、无 `jump_uri` 不可点
  - `LinkUrlUtilToyUrlTest`（2）：Toy/非 Toy/第三方域名/空串
  - `WebViewCookieSyncTest`（3）：多 host 写入、`%2C` 原样保留、非法 pair 丢弃
  - `WebViewActivityNormalizeTest`（5）：补协议、`bilibili://browser/?url=` 解包、Toy 深链还原、未知深链
- `./gradlew :app:assembleDebug`：**PASS**
- `./scripts/check-tests.sh` / `check-repo.sh`：**PASS**
- **真机（PJZ110，用户复测）：PASS**——Toy 卡片进入内置页、页内登录不再退出，用户确认测试通过。
- **手表：NOT RUN**（手表未连 adb）；Toy 页在圆屏/小屏上的 JS/WebGL 表现、登录态与 `window.open`
  仍需在手表上单独验一次。

## 已知限制 / 未覆盖

- **动态流里的 Toy 卡片**未解析：`DynamicApi` 目前不处理 `link_card`，本次只覆盖 opus/专栏正文；
  如果动态里也出现 Toy，需要另行动态模型/渲染改造。
- 未实现文件选择器（上传本地文件）、全屏视频（`onShowCustomView`）与 JS 弹窗定制；Toy 当前不需要。
- 下载链接交给系统浏览器/下载器（这是唯一会离开 App 的动作）。
- 部分手表没有可用 WebView，或 Chromium 版本过旧不支持页面所需 WebGL；属设备限制。
- 未验证：Toy 页的横屏/全屏、音频自动播放、需要摄像头/麦克风的作品（登录已由用户复测通过）。

## 回滚

删除 `WebViewActivity` + 布局 + manifest 条目 + `WebViewCookieSync`，并还原 `LinkUrlUtil`、
`OpusParagraph`、`OpusContentAdapter`、`TerminalContext` 与两处 Cookie 清理调用即可；
无数据库/SP 迁移，无签名/包名/ABI 变化。
