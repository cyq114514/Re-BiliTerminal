/*!
 * 崩溃控制台 · 数据访问层
 *
 * 只做三件事：Supabase 登录态维护、PostgREST 请求、分页扫描。
 * 安全边界：前端只持有 publishable key（可公开，读权限由 RLS + 登录态控制），
 * 绝不引入 service_role key；token 只存在浏览器 localStorage，不写进 URL。
 */
(function (root) {
    'use strict';

    var BASE = 'https://yiplvonquoxpfrcayozg.supabase.co';
    var KEY = 'sb_publishable_c4ZISmj36Nn0stegNoAszA_SlWp-3Xr';

    /** 与旧控制台保持同名，升级后已登录的维护者不需要重新登录 */
    var STORE = {
        token: 'rc_token',
        refresh: 'rc_refresh',
        exp: 'rc_exp'
    };

    var REQUEST_TIMEOUT = 20000;

    var session = {token: null, refresh: null, exp: 0};

    function safeGet(key) {
        try { return localStorage.getItem(key); } catch (e) { return null; }
    }

    function safeSet(key, value) {
        try { localStorage.setItem(key, value); } catch (e) { /* 隐私模式忽略 */ }
    }

    function safeRemove(key) {
        try { localStorage.removeItem(key); } catch (e) { /* ignore */ }
    }

    function saveSession(data) {
        session.token = data.access_token;
        session.refresh = data.refresh_token || session.refresh;
        session.exp = Date.now() + ((data.expires_in || 3600) * 1000);
        safeSet(STORE.token, session.token);
        safeSet(STORE.refresh, session.refresh || '');
        safeSet(STORE.exp, String(session.exp));
    }

    function loadSession() {
        session.token = safeGet(STORE.token);
        session.refresh = safeGet(STORE.refresh);
        session.exp = Number(safeGet(STORE.exp) || 0);
        return !!session.token && session.exp > Date.now() + 30000;
    }

    function clearSession() {
        session = {token: null, refresh: null, exp: 0};
        safeRemove(STORE.token);
        safeRemove(STORE.refresh);
        safeRemove(STORE.exp);
    }

    function hasSession() {
        return !!session.token && session.exp > Date.now() + 5000;
    }

    function authHeaders() {
        return {
            'apikey': KEY,
            'Authorization': 'Bearer ' + (session.token || KEY),
            'Content-Type': 'application/json'
        };
    }

    function errorMessage(payload, status) {
        if (!payload) return 'HTTP ' + status;
        if (typeof payload === 'string') return payload.slice(0, 200);
        return payload.error_description || payload.msg || payload.error || payload.message
            || ('HTTP ' + status);
    }

    function authRequest(grant, body) {
        return fetch(BASE + '/auth/v1/token?grant_type=' + grant, {
            method: 'POST',
            headers: authHeaders(),
            body: JSON.stringify(body)
        }).then(function (res) {
            return res.json().catch(function () { return null; }).then(function (data) {
                if (!res.ok) throw new Error(errorMessage(data, res.status));
                saveSession(data);
                return data;
            });
        });
    }

    function login(email, password) {
        return authRequest('password', {email: email, password: password});
    }

    /** 刷新 token：并发调用共用同一个 Promise，避免多次刷新互相作废 */
    var refreshing = null;
    function refreshToken() {
        if (!session.refresh) return Promise.reject(new Error('登录已过期，请重新登录'));
        if (refreshing) return refreshing;
        refreshing = authRequest('refresh_token', {refresh_token: session.refresh})
            .catch(function (err) {
                clearSession();
                throw new Error(err && err.message ? err.message : '登录已过期，请重新登录');
            })
            .then(function (data) {
                refreshing = null;
                return data;
            }, function (err) {
                refreshing = null;
                throw err;
            });
        return refreshing;
    }

    /** 带超时的 fetch：Supabase 偶发长时间无响应，控制台不能无限转圈 */
    function timedFetch(url, options, signal) {
        var controller = new AbortController();
        var timer = setTimeout(function () { controller.abort(); }, REQUEST_TIMEOUT);
        var onAbort = function () { controller.abort(); };
        if (signal) {
            if (signal.aborted) controller.abort();
            else signal.addEventListener('abort', onAbort);
        }
        return fetch(url, Object.assign({}, options, {signal: controller.signal}))
            .finally(function () {
                clearTimeout(timer);
                if (signal) signal.removeEventListener('abort', onAbort);
            });
    }

    function parseTotal(res) {
        var range = res.headers.get('content-range') || '';
        var slash = range.lastIndexOf('/');
        if (slash < 0) return null;
        var total = range.slice(slash + 1).trim();
        if (!total || total === '*') return null;
        var n = parseInt(total, 10);
        return isNaN(n) ? null : n;
    }

    /**
     * GET 一条 PostgREST 路径。
     * @param {string} path 形如 crash_reports?select=...&limit=...
     * @param {{headers?:Object, signal?:AbortSignal, retried?:boolean}} options
     * @returns {Promise<{rows:Array, total:number|null}>}
     */
    function get(path, options) {
        var opts = options || {};
        var headers = Object.assign({}, authHeaders(), opts.headers || {});
        return timedFetch(BASE + '/rest/v1/' + path, {method: 'GET', headers: headers}, opts.signal)
            .then(function (res) {
                if (res.status === 401 && !opts.retried) {
                    return refreshToken().then(function () {
                        return get(path, Object.assign({}, opts, {retried: true}));
                    });
                }
                if (!res.ok) {
                    return res.text().then(function (text) {
                        var payload = text;
                        try { payload = JSON.parse(text); } catch (e) { /* 保留原文 */ }
                        var msg = errorMessage(payload, res.status);
                        if (res.status === 401 || res.status === 403) {
                            throw new Error('没有读取权限（HTTP ' + res.status + '）：请确认当前账号在 Supabase 侧有 crash_reports 的读权限');
                        }
                        throw new Error('查询失败 HTTP ' + res.status + '：' + msg);
                    });
                }
                return res.json().then(function (rows) {
                    return {rows: Array.isArray(rows) ? rows : [], total: parseTotal(res)};
                });
            });
    }

    /**
     * 分页扫描：按 1000 行一页取，直到取满上限或没有更多。
     * 用来算「独立问题数 / 设备数 / 趋势」——PostgREST 聚合被禁用（PGRST123），只能这样取。
     *
     * @param {(pageIndex:number)=>string} buildPath 生成第 N 页路径
     * @param {number} maxRows 上限
     * @param {{signal?:AbortSignal, onProgress?:Function}} options
     * @returns {Promise<{rows:Array, truncated:boolean, scanned:number}>}
     */
    function scan(buildPath, maxRows, options) {
        var opts = options || {};
        var rows = [];
        var pageIndex = 0;
        var limit = maxRows || 3000;

        function step() {
            if (opts.signal && opts.signal.aborted) {
                var abortErr = new Error('aborted');
                abortErr.name = 'AbortError';
                return Promise.reject(abortErr);
            }
            return get(buildPath(pageIndex), {signal: opts.signal}).then(function (res) {
                var batch = res.rows || [];
                rows = rows.concat(batch);
                if (opts.onProgress) opts.onProgress(rows.length);
                var done = batch.length < 1000 || rows.length >= limit;
                if (!done) {
                    pageIndex++;
                    return step();
                }
                var truncated = batch.length === 1000 && rows.length >= limit;
                return {rows: rows.slice(0, limit), truncated: truncated, scanned: rows.length};
            });
        }
        return step();
    }

    /**
     * 导出用全量拉取：与列表同一套筛选，最多 EXPORT_MAX 行。
     * 只取必要列 + stacktrace（JSON 导出需要），避免不知不觉拉几十 MB。
     */
    function fetchAll(buildPath, maxRows, options) {
        return scan(buildPath, maxRows, options);
    }

    root.CCApi = {
        KEY: KEY,
        BASE: BASE,
        login: login,
        loadSession: loadSession,
        clearSession: clearSession,
        hasSession: hasSession,
        get: get,
        scan: scan,
        fetchAll: fetchAll
    };
})(typeof window !== 'undefined' ? window : globalThis);
