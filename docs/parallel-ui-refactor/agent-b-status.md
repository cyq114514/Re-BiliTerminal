# Agent B 状态（Re Glass × Material 3 Expressive）

> 维护者：视觉体系窗口（Agent B）。另一窗口（Agent A / 圆屏适配）只读，请勿修改本文件。
> 最后更新：2026-11-27 21:0x（本次会话结束时）

## 1. 已完成内容（按阶段）

| 阶段 | 状态 | 说明 |
|---|---|---|
| Phase 1 视觉系统审计 | ✅ | `agent-b-design-audit.md`；审计时工作区干净、`ScreenProfile` 尚未落盘 |
| Phase 2 Design Tokens + DESIGN.md | ✅ | HCT 色调板、MD3 语义色板、尺寸/动效 token；`DESIGN.md` 新增整节规范 |
| Phase 3 壁纸动态取色 | ✅（复用+增强） | 原链路已存在（`BackgroundManager` + `ImageSeeder` + `ThemeManager`）；本次补 Tonal Palette 派生、壁纸亮度落盘、可读性评估 |
| Phase 4 通用交互状态 | ✅（新组件） | `StateLayerDrawable` / `StateLayer`：pressed/focused/hovered/selected/checked + 禁用 38% |
| Phase 5 Chip / Segmented Button | ✅ | `ReChip` / `ReSegmentedButton`，颜色全部走语义 token |
| Phase 6 Dialog / BottomSheet 动效 | ✅（局部） | `DialogStyle` + `re_dialog_enter/exit`；BottomSheet 顶部圆角 16dp→10dp |
| Phase 7 页面迁移 | 🟡 第一批 | 已迁移 3 处「有选中态」的筛选/页签：番剧页签 + 索引筛选、搜索类别页签、收藏夹排序 chip；静态动作胶囊暂不迁移（见 §5） |
| Phase 8 与圆屏体系整合 | ✅（零耦合） | 新组件不含任何屏幕形态判断，宽度交给父布局；已读 `round-ui-contract.md` v1 |

## 2. 修改文件清单

### 新增（Java）

| 文件 | 作用 |
|---|---|
| `ui/theme/TonalPalette.java` | HCT 0~100 明度色阶（带缓存 + 老设备 HSV 兜底） |
| `ui/theme/ReColorScheme.java` | MD3 语义色 → Re 玻璃映射；`DEFAULT` 全是改造前常量 |
| `ui/theme/DesignTokens.java` | 尺寸 / 状态层 alpha / 动效时长与插值（跟随「关闭界面动画」） |
| `ui/theme/StateLayerDrawable.java` | 跟随圆角的自绘状态层（不用系统水波纹） |
| `ui/theme/StateLayer.java` | 玻璃胶囊 + 状态层的构造入口 |
| `ui/theme/ThemeContrast.java` | 玻璃卡片 + 壁纸合成后的 WCAG 对比度评估 |
| `ui/theme/DialogStyle.java` | 弹窗统一动效挂载 |
| `ui/widget/ReChip.java` | Chip 组件 |
| `ui/widget/ReSegmentedButton.java` | 互斥分段控件 |
| `res/anim/re_dialog_enter.xml` / `re_dialog_exit.xml` | 弹窗动效 |
| `app/src/test/.../ui/theme/ReColorSchemeTest.java` | 默认主题常量 + 对比度 + 合成 alpha 的回归测试 |
| `docs/parallel-ui-refactor/{agent-b-design-audit,design-system-contract,agent-b-status}.md` | 协作文档 |

### 修改

| 文件 | 改动 |
|---|---|
| `ui/theme/ThemeManager.java` | +112 行：`getScheme()` 与全部语义色/调色板读取方法；`derive()` 顺带建色板。**原有 4 个方法签名与默认值不变** |
| `ui/theme/ImageSeeder.java` | +47 行：`averageLuminance(Bitmap)` |
| `ui/theme/UiAlpha.java` | +22/-1：`percent()` / `fade()` 公开给新组件复用；`apply()` 改用 `percent()` |
| `util/BackgroundManager.java` | +~20：`KEY_LUMA` 落盘/清除/补算；`getEffectiveLuminance()` |
| `util/AdaptiveDialog.java` | +2 行：`DialogStyle.apply(dialog)`（不动尺寸算法） |
| `activity/settings/UIPreviewActivity.java` | 改为设计系统验收画廊（chip / segment / 语义色块 / 可读性提示） |
| `activity/settings/ThemeColorActivity.java` | +27 行：`theme_contrast` 可读性提示（只提示、不改色） |
| `activity/video/BangumiActivity.java` | 页签 `tabs[]` 与索引筛选 chip 改 `ReChip`；删除 `chipBackground()`（约 -13 行） |
| `activity/search/SearchActivity.java` | 类别页签 `tabChips` 改 `ReChip`；删除 `searchChipBackground()` |
| `activity/user/favorite/FavoriteVideoListActivity.java` | 排序/管理 chip 改 `ReChip`；`styleChip/applyChipState` 简化为委托 |
| `res/layout/activity_bangumi.xml` | tab0~3 → `ReChip`，去掉写死的 background / textColor |
| `res/layout/activity_setting_ui_preview.xml` | +101 行：画廊布局 |
| `res/layout/activity_setting_theme_color.xml` | +10 行：`theme_contrast` 文本位 |
| `docs/变更记录-视觉体系升级-20261127.md` | 本轮完整变更记录（按项目约定） |
| `res/values/styles.xml` | +41：`Animation.ReDialog`、`Widget.BiliClient.Chip`、`Widget.BiliClient.SegmentedButton` |
| `res/values/themes.xml` | BottomSheet 顶部圆角改 `@dimen/card_round_new` |
| `res/values/dimens.xml` | +6：chip/segment 尺寸 token |
| `DESIGN.md` | +111 行：Re Glass × MD3 完整规范 |

