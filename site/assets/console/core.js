/*!
 * 崩溃控制台 · 纯逻辑层
 *
 * 这一层不碰 DOM、不发请求，只负责：
 *   1. 筛选状态的定义、归一化、URL 序列化；
 *   2. 把筛选状态翻译成 PostgREST 查询（filter 表达式 + 分页 + 排序）；
 *   3. 趋势分桶、按异常聚合、版本号比较、关键词高亮等纯计算。
 *
 * 实测约束（2026-11-27 对线上 crash_reports 表做过只读探测）：
 *   - 表只有 13 列：id / created_at / install_id / app_version / android_version /
 *     sdk_int / device_model / crash_type / exception_class / message / stacktrace /
 *     thread_name / page。没有 version_code、没有 status、没有 brand 等字段，
 *     所以前端不能提供对应筛选维度。
 *   - PostgREST 聚合函数被禁用（返回 PGRST123 "Use of aggregate functions is not allowed"），
 *     所以「独立问题数 / 设备数 / 趋势」只能基于受控分页扫描（SCAN_MAX_ROWS）计算，
 *     扫描被截断时 UI 必须显示 "≥" 而不是假装精确。
 */
(function (root) {
    'use strict';

    /* ------------------------------------------------------------------ 常量 */

    /** 活跃打点与崩溃共用一张表，靠 crash_type=launch 区分，列表必须排除 */
    var LAUNCH_TYPE = 'launch';

    /** 活跃设备统计的窗口：今日 + 近 30 个自然日（沿用旧控制台口径） */
    var LAUNCH_WINDOW_DAYS = 30;

    /** 列表只取必要列：stacktrace 最大 32000 字符，列表页一律不取，点开详情再按 id 拉 */
    var LIST_COLUMNS = 'id,created_at,crash_type,exception_class,message,app_version,'
        + 'android_version,sdk_int,device_model,page,thread_name,install_id';

    /**
     * 统计/趋势扫描列：不含 stacktrace，控制单页体积。
     * android_version / sdk_int 供「Android 版本分布」聚合；两列都很短，对响应体影响可忽略。
     */
    var SCAN_COLUMNS = 'id,created_at,crash_type,exception_class,message,app_version,'
        + 'android_version,sdk_int,install_id';

    /** 筛选项扫描列：只要维度列，用于动态生成版本/机型/异常类等选项 */
    var FACET_COLUMNS = 'app_version,crash_type,exception_class,device_model,'
        + 'android_version,sdk_int,page';

    /** 单页最大行数：Supabase 侧 db-max-rows 默认 1000，超过也拿不到 */
    var SCAN_PAGE_SIZE = 1000;

    /** 统计扫描上限：3 页。超出后统计标 "≥" */
    var SCAN_MAX_ROWS = 3000;

    /** 筛选项扫描上限：同上 */
    var FACET_MAX_ROWS = 3000;

    /** 允许的每页条数 */
    var PAGE_SIZES = [20, 50, 100];

    /**
     * 可排序列白名单（必须真实存在且适合排序）。
     *
     * 刻意不含 app_version：PostgREST 只能按列排序，text 列是字典序，
     * `1.4.10` 会排在 `1.4.2` 前面——与真实版本新旧相反。
     * 版本号大小只在「筛选下拉」和「问题聚合」里用数值比较处理（compareVersion）。
     * 若以后要支持按版本排序，需要加一个数值化的生成列（见 supabase/migrations/）。
     */
    var SORTABLE = {
        created_at: 'created_at',
        exception_class: 'exception_class',
        crash_type: 'crash_type',
        device_model: 'device_model',
        sdk_int: 'sdk_int'
    };

    /** 关键词搜索覆盖的列（都存在且都是文本） */
    var SEARCH_FIELDS = ['exception_class', 'message', 'stacktrace', 'page', 'thread_name'];

    /** 关键词约束：最多 6 个词，单词 80 字符，避免拼出超长 URL */
    var MAX_TERMS = 6;
    var MAX_TERM_LEN = 80;

    /** 多选维度最多 60 个值（再多就只能用关键词搜） */
    var MAX_IN_VALUES = 60;

    /** 本仓库代码帧前缀：详情里高亮「我们的代码」 */
    var OUR_FRAME_PATTERN = /com\.RobinNotBad\.BiliClient|tv\.danmaku\.ijk|master\.flame|com\.netease\.hearttouch|brotlij/i;

    var RANGE_PRESETS = [
        {id: '1h', label: '最近 1 小时', short: '1h', ms: 3600 * 1000},
        {id: '6h', label: '最近 6 小时', short: '6h', ms: 6 * 3600 * 1000},
        {id: '24h', label: '最近 24 小时', short: '24h', ms: 24 * 3600 * 1000},
        {id: '7d', label: '最近 7 天', short: '7d', ms: 7 * 86400 * 1000},
        {id: '30d', label: '最近 30 天', short: '30d', ms: 30 * 86400 * 1000},
        {id: '90d', label: '最近 90 天', short: '90d', ms: 90 * 86400 * 1000},
        {id: 'all', label: '全部时间', short: '全部', ms: 0},
        {id: 'custom', label: '自定义范围', short: '自定义', ms: 0}
    ];

    var CRASH_TYPE_LABELS = {
        'java': 'Java 异常',
        'java-early': '启动早期崩溃',
        'crash-page': '崩溃页自身',
        'native': '原生崩溃',
        'anr': 'ANR',
        'init-failure': '初始化失败',
        'lmk': '内存回收',
        'freezer': '系统冻结',
        'resource': '资源超限',
        'launch': '活跃打点'
    };

    /** 表格里的紧凑标签：异常类那一列还要放类名，长标签会把类名挤成省略号 */
    var CRASH_TYPE_SHORT = {
        'java': 'Java',
        'java-early': '早期',
        'crash-page': '崩溃页',
        'native': '原生',
        'anr': 'ANR',
        'init-failure': '初始化',
        'lmk': '内存',
        'freezer': '冻结',
        'resource': '资源',
        'launch': '活跃'
    };

    /* ------------------------------------------------------------------ 通用工具 */

    function pad2(n) {
        return n < 10 ? '0' + n : String(n);
    }

    function toInt(v, fallback) {
        var n = parseInt(v, 10);
        return isNaN(n) ? fallback : n;
    }

    /** HTML 转义：所有拼接进 innerHTML 的动态文本都必须过这里 */
    function esc(s) {
        return String(s == null ? '' : s)
            .replace(/&/g, '&amp;')
            .replace(/</g, '&lt;')
            .replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;')
            .replace(/'/g, '&#39;');
    }

    function shortClass(name) {
        if (!name) return '';
        var s = String(name);
        var i = s.lastIndexOf('.');
        return i >= 0 ? s.slice(i + 1) : s;
    }

    /** 取异常类的包名部分（详情页分组展示用） */
    function packageOf(name) {
        var s = String(name == null ? '' : name);
        var i = s.lastIndexOf('.');
        return i >= 0 ? s.slice(0, i) : '';
    }

    function truncate(text, max) {
        var s = String(text == null ? '' : text);
        if (s.length <= max) return s;
        return s.slice(0, max) + '…';
    }

    /* ------------------------------------------------------------------ 版本号 */

    /**
     * 版本号解析：1.4.2 / 1.2.1fix / 1.3.10-beta1。
     * 数字段按数值比较（1.4.10 > 1.4.9），后缀按字典序比较（同号段下 "fix" 比空串新）。
     * 纯非数字版本（如 "unknown"）排在所有数字版本之后。
     */
    function parseVersion(v) {
        var s = String(v == null ? '' : v).trim();
        var m = /^(\d+(?:\.\d+)*)(.*)$/.exec(s);
        if (!m) return {nums: [], suffix: s};
        return {
            nums: m[1].split('.').map(function (x) { return toInt(x, 0); }),
            suffix: m[2] || ''
        };
    }

    function compareVersion(a, b) {
        var pa = parseVersion(a);
        var pb = parseVersion(b);
        if (!pa.nums.length && !pb.nums.length) return String(a).localeCompare(String(b));
        if (!pa.nums.length) return 1;
        if (!pb.nums.length) return -1;
        var n = Math.max(pa.nums.length, pb.nums.length);
        for (var i = 0; i < n; i++) {
            var x = i < pa.nums.length ? pa.nums[i] : 0;
            var y = i < pb.nums.length ? pb.nums[i] : 0;
            if (x !== y) return x - y;
        }
        // 同号段：有后缀的视为更晚的补丁版（线上确实发过 1.2.1fix 这种命名）
        if (pa.suffix === pb.suffix) return 0;
        if (!pa.suffix) return -1;
        if (!pb.suffix) return 1;
        return pa.suffix.localeCompare(pb.suffix);
    }

    /**
     * 版本列表排序：默认从新到旧。
     * 纯非数字版本（unknown / 自定义）无论升降序都排最后——它不属于版本序列。
     */
    function sortVersions(list, desc) {
        var numeric = [];
        var other = [];
        (list || []).slice().forEach(function (v) {
            if (parseVersion(v).nums.length) numeric.push(v);
            else other.push(v);
        });
        numeric.sort(compareVersion);
        if (desc !== false) numeric.reverse();
        other.sort();
        return numeric.concat(other);
    }

    /* ------------------------------------------------------------------ 时间 */

    /** 跨 realm 安全的日期判断：不用 instanceof Date（iframe/vm 里会误判） */
    function isDateLike(value) {
        return !!value && typeof value.getTime === 'function';
    }

    function parseDate(value) {
        if (value == null || value === '') return null;
        var d = isDateLike(value) ? value : new Date(value);
        return isNaN(d.getTime()) ? null : d;
    }

    function findPreset(id) {
        for (var i = 0; i < RANGE_PRESETS.length; i++) {
            if (RANGE_PRESETS[i].id === id) return RANGE_PRESETS[i];
        }
        return RANGE_PRESETS[3]; // 兜底：最近 7 天
    }

    /**
     * 时间范围解析。
     *
     * 时区口径：滚动窗口一律以「浏览器本地时间的当下」往前推（最近 24h = now-24h），
     * 传给服务端时统一转成 UTC ISO，服务端 created_at 是 timestamptz，不存在时区歧义。
     * 自定义范围按本地时间输入框解析，含首尾两端。
     */
    function resolveRange(filters, now) {
        var f = filters || {};
        var current = isDateLike(now) ? now : new Date();
        if (f.range === 'custom') {
            var from = parseDate(f.from);
            var to = parseDate(f.to);
            return {
                id: 'custom',
                from: from,
                to: to,
                label: (from ? fmtDateTime(from.toISOString()) : '不限')
                    + ' ~ ' + (to ? fmtDateTime(to.toISOString()) : '现在'),
                rolling: false
            };
        }
        var preset = findPreset(f.range);
        if (!preset.ms) {
            return {id: preset.id, from: null, to: null, label: preset.label, rolling: false};
        }
        return {
            id: preset.id,
            from: new Date(current.getTime() - preset.ms),
            to: null,
            label: preset.label,
            rolling: true
        };
    }

    function startOfLocalDay(date) {
        var d = new Date(date.getTime());
        d.setHours(0, 0, 0, 0);
        return d;
    }

    /** 本地时区标签，例如 UTC+08:00；控制台要明确告诉维护者时间按哪个时区显示 */
    function tzLabel() {
        var min = -new Date().getTimezoneOffset();
        var sign = min >= 0 ? '+' : '-';
        var abs = Math.abs(min);
        return 'UTC' + sign + pad2(Math.floor(abs / 60)) + ':' + pad2(abs % 60);
    }

    function fmtDateTime(iso) {
        var d = parseDate(iso);
        if (!d) return iso ? String(iso) : '—';
        return d.getFullYear() + '-' + pad2(d.getMonth() + 1) + '-' + pad2(d.getDate())
            + ' ' + pad2(d.getHours()) + ':' + pad2(d.getMinutes()) + ':' + pad2(d.getSeconds());
    }

    function fmtDateShort(iso) {
        var d = parseDate(iso);
        if (!d) return '—';
        return pad2(d.getMonth() + 1) + '-' + pad2(d.getDate())
            + ' ' + pad2(d.getHours()) + ':' + pad2(d.getMinutes());
    }

    /** 相对时间：刚刚 / N 分钟前 / N 小时前 / N 天前 / 具体日期 */
    function fmtRelative(iso, now) {
        var d = parseDate(iso);
        if (!d) return '—';
        var current = now instanceof Date ? now : new Date();
        var diff = current.getTime() - d.getTime();
        if (diff < 0) diff = 0;
        var min = Math.floor(diff / 60000);
        if (min < 1) return '刚刚';
        if (min < 60) return min + ' 分钟前';
        var hour = Math.floor(min / 60);
        if (hour < 24) return hour + ' 小时前';
        var day = Math.floor(hour / 24);
        if (day < 30) return day + ' 天前';
        return fmtDateShort(iso);
    }

    /** datetime-local 输入框需要的值：本地时间 yyyy-MM-ddTHH:mm */
    function toLocalInputValue(date) {
        var d = parseDate(date);
        if (!d) return '';
        return d.getFullYear() + '-' + pad2(d.getMonth() + 1) + '-' + pad2(d.getDate())
            + 'T' + pad2(d.getHours()) + ':' + pad2(d.getMinutes());
    }

    /* ------------------------------------------------------------------ 筛选状态 */

    function defaultFilters() {
        return {
            range: '7d',
            from: '',
            to: '',
            versions: [],
            excludeVersions: [],
            types: [],
            classes: [],
            models: [],
            sdk: [],
            androidVersions: [],
            pages: [],
            q: '',
            minCount: 0,
            sort: 'created_at',
            dir: 'desc',
            page: 1,
            size: 50,
            tab: 'events'
        };
    }

    function uniqStrings(list, max) {
        var seen = {};
        var out = [];
        (list || []).forEach(function (v) {
            var s = String(v == null ? '' : v);
            if (!s || seen[s]) return;
            seen[s] = 1;
            if (out.length < (max || MAX_IN_VALUES)) out.push(s);
        });
        return out;
    }

    function normalizeFilters(input) {
        var base = defaultFilters();
        var f = input || {};
        var out = base;

        if (findPreset(f.range).id === f.range) out.range = f.range;
        if (out.range === 'custom') {
            var from = parseDate(f.from);
            var to = parseDate(f.to);
            // 起止反向时自动交换，避免出现「空结果但其实条件写反了」
            if (from && to && from.getTime() > to.getTime()) {
                var tmp = from; from = to; to = tmp;
            }
            out.from = from ? toLocalInputValue(from) : '';
            out.to = to ? toLocalInputValue(to) : '';
            if (!out.from && !out.to) out.range = 'all';
        }

        out.versions = uniqStrings(f.versions);
        out.excludeVersions = uniqStrings(f.excludeVersions);
        out.types = uniqStrings(f.types);
        out.classes = uniqStrings(f.classes);
        out.models = uniqStrings(f.models);
        out.androidVersions = uniqStrings(f.androidVersions);
        out.pages = uniqStrings(f.pages);
        out.sdk = uniqStrings(f.sdk).filter(function (v) { return /^\d+$/.test(v); });

        out.q = truncate(String(f.q == null ? '' : f.q).replace(/\s+/g, ' ').trim(), MAX_TERMS * (MAX_TERM_LEN + 1));
        out.minCount = Math.max(0, toInt(f.minCount, 0));

        if (SORTABLE[f.sort]) out.sort = f.sort;
        if (f.dir === 'asc' || f.dir === 'desc') out.dir = f.dir;
        out.size = PAGE_SIZES.indexOf(toInt(f.size, 0)) >= 0 ? toInt(f.size, 50) : 50;
        out.page = Math.max(1, toInt(f.page, 1));
        out.tab = f.tab === 'groups' ? 'groups' : 'events';
        return out;
    }

    /** 关键词拆词：多个词之间是 AND，同一词内多个字段是 OR */
    function searchTerms(filters) {
        var raw = String(filters && filters.q || '').replace(/\s+/g, ' ').trim();
        if (!raw) return [];
        return raw.split(' ').filter(Boolean).slice(0, MAX_TERMS).map(function (t) {
            return truncate(t, MAX_TERM_LEN);
        });
    }

    /**
     * 已启用筛选条件的可视化描述（Chip）。
     * patch 是「删掉这个条件」要合并回筛选状态的补丁。
     */
    function activeChips(filters) {
        var f = filters;
        var chips = [];
        var preset = findPreset(f.range);
        chips.push({
            key: 'range',
            group: '时间',
            text: preset.id === 'custom'
                ? '自定义 ' + (f.from ? f.from.replace('T', ' ') : '不限') + ' ~ ' + (f.to ? f.to.replace('T', ' ') : '现在')
                : preset.label,
            patch: {range: '7d', from: '', to: ''}
        });

        if (f.q) chips.push({key: 'q', group: '关键词', text: f.q, patch: {q: ''}});

        f.versions.forEach(function (v) {
            chips.push({
                key: 'versions:' + v, group: '版本', text: v,
                patch: {versions: f.versions.filter(function (x) { return x !== v; })}
            });
        });
        f.excludeVersions.forEach(function (v) {
            chips.push({
                key: 'excludeVersions:' + v, group: '排除版本', text: v,
                patch: {excludeVersions: f.excludeVersions.filter(function (x) { return x !== v; })}
            });
        });
        f.types.forEach(function (v) {
            chips.push({
                key: 'types:' + v, group: '事件类型', text: CRASH_TYPE_LABELS[v] || v,
                patch: {types: f.types.filter(function (x) { return x !== v; })}
            });
        });
        f.classes.forEach(function (v) {
            chips.push({
                key: 'classes:' + v, group: '异常类', text: shortClass(v),
                title: v,
                patch: {classes: f.classes.filter(function (x) { return x !== v; })}
            });
        });
        f.models.forEach(function (v) {
            chips.push({
                key: 'models:' + v, group: '机型', text: v,
                patch: {models: f.models.filter(function (x) { return x !== v; })}
            });
        });
        f.androidVersions.forEach(function (v) {
            chips.push({
                key: 'androidVersions:' + v, group: 'Android', text: v,
                patch: {androidVersions: f.androidVersions.filter(function (x) { return x !== v; })}
            });
        });
        f.sdk.forEach(function (v) {
            chips.push({
                key: 'sdk:' + v, group: 'API', text: 'API ' + v,
                patch: {sdk: f.sdk.filter(function (x) { return x !== v; })}
            });
        });
        f.pages.forEach(function (v) {
            chips.push({
                key: 'pages:' + v, group: '页面', text: v || '（空）',
                patch: {pages: f.pages.filter(function (x) { return x !== v; })}
            });
        });
        if (f.minCount > 0) {
            chips.push({
                key: 'minCount', group: '频率', text: '至少 ' + f.minCount + ' 次',
                patch: {minCount: 0}
            });
        }
        return chips;
    }

    /** 除时间范围外的条件数（时间范围默认就有，不计入「高级条件」） */
    function advancedCount(filters) {
        var f = filters;
        return f.versions.length + f.excludeVersions.length + f.types.length + f.classes.length
            + f.models.length + f.androidVersions.length + f.sdk.length + f.pages.length
            + (f.q ? 1 : 0) + (f.minCount > 0 ? 1 : 0);
    }

    function isDefaultFilters(filters) {
        var f = normalizeFilters(filters);
        return f.range === '7d' && advancedCount(f) === 0;
    }

    /* ------------------------------------------------------------------ URL 状态 */

    /**
     * 只把筛选条件放进 URL（不放 token / 邮箱等任何敏感信息），
     * 刷新或分享链接都能复原；空值不写，保持 URL 短。
     */
    function serializeFilters(filters) {
        var f = filters;
        var p = new URLSearchParams();
        if (f.range !== '7d') p.set('r', f.range);
        if (f.range === 'custom') {
            if (f.from) p.set('from', f.from);
            if (f.to) p.set('to', f.to);
        }
        if (f.q) p.set('q', truncate(f.q, 200));
        if (f.versions.length) f.versions.forEach(function (v) { p.append('v', v); });
        if (f.excludeVersions.length) f.excludeVersions.forEach(function (v) { p.append('xv', v); });
        if (f.types.length) f.types.forEach(function (v) { p.append('ty', v); });
        if (f.classes.length) f.classes.forEach(function (v) { p.append('cl', v); });
        if (f.models.length) f.models.forEach(function (v) { p.append('md', v); });
        if (f.androidVersions.length) f.androidVersions.forEach(function (v) { p.append('av', v); });
        if (f.sdk.length) f.sdk.forEach(function (v) { p.append('api', v); });
        if (f.pages.length) f.pages.forEach(function (v) { p.append('pg', v); });
        if (f.minCount > 0) p.set('mc', String(f.minCount));
        if (f.sort !== 'created_at') p.set('s', f.sort);
        if (f.dir !== 'desc') p.set('d', f.dir);
        if (f.page > 1) p.set('p', String(f.page));
        if (f.size !== 50) p.set('n', String(f.size));
        if (f.tab === 'groups') p.set('tab', 'groups');
        return p.toString();
    }

    function parseFilters(search) {
        var p = new URLSearchParams(search || '');
        var f = defaultFilters();
        f.range = p.get('r') || '7d';
        f.from = p.get('from') || '';
        f.to = p.get('to') || '';
        f.q = p.get('q') || '';
        f.versions = p.getAll('v');
        f.excludeVersions = p.getAll('xv');
        f.types = p.getAll('ty');
        f.classes = p.getAll('cl');
        f.models = p.getAll('md');
        f.androidVersions = p.getAll('av');
        f.sdk = p.getAll('api');
        f.pages = p.getAll('pg');
        f.minCount = toInt(p.get('mc'), 0);
        f.sort = p.get('s') || 'created_at';
        f.dir = p.get('d') || 'desc';
        f.page = toInt(p.get('p'), 1);
        f.size = toInt(p.get('n'), 50);
        f.tab = p.get('tab') === 'groups' ? 'groups' : 'events';
        return normalizeFilters(f);
    }

    /* ------------------------------------------------------------------ PostgREST 查询 */

    /** PostgREST 值引用：逗号/括号/引号都会破坏表达式，统一双引号包裹并转义 */
    function quoteValue(value) {
        return '"' + String(value == null ? '' : value).replace(/\\/g, '\\\\').replace(/"/g, '\\"') + '"';
    }

    function inList(values) {
        return '(' + values.slice(0, MAX_IN_VALUES).map(quoteValue).join(',') + ')';
    }

    /** 基础排除：活跃打点不进崩溃列表；老数据 crash_type 可能为 null，用 or 一并带上 */
    function baseCondition() {
        return 'or(crash_type.is.null,crash_type.neq.' + quoteValue(LAUNCH_TYPE) + ')';
    }

    /**
     * 把所有筛选维度翻译成嵌套 filter 表达式。
     *
     * 语义：不同维度之间 AND；同一维度的多选值 OR（PostgREST 的 in 即 OR）；
     * 关键词多个词之间 AND，单个词在 5 个文本列之间 OR。
     */
    function buildConditions(filters, now) {
        var f = filters;
        var conds = [];
        var range = resolveRange(f, now);
        if (range.from) conds.push('created_at.gte.' + quoteValue(range.from.toISOString()));
        if (range.to) conds.push('created_at.lte.' + quoteValue(range.to.toISOString()));
        if (f.versions.length) conds.push('app_version.in.' + inList(f.versions));
        if (f.excludeVersions.length) conds.push('app_version.not.in.' + inList(f.excludeVersions));
        if (f.types.length) conds.push('crash_type.in.' + inList(f.types));
        if (f.classes.length) conds.push('exception_class.in.' + inList(f.classes));
        if (f.models.length) conds.push('device_model.in.' + inList(f.models));
        if (f.androidVersions.length) conds.push('android_version.in.' + inList(f.androidVersions));
        if (f.sdk.length) conds.push('sdk_int.in.(' + f.sdk.filter(function (v) {
            return /^\d+$/.test(v);
        }).slice(0, MAX_IN_VALUES).join(',') + ')');
        if (f.pages.length) conds.push('page.in.' + inList(f.pages));

        searchTerms(f).forEach(function (term) {
            conds.push('or(' + SEARCH_FIELDS.map(function (col) {
                return col + '.ilike.' + quoteValue('*' + term + '*');
            }).join(',') + ')');
        });
        return conds;
    }

    /** 合并成 and=(...)；只有一个条件时 PostgREST 也接受 and=(单条件) */
    function buildExpression(filters, now) {
        var conds = [baseCondition()].concat(buildConditions(filters, now));
        return 'and=(' + conds.join(',') + ')';
    }

    function orderExpr(filters) {
        var col = SORTABLE[filters.sort] || 'created_at';
        var dir = filters.dir === 'asc' ? 'asc' : 'desc';
        // nullslast：历史数据里 app_version / sdk_int 可能为空，空值不该占据首屏
        return 'order=' + col + '.' + dir + (col === 'created_at' ? '' : '.nullslast');
    }

    /**
     * 拼接查询串：只对每个参数的「值」做 encodeURIComponent。
     *
     * 必须编码的原因：值里可能出现 `#`（会截断 URL）、`+`（被表单解码成空格）、
     * `&`（会拆出新参数）。而 `(` `)` `,` `*` 这类 PostgREST 语法字符不会被
     * encodeURIComponent 编码，正好保持表达式结构原样。
     */
    function buildPath(base, parts) {
        return base + '?' + parts.map(function (part) {
            var eq = part.indexOf('=');
            if (eq < 0) return encodeURIComponent(part);
            return part.slice(0, eq) + '=' + encodeURIComponent(part.slice(eq + 1));
        }).join('&');
    }

    /** 事件列表查询（服务端分页 + 精确总数） */
    function buildListQuery(filters, now) {
        var f = filters;
        var offset = (f.page - 1) * f.size;
        return {
            path: buildPath('crash_reports', [
                'select=' + LIST_COLUMNS,
                buildExpression(f, now),
                orderExpr(f),
                'limit=' + f.size,
                'offset=' + offset
            ]),
            headers: {'Prefer': 'count=exact'},
            offset: offset,
            size: f.size
        };
    }

    /** 统计扫描：只取聚合需要的列，按时间倒序分页 */
    function buildScanQuery(filters, pageIndex, now) {
        return buildPath('crash_reports', [
            'select=' + SCAN_COLUMNS,
            buildExpression(filters, now),
            'order=created_at.desc',
            'limit=' + SCAN_PAGE_SIZE,
            'offset=' + (pageIndex * SCAN_PAGE_SIZE)
        ]);
    }

    /** 筛选项扫描：只套时间范围（其他维度不参与，否则选项会互相锁死） */
    function buildFacetQuery(filters, pageIndex, now) {
        var rangeOnly = normalizeFilters({range: filters.range, from: filters.from, to: filters.to});
        return buildPath('crash_reports', [
            'select=' + FACET_COLUMNS,
            'and=(' + [baseCondition()].concat(buildConditions(rangeOnly, now)).join(',') + ')',
            'order=created_at.desc',
            'limit=' + SCAN_PAGE_SIZE,
            'offset=' + (pageIndex * SCAN_PAGE_SIZE)
        ]);
    }

    /** 全表事件总数（只排除 launch，不受筛选影响） */
    function buildTotalQuery(now) {
        return {
            path: buildPath('crash_reports', [
                'select=id',
                'and=(' + baseCondition() + ')',
                'limit=0'
            ]),
            headers: {'Prefer': 'count=exact'}
        };
    }

    /**
     * 活跃打点扫描（只服务「今日活跃设备 / 近 30 天活跃设备」两张卡）。
     *
     * <p>与崩溃列表完全隔离：列表和其余统计都用 baseCondition() 排除 launch，这里反过来只取 launch。
     * 只拉 30 个自然日窗口内的行 —— 旧版控制台是全表 `limit=5000`，量涨上去就变成
     * 「最近 5000 条」的假数据，且没法标注。
     */
    function buildLaunchQuery(pageIndex, now) {
        var monthStart = startOfLocalDay(now).getTime() - (LAUNCH_WINDOW_DAYS - 1) * 86400e3;
        return buildPath('crash_reports', [
            // app_version / android_version / sdk_int 供「活跃设备版本分布」「活跃设备 Android 版本分布」用；
            // launch 行本来就带这三列（CrashUploader.buildEvent）
            'select=install_id,created_at,app_version,android_version,sdk_int',
            'and=(' + [
                'crash_type.eq.' + quoteValue(LAUNCH_TYPE),
                'created_at.gte.' + quoteValue(new Date(monthStart).toISOString())
            ].join(',') + ')',
            'order=created_at.desc',
            'limit=' + SCAN_PAGE_SIZE,
            'offset=' + (pageIndex * SCAN_PAGE_SIZE)
        ]);
    }

    /**
     * 把活跃打点行汇总成「今日 / 近 30 天」的活跃设备数（install_id 去重）。
     *
     * <p>口径与旧控制台一致：今日 = 本机 0 点起；近 30 天 = 含今天在内的 30 个自然日窗口
     * （即「29 天前的 0 点」到 now）。没有 install_id 的行不计。
     */
    function summarizeLaunches(rows, now) {
        var todayStart = startOfLocalDay(now).getTime();
        var monthStart = todayStart - (LAUNCH_WINDOW_DAYS - 1) * 86400e3;
        var today = {};
        var month = {};
        (rows || []).forEach(function (r) {
            if (!r || !r.install_id) return;
            var t = parseDate(r.created_at);
            if (!t) return;
            var ms = t.getTime();
            if (ms >= monthStart) month[r.install_id] = 1;
            if (ms >= todayStart) today[r.install_id] = 1;
        });
        return {today: Object.keys(today).length, month: Object.keys(month).length};
    }

    /**
     * 近 N 天日活跃设备序列（按本地自然日分桶，install_id 去重）。
     *
     * <p>分桶边界与 summarizeLaunches 一致（本机 0 点），所以「最后一天」就是「今日活跃」。
     * 每天都补齐（没有打点的日子是 0），否则条形列表会出现断档、看不出是 0 还是没数据。
     *
     * <p>每台设备每天最多一条 launch（LaunchPing 用 USAGE_STATS_LAST_DAY 去重），
     * 所以日活不会因为「一天启动多次」而虚高。
     *
     * @param {Array} rows launch 行（install_id / created_at）
     * @param {Date} now 当前时间
     * @param {number} [days] 天数，默认 7（含今天）
     * @returns {{max:number, buckets:Array<{start:Date, label:string, count:number, delta:number|null}>}}
     *   delta 是相对前一天的差值，第一天为 null
     */
    function dailyActiveSeries(rows, now, days) {
        var size = days || 7;
        var todayStart = startOfLocalDay(now).getTime();
        var byDay = {};
        var indexes = [];

        for (var i = size - 1; i >= 0; i--) {
            var start = todayStart - i * 86400e3;
            byDay[start] = {};
            indexes.push(start);
        }

        (rows || []).forEach(function (r) {
            if (!r || !r.install_id) return;
            var t = parseDate(r.created_at);
            if (!t) return;
            var bucket = startOfLocalDay(t).getTime();
            if (byDay[bucket]) byDay[bucket][r.install_id] = 1;
        });

        var max = 0;
        var buckets = indexes.map(function (start, idx) {
            var count = Object.keys(byDay[start]).length;
            if (count > max) max = count;
            var prev = idx === 0 ? null : Object.keys(byDay[indexes[idx - 1]]).length;
            return {
                start: new Date(start),
                label: pad2(new Date(start).getMonth() + 1) + '-' + pad2(new Date(start).getDate()),
                count: count,
                delta: prev == null ? null : count - prev
            };
        });

        return {max: max, buckets: buckets};
    }

    /**
     * 近 30 天活跃设备的版本分布（版本渗透率）。
     *
     * <p>每台设备**只归一个版本**：取它最新一条 launch 的 app_version。
     * 否则升级过的设备会同时出现在新旧两版里，各版本设备数相加会大于活跃设备总数，
     * 「渗透率」就失真了。rows 需按 created_at 倒序（buildLaunchQuery 已保证），
     * 所以「首次出现」即「最新」。
     *
     * <p>占比分母是窗口内活跃设备总数，因此各版本占比之和 = 100%，
     * 「其他」的设备数也可以相加（与 Android 分布不同：那边设备数不可相加）。
     *
     * @param {Array} rows launch 行（install_id / app_version，按时间倒序）
     * @param {number} [limit] 展示条数，其余合并「其他（N 个版本）」，默认 8
     * @returns {{total:number, versionCount:number, buckets:Array<{version,count,ratio,other?}>}}
     */
    function versionActiveStats(rows, limit) {
        var size = limit || 8;
        var versionOf = {};

        (rows || []).forEach(function (r) {
            if (!r || !r.install_id) return;
            if (versionOf[r.install_id]) return;    // 倒序：先出现的就是最新那条
            versionOf[r.install_id] = r.app_version || '未知版本';
        });

        var counts = {};
        Object.keys(versionOf).forEach(function (id) {
            var v = versionOf[id];
            counts[v] = (counts[v] || 0) + 1;
        });

        var total = Object.keys(versionOf).length;
        var buckets = Object.keys(counts).map(function (v) {
            return {version: v, count: counts[v], ratio: total ? counts[v] / total : 0};
        }).sort(function (a, b) {
            if (b.count !== a.count) return b.count - a.count;
            return compareVersion(b.version, a.version);
        });

        var top = buckets.slice(0, size);
        var rest = buckets.slice(size);
        if (rest.length) {
            var restCount = rest.reduce(function (sum, x) { return sum + x.count; }, 0);
            top.push({
                version: '其他',
                count: restCount,
                ratio: total ? restCount / total : 0,
                other: rest.length
            });
        }
        // others 是「其他」里被合并的完整明细，供面板展开显示（buckets 结构保持不变）
        return {total: total, versionCount: buckets.length, buckets: top, others: rest};
    }

    /**
     * 近 30 天活跃设备的 Android 版本分布。
     *
     * <p>与 versionActiveStats 同口径：每台设备**只归它最新一条 launch 的系统版本**。
     * 这样升级过系统（或同一设备上报值变过）不会重复计数，各版本设备数相加 = 活跃设备总数，
     * 占比之和 = 100%。它统计的是「活跃设备装的是什么系统」，不是「崩溃发生在什么系统上」。
     *
     * <p>分组键用 sdk_int 而不是 android_version：后者是 Build.VERSION.RELEASE 字符串，
     * 同一系统可能上报 "13" 或 "13.0"，直接当键会把一个系统拆成两行；android_version 只做显示文案。
     * launch 行缺 sdk_int（旧数据或上报失败）的归入「未知系统」，按设备数参与排序，数量相同时排最后。
     *
     * @param {Array} rows launch 行（install_id / sdk_int / android_version，按时间倒序）
     * @param {number} [limit] 展示条数，其余合并「其他（N 个版本）」，默认 8
     * @returns {{total:number, versionCount:number, buckets:Array, others:Array}}
     *   total = 活跃设备数；buckets 每项 {sdk, version, count, ratio, other?}，count 是设备数
     */
    function androidActiveStats(rows, limit) {
        var size = limit || 8;
        var systemOf = {};

        (rows || []).forEach(function (r) {
            if (!r || !r.install_id) return;
            if (systemOf[r.install_id]) return;    // 倒序：先出现的就是最新那条
            var sdk = r.sdk_int == null || r.sdk_int === '' ? null : Number(r.sdk_int);
            if (sdk != null && isNaN(sdk)) sdk = null;
            systemOf[r.install_id] = {
                sdk: sdk,
                version: r.android_version ? String(r.android_version) : ''
            };
        });

        var total = Object.keys(systemOf).length;
        var counts = {};
        Object.keys(systemOf).forEach(function (id) {
            var s = systemOf[id];
            var key = s.sdk == null ? 'unknown' : String(s.sdk);
            var item = counts[key];
            if (!item) item = counts[key] = {sdk: s.sdk, version: '', count: 0};
            item.count++;
            if (!item.version && s.version) item.version = s.version;
        });

        var buckets = Object.keys(counts).map(function (key) {
            var item = counts[key];
            return {
                sdk: item.sdk,
                version: item.version,
                count: item.count,
                ratio: total ? item.count / total : 0
            };
        }).sort(function (a, b) {
            if (b.count !== a.count) return b.count - a.count;
            if (a.sdk == null) return 1;    // 未知系统排最后
            if (b.sdk == null) return -1;
            return b.sdk - a.sdk;           // 数量相同则新系统在前
        });

        var top = buckets.slice(0, size);
        var rest = buckets.slice(size);
        if (rest.length) {
            // 每台设备只属一个系统，所以「其他」的设备数可以直接相加
            var restCount = rest.reduce(function (sum, x) { return sum + x.count; }, 0);
            top.push({
                sdk: null,
                version: '',
                count: restCount,
                ratio: total ? restCount / total : 0,
                other: rest.length
            });
        }
        // others 是「其他」里被合并的完整明细，供面板展开显示（buckets 结构保持不变）
        return {total: total, versionCount: buckets.length, buckets: top, others: rest};
    }

    /** 最近一次崩溃（用于统计卡片，不受排序影响） */
    function buildLatestQuery(filters, now) {
        return buildPath('crash_reports', [
            'select=created_at',
            'and=(' + [baseCondition()].concat(buildConditions(filters, now)).join(',') + ')',
            'order=created_at.desc',
            'limit=1'
        ]);
    }

    /** 详情：按 id 拉完整行（含 stacktrace） */
    function buildDetailPath(id) {
        if (id == null || id === '') return '';
        return buildPath('crash_reports', [
            'select=*',
            'id=eq.' + encodeURIComponent(String(id)),
            'limit=1'
        ]);
    }

    /**
     * 按 id 批量取堆栈，用于「只在堆栈里命中关键词」的行显示上下文。
     * 只对当前页里可见字段都没命中的少量行发起，避免列表请求带上 32KB 的 stacktrace。
     */
    function buildStackSnippetPath(ids) {
        var list = (ids || []).filter(function (id) {
            return /^\d+$/.test(String(id));
        }).slice(0, 50);
        if (!list.length) return '';
        return buildPath('crash_reports', [
            'select=id,stacktrace',
            'id=in.(' + list.join(',') + ')'
        ]);
    }

    /** 某个聚合问题下的全部事件 */
    function buildGroupEventsPath(filters, group, limit, now) {
        var conds = [
            baseCondition(),
            'exception_class.eq.' + quoteValue(group.exception_class || ''),
            'message.eq.' + quoteValue(group.message || '')
        ].concat(buildConditions(normalizeFilters({range: filters.range, from: filters.from, to: filters.to}), now));
        return buildPath('crash_reports', [
            'select=' + LIST_COLUMNS,
            'and=(' + conds.join(',') + ')',
            'order=created_at.desc',
            'limit=' + (limit || 50)
        ]);
    }

    /**
     * 导出分页路径：与列表同一套筛选与排序。
     * CSV 不带 stacktrace（几十万字符会把表格撑爆）；JSON 带，便于离线分析。
     */
    function buildExportQuery(filters, pageIndex, now, withStack) {
        var columns = withStack ? (LIST_COLUMNS + ',stacktrace') : LIST_COLUMNS;
        return buildPath('crash_reports', [
            'select=' + columns,
            buildExpression(filters, now),
            orderExpr(filters),
            'limit=' + SCAN_PAGE_SIZE,
            'offset=' + ((pageIndex || 0) * SCAN_PAGE_SIZE)
        ]);
    }

    /* ------------------------------------------------------------------ 聚合与趋势 */

    function rowKey(row) {
        return (row.exception_class || '') + '\u0000' + (row.message || '');
    }

    /**
     * 按「异常类 + 消息」聚合问题。
     * 这是现有数据能支撑的最可靠分组口径：没有 fingerprint 字段，
     * 消息里可能带「本机累计第 N 次」这类变化，因此只能算近似问题数（文档已注明）。
     */
    function groupRows(rows) {
        var map = {};
        var list = [];
        (rows || []).forEach(function (r) {
            var key = rowKey(r);
            var g = map[key];
            if (!g) {
                g = {
                    key: key,
                    exception_class: r.exception_class || '',
                    message: r.message || '',
                    crash_type: r.crash_type || 'java',
                    count: 0,
                    devices: {},
                    deviceCount: 0,
                    versions: {},
                    first: r.created_at,
                    last: r.created_at,
                    ids: []
                };
                map[key] = g;
                list.push(g);
            }
            g.count++;
            if (r.crash_type && !g.crash_type) g.crash_type = r.crash_type;
            if (r.install_id) g.devices[r.install_id] = 1;
            if (r.app_version) g.versions[r.app_version] = (g.versions[r.app_version] || 0) + 1;
            if (r.created_at) {
                if (!g.first || r.created_at < g.first) g.first = r.created_at;
                if (!g.last || r.created_at > g.last) g.last = r.created_at;
            }
            if (r.id != null && g.ids.length < 200) g.ids.push(r.id);
        });
        list.forEach(function (g) {
            g.deviceCount = Object.keys(g.devices).length;
        });
        return list;
    }

    function sortGroups(groups, sort, dir) {
        var out = (groups || []).slice();
        var sign = dir === 'asc' ? 1 : -1;
        out.sort(function (a, b) {
            var va, vb;
            if (sort === 'count') { va = a.count; vb = b.count; }
            else if (sort === 'devices') { va = a.deviceCount; vb = b.deviceCount; }
            else if (sort === 'first') { va = a.first; vb = b.first; }
            else { va = a.last; vb = b.last; } // last / 默认
            if (sort === 'first' || sort === 'last' || sort === 'created_at') {
                var ta = parseDate(va), tb = parseDate(vb);
                va = ta ? ta.getTime() : 0;
                vb = tb ? tb.getTime() : 0;
            }
            if (va === vb) return compareVersion(a.exception_class, b.exception_class) * -1;
            return va > vb ? sign : -sign;
        });
        return out;
    }

    function bucketStart(date, granularity) {
        var d = new Date(date.getTime());
        if (granularity === 'hour') {
            d.setMinutes(0, 0, 0);
        } else if (granularity === 'day') {
            d.setHours(0, 0, 0, 0);
        } else {
            // 周：本地周一 00:00
            d.setHours(0, 0, 0, 0);
            var wd = (d.getDay() + 6) % 7;
            d.setDate(d.getDate() - wd);
        }
        return d;
    }

    function nextBucket(date, granularity) {
        var d = new Date(date.getTime());
        if (granularity === 'hour') d.setHours(d.getHours() + 1);
        else if (granularity === 'day') d.setDate(d.getDate() + 1);
        else d.setDate(d.getDate() + 7);
        return d;
    }

    /**
     * 聚合粒度：范围 ≤48h 用小时，≤45 天用天，再长用周。
     * 首选值会让分桶数超过 200 时自动上浮，避免出现一条细线。
     */
    function pickGranularity(from, to, preferred) {
        var start = parseDate(from);
        var end = parseDate(to) || new Date();
        var span = start ? end.getTime() - start.getTime() : 0;
        var auto = span <= 48 * 3600e3 ? 'hour' : (span <= 45 * 86400e3 ? 'day' : 'week');
        if (!preferred || preferred === 'auto') return auto;
        var limit = preferred === 'hour' ? 3600e3 : (preferred === 'day' ? 86400e3 : 7 * 86400e3);
        if (start && span / limit > 200) return auto;
        return preferred;
    }

    /**
     * 趋势分桶。rows 只需 created_at + app_version。
     * from 为空（全部时间）时用最早一条记录对齐到桶边界。
     */
    function bucketTrend(rows, from, to, granularity) {
        var gran = granularity || 'day';
        var end = parseDate(to) || new Date();
        var list = (rows || []).filter(function (r) { return parseDate(r.created_at); });
        var start = parseDate(from);
        if (!start) {
            var earliest = null;
            list.forEach(function (r) {
                var t = parseDate(r.created_at);
                if (!earliest || t < earliest) earliest = t;
            });
            start = earliest || new Date(end.getTime() - 86400e3);
        }
        var first = bucketStart(start, gran);
        var buckets = [];
        var index = {};
        var cursor = new Date(first.getTime());
        var guard = 0;
        while (cursor <= end && guard < 500) {
            var b = {
                start: new Date(cursor.getTime()),
                end: nextBucket(cursor, gran),
                total: 0,
                byVersion: {}
            };
            buckets.push(b);
            index[cursor.getTime()] = b;
            cursor = nextBucket(cursor, gran);
            guard++;
        }
        if (!buckets.length) return {granularity: gran, buckets: [], max: 0, truncated: false};

        var truncated = false;
        list.forEach(function (r) {
            var t = parseDate(r.created_at);
            var key = bucketStart(t, gran).getTime();
            var b = index[key];
            if (!b) {
                // 落在范围外（时钟偏差/自定义边界）的行不参与趋势，但要记下来
                if (t >= first && t <= end) truncated = true;
                return;
            }
            b.total++;
            var v = r.app_version || '未知版本';
            b.byVersion[v] = (b.byVersion[v] || 0) + 1;
        });

        var max = 0;
        buckets.forEach(function (b) { if (b.total > max) max = b.total; });
        return {granularity: gran, buckets: buckets, max: max, truncated: truncated};
    }

    function bucketLabel(date, granularity) {
        var d = parseDate(date);
        if (!d) return '';
        if (granularity === 'hour') {
            return pad2(d.getMonth() + 1) + '-' + pad2(d.getDate()) + ' ' + pad2(d.getHours()) + ':00';
        }
        return pad2(d.getMonth() + 1) + '-' + pad2(d.getDate());
    }

    /** 版本分布：取数量最多的前 N 个版本，其余归入「其他」 */
    function topVersions(rows, limit) {
        var counts = {};
        (rows || []).forEach(function (r) {
            var v = r.app_version || '未知版本';
            counts[v] = (counts[v] || 0) + 1;
        });
        var list = Object.keys(counts).map(function (v) {
            return {version: v, count: counts[v]};
        }).sort(function (a, b) {
            if (b.count !== a.count) return b.count - a.count;
            return compareVersion(b.version, a.version);
        });
        var top = list.slice(0, limit || 4);
        var rest = list.slice(limit || 4);
        if (rest.length) {
            top.push({
                version: '其他',
                count: rest.reduce(function (sum, x) { return sum + x.count; }, 0),
                other: rest.length
            });
        }
        return top;
    }

    /* ------------------------------------------------------------------ 文本处理 */

    function escapeRegExp(s) {
        return String(s).replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
    }

    /** 关键词高亮：先转义再包 <mark>，长词优先，避免短词把长词切碎 */
    function highlightHtml(text, terms) {
        var s = String(text == null ? '' : text);
        var list = (terms || []).filter(Boolean).map(String).sort(function (a, b) {
            return b.length - a.length;
        });
        if (!s || !list.length) return esc(s);
        var re = new RegExp('(' + list.map(escapeRegExp).join('|') + ')', 'gi');
        var parts = s.split(re);
        return parts.map(function (part, i) {
            return i % 2 === 1 ? '<mark>' + esc(part) + '</mark>' : esc(part);
        }).join('');
    }

    /** 堆栈拆行：标出「本仓库代码帧」，详情页据此高亮 */
    function splitStack(stack) {
        var text = String(stack == null ? '' : stack);
        if (!text) return [];
        return text.split('\n').map(function (line) {
            return {
                text: line,
                ours: OUR_FRAME_PATTERN.test(line),
                frame: /^\s*at\s/.test(line)
            };
        });
    }

    /**
     * 判断一条记录命中了哪些可展示字段。
     * 列表查询里没有 stacktrace，如果只在堆栈里命中，则返回 ['stacktrace'] 供 UI 标注「堆栈命中」。
     */
    function matchedFields(row, terms) {
        var hits = [];
        if (!terms || !terms.length) return hits;
        var lowerTerms = terms.map(function (t) { return String(t).toLowerCase(); });
        var fields = ['exception_class', 'message', 'page', 'thread_name'];
        fields.forEach(function (col) {
            var value = String(row[col] == null ? '' : row[col]).toLowerCase();
            if (!value) return;
            if (lowerTerms.some(function (t) { return value.indexOf(t) >= 0; })) hits.push(col);
        });
        return hits;
    }

    /**
     * 关键词命中上下文：取第一个命中位置前后各 radius 个字符，
     * 并且**不跨行**——堆栈里按整行看才有意义（半行截断会从单词中间开始）。
     */
    function snippet(text, terms, radius) {
        var s = String(text == null ? '' : text);
        var list = (terms || []).filter(Boolean).map(function (t) { return String(t).toLowerCase(); });
        if (!s || !list.length) return '';
        var lower = s.toLowerCase();
        var at = -1;
        for (var i = 0; i < list.length; i++) {
            var pos = lower.indexOf(list[i]);
            if (pos >= 0 && (at < 0 || pos < at)) at = pos;
        }
        if (at < 0) return '';

        var lineStart = s.lastIndexOf('\n', at - 1) + 1;
        var lineEnd = s.indexOf('\n', at);
        if (lineEnd < 0) lineEnd = s.length;
        if (lineEnd === lineStart) return '';

        var r = radius || 40;
        var start = Math.max(lineStart, at - r);
        var end = Math.min(lineEnd, at + r);
        return (start > 0 ? '…' : '') + s.slice(start, end) + (end < s.length ? '…' : '');
    }

    /* ------------------------------------------------------------------ 导出 */

    function csvCell(v) {
        var s = v == null ? '' : String(v);
        return /[",\n\r]/.test(s) ? '"' + s.replace(/"/g, '""') + '"' : s;
    }

    function toCsv(rows) {
        var head = ['时间(本地)', '时间(UTC ISO)', '事件类型', '异常类', '消息',
            '应用版本', 'Android 版本', 'API', '机型', '页面', '线程', '安装标识'];
        var lines = [head.join(',')];
        (rows || []).forEach(function (r) {
            lines.push([
                fmtDateTime(r.created_at), r.created_at || '', r.crash_type || 'java',
                r.exception_class || '', r.message || '', r.app_version || '',
                r.android_version || '', r.sdk_int == null ? '' : r.sdk_int,
                r.device_model || '', r.page || '', r.thread_name || '', r.install_id || ''
            ].map(csvCell).join(','));
        });
        // BOM：Excel 才会按 UTF-8 解析，中文不乱码
        return '\uFEFF' + lines.join('\r\n');
    }

    function toJson(rows) {
        return JSON.stringify(rows || [], null, 2);
    }

    function exportName(ext, now) {
        var d = isDateLike(now) ? now : new Date();
        return 'crash-reports-' + d.getFullYear() + pad2(d.getMonth() + 1) + pad2(d.getDate())
            + '-' + pad2(d.getHours()) + pad2(d.getMinutes()) + pad2(d.getSeconds()) + '.' + ext;
    }

    /* ------------------------------------------------------------------ 其他 */

    function crashTypeLabel(type) {
        return CRASH_TYPE_LABELS[type] || type || 'java';
    }

    function crashTypeShort(type) {
        return CRASH_TYPE_SHORT[type] || type || 'Java';
    }

    /** 事件类型 → 语义色名（CSS 里对应 --tone-*） */
    function crashTypeTone(type) {
        switch (type) {
            case 'anr':
            case 'native':
                return 'warn';
            case 'init-failure':
            case 'java-early':
            case 'crash-page':
                return 'danger';
            case 'lmk':
            case 'freezer':
            case 'resource':
                return 'muted';
            case 'launch':
                return 'muted';
            default:
                return 'danger';
        }
    }

    /** 卸载/安装标识的展示：过长时截断，避免撑破单元格 */
    function shortId(id) {
        var s = String(id == null ? '' : id);
        return s.length > 12 ? s.slice(0, 12) + '…' : s;
    }

    root.CC = {
        LAUNCH_TYPE: LAUNCH_TYPE,
        LAUNCH_WINDOW_DAYS: LAUNCH_WINDOW_DAYS,
        buildLaunchQuery: buildLaunchQuery,
        summarizeLaunches: summarizeLaunches,
        LIST_COLUMNS: LIST_COLUMNS,
        SCAN_COLUMNS: SCAN_COLUMNS,
        SCAN_PAGE_SIZE: SCAN_PAGE_SIZE,
        SCAN_MAX_ROWS: SCAN_MAX_ROWS,
        FACET_MAX_ROWS: FACET_MAX_ROWS,
        PAGE_SIZES: PAGE_SIZES,
        RANGE_PRESETS: RANGE_PRESETS,
        SORTABLE: SORTABLE,
        SEARCH_FIELDS: SEARCH_FIELDS,
        MAX_TERMS: MAX_TERMS,
        esc: esc,
        pad2: pad2,
        toInt: toInt,
        truncate: truncate,
        shortClass: shortClass,
        packageOf: packageOf,
        parseVersion: parseVersion,
        compareVersion: compareVersion,
        sortVersions: sortVersions,
        parseDate: parseDate,
        findPreset: findPreset,
        resolveRange: resolveRange,
        startOfLocalDay: startOfLocalDay,
        tzLabel: tzLabel,
        fmtDateTime: fmtDateTime,
        fmtDateShort: fmtDateShort,
        fmtRelative: fmtRelative,
        toLocalInputValue: toLocalInputValue,
        defaultFilters: defaultFilters,
        normalizeFilters: normalizeFilters,
        searchTerms: searchTerms,
        activeChips: activeChips,
        advancedCount: advancedCount,
        isDefaultFilters: isDefaultFilters,
        serializeFilters: serializeFilters,
        parseFilters: parseFilters,
        quoteValue: quoteValue,
        buildConditions: buildConditions,
        buildExpression: buildExpression,
        buildListQuery: buildListQuery,
        buildScanQuery: buildScanQuery,
        buildFacetQuery: buildFacetQuery,
        buildTotalQuery: buildTotalQuery,
        buildLatestQuery: buildLatestQuery,
        buildDetailPath: buildDetailPath,
        buildGroupEventsPath: buildGroupEventsPath,
        buildStackSnippetPath: buildStackSnippetPath,
        buildExportQuery: buildExportQuery,
        groupRows: groupRows,
        sortGroups: sortGroups,
        bucketTrend: bucketTrend,
        bucketLabel: bucketLabel,
        pickGranularity: pickGranularity,
        topVersions: topVersions,
        androidActiveStats: androidActiveStats,
        dailyActiveSeries: dailyActiveSeries,
        versionActiveStats: versionActiveStats,
        highlightHtml: highlightHtml,
        splitStack: splitStack,
        matchedFields: matchedFields,
        snippet: snippet,
        toCsv: toCsv,
        toJson: toJson,
        exportName: exportName,
        crashTypeLabel: crashTypeLabel,
        crashTypeShort: crashTypeShort,
        crashTypeTone: crashTypeTone,
        shortId: shortId,
        rowKey: rowKey
    };
})(typeof window !== 'undefined' ? window : globalThis);
