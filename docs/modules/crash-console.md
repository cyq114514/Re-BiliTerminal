# 崩溃控制台（`site/console.html`）

> 维护者专用工具：登录后查询 Supabase `crash_reports` 表，做多维度筛选、趋势分析与堆栈查看。
> 本文是**字段清单、查询语义与已知限制**的唯一说明，改控制台前先读这里。
>
> 源文件只有 `site/console.html` + `site/assets/console/{core,api,ui}.js` + `console.css`；
> `docs/crash-console.html` 只是一张跳转页（2026-11-27 起不再维护第二份副本）。

---

## 1. 数据来源与真实字段清单

- 项目：Supabase `https://yiplvonquoxpfrcayozg.supabase.co`，表 `crash_reports`。
- 客户端上报：`CrashUploader.buildReport()` / `buildEvent()`（Java 崩溃、原生崩溃、ANR、启动早期崩溃、活跃打点共用一张表）。
- 2026-11-27 用 PostgREST 单列探测确认：**表里只有下面 13 列**。

> 探测方法（只读，不写入）：`GET /rest/v1/crash_reports?select=<列>&limit=1`
> —— `200` 表示列存在；`400 / 42703` 表示列不存在；`22P02` 的报错文本会给出真实类型
> （`bigint` / `integer` / `timestamp with time zone`）。

| 字段 | 类型 | 写入方 | 实际用途 | 可能空值 | 用于筛选 | 用于排序 | 展示处理 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| `id` | bigint（自增主键） | Supabase | 单条记录定位 | 否 | 详情/下钻按 `id=eq.` 取 | 否 | 原样 |
| `created_at` | timestamptz（默认 `now()`） | Supabase | **入库时间**，≈上报时间（见 §2 注意） | 否 | 时间范围（`gte`/`lte`） | 默认排序 | 本地时区 + 相对时间 |
| `install_id` | text | 客户端随机 UUID（去横线） | 匿名安装标识，卸载重装会变 | 是（旧数据/打点） | 仅用于统计去重 | 否 | 截断 12 字符，详情显示全量 |
| `app_version` | text | `BuildConfig.VERSION_NAME` | versionName（如 `1.4.2`、`1.2.1fix`） | 是 | 多选 / 排除 | **否**（见 §5） | 列表 `v` 前缀，数值排序 |
| `android_version` | text | `Build.VERSION.RELEASE` | Android 版本（如 `15`） | 是（空串） | 多选 | 否 | 与 API Level 合并展示 |
| `sdk_int` | integer | `Build.VERSION.SDK_INT` | API Level | 是（null） | 多选 | 是 | 原样 |
| `device_model` | text | `Build.MODEL` | 机型（如 `PJZ110`） | 是（空串） | 多选 | 是 | 超长省略 |
| `crash_type` | text | 客户端 | `java` / `java-early` / `crash-page` / `native` / `anr` / `init-failure` / `launch` | 是（老数据 null） | 多选 | 是 | 短标签 + 语义色 |
| `exception_class` | text | 客户端 | Java 异常类全名；native/anr 存系统原因（如 `reason：4`） | 是（空串） | 多选（可搜索） | 是 | 短类名 + 包名 |
| `message` | text（≤500 字符） | 客户端 | 异常消息；同一指纹 24h 内重复会追加「本机累计第 N 次」 | 是（空串） | 关键词 | 否 | 高亮 + 单行省略 |
| `stacktrace` | text（≤32000 字符） | 客户端 | Java 堆栈 / exit trace / tombstone base64 | 是（空串） | 关键词（**列表请求不带此列**） | 否 | 行号、本仓库帧高亮、折叠、栈内搜索 |
| `thread_name` | text | 客户端 | 崩溃线程名 | 是（空串） | 关键词 | 否 | 详情 |
| `page` | text | 客户端 | 崩溃时前台 Activity 类名 | 是（空串） | 多选 | 否 | 列表/详情 |

**不存在**的字段（所以控制台不提供）：`version_code`、`status`/`resolved`、`brand`、`manufacturer`、
`fingerprint`、`updated_at`、`exit_reason`、`build_id`、`user_id`、`account` 等。

---

## 2. 时间口径（必须知道的两个坑）

1. **`created_at` 是入库时间，不是崩溃发生时间。**
   - Java 崩溃：崩溃即时上报，两者基本一致。
   - 原生崩溃 / ANR：`ExitReasonCollector` 在**下次冷启动**时才补报，`created_at` 会比真实崩溃时间晚；
     真实时间写在 `stacktrace` 明细的「退出时间: …」里（不结构化，无法参与筛选）。
   - 弱网设备：`CrashUploader` 先进待发队列，补发成功才入库，可能晚几天。
