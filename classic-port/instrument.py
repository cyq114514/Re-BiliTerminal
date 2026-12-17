"""Line-anchored observations on the immutable upstream source, not new playback decisions."""
def instrument(name, text):
    def change(before, after, count=None):
        nonlocal text
        if before not in text or (count is not None and text.count(before) != count):
            raise RuntimeError(f"hook drift {name}: {before[:100]}")
        text = text.replace(before, after)

    def after(before, extra, count=None):
        change(before, before + "\n        " + extra, count)

    if name.endswith("/IjkMediaPlayer.java"):
        after("private native void  _setPropertyLong(int property, long value);", """
    // Existing JNI property ABI. The unmodified BiliClassic binary has no magic
    // property and is never asked for private counters.
    public boolean classicTrace(boolean enabled) {
        if (_getPropertyLong(83100, 0) != 0x42434331L) return false;
        _setPropertyLong(83100, enabled ? 1L : 0L);
        return true;
    }
    public long classicMetric(int key) {
        return key >= 83101 && key <= 83111 ? _getPropertyLong(key, Long.MIN_VALUE) : Long.MIN_VALUE;
    }""", 1)
    if name == "player/BiliPlayerActivity":
        after("private IMediaPlayer mediaPlayer;", "private final tv.biliclassic.PlaybackTrace observer = new tv.biliclassic.PlaybackTrace();", 1)
        after("super.onCreate(savedInstanceState);", "observer.bind(getIntent());", 1)
        change("ijkPlayer.setOption(", "observer.option(ijkPlayer, ")
        after("mediaPlayer = ijkPlayer;", 'observer.route(localProxy != null ? "local_proxy" : "direct", audioUrl != null && audioUrl.length() > 0, decoderType);', 1)
        after("mediaPlayer = androidPlayer;", 'observer.route(mDashTsProxy != null ? "dash_ts" : (localProxy != null ? "local_proxy" : "direct"), audioUrl != null && audioUrl.length() > 0, decoderType);', 1)
        change("mediaPlayer.prepareAsync();", "observer.opening(mediaPlayer);\n            mediaPlayer.prepareAsync();", 2)
        after("public boolean onInfo(IMediaPlayer mp, int what, int extra) {\n        if (mp != mediaPlayer || isFinishing()) return false;", "observer.info(mp, what, extra, mCurrentQn);", 1)
        after("public boolean onError(IMediaPlayer mp, int what, int extra) {\n        if (mp != mediaPlayer || mExitCleanupDone || isFinishing()) return true;", 'observer.event("error", "phase", "native", "what", what, "extra", extra);', 1)
        after("if (mp != mediaPlayer) return;\n        isPrepared = true;", "observer.ready(mp);", 1)
        after("public void onBufferingUpdate(IMediaPlayer mp, int percent) {", 'if (mp == mediaPlayer) observer.event("sample", "phase", "progress", "buffer_percent", percent);', 1)
        after("public void onSeekComplete(IMediaPlayer mp) {\n        if (mp != mediaPlayer || isFinishing()) return;", "observer.seekComplete();", 1)
        change("mediaPlayer.seekTo(position);", "observer.seek(position);\n            mediaPlayer.seekTo(position);", 1)
        change("mediaPlayer.seekTo(0);", "observer.seek(0);\n                    mediaPlayer.seekTo(0);", 1)
        after("public void onSurfaceTextureAvailable(Object st, int width, int height) {", 'observer.event("surface", "state", "created", "mode", "texture", "width", width, "height", height);', 1)
        after("public void onSurfaceTextureSizeChanged(Object st, int width, int height) {", 'observer.event("surface", "state", "changed", "mode", "texture", "width", width, "height", height);', 1)
        after("public boolean onSurfaceTextureDestroyed(Object st) {", 'observer.event("surface", "state", "destroyed", "mode", "texture");', 1)
        after("public void onSurfaceTextureUpdated(Object st, int width, int height) {", "observer.texture();", 1)
        after("public void surfaceCreated(SurfaceHolder holder) {", 'observer.event("surface", "state", "created", "mode", "surfaceview");', 1)
        after("public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {", 'observer.event("surface", "state", "changed", "mode", "surfaceview", "width", width, "height", height);', 1)
        after("public void surfaceDestroyed(SurfaceHolder holder) {", 'observer.event("surface", "state", "destroyed", "mode", "surfaceview");', 1)
        after("super.onWindowFocusChanged(hasFocus);", 'observer.event("focus", "state", hasFocus ? "visible" : "hidden");', 1)
        after("super.onResume();", 'observer.event("resume", "state", "foreground");', 1)
        after("super.onPause();", 'observer.event("pause", "state", "background");', 1)
        after("private void releasePlayer(boolean clearState) {", "observer.release();", 1)
        change("        releasePlayer();\n    }\n\n    private Map<String, String> getProxyHeaders()", "        releasePlayer();\n        observer.finish();\n    }\n\n    private Map<String, String> getProxyHeaders()", 1)
    if name == "player/IjkLegacyLoader":
        text = text.split("public class IjkLegacyLoader {")[0] + """
public final class IjkLegacyLoader {
    private IjkLegacyLoader() {}
    // The laboratory only supports packaged ARMv7, ARM64 and x86. Never load
    // an external app or a pre-Cupcake non-VFP module across an app boundary.
    public static boolean loadCupcakeLibraries(Context context) { return false; }
    public static boolean isPackInstalled(Context context) { return false; }
    public static boolean loadIjkFfmpegLegacy(Context context) { return false; }
    public static boolean loadAppLib(Context context, String lib) { return false; }
}
"""
    if name == "util/ImageLoader":
        change('HttpURLConnection conn = (HttpURLConnection) url.openConnection();',
               'HttpURLConnection conn = tv.biliclassic.ClassicSession.api(url.toString());', 1)
    if name == "api/ConfInfoApi":
        after("JSONObject getJson = new JSONObject(response);", "tv.biliclassic.ClassicNetworkTrace.nav(getJson);", 1)
    if name == "api/PlayerApi":
        change("playerData.videoUrl = cached.videoUrl;", """tv.biliclassic.ClassicSession.note("selection", "phase", "cache",
                        "selected_qn", cached.actualQn, "requested_qn", playerData.qn);
                playerData.videoUrl = cached.videoUrl;""", 1)
        change("JSONObject body = NetWorkUtil.getJson(url, NetWorkUtil.webHeaders);", """tv.biliclassic.ClassicNetworkTrace.playurl(playerData.qn, fnval, false, !html5);
        JSONObject body = NetWorkUtil.getJson(url, NetWorkUtil.webHeaders);""", 1)
        change("JSONObject body = NetWorkUtil.getJson(url);", """tv.biliclassic.ClassicNetworkTrace.playurl(playerData.qn, 4048, true, true);
        JSONObject body = NetWorkUtil.getJson(url);""", 1)
        after('int code = body.optInt("code", -1);', 'tv.biliclassic.ClassicSession.note("api_response", "phase", "playurl", "api_code", code);')
        for root in ("data", "result"):
            after('JSONObject data = body.getJSONObject("' + root + '");',
                  'tv.biliclassic.ClassicNetworkTrace.project(data, playerData.qn);', 1)
        after('videoEntry = selectDashVideoEntry(video, playerData.qn);',
              'tv.biliclassic.ClassicNetworkTrace.selected(video, videoEntry, playerData.qn);', 2)
        after('audioUrl = dashAudioUrl(audio.getJSONObject(0));',
              'tv.biliclassic.ClassicNetworkTrace.track(audio.getJSONObject(0), "audio", true);', 2)
        after('playerData.audioUrl = audioUrl;', """tv.biliclassic.ClassicNetworkTrace.candidate(videoUrl, "video");
        tv.biliclassic.ClassicNetworkTrace.candidate(audioUrl, "audio");
        tv.biliclassic.ClassicSession.note("selection", "format", audioUrl.length() == 0 ? "durl" : "dash",
                "phase", "selected", "selected_qn", playerData.qn, "has_audio", audioUrl.length() > 0);""", 2)
    if name == "util/NetWorkUtil":
        change("conn.connect();\n\n            int responseCode = conn.getResponseCode();",
               "int responseCode = tv.biliclassic.ClassicNetworkTrace.headers(conn);", 1)
        change("conn.connect();\n            int responseCode = conn.getResponseCode();",
               "int responseCode = tv.biliclassic.ClassicNetworkTrace.headers(conn);", 1)
        change("conn.connect();\n            int code = conn.getResponseCode();",
               "int code = tv.biliclassic.ClassicNetworkTrace.headers(conn);", 1)
        change('if (attempt < MAX_RETRY_COUNT && isRetryable(e)) {',
               'if (attempt < MAX_RETRY_COUNT && isRetryable(e)) { tv.biliclassic.ClassicSession.note("retry", "phase", "api", "attempt", attempt + 1);')
        change("        return conn;\n    }\n\n    /**\n     * 组装本次请求", """        tv.biliclassic.ClassicNetworkTrace.request(conn, method);
        return conn;
    }

    /**
     * 组装本次请求""", 1)
    if name == "util/LocalStreamProxy":
        change("HttpRemoteConn(HttpURLConnection conn) {", """private final tv.biliclassic.ClassicNetworkTrace.Transfer transfer;
        HttpRemoteConn(HttpURLConnection conn, tv.biliclassic.ClassicNetworkTrace.Transfer transfer) {
            this.transfer = transfer;""", 1)
        change("return conn.getInputStream();", "return transfer.watch(conn.getInputStream());", 1)
        change("return new HttpRemoteConn(tv.biliclassic.ClassicSession.connectMedia(conn, rangeHeader));",
               """tv.biliclassic.ClassicNetworkTrace.Transfer transfer = new tv.biliclassic.ClassicNetworkTrace.Transfer(
                targetUrl.equals(audioUrl) ? "audio" : "video", rangeHeader);
        return new HttpRemoteConn(tv.biliclassic.ClassicSession.connectMedia(conn, rangeHeader, transfer), transfer);""", 1)
    if name == "util/DashTsProxy":
        change("conn = tv.biliclassic.ClassicSession.connectMedia(conn, rangeHeader);",
               """final tv.biliclassic.ClassicNetworkTrace.Transfer transfer = new tv.biliclassic.ClassicNetworkTrace.Transfer(
                targetUrl.equals(mAudio.url) ? "audio" : "video", rangeHeader);
        conn = tv.biliclassic.ClassicSession.connectMedia(conn, rangeHeader, transfer);""", 1)
        change("return c.getInputStream();", "return transfer.watch(c.getInputStream());", 1)
    return text
