/*!
 * 崩溃控制台 · 交互与渲染层
 *
 * 状态机只有一份：state.filters（与 URL 同步）。
 * 列表、统计、趋势、图表、导出全部从同一份筛选状态派生，避免「列表筛了、统计没筛」。
 */
(function () {
    'use strict';

    var CC = window.CC;
    var API = window.CCApi;

    var $ = function (id) { return document.getElementById(id); };

    var VIEWS_KEY = 'rc_console_views';

    var state = {
        filters: CC.normalizeFilters({}),
        now: new Date(),
        rows: [],
        total: null,
        scanRows: [],
        scanTruncated: false,
        scanLoaded: false,
        //活跃打点（crash_type=launch）：与筛选无关，一次拉 30 天窗口，供两张「活跃设备」卡使用
        launches: null,
        launchTruncated: false,
        launchPromise: null,
        launchAbort: null,
        allTotal: null,
        lastRow: null,
        facets: emptyFacets(),
        facetScanned: 0,
        facetKey: '',
        gran: 'auto',
        hiddenVersions: {},
        // 「其他（N 个版本）」行的展开态：重新渲染后保持，不随筛选重置
        expanded: {android: false, version: false},
        groupSort: 'last',
        groupDir: 'desc',
        seq: 0,
        abort: null,
        loading: false,
        drawerRow: null,
        drawerTrigger: null,
        chartBuckets: [],
        chartSeries: [],
        exportAbort: null,
        snippets: {},
        customOpen: false
    };

    /* ------------------------------------------------------------------ 基础工具 */

    function emptyFacets() {
        return {versions: [], types: [], classes: [], models: [], android: [], sdk: [], pages: []};
    }

    function toast(msg, isErr) {
        var el = $('toast');
        el.textContent = msg;
        el.className = 'toast show' + (isErr ? ' err' : '');
        clearTimeout(toast._t);
        toast._t = setTimeout(function () {
            el.className = 'toast' + (isErr ? ' err' : '');
        }, isErr ? 4200 : 2200);
    }

    function num(n) {
        if (n == null || isNaN(n)) return '—';
        return Number(n).toLocaleString('zh-CN');
    }

    function approx(n, truncated) {
        return (truncated ? '≥ ' : '') + num(n);
    }

    function debounce(fn, wait) {
        var timer = null;
        return function () {
            var args = arguments;
            clearTimeout(timer);
            timer = setTimeout(function () { fn.apply(null, args); }, wait);
        };
    }

    function setText(id, value) {
        var el = $(id);
        if (el) el.textContent = value;
    }

    /* ------------------------------------------------------------------ 登录 */

    function decodeEmail(token) {
        try {
            var payload = token.split('.')[1];
            var json = JSON.parse(decodeURIComponent(atob(payload.replace(/-/g, '+').replace(/_/g, '/'))
                .split('').map(function (c) {
                    return '%' + ('00' + c.charCodeAt(0).toString(16)).slice(-2);
                }).join('')));
            return json.email || '';
        } catch (e) {
            return '';
        }
    }

    function showLogin(message) {
        $('appView').hidden = true;
        $('loginView').hidden = false;
        $('loginBtn').disabled = false;
        $('loginBtn').textContent = '登录';
        if (message) {
            var box = $('loginErr');
            box.hidden = false;
            box.textContent = message;
        }
    }

    function showApp() {
        $('loginView').hidden = true;
        $('appView').hidden = false;
        var token = '';
        try { token = localStorage.getItem('rc_token') || ''; } catch (e) { /* 隐私模式 */ }
        var email = decodeEmail(token);
        $('whoEmail').textContent = email || '已登录';
        $('whoEmail').title = email || '';
    }

    function doLogin() {
        var email = $('email').value.trim();
        var pwd = $('password').value;
        if (!email || !pwd) {
            $('loginErr').hidden = false;
            $('loginErr').textContent = '请填写邮箱和密码';
            return;
        }
        $('loginBtn').disabled = true;
        $('loginBtn').textContent = '登录中…';
        $('loginErr').hidden = true;
        API.login(email, pwd).then(function () {
            $('password').value = '';
            showApp();
            loadAll(true);
        }).catch(function (err) {
            showLogin(err && err.message ? err.message : '登录失败');
        });
    }

    /* ------------------------------------------------------------------ 时间范围 */

    function renderRangeBar() {
        var host = $('rangeBar');
        host.innerHTML = CC.RANGE_PRESETS.map(function (p) {
            // 自定义行已展开但还没应用时，也把「自定义」标成选中，避免和旧区间同时高亮
            var on = p.id === 'custom'
                ? (state.filters.range === 'custom' || state.customOpen)
                : (!state.customOpen && state.filters.range === p.id);
            return '<button class="range-chip' + (on ? ' active' : '') + '" data-range="' + p.id + '">'
                + CC.esc(p.short || p.label) + '</button>';
        }).join('');
        var btns = host.querySelectorAll('.range-chip');
        Array.prototype.forEach.call(btns, function (btn) {
            btn.addEventListener('click', function () {
                var id = btn.getAttribute('data-range');
                if (id === 'custom') {
                    // 只展开自定义时间行并聚焦，不改查询：
                    // 没有起止时间时 normalizeFilters 会把 custom 归一成 all，
                    // 立刻 setFilters 会先把行藏起来，等于点了没反应。
                    state.customOpen = true;
                    renderRangeBar();
                    $('rangeCustom').hidden = false;
                    $('fromInput').focus();
                    return;
                }
                setFilters({range: id, from: '', to: ''});
            });
        });
    }

    /* ------------------------------------------------------------------ 多选下拉 */

    /**
     * 通用多选组件。
     * @param {HTMLElement} host 容器
     * @param {{placeholder:string, options:Array, selected:Array, onChange:Function, searchable:boolean}} opts
     */
    function createMulti(host, opts) {
        var selected = (opts.selected || []).slice();
        var search = '';
        var open = false;

        host.className = 'ms';
        host.innerHTML = '';

        var trigger = document.createElement('button');
        trigger.type = 'button';
        trigger.className = 'ms-trigger';
        trigger.setAttribute('aria-haspopup', 'listbox');
        host.appendChild(trigger);

        var pop = document.createElement('div');
        pop.className = 'ms-pop';
        host.appendChild(pop);

        function countOf(value) {
            for (var i = 0; i < (opts.options || []).length; i++) {
                if (opts.options[i].value === value) return opts.options[i].count;
            }
            return null;
        }

        function renderTrigger() {
            // 不要按当前 options 裁剪 selected：筛选项是异步扫描来的，
            // 扫描没回来之前 options 为空，裁剪会把 URL 里带来的条件静默吞掉。
            trigger.innerHTML = '';
            var label = document.createElement('span');
            label.className = 'val' + (selected.length ? '' : ' empty');
            if (!selected.length) {
                label.textContent = opts.placeholder || '全部';
            } else if (selected.length === 1) {
                label.textContent = selected[0] === '' ? '（空值）' : selected[0];
            } else {
                label.textContent = selected.length + ' 项已选';
            }
            label.title = selected.join('、');
            trigger.appendChild(label);

            if (selected.length > 1) {
                var n = document.createElement('span');
                n.className = 'n';
                n.textContent = selected.length;
                trigger.appendChild(n);
            }
            var caret = document.createElement('span');
            caret.className = 'caret';
            caret.innerHTML = '<svg width="11" height="11" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4"><path d="M6 9l6 6 6-6"/></svg>';
            trigger.appendChild(caret);
        }

        function renderPop() {
            var q = search.trim().toLowerCase();
            var list = (opts.options || []).filter(function (o) {
                if (!q) return true;
                return String(o.value).toLowerCase().indexOf(q) >= 0;
            });
            pop.innerHTML = '';

            if (opts.searchable !== false) {
                var input = document.createElement('input');
                input.className = 'ms-search';
                input.type = 'search';
                input.placeholder = '搜索…';
                input.value = search;
                input.addEventListener('input', function () {
                    search = input.value;
                    renderPop();
                    var again = pop.querySelector('.ms-search');
                    if (again) { again.focus(); again.setSelectionRange(again.value.length, again.value.length); }
                });
                input.addEventListener('click', function (e) { e.stopPropagation(); });
                pop.appendChild(input);
            }

            var listBox = document.createElement('div');
            listBox.className = 'ms-list';
            listBox.setAttribute('role', 'listbox');
            if (!list.length) {
                var empty = document.createElement('div');
                empty.className = 'ms-empty';
                empty.textContent = opts.options && opts.options.length ? '没有匹配项' : '暂无可选值';
                listBox.appendChild(empty);
            }
            list.slice(0, 300).forEach(function (o) {
                var opt = document.createElement('label');
                opt.className = 'ms-opt' + (selected.indexOf(o.value) >= 0 ? ' on' : '');
                var cb = document.createElement('input');
                cb.type = 'checkbox';
                cb.checked = selected.indexOf(o.value) >= 0;
                cb.addEventListener('change', function () {
                    if (cb.checked) {
                        if (selected.indexOf(o.value) < 0) selected.push(o.value);
                    } else {
                        selected = selected.filter(function (v) { return v !== o.value; });
                    }
                    renderTrigger();
                    opt.classList.toggle('on', cb.checked);
                    if (opts.onChange) opts.onChange(selected.slice());
                });
                opt.appendChild(cb);
                var txt = document.createElement('span');
                txt.className = 'txt';
                txt.textContent = o.value === '' ? '（空值）' : o.value;
                txt.title = o.value;
                opt.appendChild(txt);
                if (o.count != null) {
                    var c = document.createElement('span');
                    c.className = 'n';
                    c.textContent = num(o.count);
                    opt.appendChild(c);
                }
                listBox.appendChild(opt);
            });
            pop.appendChild(listBox);

            if (selected.length) {
                var foot = document.createElement('div');
                foot.className = 'ms-foot';
                var clear = document.createElement('button');
                clear.type = 'button';
                clear.className = 'btn sm ghost';
                clear.textContent = '清空选择';
                clear.addEventListener('click', function (e) {
                    e.stopPropagation();
                    selected = [];
                    renderTrigger();
                    renderPop();
                    if (opts.onChange) opts.onChange([]);
                });
                foot.appendChild(clear);
                pop.appendChild(foot);
            }
        }

        trigger.addEventListener('click', function (e) {
            e.stopPropagation();
            open = !open;
            host.classList.toggle('open', open);
            if (open) {
                search = '';
                renderPop();
                var rect = trigger.getBoundingClientRect();
                var dropUp = rect.bottom + 240 > window.innerHeight && rect.top > 240;
                pop.classList.toggle('drop-up', dropUp);
            }
        });

        pop.addEventListener('click', function (e) { e.stopPropagation(); });

        document.addEventListener('click', function () {
            if (!open) return;
            open = false;
            host.classList.remove('open');
        });

        host.addEventListener('keydown', function (e) {
            if (e.key === 'Escape' && open) {
                open = false;
                host.classList.remove('open');
            }
        });

        renderTrigger();

        function sameOptions(a, b) {
            var x = a || [];
            var y = b || [];
            if (x.length !== y.length) return false;
            for (var i = 0; i < x.length; i++) {
                if (x[i].value !== y[i].value || x[i].count !== y[i].count) return false;
            }
            return true;
        }

        return {
            /**
             * 只有选项或选中值真的变了才重绘。
             * 每次 setFilters 都会调用 update，如果无条件重建，
             * 用户在多选里勾一项就会被重建一次（搜索框失焦、列表回到顶部）。
             */
            update: function (options, values) {
                var nextOptions = options || [];
                var nextValues = values ? values.slice() : selected.slice();
                var changed = !sameOptions(opts.options, nextOptions)
                    || nextValues.join('\u0000') !== selected.join('\u0000');
                opts.options = nextOptions;
                selected = nextValues;
                if (!changed) return;
                renderTrigger();
                if (open) renderPop();
            },
            values: function () { return selected.slice(); },
            countOf: countOf
        };
    }

    var multis = {};

    function buildMulti(key, hostId, placeholder, field, onChange) {
        multis[key] = createMulti($(hostId), {
            placeholder: placeholder,
            options: [],
            selected: field,
            onChange: onChange
        });
    }

    /* ------------------------------------------------------------------ 筛选项 */

    function facetOptions(list, extraValues) {
        var map = {};
        (list || []).forEach(function (item) {
            map[item.value] = item.count;
        });
        // 当前已选但不在扫描结果里的值也要保留，否则用户会看到条件「消失」
        (extraValues || []).forEach(function (v) {
            if (!(v in map)) map[v] = 0;
        });
        return Object.keys(map).map(function (v) {
            return {value: v, count: map[v]};
        });
    }

    function sortedVersions(list, selected) {
        var opts = facetOptions(list, selected);
        var byValue = {};
        opts.forEach(function (o) { byValue[o.value] = o; });
        // 版本按号段排序（1.4.10 > 1.4.9），不能按字典序
        return CC.sortVersions(opts.map(function (o) { return o.value; })).map(function (v) {
            return byValue[v];
        }).filter(Boolean);
    }

    function numericSorted(list, selected) {
        var opts = facetOptions(list, selected);
        opts.sort(function (a, b) {
            var na = parseInt(a.value, 10);
            var nb = parseInt(b.value, 10);
            if (isNaN(na) && isNaN(nb)) return String(b.value).localeCompare(String(a.value));
            if (isNaN(na)) return 1;
            if (isNaN(nb)) return -1;
            return nb - na;
        });
        return opts;
    }

    function alphaSorted(list, selected, asc) {
        var opts = facetOptions(list, selected);
        opts.sort(function (a, b) {
            return String(a.value).localeCompare(String(b.value), 'zh-CN') * (asc ? 1 : -1);
        });
        return opts;
    }

    function refreshMultiOptions() {
        var f = state.filters;
        var facets = state.facets;
        if (multis.types) multis.types.update(facetOptions(facets.types, f.types).sort(function (a, b) {
            return b.count - a.count;
        }), f.types);
        if (multis.classes) multis.classes.update(alphaSorted(facets.classes, f.classes, false), f.classes);
        if (multis.versions) multis.versions.update(sortedVersions(facets.versions, f.versions), f.versions);
        // 工具栏的快捷版本选择：与高级筛选里的版本多选共享同一份状态，任一处改动两边同步
        if (multis.quickVersions) multis.quickVersions.update(sortedVersions(facets.versions, f.versions), f.versions);
        if (multis.excludeVersions) multis.excludeVersions.update(sortedVersions(facets.versions, f.excludeVersions), f.excludeVersions);
        if (multis.models) multis.models.update(facetOptions(facets.models, f.models).sort(function (a, b) {
            return b.count - a.count;
        }), f.models);
        if (multis.android) multis.android.update(numericSorted(facets.android, f.androidVersions), f.androidVersions);
        if (multis.sdk) multis.sdk.update(numericSorted(facets.sdk, f.sdk), f.sdk);
        if (multis.pages) multis.pages.update(alphaSorted(facets.pages, f.pages, true), f.pages);

        var scanned = state.facetScanned;
        var capped = scanned >= CC.FACET_MAX_ROWS;
        $('facetNote').textContent = scanned
            ? '筛选项取自最近 ' + num(scanned) + ' 条记录' + (capped ? '（已达扫描上限，更早的旧值可能不在列表里）' : '')
            : '';
    }

    /* ------------------------------------------------------------------ 筛选状态变更 */

    var pendingLoad = null;

    function scheduleLoad(wait) {
        if (pendingLoad) clearTimeout(pendingLoad);
        pendingLoad = setTimeout(function () {
            pendingLoad = null;
            loadAll(false);
        }, wait == null ? 250 : wait);
    }

    function flushLoad() {
        if (pendingLoad) {
            clearTimeout(pendingLoad);
            pendingLoad = null;
        }
        loadAll(false);
    }

    function applyFiltersToUrl() {
        var qs = CC.serializeFilters(state.filters);
        var url = location.pathname + (qs ? '?' + qs : '');
        try {
            history.replaceState(null, '', url);
        } catch (e) { /* file:// 下不支持，忽略 */ }
    }

    /**
     * 修改筛选状态。page 默认回到第 1 页（除翻页/排序外）。
     */
    function setFilters(patch, options) {
        var opts = options || {};
        var next = Object.assign({}, state.filters, patch);
        // 选了非自定义的区间，就把「自定义」展开态一起收掉
        if (patch && 'range' in patch && patch.range !== 'custom') state.customOpen = false;
        if (!opts.keepPage) next.page = 1;
        state.filters = CC.normalizeFilters(next);
        applyFiltersToUrl();
        renderRangeBar();
        renderChips();
        syncFormFromState();
        $('filterCount').hidden = panelCount(state.filters) === 0;
        $('filterCount').textContent = String(panelCount(state.filters));
        if (opts.reload === false) return;
        scheduleLoad(opts.debounce);
    }

    function syncFormFromState() {
        var f = state.filters;
        // 不要覆盖正在输入的控件：归一化会 trim，回写会让光标跳到末尾
        var active = document.activeElement;
        if (active !== $('qInput') && $('qInput').value !== f.q) $('qInput').value = f.q;
        if (active !== $('searchInput') && $('searchInput').value !== f.q) $('searchInput').value = f.q;
        $('clearSearch').hidden = !f.q;
        setText('filtersSum', summaryText(f));
        if (active !== $('minCountInput')) $('minCountInput').value = f.minCount ? String(f.minCount) : '';
        $('sortSel').value = f.sort;
        $('dirSel').value = f.dir;
        // 自定义区间现在常驻可见：正在输入时不要回写，否则输入到一半会被覆盖
        if (active !== $('fromInput')) $('fromInput').value = f.from;
        if (active !== $('toInput')) $('toInput').value = f.to;
        $('rangeCustom').hidden = f.range !== 'custom' && !state.customOpen;
        if (multis.types) refreshMultiOptions();
    }

    /**
     * 只统计「高级筛选」面板里的条件。
     * 时间与版本已经常驻在页面顶部，算进来会让面板顶部的「N 个条件」
     * 与面板里实际填了的项对不上。
     */
    function panelCount(f) {
        var n = 0;
        if (f.q) n++;
        if (f.types.length) n++;
        if (f.classes.length) n++;
        if (f.excludeVersions.length) n++;
        if (f.models.length) n++;
        if (f.androidVersions.length) n++;
        if (f.sdk.length) n++;
        if (f.pages.length) n++;
        if (f.minCount > 0) n++;
        return n;
    }

    function summaryText(f) {
        var n = panelCount(f);
        var preset = CC.findPreset(f.range);
        var base = preset.id === 'custom' ? '自定义时间' : preset.label;
        return base + (n ? ' · ' + n + ' 个条件' : ' · 无额外条件');
    }

    /* ------------------------------------------------------------------ Chips */

    function renderChips() {
        var chips = CC.activeChips(state.filters);
        var host = $('chips');
        host.innerHTML = chips.map(function (c) {
            var title = c.title || c.text;
            return '<span class="chip" data-key="' + CC.esc(c.key) + '">'
                + '<span class="g">' + CC.esc(c.group) + '</span>'
                + '<span class="v" title="' + CC.esc(title) + '">' + CC.esc(c.text) + '</span>'
                + '<button class="x" data-key="' + CC.esc(c.key) + '" title="移除该条件" aria-label="移除">×</button>'
                + '</span>';
        }).join('');

        Array.prototype.forEach.call(host.querySelectorAll('.chip .x'), function (btn) {
            btn.addEventListener('click', function (e) {
                e.stopPropagation();
                var key = btn.getAttribute('data-key');
                var chip = chips.filter(function (c) { return c.key === key; })[0];
                if (chip) setFilters(chip.patch);
            });
        });

        if (chips.length > 1) {
            var clear = document.createElement('button');
            clear.className = 'btn sm ghost';
            clear.textContent = '清除全部';
            clear.addEventListener('click', function () {
                state.filters = CC.defaultFilters();
                applyFiltersToUrl();
                renderRangeBar();
                renderChips();
                syncFormFromState();
                flushLoad();
            });
            host.appendChild(clear);
        }
    }

    function renderFilterBadge() {
        var n = panelCount(state.filters);
        $('filterCount').hidden = n === 0;
        $('filterCount').textContent = String(n);
    }

    /* ------------------------------------------------------------------ 数据加载 */

    function setLoading(on) {
        state.loading = on;
        $('loadState').hidden = !on;
        $('refreshBtn').disabled = on;
    }

    function isAbort(err) {
        return err && (err.name === 'AbortError' || err.message === 'aborted');
    }

    function loadAll(forceFacets) {
        if (!API.hasSession()) {
            showLogin('登录已过期，请重新登录');
            return;
        }
        if (state.abort) state.abort.abort();
        state.abort = new AbortController();
        var signal = state.abort.signal;
        var seq = ++state.seq;
        state.now = new Date();

        setLoading(true);
        renderSkeleton();

        var filters = state.filters;
        var now = state.now;

        // 列表与统计并行；任何一边失败都不影响另一边已渲染的内容
        state.snippets = {};

        var listP = API.get(CC.buildListQuery(filters, now).path, {
            headers: {'Prefer': 'count=exact'}, signal: signal
        }).then(function (res) {
            if (seq !== state.seq) return;
            state.rows = res.rows;
            state.total = res.total;
            renderTable();
            renderPager();
            renderHeadStats();
            loadStackSnippets(seq, signal, CC.searchTerms(filters));
        });

        var scanP = API.scan(function (i) {
            return CC.buildScanQuery(filters, i, now);
        }, CC.SCAN_MAX_ROWS, {signal: signal}).then(function (res) {
            if (seq !== state.seq) return;
            state.scanRows = res.rows;
            state.scanTruncated = res.truncated;
            state.scanLoaded = true;
            renderHeadStats();
            renderChart();
            renderAndroidPanel();
            renderTable();
        });

        var latestP = API.get(CC.buildLatestQuery(filters, now), {signal: signal}).then(function (res) {
            if (seq !== state.seq) return;
            state.lastRow = res.rows[0] || null;
            renderHeadStats();
        });

        var allP = (state.allTotal == null || forceFacets)
            ? API.get(CC.buildTotalQuery(now).path, {headers: {'Prefer': 'count=exact'}, signal: signal})
                .then(function (res) {
                    if (seq !== state.seq) return;
                    state.allTotal = res.total;
                    renderHeadStats();
                })
            : Promise.resolve();

        //活跃设备（今日 / 近 30 天）：口径与筛选无关，只拉一次 30 天窗口的 launch 打点。
        //用独立 controller + 进行中 promise 去重：切筛选会 abort 主请求，但不该连带打断它，
        //也不该每改一个筛选条件就重发一次同样的查询。
        if (state.launches == null && !state.launchPromise) {
            if (!state.launchAbort) state.launchAbort = new AbortController();
            state.launchPromise = API.scan(function (i) {
                return CC.buildLaunchQuery(i, now);
            }, CC.SCAN_MAX_ROWS, {signal: state.launchAbort.signal}).then(function (res) {
                state.launches = res.rows;
                state.launchTruncated = res.truncated;
                renderHeadStats();
                renderAndroidPanel();
                renderDauPanel();
                renderVersionPanel();
            }).catch(function (err) {
                //失败/中止都留 null，下次 loadAll 再试；绝不能影响崩溃数据本身的显示
                if (!isAbort(err)) console.warn('活跃打点查询失败：' + (err && err.message ? err.message : err));
                //controller 可能已经 abort（退出登录）或超时：置空，下次重建，
                //否则复用已 abort 的 signal 会让后续请求立刻失败、两张卡永远是「—」
                state.launchAbort = null;
            }).then(function () {
                state.launchPromise = null;
            });
        }

        var facetKey = filters.range + '|' + filters.from + '|' + filters.to;
        var facetP = (state.facetKey !== facetKey || forceFacets)
            ? API.scan(function (i) {
                return CC.buildFacetQuery(filters, i, now);
            }, CC.FACET_MAX_ROWS, {signal: signal}).then(function (res) {
                if (seq !== state.seq) return;
                state.facetKey = facetKey;
                state.facetScanned = res.rows.length;
                state.facets = buildFacets(res.rows);
                refreshMultiOptions();
            })
            : Promise.resolve();

        Promise.all([listP, scanP, latestP, allP, facetP]).then(function () {
            if (seq !== state.seq) return;
            setLoading(false);
            renderAll();
        }).catch(function (err) {
            if (isAbort(err) || seq !== state.seq) return;
            setLoading(false);
            if (/过期|重新登录|401/.test(err.message || '')) {
                API.clearSession();
                showLogin(err.message);
                return;
            }
            // 失败时清掉上一批数据：否则列表报错、统计还显示旧数字，口径会自相矛盾
            state.rows = [];
            state.scanRows = [];
            state.total = null;
            state.lastRow = null;
            state.scanLoaded = false;
            console.error('[崩溃控制台] 查询失败：', err);
            renderHeadStats();
            renderChart();
            renderError(err.message || '查询失败');
        });
    }

    /**
     * 关键词只在堆栈里命中的行：按 id 拉一次堆栈片段，给列表补一行上下文。
     * 列表本身不取 stacktrace（单行最大 32000 字符），所以只对「当前页里没命中可见字段」
     * 的少量行发起，最多 50 条；失败也只是少一行上下文，不影响列表。
     */
    function loadStackSnippets(seq, signal, terms) {
        if (!terms.length) return;
        var missing = state.rows.filter(function (r) {
            return CC.matchedFields(r, terms).length === 0;
        }).map(function (r) { return r.id; });
        var path = CC.buildStackSnippetPath(missing);
        if (!path) return;
        API.get(path, {signal: signal}).then(function (res) {
            if (seq !== state.seq) return;
            var changed = false;
            (res.rows || []).forEach(function (r) {
                var snip = CC.snippet(r.stacktrace, terms, 48);
                if (snip) {
                    state.snippets[r.id] = snip;
                    changed = true;
                }
            });
            if (changed) renderTable();
        }).catch(function () { /* 片段失败不阻塞主列表 */ });
    }

    function snippetHtml(row, terms) {
        var snip = state.snippets[row.id];
        if (!snip) return '';
        return '<div class="snip" title="关键词命中在 Java 堆栈里">'
            + CC.highlightHtml(snip, terms) + '</div>';
    }

    function buildFacets(rows) {
        var out = emptyFacets();
        var seen = {
            versions: {}, types: {}, classes: {}, models: {}, android: {}, sdk: {}, pages: {}
        };
        rows.forEach(function (r) {
            function add(bucket, value) {
                var v = value == null ? '' : String(value);
                if (v === '') return;
                var entry = seen[bucket][v];
                if (!entry) {
                    entry = {value: v, count: 0};
                    seen[bucket][v] = entry;
                    out[bucket].push(entry);
                }
                // 计数随每行累加：下拉里显示的「该值出现次数」必须是真的
                entry.count++;
            }
            add('versions', r.app_version);
            add('types', r.crash_type || 'java');
            add('classes', r.exception_class);
            add('models', r.device_model);
            add('android', r.android_version);
            add('sdk', r.sdk_int);
            add('pages', r.page);
        });
        return out;
    }

    /** 只清分页器内容，不能删分页器本身（每页条数控件要常驻） */
    function clearPager() {
        var info = $('pagerInfo');
        var pages = $('pagerPages');
        var sel = $('pageSizeSel');
        if (info) info.textContent = '';
        if (pages) pages.innerHTML = '';
        if (sel) sel.disabled = true;
    }

    function renderError(message) {
        $('eventBody').innerHTML = '';
        $('groupBody').innerHTML = '';
        $('cardList').innerHTML = '';
        $('stateBox').innerHTML =
            '<div class="state error">'
            + '<div class="ico">' + iconAlert() + '</div>'
            + '<h3>查询失败</h3>'
            + '<p>' + CC.esc(message) + '</p>'
            + '<button class="btn" id="retryBtn">重试</button>'
            + '</div>';
        $('retryBtn').addEventListener('click', function () { flushLoad(); });
        clearPager();
    }

    function renderSkeleton() {
        if (state.rows.length) return; // 已有数据时不清屏，避免翻页闪烁
        var rows = '';
        for (var i = 0; i < 8; i++) rows += '<div class="skeleton-row"></div>';
        $('stateBox').innerHTML = rows;
        $('cardList').innerHTML = '';
        $('eventBody').innerHTML = '';
        $('groupBody').innerHTML = '';
        clearPager();
    }

    /* ------------------------------------------------------------------ 统计 */

    function renderHeadStats() {
        var f = state.filters;
        var range = CC.resolveRange(f, state.now);
        var total = state.total;
        var scan = state.scanRows;
        var truncated = state.scanTruncated;

        setText('statAll', state.allTotal == null ? '—' : num(state.allTotal));
        setText('statTotal', total == null ? '—' : num(total));

        var devices = {};
        var todayStart = CC.startOfLocalDay(state.now).getTime();
        var dayAgo = state.now.getTime() - 24 * 3600e3;
        var weekAgo = state.now.getTime() - 7 * 86400e3;
        var today = 0;
        var week = 0;
        var issues = 0;

        if (scan.length) {
            issues = CC.groupRows(scan).length;
            scan.forEach(function (r) {
                if (r.install_id) devices[r.install_id] = 1;
                var t = CC.parseDate(r.created_at);
                if (!t) return;
                if (t.getTime() >= todayStart) today++;
                if (t.getTime() >= weekAgo) week++;
            });
        }

        // scanLoaded 为真但行数为 0，说明「查询成功且确实没有数据」，应显示 0 而不是 —
        var emptyText = state.scanLoaded ? '0' : '—';
        setText('statIssues', scan.length ? approx(issues, truncated) : emptyText);
        setText('statDevices', scan.length ? approx(Object.keys(devices).length, truncated) : emptyText);
        setText('statWeek', scan.length ? approx(week, truncated) : emptyText);
        setText('statWeekSub', '近 24h ' + (scan.length ? approx(today, truncated) : emptyText));

        //活跃设备：来自 launch 打点（与崩溃表共表），与当前筛选无关，口径=本机 0 点 / 近 30 个自然日
        if (state.launches == null) {
            setText('statActiveToday', '—');
            setText('statActive30', '—');
        } else {
            var launchSum = CC.summarizeLaunches(state.launches, state.now);
            setText('statActiveToday', approx(launchSum.today, state.launchTruncated));
            setText('statActive30', approx(launchSum.month, state.launchTruncated));
        }

        var last = state.lastRow && state.lastRow.created_at;
        setText('statLast', last ? CC.fmtDateShort(last) : '—');
        setText('statLastSub', last ? CC.fmtRelative(last, state.now) : '当前筛选内没有记录');

        var rangeText = range.id === 'custom'
            ? range.label
            : (range.from ? CC.findPreset(f.range).label : '全部时间');
        $('pageSub').innerHTML = '全部 <b>' + num(state.allTotal) + '</b> 条事件 · 当前筛选 <b>'
            + num(total) + '</b> 条 · ' + CC.esc(rangeText)
            + ' · 时区 ' + CC.esc(CC.tzLabel());

        setText('navEventCount', num(total));
        setText('navGroupCount', scan.length ? approx(issues, truncated) : '—');
        $('resultCount').textContent = total == null ? '—' : '共 ' + num(total) + ' 条';

        var span = chartSpan();
        var gran = CC.pickGranularity(span.from, span.to, state.gran);
        var granLabel = gran === 'hour' ? '按小时' : (gran === 'day' ? '按天' : '按周');
        setText('chartMeta', granLabel + (truncated ? ' · 基于最近 ' + num(scan.length) + ' 条' : ''));
    }

    /* ------------------------------------------------------------------ 趋势图 */

    var VERSION_COLORS = ['#fb7299', '#6ea8fe', '#3ecf8e', '#f0b44c', '#a78bfa'];
    var OTHER_COLOR = '#5b5b68';

    function seriesFor(rows) {
        var top = CC.topVersions(rows, 4);
        return top.map(function (item, i) {
            return {
                name: item.version,
                color: item.version === '其他' ? OTHER_COLOR : VERSION_COLORS[i % VERSION_COLORS.length],
                total: item.count
            };
        });
    }

    function countForSeries(bucket, series, topNames) {
        if (series.name !== '其他') return bucket.byVersion[series.name] || 0;
        var sum = 0;
        Object.keys(bucket.byVersion).forEach(function (v) {
            if (topNames.indexOf(v) < 0) sum += bucket.byVersion[v];
        });
        return sum;
    }

    /**
     * 图表实际使用的跨度。
     * 「全部时间」没有下界，必须用扫描到的最早一条记录推跨度，
     * 否则 pickGranularity 会把 span 当成 0，误判为「按小时」，画出几百根 1px 细柱。
     */
    function chartSpan() {
        var range = CC.resolveRange(state.filters, state.now);
        var from = range.from;
        if (!from) {
            state.scanRows.forEach(function (r) {
                var t = CC.parseDate(r.created_at);
                if (t && (!from || t < from)) from = t;
            });
        }
        return {range: range, from: from, to: range.to || state.now};
    }

    function renderChart() {
        var svg = $('chartSvg');
        var span = chartSpan();
        var gran = CC.pickGranularity(span.from, span.to, state.gran);
        var trend = CC.bucketTrend(state.scanRows, span.from, span.to, gran);

        var series = seriesFor(state.scanRows);
        var topNames = series.filter(function (s) { return s.name !== '其他'; }).map(function (s) { return s.name; });
        state.chartBuckets = trend.buckets;
        state.chartSeries = series;

        renderLegend(series);

        var W = svg.clientWidth || 640;
        var H = 148;
        svg.setAttribute('viewBox', '0 0 ' + W + ' ' + H);
        svg.setAttribute('width', W);
        svg.setAttribute('height', H);

        if (!trend.buckets.length || trend.max === 0) {
            svg.innerHTML = '<text x="' + (W / 2) + '" y="' + (H / 2) + '" text-anchor="middle" class="axis-label">'
                + '当前筛选与时间范围内没有可绘制的数据</text>';
            return;
        }

        var padL = 34;
        var padR = 8;
        var padT = 10;
        var padB = 20;
        var plotW = Math.max(10, W - padL - padR);
        var plotH = Math.max(10, H - padT - padB);
        var buckets = trend.buckets;
        var step = plotW / buckets.length;
        var visible = series.filter(function (s) { return !state.hiddenVersions[s.name]; });

        var parts = [];
        // 网格与 Y 轴刻度
        [0, 0.5, 1].forEach(function (ratio) {
            var y = padT + plotH - plotH * ratio;
            parts.push('<line class="grid-line" x1="' + padL + '" y1="' + y + '" x2="' + (W - padR) + '" y2="' + y + '"></line>');
            parts.push('<text class="axis-label" x="' + (padL - 6) + '" y="' + (y + 3) + '" text-anchor="end">'
                + Math.round(trend.max * ratio) + '</text>');
        });

        var maxTotal = 0;
        buckets.forEach(function (b) {
            var sum = visible.reduce(function (acc, s) { return acc + countForSeries(b, s, topNames); }, 0);
            if (sum > maxTotal) maxTotal = sum;
        });

        // 柱子
        var barW = Math.max(1.5, step * 0.68);
        buckets.forEach(function (b, i) {
            var x = padL + i * step + (step - barW) / 2;
            var yCursor = padT + plotH;
            visible.forEach(function (s) {
                var count = countForSeries(b, s, topNames);
                if (!count) return;
                var h = maxTotal ? (count / maxTotal) * plotH : 0;
                h = Math.max(1, h);
                yCursor -= h;
                parts.push('<rect class="bar" data-i="' + i + '" x="' + x.toFixed(1) + '" y="' + yCursor.toFixed(1)
                    + '" width="' + barW.toFixed(1) + '" height="' + h.toFixed(1)
                    + '" fill="' + s.color + '" rx="1"></rect>');
            });
            parts.push('<rect class="hit" data-i="' + i + '" x="' + (padL + i * step).toFixed(1)
                + '" y="' + padT + '" width="' + step.toFixed(1) + '" height="' + plotH + '"></rect>');
        });

        // X 轴标签：最多 8 个
        var labelStep = Math.max(1, Math.ceil(buckets.length / 8));
        buckets.forEach(function (b, i) {
            if (i % labelStep !== 0 && i !== buckets.length - 1) return;
            var x = padL + i * step + step / 2;
            parts.push('<text class="axis-label" x="' + x.toFixed(1) + '" y="' + (H - 5)
                + '" text-anchor="middle">' + CC.esc(CC.bucketLabel(b.start, gran)) + '</text>');
        });

        svg.innerHTML = parts.join('');
        bindChartHover(svg, trend, series, topNames, gran);
    }

    function renderLegend(series) {
        var host = $('chartLegend');
        if (!series.length) {
            host.innerHTML = '<span style="color:var(--text-3)">没有版本数据</span>';
            return;
        }
        host.innerHTML = series.map(function (s) {
            var off = state.hiddenVersions[s.name] ? ' off' : '';
            return '<span class="lg' + off + '" data-ver="' + CC.esc(s.name) + '">'
                + '<i class="sw" style="background:' + s.color + '"></i>'
                + CC.esc(s.name === '其他' ? '其他版本' : s.name)
                + ' <b>' + num(s.total) + '</b></span>';
        }).join('');
        Array.prototype.forEach.call(host.querySelectorAll('.lg'), function (el) {
            el.addEventListener('click', function () {
                var name = el.getAttribute('data-ver');
                state.hiddenVersions[name] = !state.hiddenVersions[name];
                renderChart();
            });
        });
    }

    /* -------------------------------------------------------------- Android 版本分布 */

    /** 展示条数：再多就靠点击筛选缩减，不再加行 */
    var ANDROID_TOP_N = 8;

    /**
     * 分布行渲染（三个面板共用）。
     * o.pick    点击后要写进筛选的值（Android / 版本）；为空表示该行不可筛选
     * o.toggle  展开/收起「其他」的开关名（android / version）
     * o.dev     设备数列；版本面板没有这一列，传 null 就不渲染
     */
    function distRowHtml(o) {
        var clickable = !!(o.pick || o.toggle);
        return '<button type="button" class="dist-row' + (o.cls ? ' ' + o.cls : '') + (o.active ? ' active' : '') + '"'
            + (o.pick ? ' data-pick="' + CC.esc(o.pick) + '"' : '')
            + (o.toggle ? ' data-toggle="' + o.toggle + '" aria-expanded="' + (o.expanded ? 'true' : 'false') + '"' : '')
            + (clickable ? '' : ' disabled')
            + ' title="' + CC.esc(o.name) + '">'
            + '<span class="dist-name">'
            + (o.toggle ? '<i class="caret">' + (o.expanded ? '▾' : '▸') + '</i>' : '')
            + CC.esc(o.name) + '</span>'
            + '<span class="dist-bar"><i style="width:' + o.width + '%"></i></span>'
            + '<span class="dist-num">' + o.num + '</span>'
            + '<span class="dist-pct">' + o.pct + '</span>'
            + (o.dev == null ? '' : '<span class="dist-dev">' + o.dev + '</span>')
            + '</button>';
    }

    /** Android 行的数据模型（sub=true 表示「其他」展开后的明细行） */
    function androidRowModel(b, selected, sub) {
        var pick = (b.sdk != null && b.version) ? b.version : '';
        return {
            cls: 'sys' + (sub ? ' sub' : ''),
            name: b.sdk == null ? '未知系统' : 'Android ' + (b.version || '?') + ' · API ' + b.sdk,
            width: Math.max(2, b.ratio * 100).toFixed(1),
            num: num(b.count) + ' 台',
            pct: (Math.round(b.ratio * 1000) / 10) + '%',
            dev: null,
            pick: pick,
            active: pick && selected.length === 1 && selected[0] === pick
        };
    }

    /** 应用版本行的数据模型（ver 是 4 列布局的类名，别丢） */
    function versionRowModel(b, selected, sub) {
        var pick = (b.other || b.version === '未知版本') ? '' : b.version;
        return {
            cls: 'ver' + (sub ? ' sub' : ''),
            name: b.version,
            width: Math.max(2, b.ratio * 100).toFixed(1),
            num: num(b.count) + ' 台',
            pct: (Math.round(b.ratio * 1000) / 10) + '%',
            dev: null,
            pick: pick,
            active: pick && selected.length === 1 && selected[0] === pick
        };
    }

    /** 「其他」展开后的明细区：限高滚动，避免 20+ 个版本把面板撑成长条 */
    function subRowsHtml(others, selected, kind) {
        if (!others || !others.length) return '';
        var rows = others.map(function (b) {
            return distRowHtml(kind === 'android'
                ? androidRowModel(b, selected, true)
                : versionRowModel(b, selected, true));
        }).join('');
        return '<div class="dist-sub">' + rows + '</div>';
    }

    /**
     * 活跃设备 Android 版本分布面板：数据来自活跃打点（state.launches），与崩溃筛选无关。
     *
     * <p>口径与「活跃设备版本分布」一致：近 30 天窗口、每台设备只归它最新一条 launch 的
     * 系统版本，各版本设备数相加 = 活跃设备总数，占比之和 = 100%。样本被 3000 条上限截断时
     * meta 标注，和日活/版本面板同口径。
     */
    function renderAndroidPanel() {
        var host = $('androidDist');
        if (!host) return;

        var rows = state.launches;
        if (rows == null) {
            host.innerHTML = '<div class="dist-empty">活跃打点加载中…</div>';
            setText('androidMeta', '');
            return;
        }

        var stats = CC.androidActiveStats(rows, ANDROID_TOP_N);
        setText('androidMeta', stats.total
            ? '共 ' + num(stats.versionCount) + ' 个版本 · 活跃设备 ' + num(stats.total) + ' 台'
                + (state.launchTruncated ? ' · 样本已截断' : '')
            : '');

        if (!stats.total) {
            host.innerHTML = '<div class="dist-empty">近 30 天没有活跃打点</div>';
            return;
        }

        var selected = state.filters.androidVersions || [];
        host.innerHTML = stats.buckets.map(function (b) {
            if (b.other) {
                return distRowHtml({
                    cls: 'sys other',
                    name: '其他（' + b.other + ' 个版本）',
                    width: Math.max(2, b.ratio * 100).toFixed(1),
                    num: num(b.count) + ' 台',
                    pct: (Math.round(b.ratio * 1000) / 10) + '%',
                    dev: null,
                    toggle: 'android',
                    expanded: state.expanded.android
                }) + (state.expanded.android ? subRowsHtml(stats.others, selected, 'android') : '');
            }
            return distRowHtml(androidRowModel(b, selected, false));
        }).join('');
    }

    /** 点行 = 按该 Android 版本筛选；再点已选中的行 = 取消；「其他」行 = 展开/收起明细 */
    function onAndroidRowClick(e) {
        var row = e.target && e.target.closest ? e.target.closest('.dist-row') : null;
        if (!row) return;
        var toggle = row.getAttribute('data-toggle');
        if (toggle) {
            state.expanded[toggle] = !state.expanded[toggle];
            renderAndroidPanel();
            return;
        }
        if (row.disabled) return;
        var av = row.getAttribute('data-pick');
        if (!av) return;
        var current = state.filters.androidVersions || [];
        var next = (current.length === 1 && current[0] === av) ? [] : [av];
        setFilters({androidVersions: next});
    }

    /* ------------------------------------------------ 日活趋势 / 版本渗透率（活跃打点） */

    /**
     * 近 7 天日活跃设备。数据来自 state.launches（30 天窗口的 launch 打点），不新增请求。
     *
     * <p>口径：按本机自然日对 install_id 去重。LaunchPing 保证每设备每天最多一条，
     * 所以「一天启动多次」不会把日活撑大；用户关掉「使用统计」后不再上报，
     * 面板因此是「未关闭统计且当天启动过的设备」，不是严格的活跃用户。
     */
    function renderDauPanel() {
        var host = $('dauDist');
        if (!host) return;
        var rows = state.launches;
        if (rows == null) {
            host.innerHTML = '<div class="dist-empty">活跃打点加载中…</div>';
            setText('dauMeta', '');
            return;
        }

        var series = CC.dailyActiveSeries(rows, state.now, 7);
        setText('dauMeta', series.max
            ? '峰值 ' + num(series.max) + ' 台' + (state.launchTruncated ? ' · 样本已截断' : '')
            : '');
        if (!series.max) {
            host.innerHTML = '<div class="dist-empty">近 7 天没有活跃打点</div>';
            return;
        }

        host.innerHTML = series.buckets.map(function (b, i) {
            var isToday = i === series.buckets.length - 1;
            var width = Math.max(2, (b.count / series.max) * 100).toFixed(1);
            var delta = b.delta == null ? '—' : (b.delta > 0 ? '+' + num(b.delta) : num(b.delta));
            var cls = b.delta == null ? '' : (b.delta > 0 ? ' up' : (b.delta < 0 ? ' down' : ''));
            return '<div class="dist-row dau' + (isToday ? ' today' : '') + '">'
                + '<span class="dist-name">' + CC.esc(b.label) + (isToday ? ' <em>今天</em>' : '') + '</span>'
                + '<span class="dist-bar"><i style="width:' + width + '%"></i></span>'
                + '<span class="dist-num">' + num(b.count) + ' 台</span>'
                + '<span class="dist-delta' + cls + '">' + delta + '</span>'
                + '</div>';
        }).join('');
    }

    /**
     * 近 30 天活跃设备的版本分布（渗透率）。每台设备只归它最新一条 launch 的版本，
     * 所以各版本设备数相加 = 活跃设备总数，占比之和 = 100%。
     */
    function renderVersionPanel() {
        var host = $('versionDist');
        if (!host) return;
        var rows = state.launches;
        if (rows == null) {
            host.innerHTML = '<div class="dist-empty">活跃打点加载中…</div>';
            setText('versionMeta', '');
            return;
        }

        var stats = CC.versionActiveStats(rows, 8);
        setText('versionMeta', stats.total
            ? '共 ' + num(stats.versionCount) + ' 个版本 · 活跃设备 ' + num(stats.total) + ' 台'
                + (state.launchTruncated ? ' · 样本已截断' : '')
            : '');
        if (!stats.total) {
            host.innerHTML = '<div class="dist-empty">近 30 天没有活跃打点</div>';
            return;
        }

        var selected = state.filters.versions || [];
        host.innerHTML = stats.buckets.map(function (b) {
            if (b.other) {
                return distRowHtml({
                    cls: 'ver other',
                    name: '其他（' + b.other + ' 个版本）',
                    width: Math.max(2, b.ratio * 100).toFixed(1),
                    num: num(b.count) + ' 台',
                    pct: (Math.round(b.ratio * 1000) / 10) + '%',
                    dev: null,
                    toggle: 'version',
                    expanded: state.expanded.version
                }) + (state.expanded.version ? subRowsHtml(stats.others, selected, 'version') : '');
            }
            return distRowHtml(versionRowModel(b, selected, false));
        }).join('');
    }

    /** 点行 = 按该应用版本筛选；再点已选中的行 = 取消；「其他」行 = 展开/收起明细 */
    function onVersionRowClick(e) {
        var row = e.target && e.target.closest ? e.target.closest('.dist-row') : null;
        if (!row) return;
        var toggle = row.getAttribute('data-toggle');
        if (toggle) {
            state.expanded[toggle] = !state.expanded[toggle];
            renderVersionPanel();
            return;
        }
        if (row.disabled) return;
        var ver = row.getAttribute('data-pick');
        if (!ver) return;
        var current = state.filters.versions || [];
        var next = (current.length === 1 && current[0] === ver) ? [] : [ver];
        setFilters({versions: next});
    }

    function bindChartHover(svg, trend, series, topNames, gran) {
        var tip = $('chartTip');
        var area = $('chartArea');

        function show(index, evt) {
            var b = trend.buckets[index];
            if (!b) return;
            var rows = series.filter(function (s) { return !state.hiddenVersions[s.name]; })
                .map(function (s) {
                    return {name: s.name, color: s.color, count: countForSeries(b, s, topNames)};
                }).filter(function (r) { return r.count > 0; });
            var total = rows.reduce(function (acc, r) { return acc + r.count; }, 0);
            var label = gran === 'hour'
                ? CC.fmtDateTime(b.start.toISOString())
                : CC.bucketLabel(b.start, gran) + (gran === 'week' ? ' 起这一周' : '');
            tip.innerHTML = '<div class="t">' + CC.esc(label) + '</div>'
                + '<div class="n">' + num(total) + ' 条</div>'
                + rows.map(function (r) {
                    return '<div class="row"><i class="sw" style="background:' + r.color + '"></i>'
                        + CC.esc(r.name) + '<b>' + num(r.count) + '</b></div>';
                }).join('');
            tip.classList.add('show');
            var rect = area.getBoundingClientRect();
            var x = evt.clientX - rect.left + 12;
            var y = evt.clientY - rect.top - 10;
            var tipW = tip.offsetWidth;
            if (x + tipW > rect.width - 6) x = x - tipW - 24;
            if (y < 0) y = 4;
            tip.style.left = Math.max(4, x) + 'px';
            tip.style.top = y + 'px';
        }

        Array.prototype.forEach.call(svg.querySelectorAll('.hit'), function (el) {
            el.addEventListener('mousemove', function (evt) {
                show(parseInt(el.getAttribute('data-i'), 10), evt);
            });
            el.addEventListener('mouseleave', function () {
                tip.classList.remove('show');
            });
        });
        // 用赋值而不是 addEventListener：图表每次重绘都会走到这里，
        // 累积监听器虽然不会报错，但会越积越多
        svg.onmouseleave = function () { tip.classList.remove('show'); };
    }

    /* ------------------------------------------------------------------ 表格 */

    var EVENT_COLS = [
        {key: 'created_at', label: '时间', sortable: true, cls: 'mono'},
        {key: 'exception_class', label: '异常', sortable: true},
        {key: 'message', label: '消息', sortable: false},
        {key: 'app_version', label: '版本', sortable: false, cls: 'mono'},
        {key: 'device_model', label: '机型', sortable: true},
        {key: 'sdk_int', label: 'Android / API', sortable: true},
        {key: 'page', label: '页面', sortable: false}
    ];

    var GROUP_COLS = [
        {key: 'exception_class', label: '异常类', sortable: true},
        {key: 'message', label: '消息摘要', sortable: false},
        {key: 'count', label: '次数', sortable: true, num: true},
        {key: 'devices', label: '设备', sortable: true, num: true},
        {key: 'first', label: '首次', sortable: true, cls: 'mono'},
        {key: 'last', label: '最近', sortable: true, cls: 'mono'}
    ];

    function sortIndicator(key) {
        if (state.filters.sort !== key) return '';
        return '<span class="ind">' + (state.filters.dir === 'asc' ? '▲' : '▼') + '</span>';
    }

    function renderEventHead() {
        $('eventHead').innerHTML = EVENT_COLS.map(function (col) {
            var cls = (col.sortable ? 'sortable ' : '') + (col.cls || '');
            return '<th class="' + cls + '" data-key="' + col.key + '">' + CC.esc(col.label)
                + sortIndicator(col.key) + '</th>';
        }).join('');
        Array.prototype.forEach.call($('eventHead').querySelectorAll('th.sortable'), function (th) {
            th.addEventListener('click', function () {
                var key = th.getAttribute('data-key');
                var dir = state.filters.sort === key && state.filters.dir === 'desc' ? 'asc' : 'desc';
                setFilters({sort: key, dir: dir}, {debounce: 0});
            });
        });
    }

    function renderGroupHead() {
        $('groupHead').innerHTML = GROUP_COLS.map(function (col) {
            var active = state.groupSort === col.key;
            var ind = active ? '<span class="ind">' + (state.groupDir === 'asc' ? '▲' : '▼') + '</span>' : '';
            return '<th class="' + (col.sortable ? 'sortable ' : '') + (col.cls || '') + (col.num ? ' num' : '')
                + '" data-key="' + col.key + '">' + CC.esc(col.label) + ind + '</th>';
        }).join('');
        Array.prototype.forEach.call($('groupHead').querySelectorAll('th.sortable'), function (th) {
            th.addEventListener('click', function () {
                var key = th.getAttribute('data-key');
                state.groupDir = state.groupSort === key && state.groupDir === 'desc' ? 'asc' : 'desc';
                state.groupSort = key;
                renderTable();
                renderCards();
            });
        });
    }

    function hitTags(row, terms) {
        if (!terms.length) return '';
        var hits = CC.matchedFields(row, terms);
        if (!hits.length) return '<span class="hit-tag">堆栈命中</span>';
        var labels = {exception_class: '异常类', message: '消息', page: '页面', thread_name: '线程'};
        return hits.slice(0, 2).map(function (h) {
            return '<span class="hit-tag">' + labels[h] + '命中</span>';
        }).join('');
    }

    function eventRowHtml(r, index, terms) {
        var tone = CC.crashTypeTone(r.crash_type);
        var cls = CC.shortClass(r.exception_class);
        var pkg = CC.packageOf(r.exception_class);
        return '<tr data-i="' + index + '" tabindex="0">'
            + '<td class="mono"><span class="cell-dim">' + CC.esc(CC.fmtDateTime(r.created_at)) + '</span></td>'
            + '<td><div class="exc"><span class="pill ' + tone + '"><i class="dot"></i>'
            + CC.esc(CC.crashTypeShort(r.crash_type)) + '</span>'
            + '<span class="name" title="' + CC.esc(r.exception_class || '') + '">'
            + CC.highlightHtml(cls || '（无异常类）', terms) + '</span></div>'
            + (pkg ? '<div class="pkg" style="margin-top:2px;padding-left:2px">' + CC.esc(pkg) + '</div>' : '')
            + '</td>'
            + '<td><span class="ellipsis" title="' + CC.esc(r.message || '') + '">'
            + CC.highlightHtml(r.message || '（无消息）', terms) + '</span>'
            + (terms.length ? '<div class="hit-tags">' + hitTags(r, terms) + '</div>' : '')
            + snippetHtml(r, terms)
            + '</td>'
            + '<td class="mono">' + CC.esc(r.app_version || '—') + '</td>'
            + '<td><span class="ellipsis" title="' + CC.esc(r.device_model || '') + '">'
            + CC.esc(r.device_model || '—') + '</span></td>'
            + '<td class="mono"><span class="cell-dim">' + CC.esc(r.android_version || '?')
            + ' / ' + CC.esc(r.sdk_int == null ? '?' : r.sdk_int) + '</span></td>'
            + '<td><span class="ellipsis mono" title="' + CC.esc(r.page || '') + '">'
            + CC.esc(r.page || '—') + '</span></td>'
            + '</tr>';
    }

    function eventCardHtml(r, index, terms) {
        var tone = CC.crashTypeTone(r.crash_type);
        return '<div class="mcard" data-i="' + index + '" tabindex="0">'
            + '<div class="top">'
            + '<span class="pill ' + tone + '"><i class="dot"></i>' + CC.esc(CC.crashTypeShort(r.crash_type)) + '</span>'
            + '<span class="time">' + CC.esc(CC.fmtDateShort(r.created_at)) + '</span>'
            + '</div>'
            + '<div class="title">' + CC.esc(CC.shortClass(r.exception_class) || '（无异常类）') + '</div>'
            + '<div class="msg">' + CC.highlightHtml(r.message || '（无消息）', terms) + '</div>'
            + snippetHtml(r, terms)
            + '<div class="meta">'
            + '<span class="mono">v' + CC.esc(r.app_version || '?') + '</span>'
            + '<span>' + CC.esc(r.device_model || '—') + '</span>'
            + '<span class="mono">Android ' + CC.esc(r.android_version || '?')
            + ' (' + CC.esc(r.sdk_int == null ? '?' : r.sdk_int) + ')</span>'
            + (r.page ? '<span class="mono">' + CC.esc(r.page) + '</span>' : '')
            + (terms.length ? '<span>' + hitTags(r, terms) + '</span>' : '')
            + '</div>'
            + '</div>';
    }

    function renderTable() {
        var terms = CC.searchTerms(state.filters);
        if (state.filters.tab === 'events') {
            $('groupTable').hidden = true;
            $('eventTable').hidden = false;
            $('eventBody').innerHTML = state.rows.map(function (r, i) {
                return eventRowHtml(r, i, terms);
            }).join('');
            Array.prototype.forEach.call($('eventBody').querySelectorAll('tr'), function (tr) {
                tr.addEventListener('click', function () { openDetailByIndex(parseInt(tr.getAttribute('data-i'), 10)); });
                tr.addEventListener('keydown', function (e) {
                    if (e.key === 'Enter') openDetailByIndex(parseInt(tr.getAttribute('data-i'), 10));
                });
            });
            renderCards();
            renderEmptyState();
        } else {
            $('eventTable').hidden = true;
            $('groupTable').hidden = false;
            renderGroupTable();
            $('cardList').innerHTML = '';
        }
        renderPager();
    }

    function visibleGroups() {
        var groups = CC.groupRows(state.scanRows);
        var min = state.filters.minCount || 0;
        if (min > 0) groups = groups.filter(function (g) { return g.count >= min; });
        return CC.sortGroups(groups, state.groupSort, state.groupDir);
    }

    function renderGroupTable() {
        var groups = visibleGroups();
        $('groupBody').innerHTML = groups.map(function (g, i) {
            var tone = CC.crashTypeTone(g.crash_type);
            return '<tr data-g="' + i + '" tabindex="0">'
                + '<td><div class="exc"><span class="name" title="' + CC.esc(g.exception_class) + '">'
                + CC.esc(CC.shortClass(g.exception_class) || '（无异常类）') + '</span>'
                + '<span class="pill ' + tone + '"><i class="dot"></i>' + CC.esc(CC.crashTypeShort(g.crash_type)) + '</span>'
                + '</div><div class="pkg" style="margin-top:2px">' + CC.esc(CC.packageOf(g.exception_class)) + '</div></td>'
                + '<td><span class="ellipsis" title="' + CC.esc(g.message) + '">'
                + CC.highlightHtml(g.message || '（无消息）', CC.searchTerms(state.filters)) + '</span></td>'
                + '<td class="mono num">' + num(g.count) + '</td>'
                + '<td class="mono num">' + num(g.deviceCount) + '</td>'
                + '<td class="mono"><span class="cell-dim">' + CC.esc(CC.fmtDateShort(g.first)) + '</span></td>'
                + '<td class="mono">' + CC.esc(CC.fmtDateShort(g.last)) + '</td>'
                + '</tr>';
        }).join('');
        Array.prototype.forEach.call($('groupBody').querySelectorAll('tr'), function (tr) {
            tr.addEventListener('click', function () {
                openGroup(groups[parseInt(tr.getAttribute('data-g'), 10)]);
            });
            tr.addEventListener('keydown', function (e) {
                if (e.key === 'Enter') openGroup(groups[parseInt(tr.getAttribute('data-g'), 10)]);
            });
        });
        renderEmptyState(groups.length);
    }

    function renderCards() {
        var terms = CC.searchTerms(state.filters);
        var host = $('cardList');
        if (state.filters.tab !== 'events') {
            host.innerHTML = '';
            return;
        }
        host.innerHTML = state.rows.map(function (r, i) {
            return eventCardHtml(r, i, terms);
        }).join('');
        Array.prototype.forEach.call(host.querySelectorAll('.mcard'), function (el) {
            el.addEventListener('click', function () { openDetailByIndex(parseInt(el.getAttribute('data-i'), 10)); });
        });
    }

    function renderEmptyState(groupCount) {
        var box = $('stateBox');
        var isGroups = state.filters.tab === 'groups';
        var count = isGroups ? (groupCount == null ? visibleGroups().length : groupCount) : state.rows.length;
        if (count > 0 || state.loading) {
            box.innerHTML = '';
            return;
        }
        var advanced = CC.advancedCount(state.filters);
        var message = advanced
            ? '当前时间范围内没有满足这些条件的崩溃。条件越多命中越少，可以先去掉部分条件。'
            : '这个时间范围内没有崩溃记录。';
        box.innerHTML = '<div class="state">'
            + '<div class="ico">' + iconEmpty() + '</div>'
            + '<h3>没有匹配的记录</h3>'
            + '<p>' + CC.esc(message) + '</p>'
            + '<div style="display:flex;gap:8px;justify-content:center;flex-wrap:wrap">'
            + (state.filters.range !== 'all'
                ? '<button class="btn" id="emptyAllBtn">扩大到全部时间</button>' : '')
            + (advanced ? '<button class="btn" id="emptyClearBtn">清除全部筛选</button>' : '')
            + '</div></div>';
        var allBtn = $('emptyAllBtn');
        if (allBtn) allBtn.addEventListener('click', function () { setFilters({range: 'all', from: '', to: ''}); });
        var clearBtn = $('emptyClearBtn');
        if (clearBtn) clearBtn.addEventListener('click', resetFilters);
    }

    /* ------------------------------------------------------------------ 分页 */

    /**
     * 分页器只更新文本与页码，不重建 <select>。
     * 之前每渲染一次就 innerHTML 重建整块，用户在加载中改「每页条数」会落在已被替换的
     * select 上，选择被静默丢弃（实测可复现）。控件常驻 + 事件委托可以彻底避免。
     */
    function renderPager() {
        var info = $('pagerInfo');
        var pagesHost = $('pagerPages');
        var sizeSel = $('pageSizeSel');

        if (state.filters.tab === 'groups') {
            var groups = visibleGroups();
            info.textContent = '共 ' + num(groups.length) + ' 个问题'
                + (state.scanTruncated ? '（基于最近 ' + num(state.scanRows.length) + ' 条事件）' : '');
            pagesHost.innerHTML = '';
            sizeSel.hidden = true;
            return;
        }

        sizeSel.hidden = false;
        var total = state.total;
        if (total == null) {
            info.textContent = '';
            pagesHost.innerHTML = '';
            sizeSel.disabled = true;
            return;
        }
        sizeSel.disabled = false;

        var size = state.filters.size;
        var pages = Math.max(1, Math.ceil(total / size));
        var page = Math.min(state.filters.page, pages);
        var start = total === 0 ? 0 : (page - 1) * size + 1;
        var end = Math.min(page * size, total);

        info.textContent = '第 ' + num(start) + '–' + num(end) + ' 条 / 共 ' + num(total) + ' 条';
        sizeSel.value = String(size);

        var numbers = [];
        for (var p = 1; p <= pages; p++) {
            if (p === 1 || p === pages || Math.abs(p - page) <= 1) numbers.push(p);
            else if (numbers[numbers.length - 1] !== '…') numbers.push('…');
        }

        pagesHost.innerHTML = '<button class="pg" data-p="' + (page - 1) + '"'
            + (page <= 1 ? ' disabled' : '') + '>‹</button>'
            + numbers.map(function (n) {
                if (n === '…') return '<span class="ellipsis">…</span>';
                return '<button class="pg' + (n === page ? ' active' : '') + '" data-p="' + n + '">' + n + '</button>';
            }).join('')
            + '<button class="pg" data-p="' + (page + 1) + '"'
            + (page >= pages ? ' disabled' : '') + '>›</button>';
        pagesHost.dataset.page = String(page);
        pagesHost.dataset.pages = String(pages);
    }

    /* ------------------------------------------------------------------ 详情 */

    function openDetailByIndex(index) {
        var row = state.rows[index];
        if (!row) return;
        openDrawer(row);
    }

    function openDrawer(stub) {
        state.drawerRow = stub;
        state.drawerTrigger = document.activeElement;
        $('drawerTitle').textContent = CC.shortClass(stub.exception_class) || '崩溃详情';
        $('drawerSub').textContent = CC.fmtDateTime(stub.created_at);
        $('drawerBody').innerHTML = '<div class="skeleton-row"></div><div class="skeleton-row"></div><div class="skeleton-row"></div>';
        $('overlay').classList.add('show');
        $('drawer').classList.add('show');

        var path = CC.buildDetailPath(stub.id);
        if (!path) {
            renderDetail(stub);
            return;
        }
        API.get(path).then(function (res) {
            var full = res.rows[0] || stub;
            if (state.drawerRow !== stub) return;
            state.drawerRow = full;
            renderDetail(full);
        }).catch(function (err) {
            if (state.drawerRow !== stub) return;
            renderDetail(stub, err.message);
        });
    }

    function closeDrawer() {
        $('overlay').classList.remove('show');
        $('drawer').classList.remove('show');
        state.drawerRow = null;
        state.drawerTrigger = null;
    }

    function kvItem(k, v, mono) {
        return '<div class="item"><div class="k">' + CC.esc(k) + '</div>'
            + '<div class="v' + (mono ? ' mono' : '') + '">' + CC.esc(v == null || v === '' ? '—' : v) + '</div></div>';
    }

    function renderDetail(row, error) {
        $('drawerTitle').textContent = CC.shortClass(row.exception_class) || '崩溃详情';
        $('drawerSub').textContent = CC.fmtDateTime(row.created_at);
        $('copyBtn').disabled = !row.stacktrace;

        var terms = CC.searchTerms(state.filters);
        var html = '';

        if (error) {
            html += '<div class="state error" style="padding:10px 0 16px"><p>'
                + CC.esc(error) + '（已显示列表中已有的字段，堆栈可能不完整）</p></div>';
        }

        html += '<div class="dsec"><h3>概要<span class="line"></span></h3><div class="kv">'
            + kvItem('发生时间', CC.fmtDateTime(row.created_at))
            + kvItem('事件类型', CC.crashTypeLabel(row.crash_type))
            + kvItem('应用版本', row.app_version)
            + kvItem('Android / API', (row.android_version || '?') + ' / ' + (row.sdk_int == null ? '?' : row.sdk_int))
            + kvItem('设备型号', row.device_model)
            + kvItem('崩溃页面', row.page)
            + kvItem('线程', row.thread_name, true)
            + kvItem('安装标识', row.install_id, true)
            + kvItem('异常类', row.exception_class, true)
            + kvItem('事件 ID', row.id, true)
            + '</div></div>';

        html += '<div class="dsec"><h3>异常消息<span class="line"></span></h3>'
            + '<div class="msg-box">' + CC.highlightHtml(row.message || '（无消息）', terms) + '</div></div>';

        html += '<div class="dsec"><h3>Java 堆栈<span class="line"></span></h3>'
            + '<div class="stack-toolbar">'
            + '<input class="input" id="stackSearch" type="search" placeholder="在堆栈内搜索…" value="">'
            + '<span class="found" id="stackFound"></span>'
            + '<div class="spacer"></div>'
            + '<button class="btn sm" id="stackWrapBtn">关闭换行</button>'
            + '</div>'
            + '<div class="stack" id="stackBox"></div></div>';

        html += '<div class="dsec"><h3>原始数据<span class="line"></span></h3>'
            + '<details><summary style="font-size:12px;color:var(--text-2);cursor:pointer">查看原始 JSON</summary>'
            + '<pre class="raw-json" style="margin-top:8px">' + CC.esc(JSON.stringify(row, null, 2)) + '</pre>'
            + '</details></div>';

        $('drawerBody').innerHTML = html;
        renderStack(row.stacktrace, '');
        bindStackTools(row);
    }

    var STACK_PREVIEW = 120;

    /** 单行堆栈：去掉行首制表符（浏览器里 1 个 tab 会占 8 字符宽，长帧直接换行变形） */
    function stackLineHtml(line, index, query, hit) {
        var cls = 'stack-line' + (line.ours ? ' ours' : '') + (line.frame ? ' frame' : '')
            + (hit ? ' hit' : '');
        var raw = String(line.text == null ? '' : line.text).replace(/^\t+/, '');
        var text = query ? CC.highlightHtml(raw, [query]) : CC.esc(raw);
        return '<div class="' + cls + '"><span class="ln">' + (index + 1) + '</span>'
            + '<span class="tx">' + text + '</span></div>';
    }

    function renderStack(stack, query) {
        var box = $('stackBox');
        if (!box) return;
        var lines = CC.splitStack(stack);
        if (!lines.length) {
            box.innerHTML = '<div class="stack-line"><span class="ln">1</span><span class="tx">（无堆栈）</span></div>';
            setText('stackFound', '');
            return;
        }
        var q = String(query || '').toLowerCase();
        var matched = [];
        lines.forEach(function (l, i) {
            if (q && l.text.toLowerCase().indexOf(q) >= 0) matched.push(i);
        });
        var limit = (q || lines.length <= 400) ? lines.length : STACK_PREVIEW;
        var html = lines.slice(0, limit).map(function (l, i) {
            return stackLineHtml(l, i, q ? query : '', q && matched.indexOf(i) >= 0);
        }).join('');
        if (limit < lines.length) {
            html += '<div class="stack-line more" id="stackMore">还有 ' + (lines.length - limit) + ' 行，点击展开（或在上方搜索定位）</div>';
        }
        box.innerHTML = html;
        setText('stackFound', q ? (matched.length ? matched.length + ' 行命中' : '没有命中') : '');

        var more = $('stackMore');
        if (more) {
            more.addEventListener('click', function () {
                box.innerHTML = lines.map(function (l, i) {
                    return stackLineHtml(l, i, '', false);
                }).join('');
            });
        }
    }

    function bindStackTools(row) {
        var input = $('stackSearch');
        var wrapBtn = $('stackWrapBtn');
        if (input) {
            var onSearch = debounce(function () {
                renderStack(row.stacktrace, input.value.trim());
            }, 160);
            input.addEventListener('input', onSearch);
        }
        if (wrapBtn) {
            var nowrap = false;
            wrapBtn.addEventListener('click', function () {
                var box = $('stackBox');
                nowrap = !nowrap;
                // 默认换行（长行不横向滚动）；关闭换行后按原样单行展示，方便对齐列
                Array.prototype.forEach.call(box.querySelectorAll('.tx'), function (tx) {
                    tx.style.whiteSpace = nowrap ? 'pre' : 'pre-wrap';
                });
                wrapBtn.textContent = nowrap ? '开启换行' : '关闭换行';
            });
        }
    }

    /* ------------------------------------------------------------------ 聚合抽屉 */

    function openGroup(group) {
        if (!group) return;
        state.drawerRow = group;
        state.drawerTrigger = document.activeElement;
        $('drawerTitle').textContent = CC.shortClass(group.exception_class) || '问题详情';
        $('drawerSub').textContent = '共 ' + num(group.count) + ' 次 · ' + num(group.deviceCount) + ' 台设备';
        $('copyBtn').disabled = true;
        $('drawerBody').innerHTML = '<div class="skeleton-row"></div><div class="skeleton-row"></div>';
        $('overlay').classList.add('show');
        $('drawer').classList.add('show');

        var versions = Object.keys(group.versions).map(function (v) {
            return v + ' × ' + group.versions[v];
        }).join('、');

        var html = '<div class="dsec"><h3>问题概要<span class="line"></span></h3><div class="kv">'
            + kvItem('异常类', group.exception_class, true)
            + kvItem('事件类型', CC.crashTypeLabel(group.crash_type))
            + kvItem('发生次数', num(group.count))
            + kvItem('受影响设备', num(group.deviceCount))
            + kvItem('首次出现', CC.fmtDateTime(group.first))
            + kvItem('最近出现', CC.fmtDateTime(group.last))
            + '</div>'
            + (versions ? '<div class="msg-box" style="margin-top:8px;max-height:none">版本分布：'
                + CC.esc(versions) + '</div>' : '')
            + '</div>'
            + '<div class="dsec"><h3>异常消息<span class="line"></span></h3>'
            + '<div class="msg-box">' + CC.esc(group.message || '（无消息）') + '</div></div>'
            + '<div class="dsec"><h3>该问题的最近事件<span class="line"></span></h3>'
            + '<div class="group-events" id="groupEvents"><div class="skeleton-row"></div></div></div>';

        $('drawerBody').innerHTML = html;

        API.get(CC.buildGroupEventsPath(state.filters, group, 50, state.now)).then(function (res) {
            var host = $('groupEvents');
            if (!host) return;
            if (!res.rows.length) {
                host.innerHTML = '<div class="group-event" style="cursor:default">没有可展示的事件</div>';
                return;
            }
            host.innerHTML = res.rows.map(function (r, i) {
                return '<div class="group-event" data-i="' + i + '">'
                    + '<span class="time">' + CC.esc(CC.fmtDateShort(r.created_at)) + '</span>'
                    + '<span class="ver">v' + CC.esc(r.app_version || '?') + '</span>'
                    + '<span class="dev">' + CC.esc(r.device_model || '—')
                    + ' · Android ' + CC.esc(r.android_version || '?') + '</span>'
                    + '<span style="margin-left:auto;color:var(--text-3);font-size:11px">详情 ›</span>'
                    + '</div>';
            }).join('');
            Array.prototype.forEach.call(host.querySelectorAll('.group-event[data-i]'), function (el) {
                el.addEventListener('click', function () {
                    var row = res.rows[parseInt(el.getAttribute('data-i'), 10)];
                    // 不能把 state.rows 换成这一组事件：主列表的数据源是列表接口的结果
                    if (row) openDrawer(row);
                });
            });
        }).catch(function (err) {
            var host = $('groupEvents');
            if (host) host.innerHTML = '<div class="group-event" style="cursor:default">加载失败：' + CC.esc(err.message) + '</div>';
        });
    }

    /* ------------------------------------------------------------------ 导出 */

    function download(name, text, mime) {
        var blob = new Blob([text], {type: mime});
        var a = document.createElement('a');
        a.href = URL.createObjectURL(blob);
        a.download = name;
        document.body.appendChild(a);
        a.click();
        setTimeout(function () {
            URL.revokeObjectURL(a.href);
            document.body.removeChild(a);
        }, 0);
    }

    function exportRows(withStack, ext, mime) {
        if (state.exportAbort) state.exportAbort.abort();
        state.exportAbort = new AbortController();
        var signal = state.exportAbort.signal;
        var now = new Date();
        var max = 5000;
        toast('正在拉取数据（最多 ' + max + ' 条）…');

        API.fetchAll(function (i) {
            return CC.buildExportQuery(state.filters, i, now, withStack);
        }, max, {
            signal: signal,
            onProgress: function (n) { toast('正在拉取数据… 已取 ' + n + ' 条'); }
        }).then(function (res) {
            if (!res.rows.length) {
                toast('当前筛选没有可导出的数据', true);
                return;
            }
            var text = ext === 'csv' ? CC.toCsv(res.rows) : CC.toJson(res.rows);
            download(CC.exportName(ext, now), text, mime);
            toast('已导出 ' + num(res.rows.length) + ' 条'
                + (res.truncated ? '（已达 ' + max + ' 条上限，更早的数据未导出）' : ''));
        }).catch(function (err) {
            if (isAbort(err)) return;
            toast('导出失败：' + err.message, true);
        });
    }

    /* ------------------------------------------------------------------ 保存的视图 */

    function readViews() {
        try {
            var raw = localStorage.getItem(VIEWS_KEY);
            var list = raw ? JSON.parse(raw) : [];
            return Array.isArray(list) ? list : [];
        } catch (e) {
            return [];
        }
    }

    function writeViews(list) {
        try { localStorage.setItem(VIEWS_KEY, JSON.stringify(list.slice(0, 20))); } catch (e) { /* ignore */ }
    }

    function renderSavedViews() {
        var views = readViews();
        var host = $('savedViews');
        $('savedEmpty').hidden = views.length > 0;
        host.innerHTML = views.map(function (v, i) {
            return '<div class="saved-view" data-i="' + i + '" title="' + CC.esc(v.qs || '默认筛选') + '">'
                + '<span class="name">' + CC.esc(v.name) + '</span>'
                + '<button class="del" data-del="' + i + '" title="删除">×</button>'
                + '</div>';
        }).join('');
        Array.prototype.forEach.call(host.querySelectorAll('.saved-view'), function (el) {
            el.addEventListener('click', function (e) {
                if (e.target.classList.contains('del')) return;
                var v = views[parseInt(el.getAttribute('data-i'), 10)];
                if (!v) return;
                state.filters = CC.parseFilters(v.qs || '');
                applyFiltersToUrl();
                renderRangeBar();
                renderChips();
                syncFormFromState();
                renderFilterBadge();
                flushLoad();
                toast('已应用视图：' + v.name);
            });
        });
        Array.prototype.forEach.call(host.querySelectorAll('.del'), function (btn) {
            btn.addEventListener('click', function (e) {
                e.stopPropagation();
                var idx = parseInt(btn.getAttribute('data-del'), 10);
                var list = readViews();
                list.splice(idx, 1);
                writeViews(list);
                renderSavedViews();
            });
        });
    }

    function saveCurrentView() {
        var defaultName = '视图 ' + (readViews().length + 1);
        askName('保存当前筛选', '把当前时间范围与全部筛选条件存成一个视图。', defaultName, function (name) {
            var views = readViews();
            views.unshift({
                name: name,
                qs: CC.serializeFilters(state.filters),
                ts: Date.now()
            });
            writeViews(views);
            renderSavedViews();
            toast('已保存视图：' + name);
        });
    }

    /* ------------------------------------------------------------------ 小弹窗 */

    function askName(title, desc, defaultValue, onOk) {
        var modal = document.createElement('div');
        modal.className = 'modal show';
        modal.innerHTML = '<div class="modal-card">'
            + '<h3>' + CC.esc(title) + '</h3>'
            + '<p>' + CC.esc(desc) + '</p>'
            + '<input class="input wide" id="modalInput" type="text" maxlength="40">'
            + '<div class="modal-foot">'
            + '<button class="btn" id="modalCancel">取消</button>'
            + '<button class="btn primary" id="modalOk">保存</button>'
            + '</div></div>';
        document.body.appendChild(modal);
        var input = modal.querySelector('#modalInput');
        input.value = defaultValue || '';
        setTimeout(function () { input.focus(); input.select(); }, 30);

        function close() {
            modal.classList.remove('show');
            setTimeout(function () { modal.remove(); }, 180);
        }
        function ok() {
            var value = input.value.trim();
            if (!value) { input.focus(); return; }
            close();
            onOk(value);
        }
        modal.querySelector('#modalCancel').addEventListener('click', close);
        modal.querySelector('#modalOk').addEventListener('click', ok);
        input.addEventListener('keydown', function (e) {
            if (e.key === 'Enter') ok();
        });
        modal.addEventListener('click', function (e) {
            if (e.target === modal) close();
        });
        document.addEventListener('keydown', function escHandler(e) {
            if (e.key === 'Escape') {
                close();
                document.removeEventListener('keydown', escHandler);
            }
        });
    }

    /* ------------------------------------------------------------------ 图标 */

    function iconEmpty() {
        return '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.5" width="34" height="34">'
            + '<path d="M4 13h3.5l1.5 2.5h6L16.5 13H20"/>'
            + '<path d="M6.2 5h11.6l2.2 8v4a2 2 0 01-2 2H6a2 2 0 01-2-2v-4z"/></svg>';
    }

    function iconAlert() {
        return '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" width="34" height="34">'
            + '<path d="M12 8v5M12 17h.01"/><circle cx="12" cy="12" r="9"/></svg>';
    }

    /* ------------------------------------------------------------------ 面板 */

    function openFilters(open) {
        var panel = $('filters');
        var body = $('filtersBody');
        var head = $('filtersHead');
        var next = open == null ? body.hidden : open;
        body.hidden = !next;
        panel.classList.toggle('open', next);
        head.setAttribute('aria-expanded', next ? 'true' : 'false');
        if (next) {
            $('qInput').focus();
            panel.scrollIntoView({block: 'nearest', behavior: 'smooth'});
        }
    }

    function resetFilters() {
        state.filters = CC.defaultFilters();
        applyFiltersToUrl();
        renderRangeBar();
        renderChips();
        syncFormFromState();
        renderFilterBadge();
        flushLoad();
    }

    /* ------------------------------------------------------------------ 渲染总入口 */

    function renderAll() {
        renderChips();
        renderFilterBadge();
        renderHeadStats();
        renderChart();
        renderEventHead();
        renderGroupHead();
        renderTable();
        renderPager();
    }

    function setView(tab) {
        state.filters = CC.normalizeFilters(Object.assign({}, state.filters, {tab: tab, page: 1}));
        applyFiltersToUrl();
        $('pageTitle').textContent = tab === 'groups' ? '问题聚合' : '事件列表';
        $('crumbView').textContent = tab === 'groups' ? '问题聚合' : '事件列表';
        Array.prototype.forEach.call(document.querySelectorAll('.tab'), function (el) {
            el.classList.toggle('active', el.getAttribute('data-tab') === tab);
        });
        Array.prototype.forEach.call(document.querySelectorAll('.nav-item[data-nav]'), function (el) {
            el.classList.toggle('active', el.getAttribute('data-nav') === tab);
        });
        renderTable();
        renderPager();
        renderChips();
    }

    /* ------------------------------------------------------------------ 事件绑定 */

    function bindEvents() {
        $('loginBtn').addEventListener('click', doLogin);
        $('password').addEventListener('keydown', function (e) {
            if (e.key === 'Enter') doLogin();
        });
        $('email').addEventListener('keydown', function (e) {
            if (e.key === 'Enter') $('password').focus();
        });

        $('refreshBtn').addEventListener('click', function () {
            state.allTotal = null;
            state.launches = null;   //活跃打点跟着刷新，否则「今日活跃」会一直停在首次加载的值
            loadAll(true);
        });

        $('logoutBtn').addEventListener('click', function () {
            API.clearSession();
            state.rows = [];
            state.scanRows = [];
            //活跃打点连同它的独立 controller 一起清掉，换账号后不能沿用上一个人的数据
            if (state.launchAbort) state.launchAbort.abort();
            state.launchAbort = null;
            state.launchPromise = null;
            state.launches = null;
            state.launchTruncated = false;
            showLogin('已退出登录');
        });

        $('filtersBtn').addEventListener('click', function () { openFilters(); });
        $('filtersHead').addEventListener('click', function () { openFilters(); });
        $('filtersHead').addEventListener('keydown', function (e) {
            if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); openFilters(); }
        });

        $('applyFilters').addEventListener('click', function () {
            flushLoad();
            openFilters(false);
        });

        $('resetFilters').addEventListener('click', resetFilters);
        $('saveFilterBtn2').addEventListener('click', saveCurrentView);
        $('saveViewBtn').addEventListener('click', saveCurrentView);

        var onKeyword = debounce(function () {
            setFilters({q: $('qInput').value}, {debounce: 0, reload: false});
            loadAll(false);
        }, 420);
        $('qInput').addEventListener('input', onKeyword);
        $('qInput').addEventListener('keydown', function (e) {
            if (e.key === 'Enter') { onKeyword(); }
        });

        var onSearch = debounce(function () {
            var value = $('searchInput').value;
            setFilters({q: value}, {debounce: 0, reload: false});
            $('clearSearch').hidden = !value;
            loadAll(false);
        }, 420);
        $('searchInput').addEventListener('input', onSearch);
        $('searchInput').addEventListener('keydown', function (e) {
            if (e.key === 'Enter') onSearch();
        });
        $('clearSearch').addEventListener('click', function () {
            $('searchInput').value = '';
            $('clearSearch').hidden = true;
            setFilters({q: ''});
        });

        $('minCountInput').addEventListener('input', debounce(function () {
            setFilters({minCount: parseInt($('minCountInput').value, 10) || 0}, {debounce: 0, reload: false});
        }, 350));

        $('sortSel').addEventListener('change', function () {
            setFilters({sort: $('sortSel').value}, {debounce: 0});
        });

        //Android 版本分布：点一行筛选该版本（再点一次取消）
        $('androidDist').addEventListener('click', onAndroidRowClick);
        //活跃设备版本分布：点一行筛选该应用版本（再点一次取消）
        $('versionDist').addEventListener('click', onVersionRowClick);
        $('dirSel').addEventListener('change', function () {
            setFilters({dir: $('dirSel').value}, {debounce: 0});
        });

        $('applyCustomRange').addEventListener('click', function () {
            var from = $('fromInput').value;
            var to = $('toInput').value;
            if (!from && !to) {
                toast('请至少填写开始或结束时间', true);
                return;
            }
            setFilters({range: 'custom', from: from, to: to});
        });

        Array.prototype.forEach.call(document.querySelectorAll('.tab'), function (el) {
            el.addEventListener('click', function () { setView(el.getAttribute('data-tab')); });
        });
        Array.prototype.forEach.call(document.querySelectorAll('.nav-item[data-nav]'), function (el) {
            el.addEventListener('click', function () {
                setView(el.getAttribute('data-nav'));
                $('sidebar').classList.remove('show');
            });
        });

        Array.prototype.forEach.call(document.querySelectorAll('#granSeg .seg-item'), function (el) {
            el.addEventListener('click', function () {
                state.gran = el.getAttribute('data-gran');
                Array.prototype.forEach.call(document.querySelectorAll('#granSeg .seg-item'), function (b) {
                    b.classList.toggle('active', b === el);
                });
                renderChart();
            });
        });

        $('exportCsvBtn').addEventListener('click', function () { exportRows(false, 'csv', 'text/csv;charset=utf-8'); });
        $('exportJsonBtn').addEventListener('click', function () { exportRows(true, 'json', 'application/json'); });

        // 分页控件常驻，事件只绑一次（不随渲染重建）
        $('pagerPages').addEventListener('click', function (e) {
            var btn = e.target.closest ? e.target.closest('.pg[data-p]') : null;
            if (!btn || btn.disabled) return;
            var pages = parseInt($('pagerPages').dataset.pages || '1', 10);
            var current = parseInt($('pagerPages').dataset.page || '1', 10);
            var target = parseInt(btn.getAttribute('data-p'), 10);
            if (isNaN(target) || target < 1 || target > pages || target === current) return;
            setFilters({page: target}, {keepPage: true, debounce: 0});
            window.scrollTo({top: 0, behavior: 'smooth'});
        });
        $('pageSizeSel').addEventListener('change', function () {
            setFilters({size: parseInt($('pageSizeSel').value, 10)}, {debounce: 0});
        });

        $('closeDrawer').addEventListener('click', closeDrawer);
        $('overlay').addEventListener('click', closeDrawer);
        $('copyBtn').addEventListener('click', function () {
            var row = state.drawerRow;
            if (!row || !row.stacktrace) return;
            var text = row.stacktrace;
            if (navigator.clipboard && navigator.clipboard.writeText) {
                navigator.clipboard.writeText(text).then(function () { toast('已复制堆栈'); },
                    function () { toast('复制失败，请手动选择', true); });
            } else {
                var ta = document.createElement('textarea');
                ta.value = text;
                document.body.appendChild(ta);
                ta.select();
                try { document.execCommand('copy'); toast('已复制堆栈'); } catch (e) { toast('复制失败', true); }
                document.body.removeChild(ta);
            }
        });

        $('menuBtn').addEventListener('click', function () {
            $('sidebar').classList.toggle('show');
        });

        document.addEventListener('keydown', function (e) {
            if (e.key === 'Escape') {
                closeDrawer();
                $('sidebar').classList.remove('show');
            }
            if (e.key === '/' && !/^(INPUT|TEXTAREA|SELECT)$/.test(document.activeElement.tagName)) {
                e.preventDefault();
                $('searchInput').focus();
            }
        });

        var resize = debounce(function () { renderChart(); }, 160);
        window.addEventListener('resize', resize);

        // 点侧边栏以外区域收起移动端导航
        document.addEventListener('click', function (e) {
            var sidebar = $('sidebar');
            if (!sidebar.classList.contains('show')) return;
            if (sidebar.contains(e.target) || e.target.closest('#menuBtn')) return;
            sidebar.classList.remove('show');
        });
    }

    /* ------------------------------------------------------------------ 启动 */

    function init() {
        state.filters = CC.parseFilters(location.search);
        bindEvents();

        buildMulti('types', 'typeMs', '全部类型', state.filters.types, function (values) {
            setFilters({types: values}, {debounce: 200});
        });
        buildMulti('classes', 'classMs', '全部异常类', state.filters.classes, function (values) {
            setFilters({classes: values}, {debounce: 200});
        });
        buildMulti('versions', 'versionMs', '全部版本', state.filters.versions, function (values) {
            setFilters({versions: values}, {debounce: 200});
        });
        buildMulti('quickVersions', 'quickVersionMs', '全部版本', state.filters.versions, function (values) {
            setFilters({versions: values}, {debounce: 200});
        });
        buildMulti('excludeVersions', 'excludeVersionMs', '不排除', state.filters.excludeVersions, function (values) {
            setFilters({excludeVersions: values}, {debounce: 200});
        });
        buildMulti('models', 'modelMs', '全部机型', state.filters.models, function (values) {
            setFilters({models: values}, {debounce: 200});
        });
        buildMulti('android', 'androidMs', '全部 Android 版本', state.filters.androidVersions, function (values) {
            setFilters({androidVersions: values}, {debounce: 200});
        });
        buildMulti('sdk', 'sdkMs', '全部 API Level', state.filters.sdk, function (values) {
            setFilters({sdk: values}, {debounce: 200});
        });
        buildMulti('pages', 'pageMs', '全部页面', state.filters.pages, function (values) {
            setFilters({pages: values}, {debounce: 200});
        });

        $('pageSizeSel').innerHTML = CC.PAGE_SIZES.map(function (n) {
            return '<option value="' + n + '">' + n + ' 条/页</option>';
        }).join('');
        $('pageSizeSel').value = String(state.filters.size);

        setText('tzLabel', CC.tzLabel());
        renderRangeBar();
        renderSavedViews();
        renderEventHead();
        renderGroupHead();
        $('searchInput').value = state.filters.q;
        $('clearSearch').hidden = !state.filters.q;
        syncFormFromState();
        renderChips();
        renderFilterBadge();

        if (state.filters.tab === 'groups') {
            $('pageTitle').textContent = '问题聚合';
            $('crumbView').textContent = '问题聚合';
            Array.prototype.forEach.call(document.querySelectorAll('.tab'), function (el) {
                el.classList.toggle('active', el.getAttribute('data-tab') === 'groups');
            });
            Array.prototype.forEach.call(document.querySelectorAll('.nav-item[data-nav]'), function (el) {
                el.classList.toggle('active', el.getAttribute('data-nav') === 'groups');
            });
        }

        if (API.loadSession()) {
            showApp();
            loadAll(true);
        } else {
            showLogin('');
        }
    }

    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', init);
    } else {
        init();
    }
})();
