#!/usr/bin/env python3
"""Import the reviewed BiliClassic code, not its build scripts or signing setup.

Only BiliClassic's pinned Git objects are trusted. The source checkout is a
cache; verify it every time and copy just the player dependency closure. No
request or account data is needed, and builds never require a GitHub token.
"""
import argparse
import hashlib
import os
import re
import shutil
import subprocess
import xml.etree.ElementTree as ET
from pathlib import Path
import sys
sys.dont_write_bytecode = True

PIN = "d91aa33dd921f7f58dc981187d9e1ba8097443d3"
REMOTE = "https://github.com/AktuelleKamera/BiliClassic.git"
HERE = Path(__file__).resolve().parent
RE = HERE.parent
OUT = RE / ".gradle/classic-player"
APP = Path("app/src/main/java/tv/biliclassic")
ROOT = OUT / "java/tv/biliclassic"


def git(folder, *args):
    return subprocess.check_output(["git", "-C", str(folder), *args], text=True).strip()


def pinned(folder):
    if not folder.exists():
        folder.mkdir(parents=True)
        git(folder, "init", "--quiet")
    if not (folder / "app/src/main").is_dir():
        git(folder, "-c", "credential.helper=", "fetch", "--depth=1", "--quiet", REMOTE, PIN)
        git(folder, "checkout", "--detach", "--quiet", "FETCH_HEAD")
    if git(folder, "rev-parse", "HEAD") != PIN or git(folder, "status", "--porcelain", "--untracked-files=all"):
        raise RuntimeError("Classic port requires a clean checkout at " + PIN)
    if (folder / "LICENSE").read_bytes() != (HERE / "COPYING").read_bytes():
        raise RuntimeError("unexpected Classic license")
    return folder


def emit(path, data):
    if isinstance(data, str):
        data = data.encode()
    if path.is_file() and path.read_bytes() == data:
        return
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(data)


def cut(s, begin, end, replacement=""):
    start = s.index(begin)
    return s[:start] + replacement + s[s.index(end, start + len(begin)):]


def body(s, name):
    # Static method indentation follows the pinned Java sources.
    return re.search(r"^    (?:public|private|protected) static [^\n]+ " + name +
                     r"\([^\n]*\)\s*(?:throws [^{]+)?\{.*?^    }", s, re.M | re.S)[0]


def replace(s, before, after):
    if before not in s:
        raise ValueError("reviewed source changed: " + before[:90])
    return s.replace(before, after)


