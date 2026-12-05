package com.RobinNotBad.BiliClient.api;

import com.RobinNotBad.BiliClient.model.ApiResponse;
import com.RobinNotBad.BiliClient.model.ArticleCard;
import com.RobinNotBad.BiliClient.model.UserInfo;
import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.util.GsonUtil;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.StringUtil;
import com.google.gson.annotations.SerializedName;

import org.json.JSONArray;
import org.json.JSONException;

import java.io.IOException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;

public class SearchApi {

    //seid 必须按关键词隔离：此前是单个静态字段，5 个 tab 与多个搜索页实例共享，
    //A 词的迟到响应会把 seid 写给 B 词，B 站按旧会话恢复上下文后返回与当前关键词无关的结果。
    //这里保留旧字段仅作「最近一次」的只读镜像，请求拼装一律走 keyword 自己的 seid。
    public static String seid = "";
    public static String search_keyword = "";
    private static final java.util.concurrent.ConcurrentHashMap<String, String> SEID_BY_KEYWORD =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static String seidFor(String keyword) {
        if (keyword == null) return "";
        String value = SEID_BY_KEYWORD.get(keyword);
        return value == null ? "" : value;
    }

    private static void saveSeid(String keyword, String value) {
        if (keyword == null) return;
        if (value == null || value.isEmpty()) SEID_BY_KEYWORD.remove(keyword);
        else SEID_BY_KEYWORD.put(keyword, value);
        //只做镜像，不再参与任何请求参数的拼装
        search_keyword = keyword;
        seid = value == null ? "" : value;
    }

    public static class SearchData {
        @SerializedName("seid")
        public String seid;
        @SerializedName("result")
        public List<SearchResultGroup> result;
    }

    public static class SearchResultGroup {
        @SerializedName("result_type")
        public String result_type;
        @SerializedName("data")
        public List<SearchVideoItem> data;
    }

    public static class SearchVideoItem {
        @SerializedName("type")
        public String type;
        @SerializedName("title")
        public String title;
        @SerializedName("bvid")
        public String bvid;
        @SerializedName("aid")
        public long aid;
        @SerializedName("pic")
        public String pic;
        @SerializedName("author")
        public String author;
        @SerializedName("play")
        public long play;
        /** 时长字符串（"12:34" / "1:02:03"）：搜索接口给的是格式化文本，转秒后进卡片角标 */
        @SerializedName("duration")
        public String duration;
        @SerializedName("media_id")
        public long media_id;
        @SerializedName("season_id")
        public String season_id;
        @SerializedName("cover")
        public String cover;
        @SerializedName("areas")
        public String areas;
        @SerializedName("index_show")
        public String index_show;
    }

    public static class SearchUserItem {
        @SerializedName("mid")
        public long mid;
        @SerializedName("uname")
        public String uname;
        @SerializedName("upic")
        public String upic;
        @SerializedName("usign")
        public String usign;
        @SerializedName("fans")
        public int fans;
        @SerializedName("level")
        public int level;
    }

    public static class SearchArticleItem {
        @SerializedName("id")
        public long id;
        @SerializedName("image_urls")
        public List<String> image_urls;
        @SerializedName("category_name")
        public String category_name;
        @SerializedName("title")
        public String title;
        @SerializedName("view")
        public int view;
    }

    public static class SearchTypeData {
        @SerializedName("seid")
        public String seid;
        @SerializedName("result")
        public com.google.gson.JsonElement result;
    }

    public static class SearchResult {
        @SerializedName("tag")
        public List<TagItem> tag;
    }

    /**
     * 搜索建议响应。词表目前挂在 result 字段下（旧结构挂在 data 下），
     * 两个字段都解析，谁有值用谁，避免B站再调整结构时建议悄悄失效。
     */
    public static class SuggestResponse {
        @SerializedName("code")
        public int code;
        @SerializedName("result")
        public SearchResult result;
        @SerializedName("data")
        public SearchResult data;

        public SearchResult payload() {
            return result != null ? result : data;
        }
    }

