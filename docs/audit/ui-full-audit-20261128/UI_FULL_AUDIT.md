# 全项目 UI 巡检报告（UI_FULL_AUDIT）

> 任务：Re-BiliTerminal 全量 UI 巡检 + 圆屏手表 / 方屏手表 / 词典笔 / 手机四形态适配审计。
> 基线：`feature/md3-visual-and-round-ui` @ `2b7b94d`（工作区另有并行窗口的「视觉深度美化」未提交改动，与本报告无关）。
> 方法：静态盘点（Manifest/布局/adapter）＋ 本机 macOS 模拟器实测（4 个独立 AVD）＋ 项目自带 UI 冒烟（UiSmokeTest / RoundLayoutDeviceTest）＋ 截图目检。
> 证据：截图与 JUnit XML 在 `build/audit-20261128/`（构建产物目录，不入库）；实测记录见同目录 `UI_TEST_RESULTS.md`。
> 说明：**本机没有真机、也没有 x86 模拟器**（Apple Silicon 只能跑 arm64 镜像）；播放链路受 arm64 缺 ijk 原生库限制，见 §四。

## 一、结论摘要

| 维度 | 结论 |
|---|---|
| 页面覆盖 | Manifest **113 个 `<activity>` + 2 个 alias**、**24 个 Fragment**、**162 个布局**、**22 个自绘/定制控件**全部登记（§二）；本轮设备实测覆盖其中约 40 个页面/状态（§三、UI_TEST_RESULTS） |
| 自动化 | 项目自带冒烟在**圆表 15/15、方表 15/15、小屏手机代理 15/15** 全部 PASS（0 failure、0 error；Wear 跳过旋转用例） |
| 崩溃 | 巡检期间除「短视频页起播」在 arm64 模拟器上必现的 `UnsatisfiedLinkError: libijkffmpeg.so`（环境限制，基线包同样复现，见 UI_TEST_RESULTS §5）外，**应用进程 0 崩溃**；系统侧仅 GMS/SystemUI 自身异常 |
| 主题 | 换色（粉→紫→粉）即时全局生效；圆屏/方屏共享同一套 token，无新旧混用冲突 |
| 发现 | P1 ×2（其中 1 个已修、1 个待产品决策）、P2 ×1（已修）＋若干 P3/记录项；详见 §五 |
| 未验证 | 播放器实际播放（arm64 模拟器无 ijk v8a）、真实词典笔真机、标准手机宽度(411dp)真机级回归、API 19–22 —— 均标 `NOT RUN / BLOCKED` |

## 二、页面完整清单（底册）

### 2.1 Activity（113 个 + 2 alias，按子包）

> 除标注 `exported` 的 2 个外全部 `android:exported="false"`；除 `PlayerActivity`（`configChanges` 含方向）外全部 `screenOrientation="locked"`（跟随 `ui_landscape` 开关锁竖/横）。
> “布局”列：`→继承` 表示无自己的 `setContentView`，复用基类布局。