def adapt(path, s):
    """Adapters only: retain code and exact branch order on the active paths."""
    if path == "VideoDetailFragment":
        detail = s[s.index("    private int computeResumeMs"):s.index("    /** UI 线程安全执行", s.index("    private int computeResumeMs"))]
        return s.split("package tv.biliclassic;")[0] + """package tv.biliclassic;

import android.content.Context;
import android.content.Intent;
import tv.biliclassic.api.PlayerApi;
import tv.biliclassic.model.PlayerData;
import tv.biliclassic.model.VideoInfo;
import tv.biliclassic.player.PlayerIntentFactory;

final class ClassicDetail {
    private final Context context;
    private final VideoInfo videoInfo;
    private final boolean mBenchmarkPreroll = false;
    ClassicDetail(Context context, VideoInfo info) { this.context = context; this.videoInfo = info; }
    private Context getActivity() { return context; }
""" + detail.replace("    private ", "    ") + "}\n"
    if path == "SettingsActivity":
        constants = "\n".join(line for line in s.splitlines() if re.search(
            r"final (int|String) (KEY_VIDEO_QUALITY(_DASH)?|KEY_DASH_CODEC|KEY_DECODER_TYPE|"
            r"DECODER_SYSTEM|DECODER_IJK_HARD|DECODER_IJK_SOFT|MIN_SDK_FOR_IJK_HARDWARE|PLAYER_BUILTIN) =", line))
        return s.split("package tv.biliclassic;")[0] + """package tv.biliclassic;

import tv.biliclassic.util.*;

public final class SettingsActivity {
""" + constants + """
    public static boolean isConvertPlayEnabled() { return false; }
    public static int getPlayerPreference() { return PLAYER_BUILTIN; }
    public static int getPlayStreamFormat() { return ClassicSession.dash() ? 16 : 1; }
""" + "\n".join(body(s, x) for x in ("getDecoderType", "isIjkHardwareSupported",
                                      "getVideoQuality", "getRendererType", "getDashCodec")) + "\n}\n"
    if path == "subsettings/DecoderSettingsActivity":
        return s.split("package tv.biliclassic.subsettings;")[0] + """package tv.biliclassic.subsettings;

import tv.biliclassic.util.*;
import tv.biliclassic.SettingsActivity;
import android.os.Build;

public final class DecoderSettingsActivity {
""" + s[s.index("    private static final String KEY_PICTQ_SIZE"):s.index("    // ---- UI ----")] + \
            s[s.index("    private static String defaultAudioTrackBuffer()"):]
    if path == "CommentFragment":
        return "package tv.biliclassic;\nimport java.util.List;\npublic final class CommentFragment {\n" + \
            s[s.index("    public static class ReplyItem"):s.index("    /** UI 线程安全执行")] + "}\n"
    if path == "util/UiSkin":
        return """package tv.biliclassic.util;

import android.graphics.drawable.*;
import android.graphics.*;
import android.os.Build;
import android.content.Context;
import android.content.res.Configuration;

public final class UiSkin {
    private static Bitmap sSample;
    private static Canvas sSampleCanvas;

""" + body(s, "isNight") + "\n" + body(s, "isSystemNight") + "\n" + body(s, "drawableColor") + "\n}\n"
    if path == "util/SharedPreferencesUtil":
        s = cut(s, "    public static void init(", "    public static SharedPreferences getSharedPreferences()", """    public static void init(Context context) {
        sAppContext = context.getApplicationContext();
        sharedPreferences = sAppContext.getSharedPreferences("classic-lab", Context.MODE_PRIVATE);
    }

""")
        s = s[:s.index("    private static class SdSharedPreferences")].rstrip() + "\n}\n"
        s = replace(s, "String getString(String key, String def) {", """String getString(String key, String def) {
        if (cookies.equals(key)) return tv.biliclassic.ClassicSession.cookie();
        if (csrf.equals(key)) return NetWorkUtil.getInfoFromCookie("bili_jct", tv.biliclassic.ClassicSession.cookie());""")
        s = replace(s, "void putString(String key, String value) {", """void putString(String key, String value) {
        if (cookies.equals(key) || csrf.equals(key) || access_key.equals(key) || refresh_token.equals(key)) return;""")
        s = replace(s, "long getLong(String key, long def) {", """long getLong(String key, long def) {
        if (mid.equals(key)) return tv.biliclassic.ClassicSession.mid();""")
    if path == "util/NetWorkUtil":
        s = cut(s, "    private static final X509TrustManager TRUST_ALL_CERTS", "    // JSON 请求", """    public static SSLSocketFactory platformTls() {
        return tv.biliclassic.ClassicSession.tls();
    }

    public static void applySSLCompat(HttpURLConnection conn, String url) {
        if (conn instanceof HttpsURLConnection) {
            ((HttpsURLConnection)conn).setSSLSocketFactory(platformTls());
        }
    }

""")
        s = cut(s, "    public static synchronized String getCookieString()", "    public static synchronized void ensureBrowserCookies()", """    public static String getCookieString() { return tv.biliclassic.ClassicSession.cookie(); }
    private static void setCookieString(String ignored) { /* Re owns authentication */ }

""")
        s = cut(s, "    private static synchronized void saveCookieFromHeader(", "    private static String extractCookiePairs(", """    private static void saveCookieFromHeader(String ignored) { /* Re owns refresh */ }

""")
        s = re.sub(r"^    private static String sCookieString.*$|^        sCookieString = .*$", "", s, flags=re.M)
        s = cut(s, "        URL requestUrl = new URL(url);", "        conn.setRequestMethod(method);", """        HttpURLConnection conn = tv.biliclassic.ClassicSession.api(url);
        boolean sendCredentials = tv.biliclassic.ClassicSession.trusted(conn.getURL());
        if (!sendCredentials && !"GET".equals(method) && !"HEAD".equals(method)) {
            conn.disconnect();
            throw new IOException("Writing across origins is not supported");
        }

""")
        s = replace(s, 'boolean skipCookie = false;', 'boolean skipCookie = !sendCredentials;')
        s = replace(s, "                    conn.setRequestProperty(key, value);", """                    if (!sendCredentials && ("Cookie".equalsIgnoreCase(key)
                            || "Authorization".equalsIgnoreCase(key))) continue;
                    conn.setRequestProperty(key, value);""")
        s = replace(s, "if (!hasCookieInHeaders && !skipCookie)", "if (sendCredentials && !hasCookieInHeaders && !skipCookie)")
        s = cut(s, "    public static synchronized String fetchBuvid3()", "    private static void closeQuietly", "")
    if path in ("util/LocalStreamProxy", "util/DashTsProxy", "util/LiveTsProxy"):
        declaration = "public class " + path.split("/")[-1] + " {"
        s = replace(s, declaration, declaration + """
    private final tv.biliclassic.ClassicLocalPath labPath = new tv.biliclassic.ClassicLocalPath();""")
        s = replace(s, "String requestLine = reader.readLine();",
                    "String requestLine = labPath.original(reader.readLine());")
        if path == "util/LocalStreamProxy":
            s = replace(s, ' + port + (audioUrl != null ? "/manifest.mpd" : "/video")',
                        ' + port + labPath.prefix() + (audioUrl != null ? "/manifest.mpd" : "/video")')
        else:
            s = replace(s, ' + "/stream";', ' + labPath.prefix() + "/stream";')
    if path == "util/LocalStreamProxy":
        s = cut(s, "    private static final X509TrustManager TRUST_ALL", "    private interface RemoteConn")
        s = cut(s, "    private static final class WolfRemoteConn", "    public LocalStreamProxy(")
        s = cut(s, "        // 监听所有接口", "        server = new ServerSocket();")
        s = replace(s, "new InetSocketAddress(0)", 'new InetSocketAddress("127.0.0.1", 0)')
        s = replace(s, "String host = getLocalIpAddress();", 'String host = "127.0.0.1";')
        s = cut(s, "    private RemoteConn openRemoteConnection(", "        conn.setConnectTimeout(15000);\n        conn.setReadTimeout(60000);", """    private RemoteConn openRemoteConnection(String targetUrl, String rangeHeader) throws IOException {
        HttpURLConnection conn = tv.biliclassic.ClassicSession.media(targetUrl);
""")
        s = cut(s, "    private RemoteConn openWolfConnection", "    private static long getContentLength(")
        s = replace(s, "conn.setInstanceFollowRedirects(true);", "conn.setInstanceFollowRedirects(false);")
        s = replace(s, "        conn.connect();\n        return new HttpRemoteConn(conn);", """        return new HttpRemoteConn(tv.biliclassic.ClassicSession.connectMedia(conn, rangeHeader));""")
    if path in ("util/DashTsProxy", "util/LiveTsProxy"):
        s = cut(s, "    private RemoteConn openWolfConnection(", "    private RemoteConn openSystemConnection(")
        s = cut(s, "    private RemoteConn openRemoteConnection(", "        conn.setConnectTimeout(15000);", """    private RemoteConn openRemoteConnection(String targetUrl, String rangeHeader) throws IOException {
        java.net.HttpURLConnection conn = tv.biliclassic.ClassicSession.media(targetUrl);
""")
        s = replace(s, "conn.setInstanceFollowRedirects(true);", "conn.setInstanceFollowRedirects(false);")
        s = replace(s, "        conn.connect();", "        conn = tv.biliclassic.ClassicSession.connectMedia(conn, rangeHeader);")
    if path == "util/ImageLoader":
        s = cut(s, "public class ImageLoader {", "    public static boolean isWebpPreferred()", "public class ImageLoader {\n")
        s = s[:s.index("    /** Background only. Snapshot a content URI")].rstrip() + "\n}\n"
        s = s.replace('!("http".equals(url.getProtocol()) || "https".equals(url.getProtocol()))',
                      '!"https".equals(url.getProtocol())')
    if path == "api/DanmakuApi":
        s = s[:s.index("    public static int sendVideoDanmakuByBvid")].rstrip() + "\n}\n"
    if path == "api/LiveApi":
        s = cut(s, "    private static void ensureBuvid()", "    public static int getFollowedRooms(", """
    private static JSONObject getJsonWithRiskRetry(String url) throws IOException, JSONException {
        return NetWorkUtil.getJson(url);
    }
""")
        s = cut(s, "    public static int sendLiveDanmaku(", "    public static LiveRoom analyzeRoom(")
    if path == "player/GestureController":
        s = replace(s, "android.support.v4.view.ViewConfigHelper.get(activity)", "android.view.ViewConfiguration.get(activity)")
        s = replace(s, "android.support.v4.view.ViewConfigHelper.getScaledTouchSlop(vc)", "vc.getScaledTouchSlop()")
    if path == "player/danmaku/DanmakuManager":
        s = cut(s, "        // 应用内诊断日志", "        if (mUseSimpleEngine) {")
        s = re.sub(r"^.*setHostnameVerifier.*TRUST_ALL.*$", "", s, flags=re.M)
        s = replace(s, "(java.net.HttpURLConnection) url.openConnection()", "tv.biliclassic.ClassicSession.api(url.toString())")
        s = cut(s, "    private void sendDanmaku(", "    private int getDanmakuType(", """
    private void sendDanmaku(String text, int mode, int textSize, int color) {
        toast("实验播放器不发送弹幕");
    }

""")
        s = replace(s, "    public void showInputPanel(final PlayControl playControl) {", """    public void showInputPanel(final PlayControl playControl) {
        if (tv.biliclassic.ClassicSession.readOnly()) { toast("实验播放器不发送弹幕"); return; }""")
    if path == "player/PlayerNetworkHeaders":
        s = cut(s, "        String cookie =", "        return headers;")
        s = cut(s, "            ((HttpsURLConnection) conn).setHostnameVerifier(", "        }\n    }\n\n    public static String startExternalProxy")
        s = s[:s.index("    public static String startExternalProxy")].rstrip() + "\n}\n"
    if path == "player/BiliPlayerActivity":
        s = replace(s, "PlayerApi.getVideo(playerData, false);", """tv.biliclassic.ClassicPlayback.request(playerData,
                            getIntent().getBooleanExtra(tv.biliclassic.ClassicPlayback.PGC, false),
                            getIntent().getStringExtra(tv.biliclassic.ClassicPlayback.SCOPE));""")
        s = cut(s, "        // 非内置播放器且在线模式", "        if (onlineMode) {\n            if (videoUrl == null")
        s = cut(s, "    private void putExternalPlayerExtras", "    private void releaseBatteryReceiver")
        s = cut(s, "    private void setupNfcSync()", "    @Override\n    public void onWindowFocusChanged", "    private void setupNfcSync() {}\n\n")
        s = re.sub(r"^.*tv\.biliclassic\.nfc\..*$", "", s, flags=re.M)
        s = cut(s, "                String cookie = CookieGenerator.getCookieString(true);", "                ijkPlayer.setDataSource(actualUrl, headers);")
        s = cut(s, "                        Intent intent = new Intent(BiliPlayerActivity.this, UserProfileActivity.class);", "                    } else {",
                "                        tv.biliclassic.ClassicSession.profile(BiliPlayerActivity.this, mid);\n")
        s = replace(s, "FileProviderCompat.getUriForFile(BiliPlayerActivity.this, new File(localPath))",
                    "Uri.fromFile(new File(localPath))")
        s = replace(s, "tv.biliclassic.util.ConvertPlayUtil.isConvertEnabled() ? Quality.Q360P : newQn", "newQn")
        s = cut(s, '        if (!mUrlResolved && videoUrl.startsWith("http")', '        if (videoUrl.startsWith("http"))')
        s = cut(s, "    private void showUserBlockDialog()", "    private void showMediaInfoDialog()", """
    private void showUserBlockDialog() {
        Toast.makeText(this, "实验播放器不修改账号黑名单", Toast.LENGTH_SHORT).show();
    }

""")
        s = replace(s, """                    actualUrl = localProxy.start();
                } catch (IOException e) {
                    actualUrl = videoUrl;""", """                    actualUrl = localProxy.start();
                } catch (IOException e) {
                    tv.biliclassic.ClassicSession.error("proxy", e);
                    showLoadingFailed();
                    finish();
                    return;""")
        s = replace(s, "tv.biliclassic.util.OrientationAlias.wrap(this, intent)", "intent")
        s = replace(s, "tv.biliclassic.api.HistoryApi.report(aid, cid, progressMs);",
                    "// Read-only experiment: never update the remote watch history.")
    if path in ("player/BiliPlayerActivity", "util/DashTsProxy", "player/danmaku/DanmakuManager"):
        # Never show a signed CDN URL or API request from a transport exception in a Toast.
        s = re.sub(r"\b(\w+)\.getMessage\(\)", r"\1.getClass().getSimpleName()", s)
    if path == "api/VideoInfoApi":
        s = s.replace('return "aid:"', 'return tv.biliclassic.ClassicSession.cacheScope() + ":aid:"')
        s = s.replace('return "bvid:"', 'return tv.biliclassic.ClassicSession.cacheScope() + ":bvid:"')
    if path == "api/PlayerApi":
        s = replace(s, 'return playerData.aid + "_"', 'return tv.biliclassic.ClassicSession.cacheScope() + "_" + playerData.aid + "_"')
    s = re.sub(r"^import tv\.biliclassic\.(?:ProxyStreamService|UserProfileActivity|util\.FileProviderCompat);$", "", s, flags=re.M)
    s = s.replace("getTrustAllSSLSocketFactory()", "platformTls()")
    return s