2. **时区**：`created_at` 是 `timestamptz`（UTC 存储）。控制台按浏览器本地时区显示，
   时间筛选把本地时间换算成 UTC ISO 传给 PostgREST，页面顶部常驻显示当前时区（如 `UTC+08:00`）。
   「最近 N 小时/天」是**滚动窗口**（`now − N`），不是自然日；「今日新增」统计才按本地 0 点。

---

## 3. 认证与安全

- 登录：Supabase Auth 密码模式（`/auth/v1/token?grant_type=password`），token 存 `localStorage`
  （键名 `rc_token` / `rc_refresh` / `rc_exp`，与旧控制台兼容，升级后无需重新登录）。
- 前端只带 **publishable key**（`sb_publishable_…`，设计上可公开）；读权限由 Supabase RLS +
  登录态（`authenticated` 角色）控制。**任何情况下都不要把 service_role key 放进前端。**
- URL 只承载筛选条件（`?r=7d&v=1.4.2&q=…`），不含 token、邮箱或任何个人信息。
- 所有进入 `innerHTML` 的动态文本都过 `CC.esc()`（堆栈、消息、机型、异常类均可能含任意字符）。

---

## 4. 查询架构

**筛选入口（2026-11-27 调整）**：时间区间与版本多选常驻页面顶部（与标题同排），
点「自定义」就地展开起止时间；折叠面板「高级筛选」只放其余条件。
面板顶部与筛选按钮上的「N 个条件」只统计面板内字段，不含时间与版本。

```
筛选状态 state.filters（唯一真源，与 URL 双向同步）
        │
        ├─ CC.buildConditions()  →  PostgREST 嵌套表达式 and=(...)
        │     不同维度 AND；同一维度的多选 in(...) 即 OR
        │     关键词：每个词一组 or(5 列 ilike)，词组之间 AND
        │
        ├─ 列表    select=12 列（不含 stacktrace） + limit/offset + Prefer: count=exact
        ├─ 统计扫描 select=7 列，每页 1000 行，最多 3000 行
        ├─ 筛选项   select=7 个维度列，只套时间范围，最多 3000 行
        ├─ 全表总数 limit=0 + count=exact（只排除 launch）
        ├─ 最近一条 order=created_at.desc&limit=1
        ├─ 详情    id=eq.<id>&select=*
        └─ 活跃打点 crash_type=launch · 30 天窗口 · select=5 列（独立 controller，供活跃统计与两个分布面板）
```

- **分页**：服务端 `limit/offset`；总数从响应头 `Content-Range` 读（Supabase 已通过
  `access-control-expose-headers` 暴露）。每页 20/50/100，单页上限受 Supabase `db-max-rows`（默认 1000）约束。
- **关键词**：`ilike '*词*'`，大小写不敏感、支持中英文部分匹配。值统一 `encodeURIComponent`，
  避免 `#`（截断 URL）、`+`（被解成空格）、`&`（拆参数）破坏查询；引号与反斜杠在 PostgREST 表达式内转义。
  注意：`*` 与 `%` 会被 PostgREST/SQL 当作通配符。
- **命中上下文**：可见字段（异常类/消息/页面/线程）命中时直接高亮并标注命中字段；
  只有堆栈命中时，列表会对当前页里这类行按 `id=in.(…)` **增量补拉一次堆栈片段**（最多 50 行），
  在消息下方显示命中行（按整行截取，不跨行）。列表主请求始终不带 `stacktrace`。
- **为什么不用聚合**：本实例 PostgREST 关闭了聚合函数（`select=count()` 返回
  `PGRST123 Use of aggregate functions is not allowed`），也**不支持 `distinct`**。
  因此「独立问题数 / 设备数 / 趋势 / 问题分组」只能基于受控分页扫描在浏览器里算；扫描上限 3000 行，
  触顶时界面显示 `≥` 并标注「基于最近 N 条」，不会假装精确。
- **防抖与并发**：关键词 420ms 防抖；每次加载 `AbortController.abort()` 取消上一批请求；
  用递增 `seq` 丢弃过期响应，避免慢请求覆盖新结果。
- **列表不取 `stacktrace`**：单行最大 32000 字符，列表页只取 12 个轻量列；点开详情再按 `id` 拉全量。

---

## 5. 统计口径与已知限制