    public static class TagItem {
        @SerializedName("value")
        public String value;
    }

    public static class DefaultSearchData {
        @SerializedName("show_name")
        public String show_name;
    }

    public static JSONArray search(String keyword, int page) throws IOException, JSONException {
        //一律用入参 keyword 拼 URL 与取 seid：静态字段在多 tab 并发时会被别的词改写
        String url = "https://api.bilibili.com/x/web-interface/wbi/search/all/v2?page=" + page + "&keyword=" + URLEncoder.encode(keyword, "UTF-8") + "&seid=" + seidFor(keyword);
        String json = NetWorkUtil.getJson(ConfInfoApi.signWBI(url)).toString();
        ApiResponse<SearchData> resp = GsonUtil.fromJson(json, new com.google.gson.reflect.TypeToken<ApiResponse<SearchData>>(){}.getType());
        if (resp == null || !resp.isSuccess() || resp.data == null) return null;
        saveSeid(keyword, resp.data.seid);
        if (resp.data.result == null) return null;
        return new JSONArray(GsonUtil.toJson(resp.data.result));
    }

    public static com.google.gson.JsonElement searchType(String keyword, int page, String type) throws IOException, JSONException {
        return searchType(keyword, page, type, null);
    }

    /**
     * 分类搜索。order 为排序档位（B站 search/type 的 order 参数）：综合排序传 null/totalrank
     * 不拼参数（接口默认即综合；视频分类的综合排序由调用方改走聚合接口 search()，
     * 那条链路才会把番剧混进第一页，all/v2 本身不支持 order）。
     */
    public static com.google.gson.JsonElement searchType(String keyword, int page, String type, String order) throws IOException, JSONException {
        StringBuilder url = new StringBuilder("https://api.bilibili.com/x/web-interface/wbi/search/type?page=")
                .append(page)
                .append("&keyword=").append(URLEncoder.encode(keyword, "UTF-8"))
                .append("&search_type=").append(type);
        if (order != null && !order.isEmpty() && !"totalrank".equals(order))
            url.append("&order=").append(order);
        url.append("&seid=").append(seidFor(keyword));
        String json = NetWorkUtil.getJson(ConfInfoApi.signWBI(url.toString())).toString();
        ApiResponse<SearchTypeData> resp = GsonUtil.fromJson(json, new com.google.gson.reflect.TypeToken<ApiResponse<SearchTypeData>>(){}.getType());
        //语义：null = 请求/接口失败；空 JsonArray = 请求成功但没有结果。
        //B 站分类搜索在“搜不到”时经常返回 data/result 为空而不是空数组，调用方此前
        //把 null 一律当网络错误，于是搜一个不存在的用户会显示“请检查网络”。
        if (resp == null || !resp.isSuccess()) return null;
        if (resp.data == null) return new com.google.gson.JsonArray();
        saveSeid(keyword, resp.data.seid);
        return resp.data.result != null ? resp.data.result : new com.google.gson.JsonArray();
    }

    /** 搜索接口的时长是 "MM:SS"/"HH:MM:SS" 文本；解析失败返回 0（卡片不显示角标） */
    static int parseDurationSeconds(String duration) {
        if (duration == null || duration.trim().isEmpty()) return 0;
        String[] parts = duration.trim().split(":");
        if (parts.length > 3) return 0;
        try {
            if (parts.length == 3) {
                return Integer.parseInt(parts[0]) * 3600
                        + Integer.parseInt(parts[1]) * 60
                        + Integer.parseInt(parts[2]);
            }
            if (parts.length == 2) {
                return Integer.parseInt(parts[0]) * 60 + Integer.parseInt(parts[1]);
            }
            return Integer.parseInt(parts[0]);
        } catch (Throwable ignored) {
            return 0;
        }
    }