def sanitize(s):
    # Raw upstream diagnostics may include signed URLs, account IDs or server
    # messages. They are not a data source for the experiment.
    s = s.replace("android.util.Log.", "tv.biliclassic.SafeLog.")
    s = s.replace("import android.util.Log;", "import tv.biliclassic.SafeLog;")
    if "import tv.biliclassic.SafeLog;" in s:
        s = re.sub(r"\bLog\.", "SafeLog.", s)
    s = re.sub(r"\b\w+\.printStackTrace\(\);", "{}", s)
    return s.replace("master.flame.danmaku", "tv.biliclassic.dfm")


def resources(source, selected):
    tree = source / "app/src/main/res"
    types = "drawable|layout|mipmap|menu|anim|id|integer|string|style|array|color|dimen|bool|raw|xml|animator|fraction|font"
    java = re.compile(r"(?<!android\.)(?<![\w])R\.(" + types + r")\.(\w+)")
    xml = re.compile(r"@(\+?)(" + types + r")/([a-zA-Z0-9_.]+)")
    wanted = {("style", "PlayerTheme")}
    for name, text in selected.items():
        wanted.update(java.findall(text))
        text = java.sub(r"R.\1.bcx_\2", text)
        emit(OUT / "java" / name, text)
    values = []
    files = []
    for src in sorted(tree.glob("*/*")):
        kind = src.parent.name.split("-")[0]
        if kind == "values":
            for item in ET.parse(src).getroot():
                resource = item.attrib.get("type", item.tag).replace("string-array", "array").replace("integer-array", "array")
                if "name" in item.attrib:
                    values.append((src, item, (resource, item.attrib["name"].replace(".", "_"))))
        elif src.is_file():
            files.append((src, (kind, src.name.split(".")[0])))

    def mark(text):
        wanted.update((resource, name.replace(".", "_")) for _, resource, name in xml.findall(text))

    seen = set()
    while seen != wanted:
        seen = wanted.copy()
        for src, item, key in values:
            if key in wanted:
                mark(ET.tostring(item, encoding="unicode"))
        for src, key in files:
            if key in wanted and src.suffix == ".xml":
                mark(src.read_text())

    def renamed(text):
        return xml.sub(r"@\1\2/bcx_\3", text).replace("master.flame.danmaku", "tv.biliclassic.dfm")

    groups = {}
    defined_ids = set()
    for src, item, key in values:
        if key in wanted:
            if key[0] == "id":
                defined_ids.add(key[1])
            if item.get("parent") == "@android:attr/progressBarStyleHorizontal":
                item.set("parent", "@android:style/Widget.SeekBar")
            item.attrib["name"] = "bcx_" + item.attrib["name"]
            groups.setdefault(src.parent.name, ET.Element("resources")).append(item)
    for src, key in files:
        if key not in wanted:
            continue
        path = OUT / "res" / src.parent.name / ("bcx_" + src.name)
        if src.suffix == ".xml":
            text = src.read_text()
            defined_ids.update(re.findall(r"@\+id/(\w+)", text))
            emit(path, renamed(text))
        else:
            emit(path, src.read_bytes())
    for typ, name in sorted(wanted):
        if typ == "id" and name not in defined_ids:
            ET.SubElement(groups["values"], "item", {"type": "id", "name": "bcx_" + name})
    for group, root in groups.items():
        emit(OUT / "res" / group / "bcx_values.xml", renamed(ET.tostring(root, encoding="unicode")))
    return wanted


