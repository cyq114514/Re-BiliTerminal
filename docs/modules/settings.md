# 设置与主题（SettingMainActivity / SettingsAdapter / 主题 / SP 兼容）

> 什么时候读：新增或修改设置项、设置页、设置搜索、强调色/主题、界面开关，或排查"设置不生效/升级后设置丢失/设置页闪退/搜不到设置"时。
> 路径约定：Java 路径省略前缀 `app/src/main/java/com/RobinNotBad/BiliClient/`；清单指 `app/src/main/AndroidManifest.xml`。

## 先读

| 文件 | 关键位置 | 为什么先读 |
| --- | --- | --- |
| `activity/settings/SettingMainActivity.java` | 类 `:22`、`onCreate:30`、搜索入口 `:36-39`、卡片入口 `:66-190` | 设置中心只是"卡片 + Intent"，不含任何设置值；新页面要么加卡片，要么挂到已有页 |
| `adapter/SettingsAdapter.java` | `typeMap:40-58`、`getItemViewType:66-69`、`ChooseHolder:208`（`bindMulti:290`）、`InputHolder:332`、`OpenHolder:430-456` | 列表型设置的渲染与写值全部按 **`type` 字符串**分派；`choose` 的存储类型由选项个数决定 |
| `model/SettingSection.java` | `:3-21`（`id` 的两种语义） | 普通类型 `id` = SP key；`open` 类型 `id` = 目标 Activity 全类名 |
| `activity/settings/SettingSearchActivity.java` | `EXTRA_SCROLL_TITLE:40`、`AUTO_PAGES:155-167`、`buildIndex:171-189`、`Class.forName:184` | 搜索索引 = 列表页 `buildSections` 自动生成 + 自绘页手写；漏注册只"搜不到"不崩 |
| `util/SharedPreferencesUtil.java`（264 行） | key 常量 `:10-153`、登录态字段 `:155-168`、静态实例 `:170`、类型兜底 `:178-198`、`putStringSync:212`、`putIntSync:222` | 全项目 SP 入口；类型对不上靠 `getString` 的 CCE 兜底，只是保险丝不是设计 |
| `ui/theme/ThemeManager.java` | `KEY_SEED:40`、`DEFAULT_*:43-52`、派生色 `:70-110`、`setSeed:158`、弱引用监听 `:77` | 种子色 → HCT 派生；默认种子走硬编码快路径 |
| `ui/theme/ThemeApplier.java` | `apply:61-76`、白名单判定 `:32-45`、开关 tint `:85,216` | 递归换色只认"精确值 + 白名单类型"，不是全局无脑替换 |
| `activity/base/BaseActivity.java` | Classic 覆盖层 `:85-90`、顶栏渐隐 `:472-473` | 旧 UI 兼容层与 `titlebar_fade` 的挂载点 |
| `activity/settings/SettingTerminalPlayerActivity.java` | `buildSections:43`、`scrollToSettingTitle:31`（调用 `RefreshListActivity:140`） | 列表型设置页范式（静态清单，供搜索复用） |

## 内置播放器的 DASH 开关

在「解码与渲染」分组中搜索「DASH」可找到「启用 DASH 播放」和「DASH 实现」，未保存开关时默认关闭 DASH；手动开启且未另选实现时，使用新版索引分段。保留布尔键 `player_dash_manual_v2` 与实现键 `player_dash_core` 的显式保存值，不读取更早的 `player_dash`。仅影响内置播放器的普通视频和 B 站番剧点播，从下一次取流生效，不覆盖已保存的全局和分网络画质。

## 下载与存储：图片磁盘缓存上限

「图片缓存上限」使用 `cache_image_limit_index`（int）：0 自动（主动选择才启用）、1 16MB、2 32MB、3 64MB（默认）。升级时缺失或非法档位仍为 64MB，旧合法档位不改写；备份、导入沿用 SettingSchema 的严格校验。自动档在 Glide 首次后台构建磁盘缓存时才探测：低内存（memoryClass ≤ 64MB 或 isLowRamDevice）或确认可用空间不足 512MB（含满盘）选 16MB，否则 32MB；无法读取空间不误当作满盘。固定档不执行额外空间探测。Glide 4.13.2 的懒 DiskCache.Factory.build 运行在磁盘或源数据执行器，设置保存与 applyOptions 不增加磁盘读取。