| 子包 | 页面（布局） |
|---|---|
| `activity/`（15） | SplashActivity（`activity_splash_new/splash/preview` 三选一，exported）、MenuActivity（`activity_menu`）、GetIntentActivity（无布局，exported 外链路由）、CalculatorActivity（`activity_calculator`）、CatchActivity（`activity_catch`，`:crash` 进程）、DialogActivity（`activity_dialog`）、TutorialActivity（`activity_tutorial`）、ListChooseActivity（`activity_simple_list`）、ShowTextActivity（`activity_simple_text`）、CopyTextActivity（`activity_copy`）、ImageViewerActivity（`activity_image_viewer`）、DownloadActivity（`activity_download`）、EchoCaveActivity（`activity_echo_cave`）、EmoteActivity（`activity_emote`）、InteractionDebugActivity（`activity_interaction_debug`） |
| `article/`（1） | OpusInfoActivity（`activity_simple_viewpager`） |
| `dynamic/`（5） | DynamicActivity（`→继承 RefreshMainActivity`）、DynamicInfoActivity（`activity_simple_viewpager`）、TopicDynamicActivity（`→继承 DynamicActivity`）、VoteActivity（`activity_vote`）、SendDynamicActivity（`activity_send_dynamic`） |
| `live/`（3） | LiveInfoActivity（`activity_live_info`）、FollowLiveActivity（`→继承 RefreshListActivity`）、RecommendLiveActivity（`→继承 RefreshMainActivity`） |
| `message/`（4） | MessageActivity（`activity_message / activity_message_legacy` 二选一）、MessageSettingsActivity（`activity_simple_refresh`）、NoticeActivity（`→继承 RefreshListActivity`）、PrivateMsgActivity（`activity_private_msg`） |
| `player/`（3） | PlayerActivity（`activity_player / activity_player_legacy` 二选一）、AudioPlayerActivity（`activity_audio_player`）、AudioQueueActivity（`activity_audio_queue`） |
| `privacy/`（3） | CalcSettingsActivity（`activity_calc_settings`）、AgreementActivity（`activity_agreement`）、PrivacyLockSettingsActivity（`activity_privacy_lock`） |
| `reply/`（2） | WriteReplyActivity（`activity_write_reply`）、ReplyInfoActivity（`activity_simple_refresh`） |
| `search/`（1） | SearchActivity（`activity_search`） |
| `settings/`（30） | SettingMainActivity、SettingUIActivity、SettingMenuActivity、SettingPlayerChooseActivity、SettingTerminalPlayerActivity、ThemeColorActivity、AboutActivity、SettingSearchActivity、UpdateActivity、UpdateLogActivity、SetupUIActivity、IntroductionActivity、UIPreviewActivity、SpecialLoginActivity（`activity_login_special`）、LoginActivity（`activity_simple_viewpager`）、CaptchaWebViewActivity、AppAuthActivity、AccountSwitchActivity、SortSettingActivity / SearchSortActivity / SettingQualityActivity（`activity_simple_list`）、TestActivity，以及继承 RefreshListActivity 的 DownloadStorageSettingsActivity、NotificationBackgroundSettingsActivity、PrivacySecuritySettingsActivity、RecommendSearchSettingsActivity、SettingInfoActivity、SettingLaboratoryActivity、SettingPrefActivity、SettingRepliesActivity 等（`activity_simple_refresh`） |
| `source/`（5） | SourceSearchActivity / SourceDetailActivity / SourceMatchActivity / SourceListActivity / SourceImportActivity（`activity_source_*`） |
| `user/`（20） | UserInfoActivity（`activity_simple_viewpager`）、MySpaceActivity（`activity_myspace`）、CoinLogActivity / ExpLogActivity / LoginRecordActivity（`activity_simple_refresh`）、EditProfileActivity / EditUserInfoActivity / EditSignActivity、VipActivity、CreativeCenterActivity、FollowingBangumisActivity / FollowUsersActivity / HistoryActivity / MedalWallActivity / WatchLaterActivity（`→继承 RefreshListActivity`）、favorite/FavoriteFolderListActivity、favorite/FavoriteVideoListActivity、favorite/FavouriteOpusListActivity、favorite/FavoriteFolderEditActivity、favorite/FavoriteFolderCreateActivity（`activity_favorite_folder_edit`） |
| `video/`（21） | RecommendActivity、BangumiActivity（`activity_bangumi`）、BgmSubjectActivity（`activity_bgm_subject`）、VideoInfoActivity（`activity_simple_viewpager`）、HotSearchActivity / PopularActivity / PreciousActivity / RankingActivity / TimelineActivity（`→继承 RefreshMainActivity`）、NoteActivity、QualityChooserActivity / MultiPageActivity / LocalPageChooseActivity（`activity_simple_list`）、JumpToPlayerActivity（`activity_player_jump`）、shortvideo/ShortVideoPlayerActivity（`activity_short_video_player`）、local/LocalListActivity（`activity_simple_main_refresh`）、local/DownloadListActivity、collection/CollectionInfoActivity、series/SeriesInfoActivity、series/UserSeriesActivity（`→继承 RefreshListActivity`）、AddFavoriteActivity（`→继承 RefreshListActivity`） |
| alias（2） | `.LauncherDefault`→SplashActivity（默认图标入口）、`.LauncherCalculator`→CalculatorActivity（伪装模式，运行时启停） |

### 2.2 Fragment（24 个）

`RefreshListFragment`、`VideoInfoFragment`、`BangumiInfoFragment`、`VideoRcmdFragment`、`OpusInfoFragment`、`DynamicInfoFragment`、`ReplyFragment`、`SearchFragment` + 5 个搜索分类子页（Video/Article/Bangumi/Live/User）、`UserVideoFragment`/`UserArticleFragment`/`UserDynamicFragment`、登录三件套（Password/QR/SMS）、`ShortVideoFeedFragment`、`EmoteFragment`（内部类）、`ShareToMsgDialog`（BottomSheet）。

### 2.3 布局与控件