    /**
     * 分类搜索（search_type=video）的结果转视频卡片——排序档位下视频 tab 走的这条链路。
     * 行结构与 all/v2 的 video 组同名同义（title/author/pic/aid/bvid/play），复用 SearchVideoItem 解析；
     * em 高亮剥离与 "http:" 封面前缀的处理与 {@link #getVideosFromSearchResult} 完全一致。
     */
    public static void getVideosFromTypeResult(com.google.gson.JsonElement input, ArrayList<VideoCard> videoCardList) {
        if (input == null || !input.isJsonArray()) return;
        List<SearchVideoItem> items = GsonUtil.fromJson(input.getAsJsonArray().toString(),
                new com.google.gson.reflect.TypeToken<List<SearchVideoItem>>(){}.getType());
        if (items == null) return;
        for (SearchVideoItem card : items) {
            if (card == null || !"video".equals(card.type)) continue;
            String title = StringUtil.htmlToString(card.title.replace("<em class=\"keyword\">", "").replace("</em>", ""));
            String cover = card.pic != null && !card.pic.isEmpty() ? "http:" + card.pic : "";
            VideoCard videoCard = new VideoCard(title, card.author,
                    StringUtil.toWan(card.play) + "观看", cover, card.aid, card.bvid, "video");
            videoCard.duration = parseDurationSeconds(card.duration);
            videoCardList.add(videoCard);
        }
    }

    public static void getVideosFromSearchResult(JSONArray input, ArrayList<VideoCard> videoCardList, boolean first) {
        List<SearchResultGroup> groups = GsonUtil.fromJson(input.toString(),
                new com.google.gson.reflect.TypeToken<List<SearchResultGroup>>(){}.getType());
        if (groups == null) return;

        for (SearchResultGroup group : groups) {
            if (group == null || group.data == null) continue;
            if ("video".equals(group.result_type)) {
                for (SearchVideoItem card : group.data) {
                    if (card == null || !"video".equals(card.type)) continue;
                    String title = StringUtil.htmlToString(card.title.replace("<em class=\"keyword\">", "").replace("</em>", ""));
                    String cover = card.pic != null && !card.pic.isEmpty() ? "http:" + card.pic : "";
                    VideoCard videoCard = new VideoCard(title, card.author,
                            StringUtil.toWan(card.play) + "观看", cover, card.aid, card.bvid, "video");
                    videoCard.duration = parseDurationSeconds(card.duration);
                    videoCardList.add(videoCard);
                }
            } else if ("media_bangumi".equals(group.result_type) && first) {
                for (SearchVideoItem card : group.data) {
                    if (card == null) continue;
                    String title = StringUtil.htmlToString(card.title.replace("<em class=\"keyword\">", "").replace("</em>", ""));
                    videoCardList.add(new VideoCard(title, card.areas, card.index_show, card.cover, card.media_id, card.season_id, "media_bangumi"));
                }
            }
        }
    }

    /**单独搜索番剧（search_type=media_bangumi）的结果转视频卡片：点击走 VideoCardAdapter 的 media_bangumi 分支进番剧详情页。*/
    public static void getBangumiFromSearchResult(JSONArray input, ArrayList<VideoCard> videoCardList) {
        List<SearchVideoItem> items = GsonUtil.fromJson(input.toString(),
                new com.google.gson.reflect.TypeToken<List<SearchVideoItem>>(){}.getType());
        if (items == null) return;
        for (SearchVideoItem card : items) {
            if (card == null) continue;
            String title = StringUtil.htmlToString(card.title.replace("<em class=\"keyword\">", "").replace("</em>", ""));
            videoCardList.add(new VideoCard(title, card.areas, card.index_show, card.cover, card.media_id, card.season_id, "media_bangumi"));
        }
    }

    public static void getUsersFromSearchResult(JSONArray input, List<UserInfo> userInfoList) {
        List<SearchUserItem> users = GsonUtil.fromJson(input.toString(),
                new com.google.gson.reflect.TypeToken<List<SearchUserItem>>(){}.getType());
        if (users == null) return;
        for (SearchUserItem u : users) {
            if (u == null) continue;
            String avatar = u.upic != null && !u.upic.isEmpty() ? "http:" + u.upic : "";
            userInfoList.add(new UserInfo(u.mid, u.uname, avatar, u.usign, u.fans, 0, u.level, false, "", 0, "", 0));
        }
    }

