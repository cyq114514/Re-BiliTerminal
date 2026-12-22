package com.RobinNotBad.BiliClient.api;

import com.RobinNotBad.BiliClient.model.AudioMenu;
import com.RobinNotBad.BiliClient.model.AudioSong;
import com.RobinNotBad.BiliClient.model.AudioStream;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.List;

import okhttp3.Response;

/**
 * B 站音乐（音频区 au / 歌单 am）接口，全部为静态方法。
 *
 * <p>接口已于 2026-12-20 实测可用，分三组：
 * <ul>
 *   <li>经典 web 接口 {@code www.bilibili.com/audio/music-service-c/web/*}：单曲信息、取流、
 *       歌词、TAG、创作成员、热门/榜单歌单、我的收藏歌单（需登录）、收藏状态/投币数（需登录）；</li>
 *   <li>移动页 h5 接口 {@code www.bilibili.com/audio/music-service-c/h5/*}：歌单详情直接带完整
 *       {@code songsList}（{@code web/song/of-menu} 已 404，不要再用）；</li>
 *   <li>UP 主投稿音频 {@code api.bilibili.com/audio/music-service/web/song/upper}（注意路径是
 *       {@code music-service}，没有 {@code -c}）。</li>
 * </ul>
 *
 * <p>已知边界：
 * <ul>
 *   <li>主站搜索没有音频类型（{@code search_type=audio} 即使带 WBI 也被降级过滤），暂不提供搜索；</li>
 *   <li>收藏/投币等写操作需要登录 Cookie + csrf；本类只提供收藏状态/投币数查询与投币，收藏动作留待页面层接入时再加；</li>
 *   <li>版权音乐榜单（{@code /x/copyright-music-publicity/toplist/*}，MA 号）与 au 体系不同，未纳入。</li>
 * </ul>
 */
public class AudioApi {

    private static final String WEB = "https://www.bilibili.com/audio/music-service-c";
    private static final String H5 = WEB + "/h5";
    private static final String API = "https://api.bilibili.com/audio/music-service-c";
    private static final String UPPER_API = "https://api.bilibili.com/audio/music-service/web";

    /** 未登录（部分接口返回 4511003，部分返回 72010002） */
    public static final int CODE_NOT_LOGIN = 72010002;
    public static final int CODE_NOT_LOGIN_ALT = 4511003;
    public static final int CODE_NOT_FOUND = 7201006;

    /** UP 主音频排序：最新发布 */
    public static final int ORDER_NEWEST = 1;
    /** UP 主音频排序：最多播放 */
    public static final int ORDER_MOST_PLAY = 2;
    /** UP 主音频排序：最多收藏 */
    public static final int ORDER_MOST_COLLECT = 3;

    /** 音质：流畅 128K */
    public static final int QUALITY_FLUENT = 0;
    /** 音质：标准 192K（web 通道固定此档） */
    public static final int QUALITY_STANDARD = 1;
    /** 音质：高品质 320K（需登录/会员） */
    public static final int QUALITY_HIGH = 2;
    /** 音质：无损 FLAC（需大会员，付费曲可能仍降级/试听） */
    public static final int QUALITY_LOSSLESS = 3;

    private AudioApi() {
    }

    /** 分页结果（与项目其他 API 的 Page 风格一致） */
    public static class Page<T> {
        public int curPage;
        public int pageCount;
        public int totalSize;
        public int pageSize;
        public final List<T> items = new ArrayList<>();

        public boolean hasMore() {
            return pageCount > 0 && curPage < pageCount;
        }
    }

    /** 歌曲 TAG */
    public static class AudioTag {
        public String type = "";
        public int subtype;
        public long key;
        public String info = "";
    }

    /** 创作成员 */
    public static class AudioMember {
        public long mid;
        public String name = "";
        public long memberId;
    }

    /** 创作成员分组（type：1 歌手 2 作词 3 作曲 4 编曲 5 后期/混音 7 封面制作 8 音源 9 调音 10 演奏 11 乐器 127 UP主） */
    public static class AudioMemberGroup {
        public int type;
        public final List<AudioMember> members = new ArrayList<>();