- **162 个布局**（`activity_` 71 / `cell_` 68 / `fragment_` 10 / `item_` 5 / `dialog_` 4 / `view_` 3 / `button_` 1）。
- **无任何形态限定符目录**（无 `layout-round` / `layout-land` / `values-swXdp`）；圆屏/方屏/横屏差异全部在 Java 运行时处理（`ScreenProfile` + 各页分支）。本轮新增 `docs/audit/` 之外的 `layout-sw360dp/` 是并行窗口的改动，不属于本基线。
- 自绘/定制控件 22 个：`AmbientBackground`、`BiliCardView`、`ColorPickerView`、`CustomListView`、`HighEnergyProgressBar`、`MarqueeTextView`、`PhotoViewpager`、`PlayerChipStyle`、`RadiusBackgroundSpan`、`RatioImageView`、`ReChip`、`ReSegmentedButton`、`RotaryNestedScrollView/RecyclerView/ScrollView`、`TextClock`、`recycler/*`（含 `RoundRecyclerInset`）、`CustomGridManager`、`CustomLinearManager`。

### 2.4 导航结构与入口

- 菜单 `MenuActivity` 是枢纽（`btnNames` LinkedHashMap，顺序即启动首页语义）：推荐 / 番剧 / 短视频 / 热门 / 热搜 /（入站必刷·排行榜·直播·时间线默认关）/ 搜索 / 动态 / 我的 / 消息 / 缓存 / 设置 / 退出；未登录首位插「登录」，并移除 动态/我的/消息。
- 启动链：alias → `SplashActivity`（隐私锁 → 首启向导 → 恢复栈 → 菜单第一项/启动首页）。
- 详情/搜索/历史/收藏等二级页全部 `new Intent` 跳转，无路由框架；`PlayerActivity` 是唯一多入口（在线/番剧/直播/本地/第三方/短视频）。

### 2.5 弹窗/菜单/底部面板清单（按业务域，统一出口 `AdaptiveDialog`）

- 启动：免责声明（DialogActivity）、崩溃上报说明、播放说明、更新确认（UpdateManager）、崩溃上报（CrashReportUtil）。
- 设置：设置项确认（SettingsAdapter）、形态三态选择（SettingUIActivity）、登出确认（AccountSwitchActivity）、伪装切换（PrivacyLockSettingsActivity）。
- 视频/番剧：投币/收藏/稍后再看（VideoInfoFragment / BangumiInfoFragment）、卡片长按（VideoCardAdapter）、缓存删除确认（DownloadListActivity / LocalListActivity）、收藏排序/管理（FavoriteVideoListActivity）。
- 播放器/音频：清晰度/选集（QualityChooserActivity / MultiPageActivity / ListChooseActivity）、音量增益（VolumeGainPanel）、更多面板（PlayerActivity）。
- 消息/评论/动态：分享到私信（ShareToMsgDialog BottomSheet）、私信会话/发送（PrivateMsgActivity）、评论操作（ReplyAdapter）、放弃编辑确认（SendDynamicActivity）、清空搜索历史（SearchActivity）。
- 通用：`ListChooseActivity`（单选/多选）、`AdaptiveDialog` 列表/消息/输入三种形态（圆屏几何在 `applySize()` 反解）。

## 三、四形态实测覆盖（逐页截图见 UI_TEST_RESULTS）

| 形态 | 设备/参数 | 覆盖页面（实测） |
|---|---|---|
| 圆屏手表 | AVD `AuditRound` 384×384@320dpi，Wear OS 3 API30，`FLAG_ROUND` | 首启向导（含开关/输入/确认）、免责声明、崩溃上报说明、教程、推荐（滚动）、主菜单（全 15 项）、番剧（4 页签+横滑）、搜索结果+输入法+翻页提示、视频详情（封面/UP/合集/标签/简介/播放按钮）、选择播放器、内置播放器设置、缓存页空态、热搜、设置主页（全分组）、界面设置（含三态对话框）、主题配色（换色+恢复）、界面预览、更新日志、退出确认、长按顶栏；自动化冒烟 15 用例（菜单/推荐/番剧/番剧详情/视频详情/搜索/下载/设置/音频队列/收藏夹/旋转跳过） |
| 方屏手表 | AVD `AuditSquare` 412×502@320dpi，Wear OS 3 API30 | 首启向导、登录二维码、特殊登录、免责声明、崩溃上报说明、教程、推荐、主菜单（2 列）、热搜（正常）、更新日志、自动化冒烟 15 用例 |
| 词典笔 | ① AVD `DictPen` 1440×540@320dpi（原生横屏，API36）② 横屏代理：`AuditSquare` + `wm size 824x540`（412×270dp，**近似**，真实笔端约 720×270dp） | ① 首启向导（竖排旋转态）、免责声明；② 横屏首页、主菜单（2 列铺满）、搜索页+输入法弹出/收起、热搜（可读）、分类 chips 一行排开 |
| 手机 | ① 小屏代理：`AuditSquare` + `wm size 824x1004`@420dpi（314×382dp，**近似**）② 项目 CI 的 standard-phone（x86，Actions，本轮 `NOT RUN`） | ① 首页、热搜、自动化冒烟 15 用例；② 未跑 |