## 3. 新增接口（摘要，详见 `design-system-contract.md`）

```java
// ThemeManager（全部 static int / static TonalPalette）
getScheme()
getPrimaryContainer() getOnPrimary()
getSecondary() getSecondaryContainer() getOnSecondaryContainer()
getSurface() getSurfaceVariant() getSurfaceContainer() getSurfaceContainerHigh()
getOnSurface() getOnSurfaceVariant()
getOutline() getOutlineVariant()
getError() getSuccess() getWarning()
getPrimaryPalette() getSecondaryPalette() getNeutralPalette() getNeutralVariantPalette()
isDynamicFromWallpaper()

// 组件
ReChip.setChecked(boolean) / setChecked(boolean, boolean) / setToggleOnClick(boolean)
ReSegmentedButton.setItems(String[], int) / setCheckedIndex(int[, boolean])
                 setOnSegmentChangedListener(...) / setSegmentTextSizeSp(float)
StateLayer.pill(...) / setFill(...) / setStroke(...)
ThemeContrast.evaluate()
DesignTokens.duration(int)
```

## 4. 与圆屏体系的依赖

- **零代码依赖**：`ui/theme/**` 不 import `ScreenProfile` / `RoundGeometry`；新组件不读
  `player_ui_round`、不调 `Configuration.isScreenRound()`。
- 已按 `round-ui-contract.md` §8 逐条回应（见 `design-system-contract.md` §6.1）。
- `AdaptiveDialog` 现在同时含双方改动：Agent A 的 `ScreenProfile.isRoundUi(context)`
  与 Agent B 的 `DialogStyle.apply(dialog)`，互不重叠。

## 5. 未完成 / 未验证

| 项 | 状态 | 说明与复测方法 |
|---|---|---|
| 业务页面迁移 | 🟡 第一批已完成 | 已迁移：番剧页签/索引筛选、搜索类别页签、收藏夹排序 chip。**未迁移**：主菜单/推荐/热门/动态（无 chip，需动布局）、源列表与源搜索的静态动作胶囊（无选中态，迁移只增加回归面） |
| 三处页签「未选中」观感变化 | 静态核对，未真机确认 | 由 `0x15000000`/`0x1F000000` 变为玻璃卡片底 + 发丝描边（回到 DESIGN.md 规范）。觉得偏实可只改 `ReChip.colorFill`，不必回滚业务代码 |
| 整包 `assembleDebug` | NOT RUN（本窗口） | Agent A 统一执行；本窗口只跑了 `compileDebugJavaWithJavac` |
| 真机/模拟器视觉验收 | NOT RUN | 装 Debug 包 → 设置 → 界面预览；再切自定义主题色/背景图复核 |
| 圆屏下 chip/segment 实际观感 | NOT RUN | 384 圆屏或开「强制圆屏」模式看界面预览页 |
| 弹窗动效观感 | NOT RUN | 任意页面触发 `AdaptiveDialog`（如崩溃提示/选集）观察 200ms 淡入 |
| 可读性评估精度 | 估算 | 线性亮度混合对 sRGB 是近似（±0.5 对比度单位）；不是无障碍合规报告 |
| 「关闭界面动画」对弹窗的生效 | 静态正确，未实测 | 打开该开关后弹窗应无动画（`DialogStyle` 走 `duration()==0`） |

## 6. 需要另一个窗口处理的事项

1. **【已修复，需复测】** `Widget.BiliClient.SegmentedButton` 缺 `parent=""` 导致 AAPT 链接失败
   （A 的审计 §8.3）。已补 `parent=""`，本窗口 `compileDebugJavaWithJavac` 已通过；
   请统一构建时确认整包 `assembleDebug`。
2. **构建时机**：本窗口已完成本轮改动，不再启动 Gradle；请按你们节奏统一构建与安装验收。
3. **页面迁移交接**：下一批若要迁移「主菜单 / 推荐 / 热门 / 动态」的筛选行，
   需要 A 确认这些布局不在圆屏改造队列里；确认后本窗口再动 XML。
4. **主题即时刷新钩子**：若 `BaseActivity` 增加 `onThemeChanged()`，请保持"只重绘、不改布局"，
   否则会与 `ThemeManager` 的监听语义冲突。
5. **不要修改** `ui/theme/**` 的接口实现；需要新增语义色或组件开关，请在
   `agent-a-status.md` / `round-ui-contract.md` 提需求，由本窗口实现。