此设置只配置 Glide 原有磁盘 LRU 的上限，完整退出并重启应用进程后生效，不手动遍历或清除文件，不保证既有磁盘占用立即收缩。图片内存缓存和位图池、用户下载的图片和音视频都不受影响。「听歌快速加载」音频磁盘缓存由独立的「音频缓存上限」配置，默认仍为 80MB；在既有文件所有权与使用租约保护下，显式档位于下次安全后台维护时生效。图片档位不会改变音频档位，反之亦然。自动清理不是此设置的一部分。

来源：[#294](https://github.com/cyq114514/Re-BiliTerminal/pull/294)（qqcumber100），按不改变既有默认值和不干扰播放器的边界拆分。

## 下载与存储：过期临时缓存自动清理（默认关闭）

「下载与存储 → 自动清理过期缓存」是布尔键 `cache_auto_clean_enable`（SettingSchema 默认 `false`）。仅实际布尔 true 启用；关闭时没有文件操作。开启后冷启动延后约 900ms 在后台线程尝试清理一次。仅处理 LyricProvider 私有内部缓存的 `lyrics/<正整数 cid>.json` 与 `lyrics_<正整数 cid>.json`（严格正 long 的十进制文件名），年龄严格超过 7 天（读取端 TTL 24 小时）。网络歌词的读取、写入（含关闭文件）和删除按规范路径共享进程内所有者登记；读端只阻止该路径的清理，不等待普通写端。网络歌词写端用同目录独占临时文件，在成功关闭后原子重命名发布，新文件提交失败保留原文件；只回收它自己创建的临时文件，不改变离线 lyrics.json 的行为。不同文件与兜底路径的读取互不阻塞。清理仅在已过期、无活动或待执行所有者时非阻塞取得独占租约；如果读时间戳后有网络歌词写入开始或结束，即保留本次候选。前台读取不等待维护任务，不依赖 mtime 推断正在运行的写入者。逐个复核普通文件、规范化路径、时间戳，线程中断即停止，不递归、不建目录；遇到缓存路径别名、符号链接或无法确认路径的目录保留。不依赖 Android API 19 以上的文件 API。目录为系统提供的本应用私有缓存；此方案不声称防止具有同一 UID 或更高权限的外部进程恶意修改文件系统。

明确保留：所有弹幕（第三方弹幕的文件交接没有使用租约；播放页弹幕已有取用时清理）、任何 `.tmp`/`.part`（包括回退音频缓冲与断点续传）、`incoming_video`、音频成品与整个 `audio_cache_v2`、随媒体保存的离线 `lyrics.json`、下载/导出/更新安装包、Glide、账号、设置、数据库与不符合精确歌词文件名的条目；不改变这些缓存已有维护策略。这个范围有意小于 #362 原提案。失败保留文件，不影响启动；回滚 revert 对应提交，不迁移既有设置键。

来源：[#362](https://github.com/cyq114514/Re-BiliTerminal/pull/362)（保守 opt-in 拆分，默认关闭）。

## 表冠灵敏度

「界面设置 → 表冠灵敏度」分别保存详情（视频、动态、图文）、评论（含独立回复页）、通用三个整数百分比键，输入 10–150。新安装默认均为 100%，未明确设置某档时仍继承旧全局键或旧 float 倍率（沿用旧 50–150 的范围）；查看设置不产生新覆盖值，备份恢复优先使用显式三档值。输入失焦或离开页面后生效。图片和视频画面缩放继续使用实验室各自独立的步进设置，不乘以通用倍率。Qookie 更多连续按轴值滚动，通用灵敏度只缩放轴值，不把它变成整格步进。视频、动态、图文详情的表冠事件只交给当前选中的子页，边界不转给离屏评论或正文。

## 圆屏默认设置

首次设置或启动识别到圆形设备，或在圆屏适配中选用强制圆形布局时，默认播放器自动切为 Qookie 并提示反馈和回退路径。强制方形、旧版控制栏和已明确设置的主题不自动切换。手动关闭后不再提示。圆屏横纵边距默认均为 0%，开关两侧独立记忆。旧迁移标记不能区分自动值和手动值，升级保留已存边距，可在界面设置中恢复当前边距。主菜单、收藏夹视频列表、下载列表和设置首页只按用户边距布局，首尾项可滚入圆内。

## 允许改动

- 新增设置项/二级设置页、调整分组与文案、调整默认值（新 key）与描述。
- 列表型页面拆分/合并（保留静态 `buildSections` 供搜索索引）。
- 主题派生算法之外的表现层：`ThemeApplier` 白名单内新增控件类型、补充 `OnThemeChangedListener` 重建 drawable。
- 界面设置页的自绘控件（圆屏/DPI/间距），前提是走 `SharedPreferencesUtil` 且 key 不变。

## 禁止 / 慎改（红线）

1. **改已有 SP key 的名字或类型**：升级用户的值读不出来 → 设置"自己回到默认"，或抛 `ClassCastException`（`getString` 兜底只覆盖 string 读数字/布尔，反向不兜底）。
2. **`type` 字符串与 `typeMap`**（`:40-58`）：`getItemViewType` 直接对 `get()` 结果拆箱，未登记的 type 会 NPE（注释已写明）；新增 type 必须同时补 `onCreateViewHolder`/`onBindViewHolder` 分支。
3. **`choose` 的存储语义**（`:208-330`）：两选项存 **boolean**；三选项及以上存 **int 下标**（`defaultValue` 即默认下标）。改选项数量/顺序 = 老用户已存值被解读成另一项；读侧必须同样按下标（例：`SegmentSkipMode.fromIndex`）。
4. **`open` 类型的 `id`**（`:430-456`，`Class.forName`）：存的是全类名。重构包名/类名 = 设置入口静默失效（只弹"无法打开"）。
5. **`ThemeManager.DEFAULT_SEED / DEFAULT_PRIMARY*` 常量**（`:43-52`）：必须逐字不变，默认主题靠硬编码快路径返回这些常量；改一个字节，所有未自定义主题的用户配色都会变（设计依据 `../decisions-theme-color.md`）。
6. **`ThemeApplier` 的白名单外扩**（`:32-45`）：把品牌蓝/语义色/旧粉当强调色替换，会让状态色与按钮语义混淆。
7. **开关默认值**：`titlebar_fade`（`BaseActivity:472`，默认 true）、`NEW_UI_DESIGN`（`:49`，默认 true）、`ui_disable_animation`（`:63`）等默认值一改，全站观感变化且无法回退。
8. **设置页里顺手改 DB**：`download.db` 版本/列语义不属设置页范围（见 `download.md`）。

## 必查回归清单（按波及面排序）

- [ ] 覆盖升级：旧版本 → 新版本（保留 SP/DB），逐项确认已有设置值仍在；全新安装默认值正确。
- [ ] 搜索链路：新设置项能搜到 → 点开 → 目标页滚到该行（`EXTRA_SCROLL_TITLE` → `RefreshListActivity:140`）。
- [ ] `type` 渲染全覆盖：`switch` / `switch_warn` / `choose`（2 项与 ≥3 项各一）/ `input_int` / `input_float` / `input_string` / `open` / `title` / `divider`。
- [ ] 主题三态：默认种子（快路径）/ 手选种子 / 背景图取色；关闭"新版美学设计"回 Classic 覆盖层（`BaseActivity:85-90`），播放器等 NoSwipe 页不受影响。
- [ ] `titlebar_fade` 开/关；界面设置（界面大小、左右/上下留白、强制 DPI、圆屏适配）。
- [ ] 设置搜索搜不到描述文字是现状（`applyFilter` 只匹配标题与页名）——若改成搜 desc，需确认索引规模与噪声。
- [ ] 输入框写入时机：每次字符变化即写 SP（无防抖），`input_float` 中途解析失败被忽略（`:363-380`）。
- [ ] 圆屏/DPI/深色背景下的设置页可读性（字号 ≥12sp、圆角 10/14dp，见 `../../DESIGN.md`）。

## 新增一个设置项的 4 处（缺一处即"能用但搜不到/进不去"）

1. **列表**：目标页的 `buildSections(Context)` 加 `new SettingSection(type, 标题, id/key, 描述, 默认值[, extra])`。
2. **搜索**：列表型页只需在 `AUTO_PAGES`（`SettingSearchActivity:155-167`）注册过页面即自动入索引；**自绘页（`SettingUIActivity` 等）必须手写 `add(...)` 条目**（`buildIndex:171-189` 之后）。新页面要加一行 `AutoPage`。
3. **SP key**：新 key 常量进 `SharedPreferencesUtil:10-144`；类型（boolean/int/float/string）一旦落库不可更改。
4. **Manifest**：新建 Activity 必须注册（当前清单中 `.activity.settings.*` 共 30 处）；另需确认 `SettingMainActivity` 有卡片入口，否则用户到不了。

## 常见坑

- 1.2.9：菜单设置曾在 `onDestroy` 才落库，杀进程丢改动且加载期退出 NPE → 改"切换即落库"。
- 1.3.0：SP 类型混用（`input_float` 写 float、`getString` 读）→ 横滑灵敏度必崩；修法是读侧 `getFloat` + `getString` CCE 保险丝（`:100-120`）。
- 1.2.8 ANR：Activity 全销毁时主线程 `commit()` 同步写盘，`SettingMainActivity` 5 秒超时 → 只有"写完就要杀进程"才用 `putStringSync:134`，其余一律 `apply()`。
- 主题切换后 `StateListDrawable` 不会被换色：选中态必须 Java 侧重建并注册 `OnThemeChangedListener`（`ThemeApplier:32-45`）。
- 页面跳转用 `Class.forName` 的地方有两处（`SettingsAdapter:450`、`SettingSearchActivity:184`），改类名要一起搜。

## 相关文档

- `../../DESIGN.md`（颜色/字号/圆角/间距规范）、`../decisions-theme-color.md`（主题派生决策）
- `../../app/AGENTS.md` §1（界面约束）与 §5（设置项 4 处）、`../更新日志.md`（1.2.9 / 1.3.0 / 1.2.8 设置相关根因）
- `../变更记录-UI视觉系统升级-20261114.md`（UI 收敛与 `titlebar_fade` 全局化）

## 播放器布局持久化

新版和旧版共用字符串键 `player_button_layouts_v1`，按样式和屏幕形态分组保存归一化坐标、隐藏状态、尺寸上限和不透明度。Qookie 继续使用 `player_qookie_button_order`。两键均在设置备份白名单中。编辑草稿和撤销记录不写入偏好。交互与回归范围见[播放器按钮布局](player.md#播放器按钮布局)。

圆屏音频/音乐播放器的「更多」菜单分别支持按功能 ID 拖拽排序：在「内置播放器设置 → 音量与音频」预设，或在当前有焦点的圆屏播放页完整按住「更多」5 秒进入。短按仍打开原菜单；移动、取消、切页或失焦不会触发排序。两份顺序独立备份（`player_audio_more_order`、`player_music_more_order`），默认顺序在未调整时不写入，未知旧 ID 跳过、新功能补尾。此设置只对圆屏播放器布局生效，不改变既有圆屏适配开关、方屏选项或默认布局。

### 内置图片选择器

头像、私信图片、动态、评论和两处壁纸入口共用 `PickImageUtil`：直接打开应用内图库，不再调用系统选图。不更改字体、备份和本地视频选择。
内置图库只读 Android 媒体库登记的本机图片，沿用现有存储读取权限，不请求写入、不遍历私有目录、不上传图片。动态/评论沿用各自张数上限；结果仍交回原有预览、确认发送或导入流程。

## 版本代号彩蛋（关于页 → 代号页）

版本代号（Vinland、文兰……）只是纪念彩蛋，不参与版本管理；历代档案见仓库根目录 [CODENAMES.md](../../CODENAMES.md)。

- **入口**：`activity_setting_about.xml` 的 `codename_card`，位于版本名/版本号卡片下方、开源仓库卡片上方，与相邻卡片同一套 `MaterialCardView`；XML 默认 `gone`，`AboutActivity.bindCodenameCard()` 查到代号才显示。
- **登记表**：`util/VersionCodenames.TABLE`（条目模型 `model/VersionCodename`，文案与配色在 `values/codename.xml`）。按版本名开头的 major.minor 匹配版本周期，同一周期的补丁版本共用一个代号；没有登记、条目残缺或读取异常都只返回 `null`（入口隐藏），不影响关于页其余内容。
- **预览**：开发者模式（`developer` 开关）下当前版本没有代号时显示最新一条代号，供版本号走到该周期之前提前验收；正式规则不变。
- **代号页**：`activity/settings/VersionCodenameActivity`，通用版式按代号配置填充；插画按配置里的绘制标识创建（`VinlandSeaView` = `vinland_sea`），未知标识不画插画。页面不铺氛围背景、不叠顶栏渐隐，整窗底色直接铺在内容容器（`android.R.id.content`）上并盖住「界面边距」露出的区域，所以不跟随主题色、壁纸与 Qookie 主题；全局字体、界面缩放与「界面边距」照常生效。
- **留白与字距**：可用宽度 ≥300dp 时按参考图的节奏——卡片内边距 16dp、两侧再让 6dp、最大宽 336dp（居中），内容不足一屏时卡片在页面里竖直居中；不足 300dp（手表、开了大字号的手机）收成紧凑版：内边距 8dp、不让位、寄语行距收紧。字号只用 `DesignTokens.FONT_*` 现有档位。主标题单行 + auto-size，字距在代码里拉开（API 21 起 `letterSpacing`，API 19/20 退回用空格），所以 `codename_NNN_title` 按普通写法登记即可。
- **适配**：顶栏沿用 `R.id.top`（圆屏由基类重排，点标题返回）；内容放在 `RotaryScrollView`（表冠滚动走基类路由），圆屏横向收进 `ScreenProfile.contentInsetH`、上下余量走 `allowRoundEdgeScroll`；窄屏上一段文字折成多行、整块可能比视口高，保证的是逐行可滚到眼前。
- **红线**：不要把代号写进 `versionName`、更新判断或 `update.json`；不要给代号页加常驻动画、网络请求或启动期初始化。

回归清单补充：

- [ ] 关于页入口位置与文案（版本名取实际安装版本）；未登记代号的版本不显示入口。
- [ ] 点入口进代号页；系统返回 / 点顶栏 / 系统右划关闭（`windowSwipeToDismiss`）都能回到关于页且滚动位置保留。
- [ ] 圆屏、方屏、1.0 / 1.5 / 1.8 倍界面缩放下文字完整，全部内容都能滚动到达。
- [ ] 自定义壁纸 / 主题色 / Qookie 主题下代号页配色不变，关于页入口照常跟随主题。

## 设置首页排版

设置首页底部的「自定义设置首页」可调整首页分类顺序、同类入口顺序，或将某入口移至另一分类末尾。选择「保存排列」才会应用；取消或直接返回不保存。选择「恢复默认排列」也需保存，只重置首页排列，不清除任何业务设置。可从设置搜索进入编辑器。搜索和编辑入口固定，不可隐藏。未调整时采用 XML 中的原始布局。

此功能不移动子页中的具体开关，不改变页面跳转、权限或登录/开发者可见条件。布局使用普通设置备份中的字符串 `settings_home_layout_v1`，仅保存本地分类和卡片的稳定资源名，无账号、具体配置值或可执行路由。升级时忽略旧 ID 并在原分类补上新卡片；维护现有 ID 不变。备份导入沿用原有合并语义：缺失该键不覆盖本机排列，非法格式不覆盖已有值。新增分类标题应分配稳定的 `homeGroup…` 资源 ID，普通卡片沿用 `cell_setting_open`。

回归：布局纯逻辑、备份及首页权限/生命周期由 JVM 测试覆盖；Standard UI 通过真实设置搜索和触摸完成入口移动、原页面跳转、取消和恢复。旧版 API19/21/28、240×240 方/圆屏及 1.0/1.5/1.8 倍的实机触控与表冠仍须专项验收，不以 JVM/源码检查替代。
