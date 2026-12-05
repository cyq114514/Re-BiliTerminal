#!/usr/bin/env node
/**
 * 崩溃控制台纯逻辑层测试（site/assets/console/core.js）。
 *
 * 用法：
 *   node scripts/test-console.mjs           # 离线断言，不联网
 *   node scripts/test-console.mjs --live    # 额外把生成的查询真的发给 Supabase PostgREST
 *
 * 说明：
 *   - 离线部分验证筛选状态、查询表达式、聚合、转义等纯函数行为；
 *   - --live 只做 GET 语法探活：anon key 受 RLS 限制永远读到空数组，
 *     但**语法错误会返回 400**，所以 200 就证明表达式被服务端正确解析。
 *     它不能证明「数据筛选结果正确」——那需要维护者账号，见交付报告。
 */
import fs from 'node:fs';
import path from 'node:path';
import vm from 'node:vm';
import {fileURLToPath} from 'node:url';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const CORE = path.join(ROOT, 'site/assets/console/core.js');
const LIVE = process.argv.includes('--live');
const BASE = 'https://yiplvonquoxpfrcayozg.supabase.co/rest/v1/';
const KEY = 'sb_publishable_c4ZISmj36Nn0stegNoAszA_SlWp-3Xr';

const sandbox = {URLSearchParams, console, encodeURIComponent, decodeURIComponent};
sandbox.window = sandbox;
vm.createContext(sandbox);
vm.runInContext(fs.readFileSync(CORE, 'utf8'), sandbox, {filename: CORE});
const CC = sandbox.CC;

let pass = 0;
let fail = 0;

function ok(name, cond, extra) {
    if (cond) {
        pass++;
        console.log('  PASS  ' + name);
    } else {
        fail++;
        console.log('  FAIL  ' + name + (extra ? '\n        ' + extra : ''));
    }
}

function eq(name, actual, expected) {
    ok(name, Object.is(actual, expected), 'actual=' + JSON.stringify(actual) + ' expected=' + JSON.stringify(expected));
}

function contains(name, haystack, needle) {
    ok(name, String(haystack).includes(needle), 'needle=' + needle + '\n        haystack=' + haystack);
}

function notContains(name, haystack, needle) {
    ok(name, !String(haystack).includes(needle), 'unexpected=' + needle + '\n        haystack=' + haystack);
}

/** 把 path 里的参数值解码，便于断言可读文本 */
function decoded(pathStr) {
    const q = pathStr.indexOf('?');
    if (q < 0) return pathStr;
    return pathStr.slice(0, q) + '?' + pathStr.slice(q + 1).split('&').map((part) => {
        const i = part.indexOf('=');
        return i < 0 ? part : part.slice(0, i) + '=' + decodeURIComponent(part.slice(i + 1));
    }).join('&');
}

const NOW = new Date('2026-11-27T04:00:00.000Z');

console.log('== 版本号 ==');
eq('1.4.10 > 1.4.9', Math.sign(CC.compareVersion('1.4.10', '1.4.9')), 1);
eq('1.2.1fix > 1.2.1', Math.sign(CC.compareVersion('1.2.1fix', '1.2.1')), 1);
eq('1.4.2 < 1.4.10', Math.sign(CC.compareVersion('1.4.2', '1.4.10')), -1);
eq('非数字版本排最后', Math.sign(CC.compareVersion('unknown', '1.0.0')), 1);
eq('降序排序', CC.sortVersions(['1.3.9', '1.4.2', '1.4.10', '1.2.1fix']).join(','),
    '1.4.10,1.4.2,1.3.9,1.2.1fix');

console.log('\n== 筛选状态归一化 ==');
const n1 = CC.normalizeFilters({range: 'bogus', page: 0, size: 7, sort: 'drop table', dir: 'sideways'});
eq('非法 range 回落 7d', n1.range, '7d');
eq('page 最小 1', n1.page, 1);
eq('非法 size 回落 50', n1.size, 50);
eq('非法 sort 回落 created_at', n1.sort, 'created_at');
eq('非法 dir 回落 desc', n1.dir, 'desc');

const n2 = CC.normalizeFilters({
    range: 'custom',
    from: '2026-11-20T10:00',
    to: '2026-11-19T10:00'
});
ok('custom 起止写反时自动交换', n2.from < n2.to, n2.from + ' / ' + n2.to);

