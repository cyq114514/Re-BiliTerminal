-- ============================================================================
-- 崩溃控制台查询索引（可选，纯增量）
--
-- 作用范围：只新增索引，**不修改任何列、默认值、RLS 策略或权限**；
--          不加这些索引控制台也能正常工作，只是数据量变大后会退化为顺序扫描。
-- 应用方式：Supabase Dashboard → SQL Editor 粘贴执行；或 `supabase db push`。
--          脚本可重复执行（全部使用 if not exists）。
-- 回滚方式：按文件末尾的 drop 语句逐个删除即可，不影响已有数据。
--
-- 为什么需要：
--   控制台所有查询都走 PostgREST（等价于普通 SELECT），PostgREST 的聚合函数在
--   本项目实例上是关闭的（返回 PGRST123），因此筛选/排序/分页的正确性不依赖索引，
--   只有「数据量增长后的耗时」依赖它。
--
-- ⚠️ 注意：
--   1) create index 会短暂持有写锁；crash_reports 写入量很小（每天几十到几百行），
--      直接执行即可。数据量很大时改成 create index concurrently 并拆成单独事务。
--   2) stacktrace 最长 32000 字符，gin_trgm_ops 索引体积会明显大于数据本身；
--      如果只关心 message/exception_class 的搜索，可以删掉 stacktrace 那条。
--   3) pg_trgm 在 Supabase 里通常已经启用；若提示权限不足，改用 Dashboard 的
--      Database → Extensions 页面手动启用。
-- ============================================================================

create extension if not exists pg_trgm with schema extensions;

-- 时间筛选 + 默认排序（created_at desc 是列表、扫描、趋势的公共条件）
create index if not exists crash_reports_created_at_idx
    on public.crash_reports (created_at desc);

-- 维度等值 / in 筛选（多选条件最终都编译成 in (...)）
create index if not exists crash_reports_app_version_idx
    on public.crash_reports (app_version);
create index if not exists crash_reports_crash_type_idx
    on public.crash_reports (crash_type);
create index if not exists crash_reports_device_model_idx
    on public.crash_reports (device_model);
create index if not exists crash_reports_android_version_idx
    on public.crash_reports (android_version);
create index if not exists crash_reports_sdk_int_idx
    on public.crash_reports (sdk_int);
create index if not exists crash_reports_page_idx
    on public.crash_reports (page);

-- 关键词搜索：ilike '%kw%' 无法使用 B-Tree 前缀索引，必须用 trigram GIN。
-- 搜索列与控制台 SEARCH_FIELDS 保持一致：exception_class / message / stacktrace
-- （page、thread_name 是短文本，通常不值得单独建索引，需要时可自行补）
create index if not exists crash_reports_exception_class_trgm_idx
    on public.crash_reports using gin (exception_class gin_trgm_ops);
create index if not exists crash_reports_message_trgm_idx
    on public.crash_reports using gin (message gin_trgm_ops);
create index if not exists crash_reports_stacktrace_trgm_idx
    on public.crash_reports using gin (stacktrace gin_trgm_ops);

-- ---------------------------------------------------------------------------
-- 回滚（按需逐条执行）：
--   drop index if exists public.crash_reports_stacktrace_trgm_idx;
--   drop index if exists public.crash_reports_message_trgm_idx;
--   drop index if exists public.crash_reports_exception_class_trgm_idx;
--   drop index if exists public.crash_reports_page_idx;
--   drop index if exists public.crash_reports_sdk_int_idx;
--   drop index if exists public.crash_reports_android_version_idx;
--   drop index if exists public.crash_reports_device_model_idx;
--   drop index if exists public.crash_reports_crash_type_idx;
--   drop index if exists public.crash_reports_app_version_idx;
--   drop index if exists public.crash_reports_created_at_idx;
-- ---------------------------------------------------------------------------