## 四、设备适配现状与限制

1. **圆屏适配体系**（`ScreenProfile` / `RoundGeometry` / `RoundRecyclerInset`）按 `docs/parallel-ui-refactor/round-ui-contract.md` 工作正常：内容列 280px、首尾安全内缩、列表贴弧滚动、顶栏动作留原位（v4 取舍）。本轮仅发现 1 个页面级布局缺陷（热搜，§五 P1-A）与 1 个对话框列表视口问题（§五 P2-C）。
2. **方屏**与圆屏共享 token/几何（无圆内缩），宽度 206dp 下热搜等列表可读；菜单/首页留白正常。
3. **词典笔（原生横屏）关键结论**：应用自身**没有原生横屏检测**。API36 实测：所有页面被 `BaseActivity`/`PlayerActivity` 锁成 `PORTRAIT`，在 1440×540 面板上整屏旋转 90°（540×1440 竖条）。若笔端系统层强制横屏（部分词典笔 OS 会），则 `screen_landscape`（prefs 派生）仍为 false，1.4.2 的播放器紧凑层**不会触发**——这正是历史反馈「控件互相压叠」在真机可能复现的根因。修复 D 已让紧凑层改看**实际窗口方向**；「默认方向」属产品决策，见 §五 P1-B。
4. **手机基线**：`ui_landscape=false` 时锁竖屏是既定行为；标准手机宽度（约 411dp）本轮无真机级回归，依托 CI `ui-smoke（standard-phone）`。宽 360dp 阈值相关的紧凑卡片（`FavoriteVideoListActivity` / `LocalVideoAdapter`：`screenHeightDp<420 || screenWidthDp<360`）只在小屏/手表命中，手机不受影响。
5. **播放链路**：本机 arm64 模拟器无 `libijkplayer` v8a（AGENTS §2 / 圆屏变更记录 §4.6），播放页在任何 AVD 上都无法起播——播放器 UI/弹幕/手势本轮 `BLOCKED`，仅做静态核查（含修复 D）。CI `ui-smoke` 明确不含播放页（真机回归项）。
6. **系统字体缩放 / 深浅色**：深浅色按项目决策只有深色；字体缩放未单独跑（`ui_padding`/`dpi` 设置已验证生效路径）。`NOT RUN`。

## 五、问题清单（分级 / 位置 / 状态）

