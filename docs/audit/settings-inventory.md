# 设置基线清单与兼容处置

基线为 `96639cf3`。文中行号都指向这个提交，可用 `git show 96639cf3:app/src/main/java/com/RobinNotBad/BiliClient/util/SharedPreferencesUtil.java` 等命令复核。静态清点覆盖该包下的 Java 源文件、设置条目构造、Activity 类引用、SP 包装与直接操作、备份过滤表，并另查弹幕模块。只记录结构与源码默认值，不采集用户配置。类引用包括条件分支，不代表设备上已走通。

## 入口、层级和耦合

- 主菜单的 `settings` 目的地是 `SettingMainActivity`。账号卡按登录状态分流，已登录时点击查看登录信息进入 SpecialLoginActivity。未登录时 API 19 及以上进入 LoginActivity，旧版 API 19 以下的特殊登录分支低于项目 minSdk。扫码、密码、短信由 LoginActivity 内三个 Fragment 承载，后两者可进验证码页。分享私信入口另走 AppAuthActivity。登录、切换和授权的网络写操作不能当本地设置开关。
- 部分列表页继承 GroupedSettingsActivity，以组标题重新启动自己，第一组之前的行有遗漏风险。搜索基线有 15 个 AutoPage，其他靠手写。用标题滚动、反射打开、按文本找组都受重名和文案修改影响。Qookie 更多页可从播放器子页打开，但其逐项开关未被 AutoPage 索引。推荐页构造会调用 AppBuvid.get()，搜索建索引也可能生成并写入设备标识。
- 播放器选择的内置卡支持长按设置，画质共用一个目标，由 Intent 指定全局、移动或 Wi-Fi。布局编辑器、音效、壁纸等子页保留各自的数据格式。关于页可开启开发者选项，测试入口按 developer 显示。教程管理引用的页面类也用来构造进度标记。
- 首页使用 RotaryScrollView，列表页使用 RecyclerView。高倍缩放与圆屏需检查首尾可达、长标题、搜索框、输入法与弹窗操作区。基线 SettingsAdapter 的输入监听逐字符写入，列表复用时还需清理选项监听。SettingUIActivity 部分值在 save 时集中写入，退出前被杀可能丢失。
- 下面是各页的类引用与反射目标来源，省略自身引用。类名后的数字是引用行。无目标表示未检出显式 Activity 类，系统选择器、服务和动态路由另计。GroupedSettingsActivity 是基类，QookieButtonReferenceActivity 在此基线未找到显式入口，保留以待核验。

|页面或组件|引用目标|组标题|
|---|---|---|
|AboutActivity|UpdateLogActivity:111、UpdateActivity:115、UserInfoActivity:156、UserInfoActivity:273|—|
|AccountSwitchActivity|SplashActivity:122、LoginActivity:156|—|
|AppAuthActivity|—|—|
|AudioEffectActivity|—|—|
|CalcSettingsActivity|AgreementActivity:44|—|
|CaptchaWebViewActivity|—|—|
|CardColorActivity|—|—|
|DashCoreExportActivity|—|—|
|DownloadStorageSettingsActivity|StorageUsageActivity:27|—|
|GroupedSettingsActivity|—|—|
|IntroductionActivity|LoginActivity:31、SpecialLoginActivity:33|—|
|KeyBindingSettingsActivity|—|—|
|LogExportActivity|—|—|
|LoginActivity|—|—|
|MessageSettingsActivity|—|—|
|MySpaceSectionsActivity|—|—|
|NotificationBackgroundSettingsActivity|—|—|
|PasswordLoginFragment|CaptchaWebViewActivity:115|—|
|PlayerLayoutEditorActivity|—|—|
|PrivacyLockSettingsActivity|SplashActivity:293、CalculatorActivity:297|—|
|PrivacySecuritySettingsActivity|PrivacyLockSettingsActivity:25、SupportSnapshotActivity:28|—|
|QRLoginFragment|SplashActivity:81、SpecialLoginActivity:88|—|
|QookieButtonReferenceActivity|—|圆周按钮名称对照表、随心按钮可绑定的功能值|
|QookieLayoutEditorActivity|—|—|
|QookieMoreSortActivity|—|—|
|QookieQuickActionsActivity|—|—|
|RecommendSearchSettingsActivity|SearchSortActivity:51|首页推荐、搜索|
|SMSLoginFragment|CaptchaWebViewActivity:137|—|
|SearchSortActivity|—|—|
|SettingBackupActivity|—|—|
|SettingInfoActivity|—|—|
|SettingLaboratoryActivity|LogExportActivity:111|可用性、播放器、短视频、网络请求、调试|
|SettingMainActivity|SettingSearchActivity:48、SpecialLoginActivity:54、AccountSwitchActivity:62、LoginActivity:73、SpecialLoginActivity:75、SettingPlayerChooseActivity:86、SettingTerminalPlayerActivity:95、SettingUIActivity:103、SettingQookieThemeActivity:110、SettingMenuActivity:114、SettingPrefActivity:120、SettingRepliesActivity:128、SettingInfoActivity:136、RecommendSearchSettingsActivity:142、DownloadStorageSettingsActivity:146、PrivacySecuritySettingsActivity:150、SettingBackupActivity:155、NotificationBackgroundSettingsActivity:159、SettingLaboratoryActivity:166、AboutActivity:174、EchoCaveActivity:182、TutorialManagerActivity:189、TestActivity:194|—|
|SettingMenuActivity|SortSettingActivity:40|—|
|SettingPlayerChooseActivity|SettingTerminalPlayerActivity:70、SettingQualityActivity:125、SettingQualityActivity:131、SettingTerminalPlayerActivity:161|—|
|SettingPrefActivity|MySpaceSectionsActivity:79、KeyBindingSettingsActivity:140|隐私与统计、日常操作、私信、启动与更新、设备提醒、视觉与动画、开屏体验、按键与手势、页面与网络|
|SettingQookieMenuActivity|SortSettingActivity:57|菜单样式|
|SettingQookieMoreActivity|QookieMoreSortActivity:51|更多菜单设置|
|SettingQookiePageActivity|—|页面样式|
|SettingQookiePlayerActivity|QookieLayoutEditorActivity:80、SettingQookieMoreActivity:82|启用、随心按钮、布局与外观|
|SettingQookiePrivateMsgActivity|—|私信设置|
|SettingQookieQuickPanelActivity|QookieQuickActionsActivity:47|右缘快捷面板|
|SettingQookieThemeActivity|UserInfoActivity:40、SettingQookiePlayerActivity:55、SettingQookieMenuActivity:59、SettingQookiePrivateMsgActivity:61、SettingQookiePageActivity:63、SettingQookieQuickPanelActivity:65|qookie 主题设置|
|SettingQualityActivity|—|—|
|SettingRepliesActivity|—|—|
|SettingSearchActivity|SettingPrefActivity:157、SettingTerminalPlayerActivity:158、SettingQookiePlayerActivity:159、SettingQookiePrivateMsgActivity:160、SettingQookieMenuActivity:161、SettingQookieThemeActivity:162、SettingQookiePageActivity:163、SettingQookieQuickPanelActivity:164、SettingLaboratoryActivity:165、SettingInfoActivity:166、SettingRepliesActivity:167、RecommendSearchSettingsActivity:168、DownloadStorageSettingsActivity:169、PrivacySecuritySettingsActivity:170、NotificationBackgroundSettingsActivity:171、WallpaperLibraryActivity:203、SettingUIActivity:204、SettingUIActivity:205、SettingUIActivity:211、SettingPlayerChooseActivity:214、SettingPlayerChooseActivity:215、ThemeColorActivity:218、PrivacyLockSettingsActivity:220、PrivacyLockSettingsActivity:221、SettingMenuActivity:223、SortSettingActivity:227、SearchSortActivity:228、UpdateActivity:229、UpdateActivity:230、UpdateLogActivity:232、AboutActivity:233、AboutActivity:234、TutorialManagerActivity:236、SettingUIActivity:239|—|
|SettingTerminalPlayerActivity|AudioEffectActivity:138、DashCoreExportActivity:173、PlayerLayoutEditorActivity:238|播放行为、手势与画面、音量与音频、番剧、解码与渲染、弹幕、字幕、播放页按钮、互动视频|
|SettingUIActivity|SplashActivity:280、WallpaperLibraryActivity:477、UIPreviewActivity:509、ThemeColorActivity:516、CardColorActivity:522|—|
|SetupUIActivity|UIPreviewActivity:56、IntroductionActivity:63|—|
|SortSettingActivity|—|—|
|SpecialLoginActivity|SplashActivity:77、SplashActivity:104|—|
|StorageUsageActivity|—|—|
|SupportSnapshotActivity|—|—|
|TestActivity|SpecialLoginActivity:98、OpusInfoActivity:104|—|
|ThemeColorActivity|UIPreviewActivity:107|—|
|TutorialManagerActivity|VideoInfoActivity:44、UserInfoActivity:44、DynamicInfoActivity:44、OpusInfoActivity:44|—|
|UIPreviewActivity|—|—|
|UpdateActivity|—|—|
|UpdateLogActivity|—|—|
|WallpaperLibraryActivity|—|—|

## 存储边界与生效时机

- 下表统一位于应用私有 `default` SharedPreferences，入口为 BiliTerminal 初始化、SharedPreferencesUtil 或同一个 SP 的直接操作。列表行一栏表示 `buildSections → SettingsAdapter → SP`，开关、二选一、下标、多选弹窗、文本分别见基线适配器 191、330、388、646、467 行附近。列表列本身已包含读写，不在另两列重复。其他写包括删除，读取包括 presence 判定和界面回显。多个站点按类合并。星号表示按账号、页面、片目、来源或槽位拼接。未列出统一备份导入、整表清理、回调与间接业务调用的每次转发。
- 缺省值按调用点列出，多值可能是哨兵或兼容回退。布尔只取 true / false，下标从 0 起，数字未见上下界时不推测业务合法范围。Int 为 Java int。表中“保留”表示已有读写证据，沿用原键、类型和显式值，未设置时保留动态默认。未识别键不做清库。处置列是升级约束，备份列是**基线导入**分类，不能据此推断新代码已经修复。白名单遗漏不影响同包同签名的原地升级。
- 普通写入 apply 先改内存再排队落盘。显式退出前极少数同步写入见 putStringSync、putIntSync。其他页面下次取值时消费，不能将返回页面等同于全局重启。列表边缘动效和日志有监听，播放器初始化项下次打开视频生效，网络重试在下一次请求读取。听歌音效由 AudioEffectPrefs 保存，服务与界面应用。界面密度需新 Context，新版设计可走重启，轮换壁纸按进程选槽。
- 备份导入沿 SettingsBackupUtil 读取类型标签和旧快照。授权仅限本机显式布尔值，异常类型不得升级为同意。敏感表示受默认导出过滤，包含一些控制请求行为的布尔键。普通白名单也可能含隐私数据，禁止将用户备份、日志、崩溃轨迹或壁纸打包为测试证据。
- 独立存储保留原边界。UiFontStore 在 files 下保存 appearance-font.sfnt，BackgroundManager 使用 custom_background.jpg，WallpaperLibrary 使用 wallpaper-library/image-{1…5}.jpg。SP 仅保存相关参数，不包含文件。CrashTrace 使用 crash_trace 的 count 与环形 lN，BgmCache 使用 bgm_cache 的缓存项和时间戳。episode_progress 是启动时一次性清理的历史存储。下载记录仍属 download.db。系统组件和权限状态由 Android 管理。
- MessageActivity → MessageSettingsActivity → MessageApi.getMsgSettings / setMsgSettings 为服务端配置，仅返回字段存在时展示。整数 0/1，msg_notify、should_receive_group、receive_unfollow_msg 读取失败回退 1，show_unfollowed_msg、is_group_fold、ai_intercept 回退 0。保持服务端契约，不迁入本地。
- 诊断共享页 DashCoreExportActivity、LogExportActivity、SupportSnapshotActivity 打开系统分享。SettingBackupActivity 可选文件导入，导入后可选删除源文件。测试中不应使用真实凭据执行分享、导出或账号写入。

