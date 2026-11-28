// 服务端代理 GitHub Release 的 update.json。
//
// 为什么存在：此前 _redirects 直接 302 到 release-assets.githubusercontent.com，
// 最终响应没有 CORS 头，浏览器 fetch() 必然失败，页面只能走内置快照
// （快照的文件名/SHA 滞后时下载链接全部 404）。
// 改为函数在服务端取回后以同源身份返回，页面拿到的就是普通 JSON，无跨域问题。
//
// 缓存：早期是 `no-store`，每次页面/客户端请求都要在本函数里回源一次 GitHub，
// 首字节实测 0.7~1.3s（含函数冷启动）。2026-11-28 起改为 CDN 边缘缓存 5 分钟：
// update.json 每次发版才会变，5 分钟延迟可接受；命中缓存后不再回源，也不再消耗函数调用。
// 只缓存 200——502 是上游不可达，缓存它等于把一次故障钉住 5 分钟。
const UPSTREAM =
  'https://github.com/cyq114514/Re-BiliTerminal/releases/latest/download/update.json';

// 边缘缓存时长（秒）。发版后最多这么久官网/App 才看到新版本，故不宜过长。
const EDGE_CACHE_SECONDS = 300;

export default async () => {
  try {
    const r = await fetch(UPSTREAM, { redirect: 'follow' });
    if (!r.ok) {
      return new Response(JSON.stringify({ error: 'upstream ' + r.status }), {
        status: 502,
        headers: {
          'content-type': 'application/json; charset=utf-8',
          'cache-control': 'no-store',
        },
      });
    }
    return new Response(await r.text(), {
      status: 200,
      headers: {
        'content-type': 'application/json; charset=utf-8',
        // 浏览器侧不缓存（保证切页/刷新拿到最新），由 CDN 边缘承担缓存。
        'cache-control': 'public, max-age=0, must-revalidate',
        'netlify-cdn-cache-control':
          'public, s-maxage=' + EDGE_CACHE_SECONDS + ', stale-while-revalidate=86400',
      },
    });
  } catch {
    return new Response(JSON.stringify({ error: 'upstream unreachable' }), {
      status: 502,
      headers: {
        'content-type': 'application/json; charset=utf-8',
        'cache-control': 'no-store',
      },
    });
  }
};