| 指标 | 口径 |
| --- | --- |
| 全部事件 | `crash_reports` 中 `crash_type is null or crash_type <> 'launch'` 的总行数（`count=exact`） |
| 当前筛选 | 与列表完全相同的条件，`Content-Range` 的总数 |
| 独立问题 | 当前筛选扫描结果按「`exception_class` + `message`」精确分组后的组数（近似口径，消息里可能带「本机累计第 N 次」） |
| 受影响设备 | 扫描结果中 `install_id` 去重数（无 `install_id` 的行不计） |
| 今日活跃设备 | `crash_type = 'launch'` 且 `created_at >= 本机 0 点` 的 `install_id` 去重数。**活跃打点与崩溃共表，这张卡反过来只看 launch**，与当前筛选无关 |
| 近 30 天活跃设备 | 同上，窗口为「含今天在内的 30 个自然日」（= 29 天前的 0 点到 now），按 `install_id` 去重 |
| Android 版本分布 | **活跃设备口径**：近 30 天 launch 打点，每台设备只归它最新一条的 `sdk_int`（`android_version` 只做显示），各版本设备数相加 = 活跃设备总数、占比合计 100%；与当前崩溃筛选无关，点行按 `android_version` 筛崩溃列表（见 `core.js:androidActiveStats`） |
| 活跃设备版本分布 | 同上但按 `app_version` 分组，每台设备只归最新一条的版本；点行按应用版本筛崩溃列表 |
| 近 7 天 / 近 24h 新增 | 当前筛选扫描结果中 `created_at` 落在窗口内的行数 |
| 最近一次 | 当前筛选下 `created_at` 最大的那条 |
| 趋势 | 扫描结果按小时/天/周分桶；粒度自动或手动；版本堆叠取数量前 4 的版本，其余归「其他」 |

**明确不可用的能力（不是 bug，是数据不支持）：**

1. **按 versionCode 筛选/展示**：表里没有 `version_code` 列，客户端也只上报 `VERSION_NAME`。
2. **问题状态（待处理/调查中/已解决/已忽略）**：表里没有状态列，本次也不引入问题管理系统。
   因此**没有批量选择**（没有可批量修改的状态）。
3. **按应用版本排序**：PostgREST 只能按列排序，text 列是字典序（`1.4.10` < `1.4.2`），
   与真实版本新旧相反。版本号大小只在筛选下拉与聚合视图里按数值比较；事件列表不提供该排序。
4. **崩溃频率筛选只作用于「问题聚合」视图**：事件列表无法在服务端做 `group by ... having`。
5. **统计/聚合/设备数是扫描值**：超过 3000 行时是「最近 3000 条」的近似，界面会标 `≥`。
   活跃设备同理：只拉 30 天窗口内 `select=install_id,created_at,app_version,android_version,sdk_int`
   （1000/页、上限 3000），超出标 `≥`；
   该查询有独立 AbortController，切筛选不会重发、点「刷新」才重拉（见 `ui.js` 的 `state.launches`）。
6. **关键词搜索未做全文索引**：`ilike '%…%'` 在无 trgm 索引时是全表扫描；见 §6。

---

## 6. 性能

- 列表、扫描、总数、最近一条都是服务端过滤 + 服务端分页，不会把整表拉到浏览器。
- 建议执行一次 `supabase/migrations/20261127_crash_console_indexes.sql`：
  它只新增索引（时间、各维度列、`pg_trgm` 三列），不改列/RLS/数据，可安全回滚。
  没有这些索引功能也完全正常，只是数据量大后查询变慢。
- 每次加载最多 1 次列表 + 3 次扫描 + 1 次总数 + 1 次最近 + 最多 3 次筛选项扫描；
  筛选项按「时间范围」缓存，只在时间范围变化或手动刷新时重扫。

---

## 7. 验证

```bash
# 纯逻辑层断言（79 条：筛选状态、URL、表达式、聚合、转义、CSV）
node scripts/test-console.mjs

# 额外对真实 PostgREST 做语法探活（GET only，anon key 受 RLS 限制返回空数组，
# 但语法错误会 400，所以 200 就说明表达式能被服务端正确解析）
node scripts/test-console.mjs --live
```

浏览器手测清单（登录后）：

1. 时间：切 1h/24h/7d/全部，确认 `created_at.gte` 参数出现/消失；自定义范围填反会自动交换。
2. 版本：多选两个版本，确认 URL 出现两个 `v=`、列表条数下降；chip 可单独删除。
3. 异常类 / 机型 / Android / API / 页面：组合后确认条件之间是 AND。
4. 关键词：搜一个异常类名与一个中文词（空格分隔），确认两组 AND 生效、命中处有高亮。
5. 问题聚合：切视图，按次数/设备/首次/最近排序，设置「发生次数下限」。
6. 详情：长堆栈折叠、栈内搜索、复制、查看原始 JSON；窄屏下抽屉全屏。
7. 刷新页面：筛选条件与时间范围从 URL 恢复；已登录会话不需要重新登录。
8. 空态/错误态：造一个无结果查询、断网或改错接口地址，确认有明确提示与重试入口。

---

## 8. 回滚

控制台是纯静态资源，回滚只需还原以下文件（`git revert` 或检出上一提交）：

- `site/console.html`
- `site/assets/console/`（新增目录，删掉即回到旧页面）
- `supabase/migrations/20261127_crash_console_indexes.sql`（可选，不执行就没有影响）

数据库没有做任何结构变更，所以回滚不涉及数据迁移。