const n3 = CC.normalizeFilters({sdk: ['33', 'abc', '34', '33'], q: '  a   b  '});
eq('sdk 只保留数字且去重', n3.sdk.join(','), '33,34');
eq('关键词压缩空白', n3.q, 'a b');

console.log('\n== URL 状态 ==');
const f1 = CC.normalizeFilters({
    range: '30d',
    versions: ['1.4.2', '1.3.9'],
    excludeVersions: ['1.0.0'],
    types: ['java', 'anr'],
    classes: ['java.lang.NullPointerException'],
    models: ['PJZ110'],
    sdk: ['33'],
    androidVersions: ['15'],
    pages: ['PlayerActivity'],
    q: '播放器 NPE',
    minCount: 3,
    sort: 'app_version',
    dir: 'asc',
    page: 3,
    size: 100,
    tab: 'groups'
});
const qs1 = CC.serializeFilters(f1);
const f2 = CC.parseFilters(qs1);
eq('URL 往返 range', f2.range, f1.range);
eq('URL 往返 versions', f2.versions.join(','), f1.versions.join(','));
eq('URL 往返 excludeVersions', f2.excludeVersions.join(','), f1.excludeVersions.join(','));
eq('URL 往返 types', f2.types.join(','), f1.types.join(','));
eq('URL 往返 sdk', f2.sdk.join(','), f1.sdk.join(','));
eq('URL 往返 page/size', f2.page + '/' + f2.size, '3/100');
eq('URL 往返 tab', f2.tab, 'groups');
eq('URL 往返 minCount', f2.minCount, 3);
notContains('URL 不含 token/邮箱', qs1, 'token');

const emptyQs = CC.serializeFilters(CC.defaultFilters());
eq('默认筛选序列化为空串', emptyQs, '');

console.log('\n== 筛选 Chip ==');
const chips = CC.activeChips(f1);
ok('chip 覆盖版本两项', chips.filter((c) => c.key.startsWith('versions:')).length === 2);
const oneVersionChip = chips.find((c) => c.key === 'versions:1.4.2');
eq('删除单个版本后剩一个', oneVersionChip.patch.versions.length, 1);
ok('时间 chip 始终存在', chips.some((c) => c.key === 'range'));

console.log('\n== PostgREST 查询构建 ==');
const def = CC.normalizeFilters({});
const listPath = decoded(CC.buildListQuery(def, NOW).path);
contains('基础查询排除 launch', listPath, 'or(crash_type.is.null,crash_type.neq."launch")');
contains('默认时间窗 7d', listPath, 'created_at.gte."' + new Date(NOW.getTime() - 7 * 86400e3).toISOString() + '"');
contains('默认排序', listPath, 'order=created_at.desc');
contains('默认分页', listPath, 'limit=50&offset=0');
notContains('列表不取 stacktrace', listPath.split('&')[0], 'stacktrace');

const multi = CC.normalizeFilters({versions: ['1.4.2', '1.3.9'], types: ['java', 'anr']});
const multiPath = decoded(CC.buildListQuery(multi, NOW).path);
contains('多版本 OR（in）', multiPath, 'app_version.in.("1.4.2","1.3.9")');
contains('多事件类型 OR（in）', multiPath, 'crash_type.in.("java","anr")');

const ex = CC.normalizeFilters({excludeVersions: ['1.0.0']});
contains('排除版本 not.in', decoded(CC.buildListQuery(ex, NOW).path), 'app_version.not.in.("1.0.0")');

const kw = CC.normalizeFilters({q: 'NullPointer 播放器'});
const kwPath = decoded(CC.buildListQuery(kw, NOW).path);
contains('关键词覆盖 5 个文本列',
    kwPath, 'or(exception_class.ilike."*NullPointer*",message.ilike."*NullPointer*",stacktrace.ilike."*NullPointer*",page.ilike."*NullPointer*",thread_name.ilike."*NullPointer*")');
ok('两个关键词生成两组 AND', (kwPath.match(/\.ilike\./g) || []).length === 10);

const tricky = CC.normalizeFilters({q: 'a"b\\c'});
const trickyPath = decoded(CC.buildListQuery(tricky, NOW).path);
contains('引号与反斜杠被转义', trickyPath, 'ilike."*a\\"b\\\\c*"');