| 编号 | 级别 | 问题 | 设备/证据 | 位置 | 状态 |
|---|---|---|---|---|---|
| P1-A | P1 | **热搜行标题被挤成单字竖排**：384 圆屏内容宽 140dp，行内固定元素（rank 36dp + 徽标 21dp + 热度 ~39dp + 边距）占满，`keywordText` 实测仅 **12px 宽**，标题一字一行并被 `..` 截断，热搜页信息不可读 | 圆表截图 `round/70-hotsearch.png` + a11y bounds（keyword 206..218） | `res/layout/item_hot_search.xml`、`adapter/video/HotSearchAdapter.java` | **已修**（新增 `item_hot_search_compact.xml`；内容宽 <180dp 时两行布局，标题独占整行 3 行上限。方表/手机不命中，布局不变） |
| P1-B | P1（部分修复，方向默认仍待决策） | **原生横屏设备被锁竖屏**：词典笔（原生横屏）上整个应用旋转 90°，所有页面变 540×1440 竖条；且 prefs 派生的 `screen_landscape` 使播放器紧凑层在系统强制横屏时不触发 | DictPen（API36 1440×540）截图 `dictpen/10..12` | `activity/base/BaseActivity.java:141`（`ui_landscape` 锁向）、`activity/player/PlayerActivity.java:679` | **已修**：①紧凑层改按实际窗口方向（修复 D）；②界面设置新增「横屏模式」开关，补齐 `ui_landscape` 缺失的设置入口（修复 E）——词典笔用户可一键让全应用横屏。**默认方向（是否自动判定原生横屏）仍待产品决策** |
| P2-C | P2 | **圆屏三态「屏幕形态」对话框列表视口只有 ~91px**：一屏恰好一行，看不出下面还有「强制圆屏/强制方屏」，需盲滑 | 圆表截图 `round/37..38` + a11y（dialog_list 132..223） | `util/AdaptiveDialog.java`（`applySize` 圆屏几何 + `ChoiceAdapter` 行高） | **已修（缓解）**：圆屏选择行压到 36dp、radio 收窄 28dp、正文 12sp，第二行露出一截作为滚动提示；视口高度受内接圆几何硬约束，未扩大 |
| P2-B | P2 | **首启向导不按设备形态预置「圆屏适配」开关**：圆表新用户默认关，直接「确认」即一路方屏布局 | 圆表首启截图 `round/10..14`（开关初始 OFF） | `activity/settings/setup/SetupUIActivity.java:35` | **已修**（默认值取 `ScreenProfile.isRoundScreen(this)`；已存过值含显式关闭时不覆盖） |
| P3-D | P3 | `DialogActivity`（免责声明/播放说明）正文 ScrollView 无渐隐提示，圆屏上 134px 视口硬切 | 圆表截图 `round/01`、`round/65` | `res/layout/activity_dialog.xml`（`dialog_scroll`） | 记录，未改（避免为提示引入新视觉，P3 可选） |
| P3-E | P3 | 页签行超宽被视口直线裁切（番剧 4 页签、更新日志 4 版本）：`HorizontalScrollView` 可横滑，但第三/四项半截、无渐隐 | 圆表/方表截图 `round/48-49`、`square/16` | `res/layout/activity_bangumi.xml`、`activity_update_log` | 记录（设计内「横向内容可滚动」，仅提示感弱） |
| P3-F | P3 | 圆表设置行标题被省略（「内置播放…」）：单行省略是 DESIGN 既定规则 | 圆表截图 `round/28` | `adapter/SettingsAdapter` 行布局 | 接受（不改） |
| P3-G | P3 | 崩溃上报说明弹窗在圆表上「知道了」按钮折成两行 | 圆表截图 `round/01`、`round/20` | `util/AdaptiveDialog` 按钮区宽度 | 记录（圆屏卡片 262px 的宽度极限，改文案或按钮字号会牵动全局） |
| P3-H | P3 | `UiSmokeTest` 截图偶发纯白（537B PNG：`menu.png`、`bgm-detail*.png`、`audio-queue-recreated.png`）——截图时机抖动，非产品缺陷 | `build/audit-20261128/round/ui-shots/` | `src/androidTest/.../UiReportListener` | 记录（测试管线质量，不影响断言） |
| P3-I | P3 | 横屏代理下主菜单仍是 2 列（3 列需要 `ui_landscape` 开关），宽屏留白偏多 | `dictpen/22-landscape-menu.png` | `activity/MenuActivity.java:176`（列数读 pref） | 记录（跟随现有 pref 口径，不按实测宽度改列） |

> 未发现 P0（无页面打不开/崩溃/关键按钮不可点）。圆屏上「第二行滚入底弧」「首卡贴安全区」均为设计行为（`DESIGN.md` 圆屏安全余量口径），不计缺陷。

## 六、回归与验证（详见 UI_TEST_RESULTS.md）

- 静态：`git diff --check`；四形态截图与 XML。
- 编译：基线（HEAD 清洁树）`assembleDebug + assembleDebugAndroidTest -PemuArm64` 通过；修复后隔离副本重建通过。
- 单测：全量 JVM 单测 264/264 通过（修复前基线 264/264 亦通过；修复后隔离副本复跑见测试报告）。
- 自动化：圆表/方表/小屏代理各 15 用例 PASS（0 fail / 0 error）。
- 修复回归：见 `UI_FIX_LOG.md` §验证。

## 七、未验证项（如实）

| 项 | 原因 | 状态 |
|---|---|---|
| 播放器起播画面 / 弹幕 / 手势 / 清晰度切换 | arm64 模拟器无 ijk v8a（lib 不可重建） | `BLOCKED`（真机/CI x86 复测） |
| 真实词典笔真机 | 无设备 | `NOT RUN` |
| 真实词典笔 OS 是否强制横屏 | 无设备资料 | `NOT RUN`（已按两种可能分别静态核对） |
| 标准手机 411dp 宽度的真机级回归 | 无合适 AVD（另一窗口占用手机 AVD）+ 主机内存不足 | `NOT RUN`（CI `ui-smoke` 覆盖） |
| API 19–22 运行 | 无 AVD | `NOT RUN` |
| 系统字体放大叠加圆屏 | 未跑 | `NOT RUN` |
| 深色/浅色双主题对比 | 项目只有深色（浅色为显式非目标） | 不适用 |