## 逐键对照

|键|类型|缺省|范围或格式|列表行|其他读取|其他写入|备份|处置与依赖|
|---|---|---|---|---|---|---|---|---|
|`__backup_types`|String|null|字符串|—|SettingsBackupUtil:430|SettingsBackupUtil:227,228|本机|保留|
|`_uuid`|String|""|字符串|—|CookieGenerator:34,87|CookieGenerator:35|敏感|保留受限键，沿用授权与账号隔离|
|`access_key`|String|""|字符串|—|ShortVideoFeedApi:263,292|AccountManager:258|敏感|保留受限键，沿用授权与账号隔离|
|`account_list`|String|""|字符串|—|AccountManager:78|AccountManager:110,130|敏感|保留受限键，沿用授权与账号隔离|
|`ambient_glow_placement`|Int|0|0…5 上下左右中关|—|ThemeManager:44|SettingUIActivity:575、ThemeManager:49|未列|保留|
|`api_retry_interval_seconds`|Float|0.1|≥0 秒，未限上界|SettingLaboratoryActivity:87 请求重试间隔（秒）|NetWorkUtil:503,557|—|接受|保留|
|`api_retry_max_times`|Int|5|≥1，未限上界|SettingLaboratoryActivity:89 请求重试次数|NetWorkUtil:501,556|—|接受|保留，禁重试请求仍只执行一次|
|`app_access_key_*`|String|""|字符串|—|AppAuthStore:26|AppAuthStore:40,47|敏感|保留受限键，沿用授权与账号隔离|
|`app_buvid`|String|空时生成|字符串|RecommendSearchSettingsActivity:28 推荐请求设备标识|AppBuvid:38,88|AppBuvid:41,52|敏感|保留，推荐页构造时可能生成，避免索引副作用|
|`app_refresh_token_*`|String|""|字符串|—|AppAuthStore:31|AppAuthStore:42,48|敏感|保留受限键，沿用授权与账号隔离|
|`app_version_last`|Int|0|整型，未见统一限制|—|AppInfoApi:62|AppInfoApi:74|接受|保留|
|`async_inflate_enable`|Boolean|true|布尔|SettingPrefActivity:123 页面异步加载（提升打开速度）|AsyncLayoutInflaterX:55|—|接受|保留|
|`audio_eq_custom_bands`|String|0,0,0,0,0|五段 -100…100 逗号分隔|—|AudioEffectPrefs:40|AudioEffectPrefs:45|接受|保留，听歌专用，按设备音效能力应用|
|`audio_eq_enabled`|Boolean|false|布尔|—|AudioEffectPrefs:20|AudioEffectPrefs:24|接受|保留，听歌专用，按设备音效能力应用|
|`audio_eq_preset`|String|original|original / bass_boost / vocal_clear / night_soft / custom|—|AudioEffectPrefs:29|AudioEffectPrefs:35|接受|保留，听歌专用，按设备音效能力应用|
|`audio_fast_load`|Boolean|true|布尔|SettingTerminalPlayerActivity:133 听歌快速加载|AudioCacheProxy:69、AudioPlayerActivity:422、AudioPlayerService:1708|AudioPlayerActivity:431|接受|保留|
|`audio_fast_load_asked`|Boolean|false|布尔|—|AudioPlayerActivity:420|AudioPlayerActivity:421|接受|保留，勿覆盖用户听歌提示决策|
|`audio_loudness_boost`|Int|100|100 / 125 / 150%|—|AudioEffectPrefs:50|AudioEffectPrefs:58|接受|保留，独立于视频软件音量|
|`audio_lyric_netease_enable`|Boolean|true|布尔|SettingTerminalPlayerActivity:141 网易云歌词兜底|LyricProvider:221|—|接受|保留|
|`audio_only`|—|—|未确认|—|—|—|接受|仅兼容，未定位有效存取，不清除|
|`audio_play_mode`|Int|0|0 列表 / 1 单曲 / 2 随机|—|AudioPlayerService:724|AudioPlayerActivity:356|未列|保留|
|`audio_playback_speed`|Float|1|0.25…3|—|AudioPlayerService:409|AudioPlayerService:395,412|接受|保留|
|`audio_progress_state`|String|""|字符串|—|AudioProgressStore:76|AudioProgressStore:67,105|接受|保留|
|`auto_refresh_on_enter`|Boolean|true|布尔|SettingPrefActivity:152 进入页面自动刷新|MenuActivity:776|—|接受|保留|
|`avatar`|String|""|字符串|—|EditProfileActivity:63|EditProfileActivity:134|接受|保留|
|`b_lsid`|String|""|字符串|—|CookieGenerator:37,88|CookieGenerator:38|敏感|保留受限键，沿用授权与账号隔离|
|`b_nut`|String|""|字符串|—|CookieGenerator:43,90|CookieGenerator:44|敏感|保留受限键，沿用授权与账号隔离|
|`back_disable`|Boolean|false|布尔|SettingPrefActivity:138 禁用返回键|BaseActivity:780、MenuActivity:694、PlayerActivity:830、PlayerLayoutEditorActivity:355|—|接受|保留|
|`bangumi_follow_*`|Boolean|false|布尔|—|BangumiInfoFragment:164,818,844|BangumiInfoFragment:831,850、FollowingBangumisActivity:64|接受|保留|
|`bangumi_show_recommend`|Boolean|true|布尔|—|BangumiActivity:163、SettingUIActivity:296|SettingUIActivity:299,545|接受|保留|
|`battery_low_alert_enable`|Boolean|true|布尔|SettingPrefActivity:107 低电量提醒|BatteryLowAlert:74、PlayerActivity:2711|—|接受|保留|
|`battery_low_threshold`|Int|3|0 起 5% / 10% / 15% / 20% / 30%|SettingPrefActivity:109 低电量阈值|BatteryLowAlert:67|—|接受|保留|
|`bg_image_dim`|Int|30|0…100|—|BackgroundManager:151|SettingUIActivity:550,719|接受|保留|
|`bg_image_enable`|Boolean|false|布尔|—|BackgroundManager:146|BackgroundManager:241、SettingUIActivity:128,451、WallpaperLibrary:61|接受|保留|
|`bg_image_fit`|Int|0|0 裁切 / 1 包含|—|BackgroundManager:50|BackgroundManager:54|接受|保留|
|`bg_image_luma`|Float|-1|-1 或图像亮度|—|BackgroundManager:279|BackgroundManager:220,242,325|接受|保留|
|`bg_image_path`|String|—|本地文件路径|—|—|BackgroundManager:219,241|接受|保留旧路径元数据，实际读取固定文件|
|`bg_image_seed`|Int|0|颜色整数|—|BackgroundManager:261|BackgroundManager:220,242,325|接受|保留|
|`bg_image_seed_done`|Boolean|false|布尔|—|BackgroundManager:314|BackgroundManager:221,242,326|接受|保留|
|`bg_image_seed_ver`|Int|0|整型，未见统一限制|—|BackgroundManager:260,315|BackgroundManager:221,242,326|接受|保留|
|`bgm_base_mode`|String|auto|auto / direct / proxy，兼容 bgmapi 与 kazumi|—|BgmApi:395|—|接受|保留只读兼容，有消费证据|
|`bgm_device_id`|String|null|字符串|—|BgmApi:181|BgmApi:187|接受|保留|
|`bgm_image_proxy`|Boolean|true|布尔|—|BgmApi:1091|—|接受|保留只读兼容，有消费证据|
|`bgm_local_follow`|String|""|字符串|—|BgmLocalStore:93|BgmLocalStore:64|接受|保留|
|`bili_ticket`|String|""|字符串|—|CookieGenerator:31,86|CookieGenerator:132|敏感|保留受限键，沿用授权与账号隔离|
|`bili_ticket_expires`|String|""|字符串|—|CookieGenerator:91|CookieGenerator:133|敏感|保留受限键，沿用授权与账号隔离|
|`buvid3`|String|""|字符串|—|CookieGenerator:28,84、ImGrpcApi:106、LoginApi:415|CookieGenerator:111|敏感|保留受限键，沿用授权与账号隔离|
|`buvid4`|String|""|字符串|—|CookieGenerator:85|CookieGenerator:112|敏感|保留受限键，沿用授权与账号隔离|
|`buvid_fp`|String|""|字符串|—|CookieGenerator:40,89|CookieGenerator:41|敏感|保留受限键，沿用授权与账号隔离|
|`calc_haptic`|Boolean|true|布尔|—|CalcSettingsActivity:39、CalculatorActivity:283|CalcSettingsActivity:41|接受|保留|
|`cast_capsule`|Boolean|true|布尔|SettingTerminalPlayerActivity:88 投屏状态胶囊|BaseActivity:481|—|接受|保留|
|`challenge`|—|—|未确认|—|—|—|接受|仅兼容，未定位有效存取，不清除|
|`coin_log_history_*`|String|""|字符串|—|UserLogStore:49|UserLogStore:60,105|未列|保留|
|`composer_quick_phrases`|String|""|JSON 数组|—|QuickPhraseStore:18|QuickPhraseStore:22|未列|保留|
|`cookie_refresh`|Boolean|true|布尔|—|EditProfileActivity:94、EditSignActivity:80、EditUserInfoActivity:62、SendDynamicActivity:191、WriteReplyActivity:128|AccountManager:131,230|敏感|保留受限键，沿用授权与账号隔离|
|`cookie_refresh_last_auth_fail`|Long|0|长整型|—|CookieRefresher:174|CookieRefresher:175|接受|保留|
|`cookie_refresh_last_check`|Long|0|长整型|—|CookieRefresher:68|CookieRefresher:71|接受|保留|
|`cookies`|String|""|字符串|—|BlacklistApi:52、CookieGenerator:78、ImGrpcApi:100、LoginApi:309,348,414、MessageApi:348,365,372、NetWorkUtil:347,382,677,691,726,779,839,891,919,929、NoteApi:29、PlayerApi:1374、ReplyApi:465,551、ShortVideoFeedApi:150、SpecialLoginActivity:131、UserInfoApi:423,431,448,465,473,474,475,476,595,596,597,598,599,600|AccountManager:126,227、NetWorkUtil:834,893,907、SpecialLoginActivity:145|敏感|保留受限键，沿用授权与账号隔离|
|`copy_enable`|Boolean|true|布尔|SettingPrefActivity:57 长按复制|StringUtil:177,209|—|接受|保留|
|`count`|—|—|未确认|—|—|—|接受|仅兼容，未定位有效存取，不清除|
|`cover`|—|—|未确认|—|—|—|接受|仅兼容，未定位有效存取，不清除|
|`cover_play_enable`|Boolean|true|布尔|SettingInfoActivity:42 点击封面播放|VideoInfoFragment:420,944|—|接受|保留|
|`cover_play_enabled`|—|—|未确认|—|—|—|未列|仅兼容，未定位有效存取，不清除|
|`crash_fp_index`|String|""|字符串|—|CrashFilter:188|CrashFilter:198|接受|保留|
|`crash_report_asked`|Boolean|false|布尔|—|CrashReportUtil:108|—|接受|仅旧提示兼容，不能授权|
|`crash_report_device_id`|String|null|字符串|—|CrashUploader:734|CrashUploader:737|接受|保留|
|`crash_report_enable`|Boolean|false|布尔|—|CrashReportUtil:106,107|—|接受|仅旧拒绝判断，不能授权|
|`crash_report_notice_121`|—|—|未确认|—|—|—|接受|仅兼容，未定位有效存取，不清除|
|`crash_report_opt_in`|Boolean|false|布尔|SettingPrefActivity:52 崩溃上报|CrashReportUtil:52,105|CrashReportUtil:67,131|本机|本机专用，禁止从备份授权|
|`crash_report_opt_in_asked`|Boolean|false|布尔|—|CrashReportUtil:99|CrashReportUtil:132|本机|本机专用，禁止从备份授权|
|`creative_enable`|Boolean|true|布尔|SettingPrefActivity:70 创作中心|MySpaceActivity:118|—|接受|保留|
|`csrf`|String|""|字符串|—|EmoteApi:50,90,116,152、LoginApi:97、NetWorkUtil:693|AccountManager:128,229、NetWorkUtil:841|敏感|保留受限键，沿用授权与账号隔离|
|`current_account_mid`|Long|0|长整型|—|AccountManager:300|AccountManager:129,231,257,302|敏感|保留受限键，沿用授权与账号隔离|
|`danmaku_auto_load_limit`|Boolean|false|布尔|SettingLaboratoryActivity:47 超大弹幕保护|PlayerActivity:5034|—|接受|保留|
|`danmaku_blocked_words`|String|""|字符串|SettingTerminalPlayerActivity:188 弹幕屏蔽词|PlayerActivity:5314|—|接受|保留|
|`debug_crash_test`|Boolean|false|布尔|SettingLaboratoryActivity:158 主动触发崩溃|CrashReportUtil:84|CrashReportUtil:140|接受|仅诊断，防误触发|
|`density`|Int|-1|-1 清除或 ≥72|—|BaseActivity:183、SettingUIActivity:176|SettingUIActivity:179,535,709,710|接受|保留|
|`dev_api_error_detail`|Boolean|false|布尔|SettingLaboratoryActivity:96 显示详细接口错误|MsgUtil:245、ReplyFragment:450,679|—|接受|保留|
|`dev_catgirl_apikey`|String|""|字符串|—|TestActivity:130|TestActivity:139|敏感|保留受限键，沿用授权与账号隔离|
|`dev_download_old`|Boolean|false|布尔|DownloadStorageSettingsActivity:36 兼容模式取流（下载失败时尝试）|PlayerApi:192|—|接受|保留|
|`dev_http_trace`|Boolean|false|布尔|SettingLaboratoryActivity:107 HTTP 请求追踪|BiliTerminal:266、Logu:184|—|未列|仅诊断，默认关闭|
|`dev_jsonerr_detailed`|Boolean|false|布尔|—|MsgUtil:208|—|接受|保留只读兼容，有消费证据|
|`dev_log_file`|Boolean|false|布尔|SettingLaboratoryActivity:124 调试日志落文件|BiliTerminal:264、FrameMonitor:66、Logu:188|—|接受|仅诊断，导出前检查隐私|
|`dev_logd`|Boolean|false|布尔|SettingLaboratoryActivity:118 调试日志：调试级|BiliTerminal:256|—|接受|保留|
|`dev_logi`|Boolean|false|布尔|SettingLaboratoryActivity:119 调试日志：信息级|BiliTerminal:257|—|接受|保留|
|`dev_logv`|Boolean|false|布尔|SettingLaboratoryActivity:116 调试日志：详细级|BiliTerminal:255|—|接受|保留|
|`dev_player_rotate_software`|Boolean|false|布尔|SettingLaboratoryActivity:67 强制横屏（软件旋屏）|PlayerActivity:1047,3346,3797,6165,7676,10048|—|接受|保留|
|`dev_recyclererr_detailed`|Boolean|false|布尔|—|MsgUtil:222|—|接受|保留只读兼容，有消费证据|
|`dev_test_link`|String|""|字符串|—|TestActivity:56|TestActivity:249|接受|保留|
|`developer`|Boolean|false|布尔|—|AboutActivity:224、SettingMainActivity:192|AboutActivity:226,230|接受|保留|
|`device_display_id`|String|""|字符串|—|DeviceIdentity:25|DeviceIdentity:31|接受|保留|
|`diag_readback`|Boolean|false|布尔|SettingLaboratoryActivity:151 番剧进度诊断|PlayerActivity:4513、ProgressDiag:123|—|接受|保留|
|`dialog_cancel_on_touch_outside`|Boolean|true|布尔|—|AdaptiveDialog:87、SettingUIActivity:356|SettingUIActivity:359|接受|保留|
|`disclaimer_shown`|Boolean|false|布尔|—|AppInfoApi:33|AppInfoApi:39|接受|保留|
|`download_mp4_resume`|Boolean|true|布尔|DownloadStorageSettingsActivity:32 普通 MP4 断点续传|DownloadService:123|—|接受|保留|
|`download_summary_failures`|Boolean|false|布尔|NotificationBackgroundSettingsActivity:31 下载失败合并提醒|DownloadService:194|—|未列|保留|
|`dpi`|Float|1.0|界面 0.25…5，引导 0.1…10|—|BiliTerminal:352、SettingUIActivity:162、SetupUIActivity:34,90|SettingUIActivity:534,695、SetupUIActivity:70,136|接受|保留|
|`dynamic_up_read_marks`|String|""|字符串|—|DynamicActivity:329,350|DynamicActivity:344|接受|保留|
|`dynamic_update_baseline`|Long|0|长整型|—|BiliTerminal:286|DynamicApi:460,461|接受|保留|
|`dynamic_update_check_enable`|Boolean|true|布尔|NotificationBackgroundSettingsActivity:23 新动态数量检查|BiliTerminal:283|—|接受|保留|
|`dynamic_update_num`|Int|0|整型，未见统一限制|—|MenuActivity:221,377,581|BiliTerminal:288,290、DynamicActivity:305|接受|保留|
|`echo_tips_shown_indices`|String|""|字符串|—|ScreenCenterScroll:433|ScreenCenterScroll:445|未列|保留|
|`egg_seen_count`|Int|0|整型，未见统一限制|—|EchoCaveActivity:54、MySpaceActivity:330、ScreenCenterScroll:431|EchoCaveActivity:74,120|接受|保留|
|`emote_usage`|String|""|字符串|—|EmoteUsageStore:117|EmoteUsageStore:127|接受|保留|
|`episode_progress_cleared_v6`|Boolean|false|布尔|—|BiliTerminal:167|BiliTerminal:170|接受|保留|
|`exit_reason_last_ts`|Long|0|长整型|—|ExitReasonCollector:63|ExitReasonCollector:115,117|接受|保留|
|`exp_log_history_*`|String|""|字符串|—|UserLogStore:49|UserLogStore:60,105|未列|保留|
|`fav_notice`|Boolean|true|布尔|SettingInfoActivity:41 收藏成功提示|FolderChooseAdapter:184|—|接受|保留|
|`fav_single`|Boolean|false|布尔|SettingInfoActivity:40 收藏夹单选|FolderChooseAdapter:150|—|接受|保留|
|`first_*`|Boolean|true|布尔|—|LoginActivity:56|LoginActivity:58|接受|保留业务状态，勿统一初始化|
|`first_play`|Boolean|true|布尔|—|VideoInfoFragment:941|VideoInfoFragment:942|接受|保留业务状态，勿统一初始化|
|`first_videoinfo`|Boolean|true|布尔|—|VideoInfoActivity:177|VideoInfoActivity:179|接受|保留业务状态，勿统一初始化|
|`follow_group_mode`|Boolean|false|布尔|SettingPrefActivity:80 我的关注列表分组|FollowUsersActivity:55|—|接受|保留|
|`force_high_quality_options`|Boolean|true|布尔|—|QualityChooserActivity:123|—|接受|保留，画质探测仍读，勿与固定档合并|
|`global_unread_bubble_enable`|Boolean|false|布尔|NotificationBackgroundSettingsActivity:39 全局新消息气泡|GlobalUnreadBubble:81|—|接受|保留|
|`gt`|—|—|未确认|—|—|—|接受|仅兼容，未定位有效存取，不清除|
|`home_app_recommend`|Boolean|true|布尔|RecommendSearchSettingsActivity:26 首页使用app端推荐|RecommendApi:197|—|接受|保留|
|`home_app_recommend_access_key`|Boolean|true|布尔|RecommendSearchSettingsActivity:35 推荐请求携带登录凭证|RecommendApi:413|—|敏感|保留受限键，沿用授权与账号隔离|
|`home_app_recommend_sign`|Boolean|true|布尔|RecommendSearchSettingsActivity:32 推荐请求加签|RecommendApi:412|—|敏感|保留受限键，沿用授权与账号隔离|
|`home_long_press_menu`|Boolean|false|布尔|SettingPrefActivity:63 长按标题栏呼出菜单|VideoInfoActivity:85,144|—|接受|保留|
|`image_no_load_onscroll`|Boolean|false|布尔|SettingPrefActivity:121 翻动时不加载图片|ImageAutoLoadScrollListener:44|—|接受|保留|
|`image_request_jpg`|Boolean|false|布尔|SettingPrefActivity:115 请求JPG格式图片|GlideUtil:40,59|—|接受|保留|
|`keyword`|—|—|未确认|—|—|—|接受|仅兼容，未定位有效存取，不清除|
|`last_version`|String|""|字符串|—|MenuActivity:324|MenuActivity:330|接受|保留|
|`last_wbi_time`|Long|0|长整型|—|ConfInfoApi:74|ConfInfoApi:81|接受|保留|
|`launch_page`|Int|0|0…18，MenuVisibility 稳定编号|SettingPrefActivity:93 启动首页|SettingMenuActivity:99,135、SplashActivity:336|SettingMenuActivity:106,137|接受|两处选择共用，按稳定 ID 解析，隐藏目的地时回退|
|`like_one_triple`|Boolean|true|布尔|SettingInfoActivity:46 长按点赞触发三连|VideoInfoFragment:743|—|接受|保留|
|`link_enable`|Boolean|true|布尔|SettingPrefActivity:72 识别链接|StringUtil:241,283|—|接受|保留|
|`list_edge_fade`|Int|圆45 / 方30|0…50%|—|WearEdgeCards:101|SettingUIActivity:147,559|接受|保留，依赖边缘动效|
|`list_edge_motion`|Boolean|false|布尔|—|SettingUIActivity:226、WearEdgeCards:89|SettingUIActivity:236,557|接受|保留，受 WearEdgeCards.isSupported 限制|
|`list_edge_scale`|Int|圆10 / 方5|0…20%|—|WearEdgeCards:101|SettingUIActivity:147,558|接受|保留，依赖边缘动效|
|`live_by_guest`|Boolean|false|布尔|SettingInfoActivity:45 以游客方式观看直播|PlayerDanmuClientListener:80|—|接受|保留|
|`load_transition`|Boolean|true|布尔|SettingPrefActivity:117 加载渐入渐出动画|AnimationUtils:21,58、GlideUtil:239|—|接受|保留|
|`local_cache_sort`|String|time|time / name / size|—|LocalListActivity:141|LocalListActivity:375|接受|保留|
|`marquee_enable`|Boolean|true|布尔|SettingLaboratoryActivity:51 文字跑马灯|CenterGapTipsDecoration:66、MarqueeTextView:36、PrivateMsgSessionsAdapter:145|—|接受|保留|
|`menu_bangumi`|Boolean|true|布尔|—|MenuVisibility:69|MenuVisibility:73|接受|保留，按目的地 ID|
|`menu_dynamic`|Boolean|true|布尔|—|MenuVisibility:69|MenuVisibility:73|接受|保留，登录后可选|
|`menu_follow_videos`|Boolean|true|布尔|—|MenuVisibility:69|MenuVisibility:73|接受|保留，登录后可选|
|`menu_grid_columns`|Int|2|2 / 3|—|MenuActivity:232、SettingUIActivity:407,417|SettingUIActivity:419|接受|保留|
|`menu_hotsearch`|Boolean|true|布尔|—|MenuVisibility:69|MenuVisibility:73|接受|保留，按目的地 ID|
|`menu_live`|Boolean|false|布尔|—|MenuVisibility:69|MenuVisibility:73|接受|保留，按目的地 ID|
|`menu_message`|Boolean|true|布尔|—|MenuVisibility:69|MenuVisibility:73|接受|保留，登录后可选|
|`menu_movie`|Boolean|false|布尔|—|MenuVisibility:69|MenuVisibility:73|接受|保留，按目的地 ID|
|`menu_myspace`|Boolean|true|布尔|—|MenuVisibility:69|MenuVisibility:73|接受|保留，登录后可选|
|`menu_popular`|Boolean|true|布尔|—|MenuVisibility:69|MenuVisibility:73|接受|保留，按目的地 ID|
|`menu_precious`|Boolean|false|布尔|—|MenuVisibility:69|MenuVisibility:73|接受|保留，按目的地 ID|
|`menu_private_dnd`|Boolean|false|布尔|NotificationBackgroundSettingsActivity:27 主菜单私信免打扰|MessageApi:156|—|接受|保留|
|`menu_ranking`|Boolean|false|布尔|—|MenuVisibility:69|MenuVisibility:73|接受|保留，按目的地 ID|
|`menu_short_video`|Boolean|true|布尔|—|MenuVisibility:69|MenuVisibility:73|接受|保留，按目的地 ID|
|`menu_show_hidden_entries`|Boolean|false|布尔|—|MenuActivity:210、SettingMenuActivity:36|SettingMenuActivity:38|接受|保留|
|`menu_sort`|String|""|分号分隔目的地|—|MenuActivity:194、SettingMenuActivity:117、SortSettingActivity:48、SplashActivity:326|SortSettingActivity:122|接受|保留，启动跟随与 Qookie 菜单共用|
|`menu_timeline`|Boolean|false|布尔|—|MenuVisibility:69|MenuVisibility:73|接受|保留，按目的地 ID|
|`menu_unread_account`|Long|0|长整型|—|MessageApi:161,173|MessageApi:178|未列|保留|
|`menu_unread_direct`|Int|0|整型，未见统一限制|—|MessageApi:174|MessageApi:176,179|未列|保留|
|`menu_unread_feed`|Int|0|整型，未见统一限制|—|MessageApi:163,174|MessageApi:176,179|未列|保留|
|`message_update_check_enable`|Boolean|true|布尔|NotificationBackgroundSettingsActivity:25 消息数量检查|BiliTerminal:295、GlobalUnreadBubble:80、MessageApi:151|—|接受|保留|
|`message_update_num`|Int|0|整型，未见统一限制|—|MessageApi:164|MessageApi:180|接受|保留|
|`mid`|Long|0 / -1|长整型|—|AccountManager:308,313、AccountSwitchActivity:151、AddFavoriteActivity:35,48、AppAuthActivity:88,241、ArticleContentAdapter:170,198、Bangumi:109、BangumiActivity:659、BangumiApi:242、BangumiInfoFragment:381、BiliTerminal:283,295、CastApi:137、CookieRefresher:64、DownloadSection:191、DynamicApi:339,394、EditProfileActivity:51、EditSignActivity:37、EditUserInfoActivity:32、FavoriteFolderListActivity:35、FolderChooseAdapter:55,112、FollowUsersActivity:52,82、GlobalUnreadBubble:79,93,112、HistoryApi:327、LikeCoinFavApi:64,71、LiveInfoActivity:171、LoginRecordActivity:50、MenuActivity:199,738,750,762、MessageApi:152、MsgUtil:214、MySpaceActivity:98,105、NetWorkUtil:685,725、OpusContentAdapter:258,288、PrivateMsgActivity:545,583,668、PrivateMsgAdapter:246,470,506、ReplyAdapter:459,616、ReplyFragment:188,195,201、SendDynamicActivity:120、SettingMainActivity:66、SettingMenuActivity:87、ShareToMsgDialog:229,331,364,384、ShortVideoFeedFragment:179,1376,1439、SplashActivity:327,339,359、UserDynamicAdapter:352、UserInfoApi:312、VideoCardAdapter:227、VideoInfo:123、VideoInfoFragment:277,501,539,666,674,713,723,744、VoteActivity:64,136、WriteReplyActivity:100|AccountManager:125,226|敏感|保留受限键，沿用授权与账号隔离|
|`msg_ui_legacy`|Boolean|false|布尔|—|MessageActivity:87、SettingUIActivity:393|SettingUIActivity:396|接受|保留|
|`myspace_menu_sections`|String|""|MySpaceSections 序列化值|—|MySpaceActivity:191、MySpaceSectionsActivity:40|MySpaceSectionsActivity:55|未列|保留|
|`myspace_round_buttons`|Boolean|false|布尔|—|MySpaceActivity:65、SettingUIActivity:430|SettingUIActivity:433|接受|保留|
|`myspace_show_labels`|Boolean|true|布尔|—|MySpaceActivity:298、SettingUIActivity:439|SettingUIActivity:442|接受|保留|
|`new_danmaku_api`|Boolean|true|布尔|SettingLaboratoryActivity:45 新版弹幕获取方式|PlayerActivity:4828|—|接受|保留|
|`new_ui_design`|Boolean|true|布尔|—|BaseActivity:145,220、GlideUtil:178、MenuActivity:219、ReSwipeRefreshLayout:56、RefreshListActivity:62、RefreshListFragment:66、SettingUIActivity:262,266、SplashActivity:86、ThemeColorActivity:313、ThemeManager:302|SettingUIActivity:273,543|接受|保留，切换需重启，影响主题应用|
|`night_reminder_enable`|Boolean|true|布尔|SettingPrefActivity:104 深夜使用提醒|AppInfoApi:42|—|接受|保留|
|`no_medal`|Boolean|false|布尔|SettingRepliesActivity:45 隐藏粉丝铭牌|UserInfo:156|—|接受|保留|
|`no_vip_color`|Boolean|false|布尔|SettingRepliesActivity:44 隐藏会员红名|ReplyAdapter:264|—|接受|保留|
|`original`|—|—|未确认|—|—|—|接受|仅兼容，未定位有效存取，不清除|
|`other_paddingH_percent`|Int|0|0…30%|—|UiPadding:18|UiPadding:16,45|接受|保留，UiPadding 分别记忆开关两侧|
|`other_paddingV_percent`|Int|0|0…30%|—|UiPadding:19|UiPadding:17,45|接受|保留，UiPadding 分别记忆开关两侧|
|`paddingH_percent`|Int|0|0…30%|—|BaseActivity:609,626、BiliTerminal:416、SettingUIActivity:165,307、SetupUIActivity:37,48,91、UiPadding:16|BiliTerminal:420、SettingUIActivity:670、SetupUIActivity:137、UiPadding:18,37,46|接受|保留，UiPadding 分别记忆开关两侧|
|`paddingV_percent`|Int|0|0…30%|—|BaseActivity:610,627、BiliTerminal:417、SettingUIActivity:167,308、SetupUIActivity:39,49,92、UiPadding:17|BiliTerminal:421、SettingUIActivity:680、SetupUIActivity:138、UiPadding:19,38,46|接受|保留，UiPadding 分别记忆开关两侧|
|`padding_horizontal`|—|—|未确认|—|—|—|未列|仅兼容，未定位有效存取，不清除|
|`padding_vertical`|—|—|未确认|—|—|—|未列|仅兼容，未定位有效存取，不清除|
|`page_echo_tips_enable`|Boolean|false|布尔|SettingQookiePageActivity:30 显示页面文案|SharedPreferencesUtil:167|—|接受|保留|
|`play_qn`|Int|16|16 / 32 / 64 / 74 / 80 / 112 / 116 / 120|—|NetworkPlaybackQuality:40,50、SettingPlayerChooseActivity:93|SettingQualityActivity:72|接受|保留原偏好，手动优先，关闭 DASH 仅折算请求|
|`play_qn_mobile`|Int|-1|-1 跟随或 16 / 32 / 64 / 74 / 80 / 112 / 116 / 120|—|NetworkPlaybackQuality:41,51、SettingPlayerChooseActivity:108|SettingPlayerChooseActivity:120、SettingQualityActivity:72|未列|保留原偏好，手动优先，关闭 DASH 仅折算请求|
|`play_qn_wifi`|Int|-1|-1 跟随或 16 / 32 / 64 / 74 / 80 / 112 / 116 / 120|—|NetworkPlaybackQuality:42,52、SettingPlayerChooseActivity:108|SettingPlayerChooseActivity:120、SettingQualityActivity:72|未列|保留原偏好，手动优先，关闭 DASH 仅折算请求|
|`play_sentinel_active`|Boolean|false|布尔|—|PlayerSentinel:144|PlayerSentinel:85,128|接受|保留业务状态，勿统一初始化|
|`play_sentinel_backgrounded`|Boolean|false|布尔|—|PlayerSentinel:149|PlayerSentinel:86,118,132|接受|保留业务状态，勿统一初始化|
|`play_sentinel_stage`|String|""|字符串|—|PlayerSentinel:145|PlayerSentinel:88,110,129|接受|保留业务状态，勿统一初始化|
|`play_sentinel_start`|Long|0|长整型|—|PlayerSentinel:147|PlayerSentinel:87,131|接受|保留业务状态，勿统一初始化|
|`play_sentinel_streak`|Int|0|整型，未见统一限制|—|PlayerSentinel:148|PlayerSentinel:133|接受|保留业务状态，勿统一初始化|
|`play_sentinel_trail`|String|""|字符串|—|PlayerSentinel:108,146|PlayerSentinel:89,110,130|接受|保留业务状态，勿统一初始化|
|`player`|String|空或字符串 null|null / terminalPlayer / mtvPlayer / aliangPlayer|—|JumpToPlayerActivity:56,197,321,329、LiveInfoActivity:181,248、PlayerApi:751,1265、SettingPlayerChooseActivity:28、WatchLaterActivity:151|SettingPlayerChooseActivity:173|接受|保留|
|`player_audio`|Boolean|false|首项为真 OpenSles / AudioTrack|SettingTerminalPlayerActivity:182 音频输出|PlayerActivity:3316|—|接受|保留音频输出选择，勿与听歌音效合并|
|`player_audio_only`|Boolean|false|布尔|SettingTerminalPlayerActivity:129 纯音频播放（听视频）|PlayerActivity:1109、PlayerSentinel:154,197|—|接受|保留|
|`player_auto_next_default`|Boolean|false|布尔|SettingTerminalPlayerActivity:70 默认开启自动续播|PlayerActivity:1107|—|接受|保留|
|`player_autolandscape`|Boolean|false|布尔|SettingTerminalPlayerActivity:75 默认横屏|PlayerActivity:1045|—|接受|保留|
|`player_background`|Boolean|false|布尔|NotificationBackgroundSettingsActivity:33 后台/熄屏继续播放|PlayerActivity:4025,6451,10280,10501|—|接受|保留|
|`player_battery_audio_offer`|Boolean|false|布尔|SettingPrefActivity:111 低电量时建议听视频|PlayerActivity:2710|—|接受|保留|
|`player_button_layouts_v1`|String|{}|按样式和形态分组的 JSON|—|PlayerLayout:123|PlayerLayout:140|接受|保留|
|`player_clip_skip_mode`|Int|2|0…4 总是 / 一次 / 手动 / 仅显示 / 禁用|SettingTerminalPlayerActivity:150 番剧片头/片尾跳过|PlayerActivity:918|—|接受|保留下标，官方片头尾独立于空降助手|
|`player_codec`|Boolean|true|首项为真 硬件解码 / 软件解码|SettingTerminalPlayerActivity:179 解码方式|DashDecoderSupport:17、PlayerActivity:3279、PlayerSentinel:195、ShortVideoFeedFragment:454,1076|—|接受|保留硬解优先选择，勿与 DASH 键合并|
|`player_danmaku_airborne`|Boolean|true|布尔|SettingTerminalPlayerActivity:192 点击时间戳弹幕跳转（空降）|PlayerActivity:5149,5267,5557|—|接受|保留|
|`player_danmaku_allowoverlap`|Boolean|true|布尔|SettingTerminalPlayerActivity:198 允许弹幕重叠|PlayerActivity:5391,5392,5393|—|接受|保留，true 对应引擎防重叠|
|`player_danmaku_feed_mode`|Boolean|true|布尔|SettingLaboratoryActivity:143 弹幕按播放位置驱动|PlayerActivity:5177|—|接受|保留|
|`player_danmaku_forceR2L`|Boolean|false|布尔|SettingTerminalPlayerActivity:195 强制为滚动弹幕|BiliDanmukuParser:128、BiliProtobufDanmakuParser:123、PlayerActivity:5420|—|接受|保留，弹幕模块也直接读取|
|`player_danmaku_max_visible`|Int / String|30|-1 自动 / 0 不限 / 正数|SettingTerminalPlayerActivity:206 同屏弹幕上限|PlayerActivity:5407|—|接受|列表写 Int，旧读取为 String，兼容十进制文本|
|`player_danmaku_maxline`|Int|15|圆形布局最多 3 行|SettingTerminalPlayerActivity:203 弹幕最大行数|PlayerActivity:5384|—|接受|保留|
|`player_danmaku_mergeduplicate`|Boolean|false|布尔|SettingTerminalPlayerActivity:199 合并重复弹幕|PlayerActivity:5395|—|接受|保留|
|`player_danmaku_showsender`|Boolean|true|布尔|SettingTerminalPlayerActivity:201 显示直播弹幕发送者|PlayerDanmuClientListener:218|—|接受|保留|
|`player_danmaku_size`|Float|0.7|缩放倍数，未限制|SettingTerminalPlayerActivity:209 弹幕缩放倍率|PlayerActivity:5397|—|接受|保留|
|`player_danmaku_speed`|Float|1.0|速度倍数，未限制|SettingTerminalPlayerActivity:212 弹幕速度倍率|PlayerActivity:5396,5413,8776|—|接受|保留|
|`player_danmaku_transparency`|Float|0.5|0…1，输入未限制|SettingTerminalPlayerActivity:210 弹幕不透明度|PlayerActivity:5399|—|接受|保留|
|`player_dash`|—|—|未确认|—|—|—|未列|废弃，不迁至手动开关，见 IjkBackend:19|
|`player_dash_core`|Int|1|0 原版 / 1 索引|SettingTerminalPlayerActivity:160 DASH 实现|IjkBackend:38|—|未列|保留，DASH 开启后有效|
|`player_dash_core_diagnostics`|Boolean|false|布尔|SettingTerminalPlayerActivity:171 记录 DASH 诊断|PlayerActivity:3450|—|未列|保留，诊断记录需手动开启|
|`player_dash_manual_v2`|Boolean|false|布尔|SettingTerminalPlayerActivity:157 启用 DASH 播放|IjkBackend:26|—|未列|保留显式选择，缺失关闭，仍须后端支持|
|`player_dash_parallel_prefetch`|Boolean|false|布尔|SettingTerminalPlayerActivity:165 音视频并行请求与预读取（实验性）|PlayerActivity:3460|—|未列|保留，依赖索引实现及平台支持，API 19 不开放|
|`player_display`|Boolean|API < 26|首项为真 TextureView / SurfaceView|SettingTerminalPlayerActivity:175 显示方式|PlayerActivity:6164、PlayerSentinel:196|—|接受|按系统动态默认，不固化|
|`player_doublemove`|Boolean|true|布尔|SettingTerminalPlayerActivity:102 缩放时可移动|PlayerActivity:1453|—|接受|保留|
|`player_doubletap_reset_first`|Boolean|true|布尔|SettingTerminalPlayerActivity:96 双击优先还原缩放/移动|PlayerActivity:1424,1777|—|接受|保留|
|`player_doubletap_seek`|Boolean|false|布尔|SettingTerminalPlayerActivity:57 双击快进快退|PlayerActivity:1422|—|接受|保留|
|`player_doubletap_seek_seconds`|Int|10|正秒数，按钮非正回退 10|SettingQookiePlayerActivity:76 进度快进/快退秒数、SettingTerminalPlayerActivity:58 快进快退秒数|PlayerActivity:1423,5881|—|接受|两个入口共用，双击、按钮及 Qookie 联动|
|`player_fixed_video_quality`|Int|0|下标 0…8，关 / 16 / 32 / 64 / 74 / 80 / 112 / 116 / 120|SettingTerminalPlayerActivity:51 强制画质|FixedPlaybackQuality:17|—|未列|保留独立下标，不覆盖网络偏好|
|`player_from_last`|Boolean|true|布尔|SettingTerminalPlayerActivity:76 从历史位置播放|BangumiInfoFragment:382、PlayerActivity:278,3962,8342|—|接受|保留|
|`player_hide_play_button`|Boolean|false|布尔|SettingTerminalPlayerActivity:235 隐藏播放/暂停按钮|PlayerActivity:1091|—|接受|保留|
|`player_high_energy`|Boolean|false|布尔|SettingTerminalPlayerActivity:214 弹幕密度曲线（高能条）|PlayerActivity:9016,9086|—|接受|保留|
|`player_interaction_choice_size`|Float|17.0|sp，未限制|SettingTerminalPlayerActivity:256 互动选项字体大小|PlayerActivity:10083|—|接受|保留|
|`player_interaction_debug`|Boolean|false|布尔|SettingLaboratoryActivity:76 互动视频调试|PlayerActivity:9908|—|接受|保留|
|`player_interaction_portrait`|Boolean|false|布尔|SettingTerminalPlayerActivity:257 互动选项自动竖屏|PlayerActivity:10046|—|接受|保留|
|`player_load_trace`|Boolean|false|布尔|SettingLaboratoryActivity:102 加载阶段可视化|PlayerActivity:4055|—|接受|保留|
|`player_local_resume`|Boolean|true|布尔|SettingTerminalPlayerActivity:79 本地缓存续播|PlayerActivity:956,1922|—|接受|保留|
|`player_longclick`|Boolean|true|布尔|SettingTerminalPlayerActivity:56 长按倍速|PlayerActivity:1652、ShortVideoFeedFragment:1331|—|接受|保留|
|`player_loop`|Boolean|false|布尔|SettingTerminalPlayerActivity:68 单视频循环播放|PlayerActivity:1101|—|接受|保留|
|`player_media_session_enable`|Boolean|false|布尔|SettingLaboratoryActivity:74 系统媒体控件|PlayerActivity:1094|—|接受|保留|
|`player_mute_mode`|Boolean|true|首项为真 无极调音置零（推荐） / 系统音量置零|SettingTerminalPlayerActivity:113 静音播放方式|PlayerActivity:1374|—|接受|兼容旧下标 0→真、1→假，勿按普通开关转换|
|`player_mute_pending_volume`|Int|-1|整型，未见统一限制|—|MediaVolumeRestorer:49|MediaVolumeRestorer:35,40|接受|保留|
|`player_pause_bg_music`|Boolean|true|布尔|SettingTerminalPlayerActivity:91 播放视频时暂停后台音乐|PlayerActivity:3766|—|接受|保留|
|`player_qookie_bg_alpha`|Int|100|0…100|SettingQookiePlayerActivity:87 按钮背景透明度|PlayerActivity:2275|—|接受|保留，Qookie 播放样式生效时消费|
|`player_qookie_button_order`|String|""|按钮 ID 逗号串|—|PlayerActivity:2257、PlayerLayoutEditorActivity:152|PlayerLayoutEditorActivity:337|接受|保留，Qookie 播放样式生效时消费|
|`player_qookie_cap_action`|Int|1|0 起 无 / 退出 / 视频详细信息|SettingQookiePlayerActivity:84 点击顶部标题操作|PlayerActivity:2222,2273|—|接受|保留，Qookie 播放样式生效时消费|
|`player_qookie_global_enable`|Boolean|false|布尔|SettingQookieThemeActivity:49 启用 qookie 主题（测试）|BaseActivity:603、InstanceActivity:77、MenuActivity:86、PrivateMsgActivity:68,281、RoundQookie:15,39|RoundQookie:23,54、SettingsAdapter:217|接受|保留显式 false，阻止圆屏自动开启。关许可不清子项|
|`player_qookie_icon_follow_theme`|Boolean|true|布尔|SettingQookiePlayerActivity:89 图标颜色随主题色|QookieHudView:941|—|接受|保留，Qookie 播放样式生效时消费|
|`player_qookie_lock_enable`|Boolean|true|布尔|SettingQookiePlayerActivity:72 显示左侧锁定按钮|PlayerActivity:2255|—|接受|保留，Qookie 播放样式生效时消费|
|`player_qookie_more_hidden`|—|—|未确认|—|—|—|接受|保留旧串，现用逐动作开关组装|
|`player_qookie_more_order`|String|""|动作 ID 逗号串|—|PlayerActivity:2270、QookieMoreSortActivity:46|QookieMoreSortActivity:112|接受|保留，Qookie 播放样式生效时消费|
|`player_qookie_more_show_autonext`|Boolean|true|布尔|SettingQookieMoreActivity:45 自动续播|PlayerActivity:2263|—|未列|保留，Qookie 播放样式生效时消费|
|`player_qookie_more_show_cast`|Boolean|true|布尔|SettingQookieMoreActivity:45 投屏|PlayerActivity:2263|—|未列|保留，Qookie 播放样式生效时消费|
|`player_qookie_more_show_danmaku`|Boolean|true|布尔|SettingQookieMoreActivity:45 弹幕开关|PlayerActivity:2263|—|未列|保留，Qookie 播放样式生效时消费|
|`player_qookie_more_show_info`|Boolean|true|布尔|SettingQookieMoreActivity:45 视频详情|PlayerActivity:2263|—|未列|保留，Qookie 播放样式生效时消费|
|`player_qookie_more_show_jump`|Boolean|true|布尔|SettingQookieMoreActivity:45 跳转时间|PlayerActivity:2263|—|未列|保留，Qookie 播放样式生效时消费|
|`player_qookie_more_show_loop`|Boolean|true|布尔|SettingQookieMoreActivity:45 循环播放|PlayerActivity:2263|—|未列|保留，Qookie 播放样式生效时消费|
|`player_qookie_more_show_page`|Boolean|true|布尔|SettingQookieMoreActivity:45 分P/选集|PlayerActivity:2263|—|未列|保留，Qookie 播放样式生效时消费|
|`player_qookie_more_show_quality`|Boolean|true|布尔|SettingQookieMoreActivity:45 清晰度|PlayerActivity:2263|—|未列|保留，Qookie 播放样式生效时消费|
|`player_qookie_more_show_rotate`|Boolean|true|布尔|SettingQookieMoreActivity:45 旋转屏幕|PlayerActivity:2263|—|未列|保留，Qookie 播放样式生效时消费|
|`player_qookie_more_show_send`|Boolean|true|布尔|SettingQookieMoreActivity:45 发弹幕|PlayerActivity:2263|—|未列|保留，Qookie 播放样式生效时消费|
|`player_qookie_more_show_sleep`|Boolean|true|布尔|SettingQookieMoreActivity:45 定时关闭|PlayerActivity:2263|—|未列|保留，Qookie 播放样式生效时消费|
|`player_qookie_more_show_subtitle`|Boolean|true|布尔|SettingQookieMoreActivity:45 字幕|PlayerActivity:2263|—|未列|保留，Qookie 播放样式生效时消费|
|`player_qookie_more_show_viewpoint`|Boolean|true|布尔|SettingQookieMoreActivity:45 分段时间跳转|PlayerActivity:2263|—|未列|保留，Qookie 播放样式生效时消费|
|`player_qookie_plus_bottom`|Int|14|0…19，QookieHudView.PLUS_ACTIONS|SettingQookiePlayerActivity:58 左下随心按钮功能|PlayerActivity:2245|—|接受|保留，Qookie 播放样式生效时消费|
|`player_qookie_plus_bottom_enable`|Boolean|true|布尔|SettingQookiePlayerActivity:63 显示左下随心按钮|PlayerActivity:2253|—|接受|保留，Qookie 播放样式生效时消费|
|`player_qookie_plus_left`|Int|13|0…19，QookieHudView.PLUS_ACTIONS|SettingQookiePlayerActivity:43 左上随心按钮功能|PlayerActivity:2241|—|接受|保留，Qookie 播放样式生效时消费|
|`player_qookie_plus_left_enable`|Boolean|true|布尔|SettingQookiePlayerActivity:48 显示左上随心按钮|PlayerActivity:2251|—|接受|保留，Qookie 播放样式生效时消费|
|`player_qookie_plus_right`|Int|0|0…19，QookieHudView.PLUS_ACTIONS|SettingQookiePlayerActivity:65 右下随心按钮功能|PlayerActivity:2247|—|接受|保留，Qookie 播放样式生效时消费|
|`player_qookie_plus_right_enable`|Boolean|true|布尔|SettingQookiePlayerActivity:70 显示右下随心按钮|PlayerActivity:2254|—|接受|保留，Qookie 播放样式生效时消费|
|`player_qookie_plus_top`|Int|6|0…19，QookieHudView.PLUS_ACTIONS|SettingQookiePlayerActivity:51 右上随心按钮功能|PlayerActivity:2243|—|接受|保留，Qookie 播放样式生效时消费|
|`player_qookie_plus_top_enable`|Boolean|true|布尔|SettingQookiePlayerActivity:56 显示右上随心按钮|PlayerActivity:2252|—|接受|保留，Qookie 播放样式生效时消费|
|`player_scale`|Boolean|true|布尔|SettingTerminalPlayerActivity:98 视频可缩放|PlayerActivity:1425,1774|—|接受|保留|
|`player_seek_buttons`|Boolean|true|布尔|SettingTerminalPlayerActivity:59 显示快进快退按钮|PlayerActivity:5894|—|接受|保留|
|`player_show_clock`|Boolean|true|布尔|SettingTerminalPlayerActivity:86 播放页顶栏显示时间|PlayerActivity:2311,6993,7319|—|接受|保留|
|`player_show_online`|Boolean|false|布尔|SettingTerminalPlayerActivity:83 显示实时人数|PlayerActivity:2314,4604,6490,7557|—|接受|保留|
|`player_show_viewpoints`|Boolean|false|布尔|SettingLaboratoryActivity:72 显示章节看点|PlayerActivity:1229,9307,10643|—|接受|保留|
|`player_speed_remember`|Boolean|false|布尔|SettingTerminalPlayerActivity:73 记住倍速|PlayerActivity:3808,8024|—|接受|保留|
|`player_speed_value`|Float|1.0|浮点，未见统一限制|—|PlayerActivity:3809|PlayerActivity:8025|接受|保留，受记忆倍速开关控制|
|`player_subtitle_ai_allowed`|Boolean|false|布尔|SettingTerminalPlayerActivity:225 允许仅AI字幕|PlayerActivity:4693|—|接受|保留，受字幕启用状态及可用轨道限制|
|`player_subtitle_autoshow`|Boolean|true|布尔|SettingTerminalPlayerActivity:223 自动弹出字幕选择|PlayerActivity:4648|—|接受|保留|
|`player_subtitle_delta`|Float|0.3|秒，浮点|SettingTerminalPlayerActivity:227 字幕校准（秒）|PlayerActivity:4712,4747|—|接受|保留|
|`player_subtitle_offset_y`|Int|0|-300…300 dp|SettingTerminalPlayerActivity:231 字幕竖直偏移（dp）|PlayerActivity:7073|—|接受|保留|
|`player_subtitle_start_mode`|Int|0|0 起 手动 / 中文 / 关闭|SettingTerminalPlayerActivity:218 开播字幕|PlayerActivity:4645|—|接受|保留|
|`player_subtitle_text_size`|Float|11|6…40 sp|SettingTerminalPlayerActivity:229 字幕字号（sp）|PlayerActivity:7068|—|接受|保留|
|`player_swipe_seek`|Boolean|true|布尔|SettingTerminalPlayerActivity:61 横滑调进度|PlayerActivity:1814|—|接受|保留|
|`player_swipe_seek_scale`|Float|1.0|0.25 / 0.5 / 1 / 1.5 / 2 / 3|SettingTerminalPlayerActivity:64 横滑调进度灵敏度|PlayerActivity:1886|—|接受|保留 Float，按 PlayerSeekPolicies 匹配档位|
|`player_ui_legacy_control`|Boolean|false|布尔|—|PlayerActivity:1067、PlayerLayoutEditorActivity:44、RoundQookie:17|—|接受|兼容读取，缺新样式时 true 对应 1|
|`player_ui_round`|Boolean|false|布尔|—|BaseActivity:174、ScreenProfile:143、SettingUIActivity:304,593,610、SetupUIActivity:43、UiPadding:14|UiPadding:20,47|接受|切换时交换当前与备用边距|
|`player_ui_showDanmakuBtn`|Boolean|true|布尔|SettingTerminalPlayerActivity:241 显示弹幕按钮|PlayerActivity:3828,7325,8936|—|接受|保留|
|`player_ui_showPageBtn`|Boolean|true|布尔|SettingTerminalPlayerActivity:244 显示分P按钮|PlayerActivity:3910|—|接受|保留|
|`player_ui_showQualityBtn`|Boolean|true|布尔|SettingTerminalPlayerActivity:242 显示清晰度按钮|PlayerActivity:3903|—|接受|保留|
|`player_ui_showRotateBtn`|Boolean|true|布尔|SettingTerminalPlayerActivity:240 显示旋转按钮|PlayerActivity:7311|—|接受|保留|
|`player_ui_style`|Int|0 或旧键回退|0 起 新版 / 旧版(1.3.9) / qookie样式（测试）|SettingQookiePlayerActivity:31 启用 qookie 播放器样式、SettingTerminalPlayerActivity:249 播放器控制栏样式|PlayerActivity:1064、PlayerLayoutEditorActivity:43、RoundQookie:16、SettingsAdapter:201|PlayerActivity:1069、RoundQookie:22,34,53|接受|合用一键，两处入口。缺失回读旧样式，2 受主题许可约束|
|`player_volume_gain`|Float|100|0…100%|SettingTerminalPlayerActivity:109 软件音量增益（0-100）|AudioPlayerService:1083、PlayerActivity:1367、ShortVideoFeedFragment:914、VolumeGainPanel:43|PlayerActivity:5819、VolumeGainPanel:47|接受|保留|
|`player_zoom_boundary_haptic`|Boolean|false|布尔|SettingTerminalPlayerActivity:100 缩放到头震动提示|PlayerActivity:1446|—|接受|保留|
|`position`|—|—|未确认|—|—|—|接受|仅兼容，未定位有效存取，不清除|
|`pref_switch_danmaku`|Boolean|true|布尔|—|PlayerActivity:3829,3863|PlayerActivity:3853|接受|保留|
|`privacy_lock_enable`|Boolean|false|布尔|—|PrivacyLockUtil:22,43|PrivacyLockUtil:38|接受|保留|
|`privacy_lock_password_hash`|String|""|字符串|—|PrivacyLockUtil:26,34|PrivacyLockUtil:30|敏感|保留受限键，沿用授权与账号隔离|
|`privacy_mode`|Boolean|false|布尔|PrivacySecuritySettingsActivity:22 不留浏览记录（隐私模式）|AudioProgressStore:117、CookieGenerator:76、HistoryApi:97,138、PlayerActivity:955,1921、VideoInfoApi:205,217|—|接受|保留|
|`private_msg_auto_read_enable`|Boolean|true|布尔|SettingPrefActivity:83 私信自动已读|PrivateMsgActivity:365|—|接受|保留|
|`private_msg_draft_v2_*_*`|String|null / ""|字符串|—|PrivateMsgActivity:493,525,566|PrivateMsgActivity:526,558,559|未列|保留|
|`private_msg_legacy_layout`|Boolean|false|布尔|SettingPrefActivity:89 旧版私信输入布局|PrivateMsgActivity:329|—|接受|保留|
|`private_msg_unread_badge_enable`|Boolean|false|布尔|SettingLaboratoryActivity:49 私信未读标记|PrivateMsgSessionsAdapter:143|—|接受|保留|
|`private_msg_warn_enable`|Boolean|true|布尔|SettingPrefActivity:85 陌生人私信提示|PrivateMsgActivity:667|—|接受|保留|
|`qookie_cover_card_style`|Boolean|false|布尔|—|SettingUIActivity:251、VideoCardAdapter:125|SettingUIActivity:257|接受|保留|
|`qookie_cover_only_recommend`|Boolean|false|布尔|—|SettingUIActivity:253、VideoCardAdapter:126|SettingUIActivity:259|接受|保留，依赖封面卡片样式|
|`qookie_cover_title_size`|Int|13|10…24 sp|—|VideoCardHolder:36|SettingUIActivity:663|接受|保留|
|`qookie_menu_double_tap`|—|—|未确认|—|—|—|接受|仅兼容，未定位有效存取，不清除|
|`qookie_menu_enable`|Boolean|false|布尔|SettingQookieMenuActivity:34 启用 qookie 菜单样式|InstanceActivity:78、MenuActivity:87|—|接受|保留，依赖主题许可和对应样式|
|`qookie_menu_hide_content`|Boolean|false|布尔|SettingQookieMenuActivity:61 呼出时隐藏页面内容|—|—|接受|存疑，只有列表写入。保留旧值，勿承诺生效|
|`qookie_menu_padding_exempt`|—|—|未确认|—|—|—|接受|仅兼容，未定位有效存取，不清除|
|`qookie_menu_sensitivity`|Int|24|整型，未见统一限制|SettingQookieMenuActivity:66 呼出灵敏度|—|—|接受|存疑，只有列表写入。保留旧值，勿承诺生效|
|`qookie_menu_show_labels`|Boolean|false|布尔|SettingQookieMenuActivity:44 按钮下方显示名称|MenuActivity:414|—|接受|保留，依赖主题许可和对应样式|
|`qookie_menu_style`|Int|0|0 轮盘 / 1 扇叶|SettingQookieMenuActivity:51 扇叶式菜单|MenuActivity:411|—|接受|保留，依赖主题许可和对应样式|
|`qookie_pm_compose_enable`|Boolean|false|布尔|SettingQookiePrivateMsgActivity:34 启用 qookie 私信样式|PrivateMsgActivity:69,282|—|接受|保留，依赖主题许可和对应样式|
|`qookie_pm_follow_bottom_threshold_dp`|Int|60|≥0 dp|SettingQookiePrivateMsgActivity:53 跳转底部触发阈值|PrivateMsgActivity:767|—|接受|保留，依赖主题许可和对应样式|
|`qookie_pm_hide_threshold_dp`|Int|48|1…240 dp|SettingQookiePrivateMsgActivity:47 按钮隐藏滚动阈值|PrivateMsgActivity:263|—|接受|保留，依赖主题许可和对应样式|
|`qookie_pm_long_press_bottom`|Boolean|true|布尔|SettingQookiePrivateMsgActivity:43 长按发私信回到底部|PrivateMsgActivity:241|—|接受|保留，依赖主题许可和对应样式|
|`qookie_pm_padding_exempt`|—|—|未确认|—|—|—|接受|仅兼容，未定位有效存取，不清除|
|`qookie_quick_actions`|String|null|QookieQuickActions 动作 ID 串|—|BaseActivity:935、QookieQuickActionsActivity:43|QookieQuickActionsActivity:63|接受|保留，依赖快捷面板开启|
|`qookie_quick_enable`|Boolean|false|布尔|SettingQookieQuickPanelActivity:28 启用快捷面板|BaseActivity:798、SharedPreferencesUtil:324|SharedPreferencesUtil:327|接受|保留，新值优先于旧快捷面板|
|`qookie_quick_label_sp`|Int|11|8…24 sp|SettingQookieQuickPanelActivity:43 名称字号|BaseActivity:918|—|接受|保留，依赖快捷面板开启|
|`qookie_quick_labels`|Boolean|true|布尔|SettingQookieQuickPanelActivity:37 显示按钮名称|BaseActivity:912|—|接受|保留，依赖快捷面板开启|
|`qookie_quick_offset_x`|Int|0|-80…80 dp|SettingQookieQuickPanelActivity:40 水平位置偏移|BaseActivity:916|—|接受|保留，依赖快捷面板开启|
|`qookie_quick_sensitivity`|Int|70|20…200 dp|SettingQookieQuickPanelActivity:31 呼出灵敏度|BaseActivity:873|—|接受|保留，依赖快捷面板开启|
|`qookie_quick_size`|Int|100|60…160%|SettingQookieQuickPanelActivity:34 面板大小|BaseActivity:909|—|接受|保留，依赖快捷面板开启|
|`qookie_round_prompt_shown`|—|—|未确认|—|—|—|接受|废弃提示，保留旧值，见 SharedPreferencesUtil:169|
|`quick_cache_quality`|Int|0|0…6 询问 / 最高 / 1080 / 720 / 480 / 360 / 音频|DownloadStorageSettingsActivity:29 快速缓存清晰度|QualityChooserActivity:240|—|未列|保留|
|`quick_panel_migration_applied`|Boolean|缺失|布尔|—|SharedPreferencesUtil:322|SharedPreferencesUtil:325|接受|保留一次性标志，防止覆盖后续关闭|
|`quick_swipe_enable`|Boolean|false|布尔|—|SharedPreferencesUtil:323|—|接受|旧开关显式开且新键缺失才迁入快捷面板|
|`rb_device`|String|null|字符串|—|BgmApi:212|BgmApi:224|敏感|保留受限键，沿用授权与账号隔离|
|`rb_tid`|String|""|字符串|—|BgmApi:1438|BgmApi:314|敏感|保留受限键，沿用授权与账号隔离|
|`rb_token`|String|null|字符串|—|BgmApi:242|BgmApi:271,313|敏感|保留受限键，沿用授权与账号隔离|
|`rcmd_block_mids`|String|""|字符串|RecommendSearchSettingsActivity:38 推荐屏蔽的 UP 主|RecommendApi:220|—|接受|保留|
|`rcmd_block_words`|String|""|字符串|RecommendSearchSettingsActivity:40 推荐屏蔽的关键词|RecommendApi:234|—|接受|保留|
|`recent_up_display_enable`|Boolean|true|布尔|SettingPrefActivity:76 最近更新的UP主|DynamicActivity:405、DynamicAdapter:52|—|接受|保留|
|`refix_default_mute`|Boolean|false|布尔|SettingTerminalPlayerActivity:116 默认静音播放|VideoInfoFragment:967|—|接受|保留|
|`refix_image_disable_swipe`|Boolean|false|布尔|SettingPrefActivity:143 图片页禁用右滑退出|ImageViewerActivity:91|—|接受|保留|
|`refix_key_binding_enable`|Boolean|false|布尔|—|KeyActionBinder:94、KeyBindingSettingsActivity:34|KeyBindingSettingsActivity:37|接受|保留|
|`refix_key_binding_map`|String|""|字符串|—|KeyActionBinder:185|KeyActionBinder:114,206|接受|保留|
|`refix_key_binding_volume_system`|Boolean|false|布尔|—|KeyActionBinder:315、KeyBindingSettingsActivity:40|KeyBindingSettingsActivity:43|接受|保留|
|`refix_msg_bubble`|Boolean|true|布尔|NotificationBackgroundSettingsActivity:36 新消息悬浮气泡|GlobalUnreadBubble:82,130、MessageActivity:531|—|接受|保留|
|`refix_msg_layout_mode`|Int|0|0…2 大列表 / 小列表 / 小图标|—|MessageActivity:319、SettingUIActivity:370,380|SettingUIActivity:382|接受|保留|
|`refix_mute_entry_style`|Int|0|0 起 默认（并排） / 自定义（播放下方） / 关闭入口|SettingTerminalPlayerActivity:119 静音播放入口|VideoInfoFragment:494|—|接受|保留|
|`refix_network_restore_toast`|Boolean|true|布尔|SettingPrefActivity:146 断网恢复提示|NetworkWatcher:67|—|接受|保留|
|`refix_reply_timestamp_link`|Boolean|true|布尔|SettingPrefActivity:149 评论时间戳可跳转|ReplyAdapter:312|—|接受|保留|
|`refix_volume_key_adjust`|Boolean|true|布尔|SettingTerminalPlayerActivity:126 调音支持按键/数值微调|PlayerActivity:1408,8132|—|接受|保留|
|`refix_volume_pause_video`|Boolean|true|布尔|SettingTerminalPlayerActivity:123 调音时暂停视频|PlayerActivity:5835|—|接受|保留|
|`refresh_scroll_button_enable`|—|—|未确认|—|—|—|接受|废弃入口，保留备份兼容，见 SharedPreferencesUtil:156|
|`refresh_token`|String|""|字符串|—|NetWorkUtil:727、SpecialLoginActivity:132|AccountManager:127,228|敏感|保留受限键，沿用授权与账号隔离|
|`related_enable`|Boolean|true|布尔|SettingInfoActivity:44 视频相关推荐|VideoInfoActivity:198|—|接受|保留|
|`reply_long_click_menu`|Boolean|false|布尔|SettingRepliesActivity:47 长按评论弹操作菜单|ReplyAdapter:327,525|—|接受|保留|
|`reply_marquee_name`|Boolean|true|布尔|SettingRepliesActivity:46 昵称不换行显示|ReplyAdapter:302|—|接受|保留|
|`resume_page_enable`|Boolean|false|布尔|NotificationBackgroundSettingsActivity:29 记住退出页面|BaseActivity:158、SplashActivity:177|—|接受|保留|
|`resume_page_stack`|String|""|字符串|—|ResumePageUtil:183|ResumePageUtil:124,136,197|接受|保留|
|`round_15_migration_applied`|—|—|未确认|—|—|—|接受|仅兼容，未定位有效存取，不清除|
|`round_legacy_padding_applied`|—|—|未确认|—|—|—|接受|仅兼容，未定位有效存取，不清除|
|`round_ui_mode`|String|auto|auto / round / square|—|BaseActivity:172、ScreenProfile:144、SettingUIActivity:597,614|SettingUIActivity:536,623|接受|保留，受圆屏适配开关控制|
|`save_ban_gallery`|Boolean|true|布尔|DownloadStorageSettingsActivity:34 禁止视频在相册中显示|FileUtil:95|—|接受|保留|
|`save_path_pictures`|String|Pictures/哔哩终端/|字符串|DownloadStorageSettingsActivity:25 图片下载路径|FileUtil:110|—|接受|保留|
|`save_path_video`|String|Android/media/{包名}/|字符串|DownloadStorageSettingsActivity:23 视频缓存路径|FileUtil:88|—|接受|保留|
|`screen_center_gap_dp`|Int|40|≥0 dp|SettingQookiePageActivity:37 上下内缩距离|ScreenCenterScroll:135|—|接受|保留，依赖列表内缩|
|`screen_center_scroll_enable`|Boolean|圆屏且页面文案开|布尔|SettingQookiePageActivity:33 列表上下内缩|ScreenCenterScroll:73,84,85|—|接受|优先显式选择，见 ScreenCenterScroll.shouldInset|
|`screen_keep_on_enable`|Boolean|false|布尔|SettingPrefActivity:74 保持屏幕常亮|BaseActivity:1323|—|接受|保留|
|`search_bgm_source`|Boolean|true|布尔|—|SearchBangumiFragment:151|SearchBangumiFragment:284|接受|保留，番剧分类内独立入口|
|`search_category_sort`|String|""|分号分隔，视频固定首位|—|SearchSortActivity:66|SearchSortActivity:167|接受|保留|
|`search_default_content_enable`|Boolean|false|布尔|RecommendSearchSettingsActivity:47 搜索框显示推荐内容|SearchActivity:156|—|接受|保留|
|`search_history`|String|[]|字符串|—|SearchHistoryStore:33|SearchHistoryStore:82|未列|保留|
|`search_hot_enable`|Boolean|false|布尔|RecommendSearchSettingsActivity:49 搜索页显示热搜|SearchActivity:338|—|接受|保留|
|`search_last_keyword`|String|""|字符串|—|SearchActivity:453|SearchActivity:897|接受|保留|
|`search_suggestions_enable`|Boolean|true|布尔|RecommendSearchSettingsActivity:45 搜索建议|SearchActivity:155|—|接受|保留|
|`setup`|Boolean|false|布尔|—|SplashActivity:159|AccountManager:132、IntroductionActivity:26|接受|保留|
|`share_aid`|—|—|未确认|—|—|—|接受|仅兼容，未定位有效存取，不清除|
|`share_author`|—|—|未确认|—|—|—|接受|仅兼容，未定位有效存取，不清除|
|`share_author_mid`|—|—|未确认|—|—|—|接受|仅兼容，未定位有效存取，不清除|
|`share_bvid`|—|—|未确认|—|—|—|接受|仅兼容，未定位有效存取，不清除|
|`share_cover`|—|—|未确认|—|—|—|接受|仅兼容，未定位有效存取，不清除|
|`share_exp_aids`|String|""|字符串|—|VideoInfoFragment:829|VideoInfoFragment:845|接受|保留|
|`share_exp_day`|String|""|字符串|—|VideoInfoFragment:828|VideoInfoFragment:844|接受|保留|
|`share_title`|—|—|未确认|—|—|—|接受|仅兼容，未定位有效存取，不清除|
|`short_video_home_feed`|Boolean|false|布尔|RecommendSearchSettingsActivity:42 短视频使用首页推荐|ShortVideoFeedFragment:231|—|接受|保留|
|`short_video_prebuffer`|Boolean|false|布尔|SettingLaboratoryActivity:80 预缓冲下一条（实验）|ShortVideoFeedFragment:769|—|接受|保留|
|`short_video_seen_aids`|String|""|字符串|—|ShortVideoFeedApi:212|ShortVideoFeedApi:240|接受|保留|
|`sleep_minutes`|—|—|未确认|—|—|—|接受|仅兼容，未定位有效存取，不清除|
|`snackbar_enable`|Boolean|true|布尔|SettingPrefActivity:125 提示样式（气泡/横条）|BaseActivity:1409、MsgUtil:43,52、PlayerActivity:8993|—|接受|保留|
|`splash_new_ui`|Boolean|true|布尔|SettingPrefActivity:130 新版开屏动画|SplashActivity:87|—|接受|保留，依赖新版设计|
|`splash_wait_requests`|Boolean|false|布尔|SettingPrefActivity:133 启动时等待请求完成|SplashActivity:89|—|接受|保留|
|`state_search_keyword`|—|—|未确认|—|—|—|接受|仅兼容，未定位有效存取，不清除|
|`state_search_page`|—|—|未确认|—|—|—|接受|仅兼容，未定位有效存取，不清除|
|`tags_enable`|Boolean|true|布尔|SettingInfoActivity:43 显示视频标签|VideoInfoFragment:357|—|接受|保留|
|`terminal_update_pkg`|String|""|字符串|—|AppInfoApi:64|AppInfoApi:69,72|接受|保留|
|`theme_seed_color`|Int|0|色值，0 默认|—|ThemeManager:362|ThemeManager:320,337|接受|保留|
|`third_auto_*`|Boolean|true|布尔|—|SourcePreferenceStore:56|SourcePreferenceStore:60|未列|保留业务状态，勿统一初始化|
|`third_channel_health_v1`|String|""|字符串|—|SourceChannelHealth:139|SourceChannelHealth:189|接受|保留业务状态，勿统一初始化|
|`third_ep_*`|Int|-1|整型，未见统一限制|—|SourcePreferenceStore:66|SourcePreferenceStore:71|未列|保留业务状态，勿统一初始化|
|`third_line_*`|String|""|字符串|—|SourcePreferenceStore:41|SourcePreferenceStore:45|未列|保留业务状态，勿统一初始化|
|`third_sniff_enabled`|Boolean|false|布尔|—|SourceManager:440|SourceManager:444|未列|保留业务状态，勿统一初始化|
|`third_sources_seeded_v1`|Boolean|false|布尔|—|SourceDefaults:47|SettingsBackupUtil:229、SourceDefaults:50,61|接受|保留业务状态，勿统一初始化|
|`third_sources_v1`|String|""|字符串|—|SourceStore:46|SourceStore:86|接受|保留业务状态，勿统一初始化|
|`time_center_title`|Boolean|false|布尔|—|BaseActivity:1253、LocalListActivity:218、SettingUIActivity:344、VideoInfoActivity:109|SettingUIActivity:347|接受|保留|
|`title`|—|—|未确认|—|—|—|接受|仅兼容，未定位有效存取，不清除|
|`title_navigation_mode`|Int|0|0 起 关闭 / 仅视频详情 / 详情与浏览页|SettingPrefActivity:65 长按标题栏快捷返回|BaseActivity:1050,1054、VideoInfoActivity:140|—|接受|保留，关闭时沿用独立长按设置|
|`titlebar_fade`|Boolean|true|布尔|—|BaseActivity:1109、SettingUIActivity:334|SettingUIActivity:336|接受|保留|
|`topbar_refresh_enable`|Boolean|true|布尔|—|RefreshMainActivity:100|—|接受|保留只读兼容，有消费证据|
|`tutorial_pager_*`|Boolean|true|布尔|—|SearchActivity:146、TutorialHelper:237、TutorialManagerActivity:153|SearchActivity:248、TutorialHelper:245,265、TutorialManagerActivity:158,202,216|接受|保留业务状态，勿统一初始化|
|`tutorial_ver_*`|Int|-1 / 0|整型，未见统一限制|—|TutorialActivity:59、TutorialHelper:194,195、TutorialManagerActivity:147,176,199|TutorialActivity:61、TutorialManagerActivity:177,182,200,209|接受|保留业务状态，勿统一初始化|
|`tutorial_version`|—|—|未确认|—|—|—|未列|仅兼容，未定位有效存取，不清除|
|`ui_anim_scale`|Int|100|50…150%|—|DesignTokens:124、SettingUIActivity:210|SettingUIActivity:555,779|接受|保留|
|`ui_card_color`|Int|0|ARGB，0 跟随|—|CardColorActivity:62,148、UiAlpha:267|CardColorActivity:75,139、SettingUIActivity:564|接受|保留|
|`ui_card_radius`|Int|10|0…24 dp|—|SettingUIActivity:204、UiAlpha:227|SettingUIActivity:553,759|接受|保留|
|`ui_card_stroke`|Int|100|0…100|—|SettingUIActivity:207、UiAlpha:235|SettingUIActivity:554,769|接受|保留|
|`ui_disable_animation`|Boolean|false|布尔|SettingPrefActivity:119 关闭界面过渡动画|AnimationUtils:16、BaseActivity:1568、DesignTokens:122、InstanceActivity:68、SplashActivity:425|—|接受|保留|
|`ui_landscape`|Boolean|false|布尔|—|BaseActivity:149,1540、DynamicInfoFragment:74、OpusInfoFragment:69、PlayerActivity:1046,6627、RefreshListFragment:339、ReplyFragment:167、ReplyInfoActivity:90、SearchFragment:387、SettingUIActivity:325、VideoInfoFragment:290|SettingUIActivity:327|接受|保留|
|`ui_liquid_glass`|Boolean|false|布尔|—|SettingUIActivity:243、UiAlpha:276|SettingUIActivity:245,565|接受|保留|
|`ui_panel_alpha`|Int|0|0…100|—|SettingUIActivity:186、UiAlpha:76|SettingUIActivity:730|接受|保留|
|`ui_rotatory_enable`|Boolean|false|布尔|—|BaseActivity:711、RotaryNestedScrollView:40、RotaryRecyclerView:147、RotaryScrollView:40、SettingUIActivity:191|SettingUIActivity:193|接受|保留|
|`ui_rotatory_image_zoom`|Boolean|false|布尔|SettingLaboratoryActivity:55 表冠缩放图片|ImageViewerActivity:59|—|接受|保留|
|`ui_rotatory_image_zoom_step`|Float|0|0 自动 1.15，实际 1.01…3|SettingLaboratoryActivity:61 表冠缩放灵敏度（图片）|ImageViewerActivity:65|—|接受|保留，依赖图片缩放开关|
|`ui_rotatory_recycler`|Float|0|0…20，0 自动|—|BaseActivity:739、RotaryRecyclerView:148、SettingUIActivity:197|SettingUIActivity:741|接受|保留|
|`ui_rotatory_scroll`|Float|0|0…20，0 自动|—|BaseActivity:740、RotaryNestedScrollView:41、RotaryScrollView:41、SettingUIActivity:200|SettingUIActivity:749|接受|保留|
|`ui_rotatory_video_zoom`|Boolean|false|布尔|SettingLaboratoryActivity:57 表冠缩放视频|PlayerActivity:8154|—|接受|保留|
|`ui_rotatory_video_zoom_step`|Float|0|0 自动 1.08，实际 1.01…3|SettingLaboratoryActivity:63 表冠缩放灵敏度（视频）|PlayerActivity:8159|—|接受|保留，依赖视频缩放开关|
|`ui_splashtext`|String|欢迎使用\nRe：哔哩终端|字符串|SettingPrefActivity:128 开屏文字|SplashActivity:90|—|接受|保留|
|`update_check_on_start`|Boolean|true|布尔|SettingPrefActivity:98 启动时检查更新|UpdateManager:587|—|接受|保留|
|`update_last_auto_check_ms`|Long|0|长整型|—|UpdateManager:602|UpdateManager:615,673|接受|保留|
|`update_log_seen_code`|Int|-1|整型，未见统一限制|—|MenuActivity:321|MenuActivity:329|接受|保留|
|`update_mirror_prefix`|String|""|字符串|—|UpdateManager:233|UpdateManager:260|接受|保留|
|`update_official_first`|Boolean|true|布尔|—|UpdateManager:241|UpdateManager:245|接受|保留|
|`update_skipped_version`|String|""|字符串|—|UpdateManager:591,620|UpdateManager:651,672|接受|保留|
|`url`|—|—|未确认|—|—|—|接受|仅兼容，未定位有效存取，不清除|
|`usage_stats_enable`|—|—|未确认|—|—|—|接受|仅兼容，未定位有效存取，不清除|
|`usage_stats_last_day`|String|""|字符串|—|LaunchPing:35|LaunchPing:39|接受|保留|
|`usage_stats_opt_in`|Boolean|false|布尔|SettingPrefActivity:54 活跃设备统计|CrashReportUtil:52|—|本机|本机专用，禁止从备份授权|
|`video_summary_note_enable`|Boolean|true|布尔|SettingPrefActivity:68 显示视频摘要/笔记入口|VideoInfoFragment:702|—|接受|保留|
|`wallpaper_library_included`|Int|31|0…31 位掩码|—|WallpaperLibrary:66|WallpaperLibrary:74|未列|保留，依赖本机槽位文件|
|`wallpaper_library_last`|Int|0|0…5|—|WallpaperLibrary:37|WallpaperLibrary:39|未列|保留，依赖本机槽位文件|
|`wallpaper_library_luma_*`|Float|-1|浮点，未见统一限制|—|WallpaperLibrary:109|WallpaperLibrary:155|未列|保留，依赖本机槽位文件|
|`wallpaper_library_meta_*`|Int|0|整型，未见统一限制|—|WallpaperLibrary:103,108|WallpaperLibrary:156|未列|保留，依赖本机槽位文件|
|`wallpaper_library_mode`|Int|0|0 原图 / 1…5 指定 / 6 轮换|—|WallpaperLibrary:52|WallpaperLibrary:60|未列|保留，依赖本机槽位文件|
|`wallpaper_library_seed_*`|Int|0|整型，未见统一限制|—|WallpaperLibrary:104|WallpaperLibrary:154|未列|保留，依赖本机槽位文件|
|`wbi_mixin_key`|String|""|字符串|—|ConfInfoApi:70|ConfInfoApi:80|敏感|保留受限键，沿用授权与账号隔离|