const custom = CC.normalizeFilters({range: 'custom', from: '2026-11-20T10:00', to: '2026-11-21T10:00'});
const customPath = decoded(CC.buildListQuery(custom, NOW).path);
contains('自定义范围含下界', customPath, 'created_at.gte.');
contains('自定义范围含上界', customPath, 'created_at.lte.');

const sdkF = CC.normalizeFilters({sdk: ['33', '34']});
contains('API Level in', decoded(CC.buildListQuery(sdkF, NOW).path), 'sdk_int.in.(33,34)');

const pageF = CC.normalizeFilters({page: 3, size: 20});
contains('第 3 页 offset', decoded(CC.buildListQuery(pageF, NOW).path), 'limit=20&offset=40');

const sortF = CC.normalizeFilters({sort: 'device_model', dir: 'asc'});
contains('文本列排序加 nullslast', decoded(CC.buildListQuery(sortF, NOW).path),
    'order=device_model.asc.nullslast');
eq('按版本排序回落到时间（PostgREST 只能字典序）',
    CC.normalizeFilters({sort: 'app_version'}).sort, 'created_at');

const expPath = decoded(CC.buildExportQuery(def, 1, NOW, true));
contains('JSON 导出带 stacktrace', expPath.split('&')[0], 'stacktrace');
contains('导出第 2 页 offset', expPath, 'offset=1000');
const csvPath = decoded(CC.buildExportQuery(def, 0, NOW, false));
notContains('CSV 导出不带 stacktrace', csvPath.split('&')[0], 'stacktrace');

const detailPath = decoded(CC.buildDetailPath(123));
contains('详情按 id 取全列', detailPath, 'select=*&id=eq.123');

const groupPath = decoded(CC.buildGroupEventsPath(def, {exception_class: 'java.lang.NPE', message: 'x(y)'}, 50, NOW));
contains('聚合详情按异常类过滤', groupPath, 'exception_class.eq."java.lang.NPE"');
contains('聚合详情按消息过滤', groupPath, 'message.eq."x(y)"');

const snipPath = decoded(CC.buildStackSnippetPath([1, '2', 'abc', null, 3]));
contains('堆栈片段按 id in 批量取', snipPath, 'id=in.(1,2,3)');
eq('空 id 列表返回空路径', CC.buildStackSnippetPath([]), '');

const totalPath = CC.buildTotalQuery(NOW).path;
contains('总数查询只排 launch', decoded(totalPath), 'or(crash_type.is.null,crash_type.neq."launch")');

// ---- 活跃打点（今日 / 近 30 天活跃设备，2026-11-28 恢复）
const launchPath = decoded(CC.buildLaunchQuery(0, NOW));
contains('活跃打点只取 launch', launchPath, 'crash_type.eq."launch"');
contains('活跃打点取分布所需列', launchPath.split('&')[0], 'select=install_id,created_at,app_version,android_version,sdk_int');
contains('活跃打点按时间倒序', launchPath, 'order=created_at.desc');
contains('活跃打点第 2 页 offset', decoded(CC.buildLaunchQuery(1, NOW)), 'offset=1000');
contains('活跃打点带 30 天窗口下界', launchPath, 'created_at.gte.');
notContains('活跃打点不套崩溃列表的排除条件', launchPath, 'crash_type.neq');

const DAY = 86400e3;
const launchRows = [
    {install_id: 'a', created_at: NOW.toISOString()},
    {install_id: 'a', created_at: new Date(NOW.getTime() - 3600e3).toISOString()},
    {install_id: 'b', created_at: new Date(NOW.getTime() - 3 * DAY).toISOString()},
    {install_id: 'c', created_at: new Date(NOW.getTime() - 40 * DAY).toISOString()},
    {install_id: null, created_at: NOW.toISOString()}
];
const launchSum = CC.summarizeLaunches(launchRows, NOW);
eq('今日活跃设备按安装标识去重', launchSum.today, 1);
eq('近 30 天活跃设备去重且排除窗外', launchSum.month, 2);
eq('没有活跃打点时返回 0 而不是 NaN', CC.summarizeLaunches([], NOW).today, 0);