def generate(source, native_dir=None):
    selected = {}
    names = """VideoDetailFragment SettingsActivity subsettings/DecoderSettingsActivity CommentFragment
    api/PlayerApi api/ConfInfoApi api/VideoInfoApi api/BangumiApi api/LiveApi
    api/SubtitleApi api/DanmakuApi api/BilibiliIDConverter
    util/Quality util/DeviceUtil util/DeviceUtils util/AudioManagerHelper util/BrightnessHelper
    util/CrownScrollHelper util/CpuAbi util/HapticFeedback util/CookieGenerator util/NetWorkUtil
    util/LocalStreamProxy util/DashTsProxy util/LiveTsProxy util/TsMuxer util/LocaleHelper
    util/MediaSessionHelper util/MediaSessionCallbackImpl util/LocalHistoryStore util/LocalJsonCrypto
    util/SdkHelper util/StringUtil util/DialogUtil util/UiSkin util/ImageLoader util/ImageFileTransfer
    util/CompleteImageFile util/ImageRequestFormat util/SharedPreferencesUtil util/PlayerToastMessageViewHolder
    util/DmImgParamUtil widget/BatteryView2 widget/MarqueeTextView widget/RadioGridGroup widget/RadioButton
    widget/LoadingBarView""".split()
    for directory in ["model", "player"]:
        names += [str(p.relative_to(source / APP).with_suffix("")) for p in sorted((source / APP / directory).rglob("*.java"))
                  if p.stem not in {"AudioPlayerActivity", "PlayerAnimActivity", "ExternalPlayerExtras"}]
    for name in names:
        original = (source / APP / (name + ".java")).read_text(encoding="utf-8-sig")
        from instrument import instrument
        filename = "ClassicDetail" if name == "VideoDetailFragment" else name
        selected["tv/biliclassic/" + filename + ".java"] = sanitize(instrument(name, adapt(name, original)))
    for module in ("DanmakuFlameMaster", "player"):
        tree = source / module / "src/main/java"
        for src in sorted(tree.rglob("*.java")):
            rel = str(src.relative_to(tree))
            if rel.startswith("tv/cjump/"):
                continue  # existing Re libndkbitmap JNI namespace
            selected[rel.replace("master/flame/danmaku", "tv/biliclassic/dfm")] = sanitize(instrument(rel, src.read_text(encoding="utf-8-sig")))
    wanted = resources(source, selected)
    baseline = dict(line.split() for line in (HERE / "native.sha256").read_text().splitlines())
    if native_dir is not None:
        from native_inputs import IJK, read_native
        for path, data in read_native(native_dir, HERE / "ijk-diagnostics.patch", baseline).items():
            emit(OUT / "jni" / path, data)
        print(f"Classic source-built diagnostics: {IJK}, WITH_WOLFSSL=0")
    else:
        print("Classic prebuilt comparison only: not the diagnostic distribution")
        for digest, path in baseline.items():
            data = (source / "player/src/main/jniLibs" / path).read_bytes()
            if hashlib.sha256(data).hexdigest() != digest:
                raise RuntimeError("unexpected native: " + path)
            emit(OUT / "jni" / path, data)
    for lib in (RE / "app/libs").glob("*/*.so"):
        if lib.name not in {"libijkffmpeg.so", "libijksdl.so", "libijkplayer.so"}:
            emit(OUT / "re-jni" / lib.parent.name / lib.name, lib.read_bytes())
    print(f"BiliClassic {PIN}: {len(selected)} selected source files, {len(wanted)} referenced resources")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--source", type=Path, default=RE / ".gradle" / ("biliclassic-" + PIN))
    parser.add_argument("--native-dir", type=Path)
    args = parser.parse_args()
    origin = pinned(args.source.resolve())
    if OUT.exists():
        shutil.rmtree(OUT)
    generate(origin, args.native_dir)