        public static String typeName(int type) {
            switch (type) {
                case 1:
                    return "歌手";
                case 2:
                    return "作词";
                case 3:
                    return "作曲";
                case 4:
                    return "编曲";
                case 5:
                    return "后期/混音";
                case 7:
                    return "封面制作";
                case 8:
                    return "音源";
                case 9:
                    return "调音";
                case 10:
                    return "演奏";
                case 11:
                    return "乐器";
                case 127:
                    return "UP主";
                default:
                    return "其他";
            }
        }
    }

    // ------------------------------------------------------------------ 单曲

    /**
     * 查询音频基本信息（公开接口，登录后 collectIds 才可能有值）。
     *
     * @param sid 音频 auid（au 后的数字）
     */
    public static AudioSong getSong(long sid) throws IOException, JSONException {
        JSONObject resp = getOk(WEB + "/web/song/info?sid=" + sid);
        JSONObject data = resp.optJSONObject("data");
        if (data == null) throw new JSONException("音频不存在或已下架");
        return parseSong(data);
    }

    /**
     * 获取音频流地址（web 通道，仅 192K；付费曲返回 30 秒试听）。
     * 返回的 cdns 有有效期，播放前再取。
     */
    public static AudioStream getStream(long sid) throws IOException, JSONException {
        JSONObject resp = getOk(WEB + "/web/url?sid=" + sid);
        JSONObject data = resp.optJSONObject("data");
        if (data == null) throw new JSONException("音频不存在或已下架");
        return parseStream(data);
    }

    /**
     * 获取音频流地址（可请求更高音质，需登录 Cookie 才能拿到会员档；实际音质看返回的 type）。
     *
     * @param quality {@link #QUALITY_FLUENT} / {@link #QUALITY_STANDARD} / {@link #QUALITY_HIGH} / {@link #QUALITY_LOSSLESS}
     */
    public static AudioStream getStream(long sid, int quality) throws IOException, JSONException {
        NetWorkUtil.FormData form = new NetWorkUtil.FormData()
                .put("songid", sid)
                .put("quality", quality)
                .put("privilege", 2)
                .put("mid", SharedPreferencesUtil.getLong("mid", 0))
                .put("platform", "android");
        JSONObject resp = getOk(API + "/url?" + form);
        JSONObject data = resp.optJSONObject("data");
        if (data == null) throw new JSONException("音频不存在或已下架");
        return parseStream(data);
    }

    /**
     * 获取 LRC 歌词文本（无歌词返回空串）。
     */
    public static String getLyric(long sid) throws IOException, JSONException {
        return getLyric(sid, null);
    }

    /** 播放页已有歌曲信息时复用已有地址；列表项可能不带歌词字段。 */
    public static String getLyric(long sid, String knownUrl) throws IOException, JSONException {
        return getLyric(sid, knownUrl, NetWorkUtil::getJson, AudioLyricCdn::fetch);
    }

    interface JsonRead { JSONObject get(String url) throws IOException, JSONException; }
    interface LyricRead { String get(String url) throws IOException; }

    static String getLyric(long sid, String knownUrl, JsonRead json, LyricRead cdn) throws IOException {
        checkLyricInterrupted();
        try {
            JSONObject primary = json.get(WEB + "/web/song/lyric?sid=" + sid);
            ensureOk(primary);
            String text = lyricFromResponse(primary);
            if (!text.trim().isEmpty()) return text;
        } catch (IOException e) {
            rethrowInterrupted(e);
        } catch (JSONException ignored) {
            // 歌词接口无数据、出错或已不可用时仍可使用同一首歌的官方歌词文件。
        }
        checkLyricInterrupted();
        try {
            String url = knownUrl;
            if (url == null || url.trim().isEmpty()) {
                JSONObject detail = json.get(WEB + "/web/song/info?sid=" + sid);
                ensureOk(detail);
                JSONObject data = detail.optJSONObject("data");
                if (data == null) return "";
                url = parseSong(data).lyricUrl;
            }
            checkLyricInterrupted();
            return url == null || url.isEmpty() ? "" : cdn.get(url);
        } catch (IOException e) {
            rethrowInterrupted(e);
        } catch (JSONException ignored) {
            // 歌曲信息无效：歌词是可选项，不妨碍音频正常播放。
        }
        return "";
    }