console.log('\n== 聚合与趋势 ==');
const rows = [
    {id: 1, exception_class: 'java.lang.NullPointerException', message: 'a', install_id: 'd1', app_version: '1.4.2', created_at: '2026-11-27T01:00:00Z', crash_type: 'java'},
    {id: 2, exception_class: 'java.lang.NullPointerException', message: 'a', install_id: 'd2', app_version: '1.4.2', created_at: '2026-11-27T02:30:00Z', crash_type: 'java'},
    {id: 3, exception_class: 'java.lang.IllegalStateException', message: 'b', install_id: 'd1', app_version: '1.3.9', created_at: '2026-11-26T20:00:00Z', crash_type: 'java'}
];
const groups = CC.groupRows(rows);
eq('聚合出 2 个问题', groups.length, 2);
const g1 = groups.find((g) => g.message === 'a');
eq('问题计数', g1.count, 2);
eq('问题去重设备', g1.deviceCount, 2);
eq('问题版本分布', Object.keys(g1.versions).join(','), '1.4.2');
const sortedGroups = CC.sortGroups(groups, 'count', 'desc');
eq('按次数降序', sortedGroups[0].message, 'a');

// 分桶按本地自然日对齐，所以用本地时间构造边界，断言才不依赖测试机时区
const trend = CC.bucketTrend(rows, new Date(2026, 10, 26, 0, 0, 0), new Date(2026, 10, 27, 23, 59, 59), 'day');
eq('按天分桶 2 个桶', trend.buckets.length, 2);
eq('趋势总量', trend.buckets.reduce((s, b) => s + b.total, 0), 3);
const hourTrend = CC.bucketTrend(rows, new Date(2026, 10, 27, 0, 0, 0), new Date(2026, 10, 27, 12, 0, 0), 'hour');
eq('按小时分桶 13 个桶', hourTrend.buckets.length, 13);
eq('趋势 max', hourTrend.max, 1);
eq('自动粒度 7 天 = 天', CC.pickGranularity(new Date(NOW.getTime() - 7 * 86400e3), NOW, 'auto'), 'day');
eq('自动粒度 90 天 = 周', CC.pickGranularity(new Date(NOW.getTime() - 90 * 86400e3), NOW, 'auto'), 'week');

console.log('\n== Android 版本分布（活跃设备） ==');
// 倒序输入（buildLaunchQuery 按 created_at.desc）：每台设备只归最新一条 launch 的系统版本
const avRows = [
    {install_id: 'a', sdk_int: 33, android_version: '13'},
    {install_id: 'b', sdk_int: 33, android_version: '13.0'},
    {install_id: 'c', sdk_int: 34, android_version: '14'},
    {install_id: 'e', sdk_int: 34, android_version: '14'},
    {install_id: 'f', sdk_int: 33, android_version: '13'},
    {install_id: 'a', sdk_int: 30, android_version: '11'},   // 旧记录：a 已归 33，不再计 30
    {install_id: 'd', sdk_int: null, android_version: ''},
    {install_id: null, sdk_int: 34, android_version: '14'}   // 没有 install_id 不计
];
const avStats = CC.androidActiveStats(avRows, 8);
eq('活跃设备总数按 install_id 去重', avStats.total, 6);
eq('每台设备只归最新一条的系统版本', avStats.buckets.find((b) => b.sdk === 33).count, 3);
eq('同一 sdk 的 "13" 与 "13.0" 合并成一行', avStats.versionCount, 3);
eq('没有 install_id 的行不计', avStats.buckets.find((b) => b.sdk === 34).count, 2);
eq('按设备数降序，最大值在最前', avStats.buckets[0].sdk, 33);
eq('sdk 为空归入「未知系统」并排最后', avStats.buckets[avStats.buckets.length - 1].sdk, null);
eq('占比合计为 1', Math.round(avStats.buckets.reduce((s, b) => s + b.ratio, 0) * 1000) / 1000, 1);
const avTop = CC.androidActiveStats(avRows, 1);
eq('超出 limit 合并成「其他」一行', avTop.buckets.length, 2);
eq('「其他」设备数可直接相加（每台设备只属一个系统）', avTop.buckets[1].count, 3);
eq('Android「其他」明细可展开：others 保留被合并的行', avTop.others.length, 2);
eq('Android 未超 limit 时 others 为空数组', avStats.others.length, 0);
eq('空数据 total 为 0 而不是 NaN', CC.androidActiveStats([], 4).total, 0);
const sameCount = CC.androidActiveStats([{install_id: 'a', sdk_int: 30}, {install_id: 'b', sdk_int: 31}], 8);
eq('数量相同时新系统在上', sameCount.buckets[0].sdk, 31);