    public static void getArticlesFromSearchResult(JSONArray input, ArrayList<ArticleCard> articleCardList) {
        List<SearchArticleItem> articles = GsonUtil.fromJson(input.toString(),
                new com.google.gson.reflect.TypeToken<List<SearchArticleItem>>(){}.getType());
        if (articles == null) return;
        for (SearchArticleItem a : articles) {
            if (a == null) continue;
            ArticleCard card = new ArticleCard();
            card.id = a.id;
            card.cover = (a.image_urls != null && !a.image_urls.isEmpty()) ? "http:" + a.image_urls.get(0) : "";
            card.upName = a.category_name;
            card.title = StringUtil.htmlReString(a.title);
            card.view = StringUtil.toWan(a.view) + "阅读";
            articleCardList.add(card);
        }
    }

    public static ArrayList<String> getSearchSuggestions(String keyword) throws IOException, JSONException {
        ArrayList<String> suggestions = new ArrayList<>();
        if (keyword == null || keyword.trim().isEmpty()) return suggestions;
        String url = "https://s.search.bilibili.com/main/suggest?term=" + URLEncoder.encode(keyword, "UTF-8");
        String json = NetWorkUtil.getJson(url).toString();
        //词表挂在 result 字段下（旧结构在 data 下），之前只解析 data 导致建议永远为空
        SuggestResponse resp = GsonUtil.fromJson(json, new com.google.gson.reflect.TypeToken<SuggestResponse>(){}.getType());
        SearchResult payload = resp != null && resp.code == 0 ? resp.payload() : null;
        if (payload == null || payload.tag == null) return suggestions;
        for (TagItem tag : payload.tag) {
            if (tag != null && tag.value != null && !tag.value.isEmpty()) suggestions.add(tag.value);
        }
        return suggestions;
    }

    /**热搜词：/x/web-interface/search/square 无需登录与 WBI 签名（无 cookie 实测返回 code 0）。*/
    public static ArrayList<String> getHotSearch() {
        try {
            String json = NetWorkUtil.getJson("https://api.bilibili.com/x/web-interface/search/square?limit=10").toString();
            HotSearchResponse resp = GsonUtil.fromJson(json, new com.google.gson.reflect.TypeToken<HotSearchResponse>(){}.getType());
            ArrayList<String> list = new ArrayList<>();
            if (resp != null && resp.code == 0 && resp.data != null && resp.data.trending != null
                    && resp.data.trending.list != null) {
                for (HotWord word : resp.data.trending.list) {
                    if (word == null) continue;
                    //show_name 是带表情/注音的展示形式，缺省回落 keyword
                    String text = (word.show_name != null && !word.show_name.isEmpty()) ? word.show_name : word.keyword;
                    if (text != null && !text.isEmpty()) list.add(text);
                }
            }
            return list;
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    public static class HotSearchResponse {
        @SerializedName("code")
        public int code;
        @SerializedName("data")
        public HotSearchData data;
    }

    public static class HotSearchData {
        @SerializedName("trending")
        public Trending trending;
    }

    public static class Trending {
        @SerializedName("list")
        public List<HotWord> list;
    }

    public static class HotWord {
        @SerializedName("keyword")
        public String keyword;
        @SerializedName("show_name")
        public String show_name;
    }

    public static String getDefaultSearchContent() throws IOException, JSONException {
        String url = "https://api.bilibili.com/x/web-interface/wbi/search/default";
        String json = NetWorkUtil.getJson(ConfInfoApi.signWBI(url)).toString();
        ApiResponse<DefaultSearchData> resp = GsonUtil.fromJson(json, new com.google.gson.reflect.TypeToken<ApiResponse<DefaultSearchData>>(){}.getType());
        return (resp != null && resp.isSuccess() && resp.data != null) ? resp.data.show_name : null;
    }
}