    static void checkLyricInterrupted() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("歌词请求已中断");
    }

    private static void rethrowInterrupted(IOException e) throws IOException {
        checkLyricInterrupted();
        if (e instanceof InterruptedIOException && !(e instanceof SocketTimeoutException)) throw e;
    }

    /** 官方响应 data 不是字符串时不把 JSON 对象或 null 显示为歌词。 */
    static String lyricFromResponse(JSONObject resp) {
        Object data = resp == null ? null : resp.opt("data");
        return data instanceof String ? (String) data : "";
    }

    /**
     * 查询歌曲 TAG（音乐/人声/翻唱/流行/日语等）。
     */
    public static List<AudioTag> getTags(long sid) throws IOException, JSONException {
        JSONObject resp = getOk(WEB + "/web/tag/song?sid=" + sid);
        JSONArray array = resp.optJSONArray("data");
        List<AudioTag> tags = new ArrayList<>();
        if (array == null) return tags;
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.optJSONObject(i);
            if (item == null) continue;
            AudioTag tag = new AudioTag();
            tag.type = str(item, "type");
            tag.subtype = item.optInt("subtype", 0);
            tag.key = item.optLong("key", 0);
            tag.info = str(item, "info");
            tags.add(tag);
        }
        return tags;
    }

    /**
     * 查询歌曲创作成员列表（按成员类型分组）。
     */
    public static List<AudioMemberGroup> getMembers(long sid) throws IOException, JSONException {
        JSONObject resp = getOk(WEB + "/web/member/song?sid=" + sid);
        JSONArray array = resp.optJSONArray("data");
        List<AudioMemberGroup> groups = new ArrayList<>();
        if (array == null) return groups;
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.optJSONObject(i);
            if (item == null) continue;
            AudioMemberGroup group = new AudioMemberGroup();
            group.type = item.optInt("type", 0);
            JSONArray list = item.optJSONArray("list");
            if (list != null) {
                for (int j = 0; j < list.length(); j++) {
                    JSONObject memberObj = list.optJSONObject(j);
                    if (memberObj == null) continue;
                    AudioMember member = new AudioMember();
                    member.mid = memberObj.optLong("mid", 0);
                    member.name = str(memberObj, "name");
                    member.memberId = memberObj.optLong("member_id", 0);
                    group.members.add(member);
                }
            }
            groups.add(group);
        }
        return groups;
    }

    /**
     * 相关音频（移动页接口 {@code web/song/info/h5} 的 list，作为详情页推荐位）。
     */
    public static List<AudioSong> getRelatedSongs(long sid) throws IOException, JSONException {
        JSONObject resp = getOk(WEB + "/web/song/info/h5?sid=" + sid);
        JSONObject data = resp.optJSONObject("data");
        List<AudioSong> songs = new ArrayList<>();
        if (data == null) return songs;
        JSONArray list = data.optJSONArray("list");
        if (list == null) return songs;
        for (int i = 0; i < list.length(); i++) {
            JSONObject item = list.optJSONObject(i);
            if (item != null) songs.add(parseSong(item));
        }
        return songs;
    }

    // ------------------------------------------------------------------ 歌单

    /**
     * 歌单详情（移动页 h5 接口，一次返回歌单信息与完整 {@code songsList}）。
     *
     * @param menuId 歌单 amid（am 后的数字）
     */
    public static AudioMenu getMenuDetail(long menuId) throws IOException, JSONException {
        JSONObject resp = getOk(H5 + "/menus/" + menuId);
        JSONObject data = resp.optJSONObject("data");
        if (data == null) throw new JSONException("歌单不存在或已下架");
        AudioMenu menu = parseMenuDetail(data);
        if (menu.menuId == 0) menu.menuId = menuId;
        return menu;
    }

    /** 热门歌单（编辑推荐/新曲推荐等，公开） */
    public static Page<AudioMenu> getHotMenus(int page, int size) throws IOException, JSONException {
        JSONObject resp = getOk(WEB + "/web/menu/hit?pn=" + page + "&ps=" + size);
        return parseMenuPage(resp.optJSONObject("data"));
    }

    /** 榜单歌单（热歌榜/原创榜/各分区三日榜等，公开；每项自带部分 audios 预览） */
    public static Page<AudioMenu> getRankMenus(int page, int size) throws IOException, JSONException {
        JSONObject resp = getOk(WEB + "/web/menu/rank?pn=" + page + "&ps=" + size);
        return parseMenuPage(resp.optJSONObject("data"));
    }

    /** 我创建的歌单/收藏夹（需登录） */
    public static Page<AudioMenu> getMyMenus(int page, int size) throws IOException, JSONException {
        JSONObject resp = getOk(WEB + "/web/collections/list?pn=" + page + "&ps=" + size);
        return parseMenuPage(resp.optJSONObject("data"));
    }

    /**
     * 音频收藏夹（默认歌单）信息（需登录）。
     *
     * @param relationId 收藏夹 mlid（{@link AudioMenu#relationId} / collections/list 的 id），不是 amid
     */
    public static AudioMenu getCollectionInfo(long relationId) throws IOException, JSONException {
        JSONObject resp = getOk(WEB + "/web/collections/info?sid=" + relationId);
        JSONObject data = resp.optJSONObject("data");
        if (data == null) throw new JSONException("收藏夹不存在或未登录");
        return parseMenu(data);
    }

    /**
     * UP 主投稿的音频分页列表。
     *
     * @param order {@link #ORDER_NEWEST} / {@link #ORDER_MOST_PLAY} / {@link #ORDER_MOST_COLLECT}
     */
    public static Page<AudioSong> getUserSongs(long uid, int page, int size, int order) throws IOException, JSONException {
        JSONObject resp = getOk(UPPER_API + "/song/upper?uid=" + uid + "&pn=" + page + "&ps=" + size + "&order=" + order);
        return parseSongPage(resp.optJSONObject("data"));
    }

    // ------------------------------------------------------------------ 互动状态（需登录）

    /** 当前账号是否收藏了该音频（需登录；未登录抛 JSONException） */
    public static boolean isCollected(long sid) throws IOException, JSONException {
        JSONObject resp = getOk(WEB + "/web/collections/songs-coll?sid=" + sid);
        return resp.optBoolean("data", false);
    }

    /** 当前账号对该音频的投币数（0-2，需登录） */
    public static int getCoinCount(long sid) throws IOException, JSONException {
        JSONObject resp = getOk(WEB + "/web/coin/audio?sid=" + sid);
        return resp.optInt("data", 0);
    }

    /**
     * 给音频投币（需登录）。
     *
     * @param multiply 投币数 1-2
     * @return 接口 code（0 成功；72010002/4511003 未登录；7201006 音频不存在）
     */
    public static int addCoin(long sid, int multiply) throws IOException, JSONException {
        String body = new NetWorkUtil.FormData()
                .put("sid", sid)
                .put("multiply", multiply)
                .put("csrf", NetWorkUtil.getLoginCsrf())
                .toString();
        Response response = NetWorkUtil.post(WEB + "/web/coin/add", body, NetWorkUtil.webHeaders);
        try {
            if (response.body() == null) throw new JSONException("响应为空");
            JSONObject resp = new JSONObject(response.body().string());
            return resp.optInt("code", -1);
        } finally {
            response.close();
        }
    }

    // ------------------------------------------------------------------ 解析（包内可见，供单测）

    static void ensureOk(JSONObject resp) throws JSONException {
        if (resp == null) throw new JSONException("响应为空");
        int code = resp.optInt("code", -1);
        if (code == 0) return;
        String msg = str(resp, "message");
        if (msg.isEmpty()) msg = str(resp, "msg");
        if (msg.isEmpty()) msg = "请求失败(" + code + ")";
        throw new JSONException(msg);
    }

    /** 解析 h5/menus/{id} 的 data（menusRespones + songsList） */
    static AudioMenu parseMenuDetail(JSONObject data) throws JSONException {
        if (data == null) throw new JSONException("歌单不存在或已下架");
        JSONObject menuObj = data.optJSONObject("menusRespones");
        if (menuObj == null) throw new JSONException("歌单数据缺失");
        AudioMenu menu = parseMenu(menuObj);
        JSONArray songs = data.optJSONArray("songsList");
        if (songs != null) {
            for (int i = 0; i < songs.length(); i++) {
                JSONObject songObj = songs.optJSONObject(i);
                if (songObj != null) menu.songs.add(parseSong(songObj));
            }
        }
        if (menu.songCount == 0) menu.songCount = menu.songs.size();
        return menu;
    }

    static AudioSong parseSong(JSONObject o) {
        AudioSong song = new AudioSong();
        if (o == null) return song;
        song.sid = o.optLong("id", o.optLong("sid", o.optLong("song_id", 0)));
        song.uid = o.optLong("uid", o.optLong("mid", o.optLong("upper_id", 0)));
        song.uname = str(o, "uname");
        if (song.uname.isEmpty()) song.uname = str(o, "uploader_name");
        song.author = str(o, "author");
        song.title = str(o, "title");
        song.cover = str(o, "cover");
        if (song.cover.isEmpty()) song.cover = str(o, "cover_url");
        song.intro = str(o, "intro");
        song.lyricUrl = str(o, "lyric");
        if (song.lyricUrl.isEmpty()) song.lyricUrl = str(o, "lyric_url");
        song.duration = o.optInt("duration", 0);
        song.crtype = o.optInt("crtype", o.optInt("cr_type", 0));
        song.isPgc = o.optInt("is_pgc", 0) != 0;
        song.isPay = o.optInt("is_pay", 0) != 0;
        song.aid = o.optLong("aid", o.optLong("avid", 0));
        song.bvid = str(o, "bvid");
        song.cid = o.optLong("cid", 0);
        long publish = o.optLong("passtime", 0);
        if (publish <= 0) publish = o.optLong("pass_time", 0);
        if (publish <= 0) publish = o.optLong("ctime", 0);
        song.publishTime = normalizeSeconds(publish);
        long created = o.optLong("ctime", 0);
        if (created > 0) song.ctime = normalizeSeconds(created);
        JSONObject stat = o.optJSONObject("statistic");
        if (stat != null) {
            song.playCount = stat.optLong("play", 0);
            song.collectCount = stat.optLong("collect", 0);
            song.commentCount = stat.optLong("comment", 0);
            song.shareCount = stat.optLong("share", 0);
        }
        if (song.playCount == 0) song.playCount = o.optLong("play_num", o.optLong("play_count", 0));
        if (song.collectCount == 0) song.collectCount = o.optLong("collection_num", 0);
        if (song.commentCount == 0) song.commentCount = o.optLong("comment_num", 0);
        song.coinCount = o.optLong("coin_num", 0);
        song.attr = o.optInt("attr", 0);
        return song;
    }

    static AudioMenu parseMenu(JSONObject o) {
        AudioMenu menu = new AudioMenu();
        if (o == null) return menu;
        long rawId = o.optLong("id", 0);
        menu.menuId = o.optLong("menuId", o.optLong("sid", 0));
        if (menu.menuId == 0 && !o.has("menuId")) menu.menuId = rawId;
        // collections/list 等同时带 id(mlid) 与 menuId(amid)；普通歌单没有 id 字段
        if (o.has("menuId") && rawId > 0 && rawId != menu.menuId) menu.relationId = rawId;
        menu.uid = o.optLong("uid", 0);
        menu.uname = str(o, "uname");
        menu.title = str(o, "title");
        menu.cover = str(o, "cover");
        if (menu.cover.isEmpty()) menu.cover = str(o, "coverUrl");
        menu.intro = str(o, "intro");
        if (menu.intro.isEmpty()) menu.intro = str(o, "desc");
        menu.type = o.optInt("type", 0);
        menu.songCount = o.optInt("songNum", o.optInt("snum", o.optInt("song", 0)));
        if (o.has("published")) {
            // 收藏夹列表/详情：type 1 默认收藏夹，published 0 不公开
            menu.isDefault = menu.type == 1;
            menu.off = o.optInt("published", 1) == 0 ? 1 : 0;
        } else {
            menu.isDefault = o.optInt("isDefault", 0) != 0;
            if (o.has("off")) menu.off = o.optInt("off", 0);
            else if (o.has("isOff")) menu.off = o.optInt("isOff", 0);
        }
        long ctime = o.optLong("ctime", 0);
        if (ctime > 0) menu.ctime = normalizeSeconds(ctime);
        JSONObject stat = o.optJSONObject("statistic");
        if (stat != null) {
            menu.playCount = stat.optLong("play", 0);
            menu.collectCount = stat.optLong("collect", 0);
            menu.commentCount = stat.optLong("comment", 0);
            menu.shareCount = stat.optLong("share", 0);
        }
        if (menu.playCount == 0) menu.playCount = o.optLong("playNum", 0);
        if (menu.collectCount == 0) menu.collectCount = o.optLong("collectNum", 0);
        if (menu.commentCount == 0) menu.commentCount = o.optLong("commentNum", 0);
        JSONArray sids = o.optJSONArray("sids");
        if (sids != null) {
            for (int i = 0; i < sids.length(); i++) {
                long id = sids.optLong(i, 0);
                if (id > 0) menu.sids.add(id);
            }
        }
        JSONArray songs = o.optJSONArray("songsList");
        if (songs != null) {
            for (int i = 0; i < songs.length(); i++) {
                JSONObject songObj = songs.optJSONObject(i);
                if (songObj != null) menu.songs.add(parseSong(songObj));
            }
        }
        return menu;
    }

    static AudioStream parseStream(JSONObject data) {
        AudioStream stream = new AudioStream();
        if (data == null) return stream;
        stream.sid = data.optLong("sid", 0);
        stream.type = data.optInt("type", 0);
        stream.timeout = data.optLong("timeout", 0);
        stream.size = data.optLong("size", 0);
        stream.title = str(data, "title");
        stream.cover = str(data, "cover");
        JSONArray cdns = data.optJSONArray("cdns");
        if (cdns != null) {
            for (int i = 0; i < cdns.length(); i++) {
                String url = cdns.optString(i, "");
                okhttp3.HttpUrl parsed = okhttp3.HttpUrl.parse(url);
                if (parsed == null || !parsed.username().isEmpty() || !parsed.password().isEmpty()
                        || parsed.fragment() != null || !NetWorkUtil.isBilibiliHost(parsed.host())) continue;
                String safe = parsed.isHttps() ? parsed.toString() : parsed.newBuilder().scheme("https").build().toString();
                if (!stream.cdns.contains(safe)) stream.cdns.add(safe);
                if (stream.cdns.size() >= 8) break;
            }
        }
        JSONArray qualities = data.optJSONArray("qualities");
        if (qualities != null) {
            for (int i = 0; i < qualities.length(); i++) {
                JSONObject item = qualities.optJSONObject(i);
                if (item == null) continue;
                AudioStream.Quality q = new AudioStream.Quality();
                q.type = item.optInt("type", 0);
                q.desc = str(item, "desc");
                q.size = item.optLong("size", 0);
                q.bps = str(item, "bps");
                q.tag = str(item, "tag");
                q.require = item.optInt("require", 0);
                q.requiredesc = str(item, "requiredesc");
                stream.qualities.add(q);
            }
        }
        return stream;
    }

    static Page<AudioSong> parseSongPage(JSONObject data) throws JSONException {
        if (data == null) throw new JSONException("返回数据为空");
        Page<AudioSong> page = fillPageHeader(data);
        JSONArray rows = data.optJSONArray("data");
        if (rows != null) {
            for (int i = 0; i < rows.length(); i++) {
                JSONObject item = rows.optJSONObject(i);
                if (item != null) page.items.add(parseSong(item));
            }
        }
        return page;
    }

    static Page<AudioMenu> parseMenuPage(JSONObject data) throws JSONException {
        if (data == null) throw new JSONException("返回数据为空");
        Page<AudioMenu> page = fillPageHeader(data);
        JSONArray rows = data.optJSONArray("data");
        if (rows != null) {
            for (int i = 0; i < rows.length(); i++) {
                JSONObject item = rows.optJSONObject(i);
                if (item != null) page.items.add(parseMenu(item));
            }
        }
        return page;
    }

    private static <T> Page<T> fillPageHeader(JSONObject data) {
        Page<T> page = new Page<>();
        page.curPage = data.optInt("curPage", 0);
        page.pageCount = data.optInt("pageCount", 0);
        page.totalSize = data.optInt("totalSize", 0);
        page.pageSize = data.optInt("pageSize", 0);
        return page;
    }

    private static long normalizeSeconds(long timestamp) {
        // 部分接口给毫秒（h5 ctime/pass_time），统一转秒
        return timestamp > 100000000000L ? timestamp / 1000L : timestamp;
    }

    private static JSONObject getOk(String url) throws IOException, JSONException {
        JSONObject resp = NetWorkUtil.getJson(url);
        ensureOk(resp);
        return resp;
    }

    private static String str(JSONObject o, String key) {
        if (o == null || o.isNull(key)) return "";
        return o.optString(key, "");
    }
}