console.log('\n== 日活序列与版本渗透率 ==');
// 分桶按本地自然日对齐，所以用本地时间构造，避免测试机时区影响
const dauNow = new Date(2026, 10, 27, 15, 30, 0);
const d1 = new Date(2026, 10, 27, 9, 0, 0).toISOString();
const d1b = new Date(2026, 10, 27, 21, 0, 0).toISOString();
const d2 = new Date(2026, 10, 26, 12, 0, 0).toISOString();
const d3 = new Date(2026, 10, 25, 12, 0, 0).toISOString();
const dauRows = [
    {install_id: 'a', created_at: d1, app_version: '1.4.4'},
    {install_id: 'a', created_at: d1b, app_version: '1.4.4'},
    {install_id: 'b', created_at: d1, app_version: '1.4.3'},
    {install_id: 'c', created_at: d2, app_version: '1.4.4'},
    {install_id: 'd', created_at: d3, app_version: '1.4.2'},
    {install_id: null, created_at: d1, app_version: '1.4.4'},
    {install_id: 'e', created_at: new Date(2026, 10, 10, 12, 0, 0).toISOString(), app_version: '1.4.0'}
];
const dau = CC.dailyActiveSeries(dauRows, dauNow, 7);
eq('7 天固定 7 个桶（含没有数据的日子）', dau.buckets.length, 7);
eq('最后一天是今天', dau.buckets[6].label, '11-27');
eq('今天按 install_id 去重（同设备两次启动只算一次）', dau.buckets[6].count, 2);
eq('没有 install_id 的行不计入', dau.buckets[6].count, 2);
eq('窗口外（11-10）不落进任何桶', dau.buckets.reduce((s, b) => s + b.count, 0), 4);
eq('峰值取最大值', dau.max, 2);
eq('第一天 delta 为 null', dau.buckets[0].delta, null);
eq('相邻两天 delta = 差值', dau.buckets[6].delta - dau.buckets[5].delta, dau.buckets[6].count - dau.buckets[5].count);
eq('空数据 7 个桶且 max 为 0', CC.dailyActiveSeries([], dauNow, 7).max, 0);

// 倒序输入（buildLaunchQuery 按 created_at.desc）：升级过的设备只归最新版本
const verRows = [
    {install_id: 'a', created_at: d1, app_version: '1.4.4'},
    {install_id: 'a', created_at: d3, app_version: '1.4.2'},
    {install_id: 'b', created_at: d1, app_version: '1.4.4'},
    {install_id: 'c', created_at: d2, app_version: '1.4.3'},
    {install_id: 'd', created_at: d2, app_version: ''},
    {install_id: null, created_at: d1, app_version: '1.4.4'}
];
const ver = CC.versionActiveStats(verRows, 8);
eq('活跃设备总数按 install_id 去重', ver.total, 4);
eq('升级过的设备只归最新版本', ver.buckets.find((b) => b.version === '1.4.4').count, 2);
eq('旧版本不再重复计数', ver.buckets.find((b) => b.version === '1.4.2'), undefined);
eq('空版本归入「未知版本」', ver.buckets.find((b) => b.version === '未知版本').count, 1);
eq('占比之和为 1', Math.round(ver.buckets.reduce((s, b) => s + b.ratio, 0) * 1000) / 1000, 1);
const verTop = CC.versionActiveStats(verRows, 1);
eq('超出 limit 合并「其他」', verTop.buckets.length, 2);
eq('「其他」设备数可以相加', verTop.buckets[1].count, 2);
eq('「其他」明细可展开：others 保留被合并的行', verTop.others.length, 2);
eq('others 里的行不再带 other 标记', verTop.others.every((b) => b.other === undefined), true);
eq('未超 limit 时 others 为空数组', ver.others.length, 0);
eq('空数据 total 为 0', CC.versionActiveStats([], 8).total, 0);

console.log('\n== 文本与转义 ==');
eq('HTML 转义', CC.highlightHtml('<b>x</b>', ['x']), '&lt;b&gt;<mark>x</mark>&lt;/b&gt;');
eq('正则特殊字符不炸', CC.highlightHtml('a(b)c', ['(b)']), 'a<mark>(b)</mark>c');
eq('无关键词时纯转义', CC.highlightHtml('<img onerror=1>', []), '&lt;img onerror=1&gt;');
eq('CSV 逗号引号换行转义', CC.toCsv([{message: 'a,"b"\nc'}]).split('\r\n')[1].includes('"a,""b""\nc"'), true);
eq('CSV 带 BOM', CC.toCsv([]).charCodeAt(0), 0xFEFF);
eq('短类名', CC.shortClass('java.lang.NullPointerException'), 'NullPointerException');
eq('包名', CC.packageOf('java.lang.NullPointerException'), 'java.lang');
const hits = CC.matchedFields({message: 'NullPointer at x'}, ['nullpointer']);
eq('命中字段识别', hits.join(','), 'message');
eq('关键词上下文', CC.snippet('0123456789abcdef', ['abcd'], 2), '…89ab…');
eq('片段按整行截取，不跨行', CC.snippet('line1\nNullPointer at x\nline3', ['NullPointer'], 40), '…NullPointer at x…');
const stack = CC.splitStack('java.lang.NPE: x\n\tat com.RobinNotBad.BiliClient.A.b(A.java:1)\n\tat java.lang.Thread.run(Thread.java:1)');
eq('堆栈拆行', stack.length, 3);
eq('本仓库帧识别', stack[1].ours, true);
eq('三方帧不标记', stack[2].ours, false);
eq('事件类型语义色', CC.crashTypeTone('anr'), 'warn');
eq('未知类型按异常处理', CC.crashTypeTone('whatever'), 'danger');

console.log('\n== 分页扫描参数 ==');
const scanPath0 = decoded(CC.buildScanQuery(def, 0, NOW));
const scanPath1 = decoded(CC.buildScanQuery(def, 1, NOW));
contains('扫描第 1 页', scanPath0, 'limit=1000&offset=0');
contains('扫描第 2 页', scanPath1, 'limit=1000&offset=1000');
notContains('扫描不取 stacktrace', scanPath0.split('&')[0], 'stacktrace');
const facetPath = decoded(CC.buildFacetQuery(def, 0, NOW));
notContains('筛选项扫描不套关键词', facetPath, 'ilike');

console.log('\n== 汇总 ==');
console.log('离线断言：PASS ' + pass + ' / FAIL ' + fail);

if (LIVE) {
    console.log('\n== 线上 PostgREST 语法探活（GET only，RLS 会返回空数组）==');
    const probes = [
        ['默认列表', CC.buildListQuery(def, NOW).path],
        ['多版本 + 多类型', CC.buildListQuery(multi, NOW).path],
        ['排除版本', CC.buildListQuery(ex, NOW).path],
        ['双关键词', CC.buildListQuery(kw, NOW).path],
        ['引号反斜杠', CC.buildListQuery(tricky, NOW).path],
        ['自定义时间', CC.buildListQuery(custom, NOW).path],
        ['API in + 分页', CC.buildListQuery(pageF, NOW).path],
        ['排序 nullslast', CC.buildListQuery(sortF, NOW).path],
        ['扫描第 2 页', CC.buildScanQuery(def, 1, NOW)],
        ['筛选项', CC.buildFacetQuery(def, 0, NOW)],
        ['详情', CC.buildDetailPath(1)],
        ['总数 limit=0', CC.buildTotalQuery(NOW).path],
        ['活跃打点 30 天窗口', CC.buildLaunchQuery(0, NOW)]
    ];
    for (const [name, p] of probes) {
        let res;
        try {
            res = await fetch(BASE + p, {
                headers: {
                    apikey: KEY,
                    Authorization: 'Bearer ' + KEY,
                    Prefer: p.includes('limit=0') ? 'count=exact' : 'return=minimal'
                }
            });
        } catch (err) {
            fail++;
            console.log('  FAIL  ' + name + ' 网络错误：' + err.message);
            continue;
        }
        const text = await res.text();
        const good = res.status === 200 || res.status === 206;
        if (good) pass++; else fail++;
        console.log('  ' + (good ? 'PASS' : 'FAIL') + '  ' + name + '  HTTP ' + res.status
            + (good ? '' : '  ' + text.slice(0, 160)));
    }
    console.log('\n合计：PASS ' + pass + ' / FAIL ' + fail);
}

process.exit(fail ? 1 : 0);
