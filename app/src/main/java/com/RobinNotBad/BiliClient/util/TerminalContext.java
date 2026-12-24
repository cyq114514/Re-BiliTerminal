package com.RobinNotBad.BiliClient.util;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.text.TextUtils;

import androidx.annotation.Nullable;
import androidx.collection.LruCache;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.RobinNotBad.BiliClient.activity.WebViewActivity;
import com.RobinNotBad.BiliClient.activity.article.OpusInfoActivity;
import com.RobinNotBad.BiliClient.activity.dynamic.DynamicInfoActivity;
import com.RobinNotBad.BiliClient.activity.live.LiveInfoActivity;
import com.RobinNotBad.BiliClient.activity.player.AudioPlayerActivity;
import com.RobinNotBad.BiliClient.activity.video.info.VideoInfoActivity;
import com.RobinNotBad.BiliClient.api.ArticleApi;
import com.RobinNotBad.BiliClient.api.DynamicApi;
import com.RobinNotBad.BiliClient.api.LiveApi;
import com.RobinNotBad.BiliClient.api.OpusApi;
import com.RobinNotBad.BiliClient.api.ReplyApi;
import com.RobinNotBad.BiliClient.api.UserInfoApi;
import com.RobinNotBad.BiliClient.api.VideoInfoApi;
import com.RobinNotBad.BiliClient.model.ArticleInfo;
import com.RobinNotBad.BiliClient.model.ContentType;
import com.RobinNotBad.BiliClient.model.Dynamic;
import com.RobinNotBad.BiliClient.model.LiveInfo;
import com.RobinNotBad.BiliClient.model.LivePlayInfo;
import com.RobinNotBad.BiliClient.model.LiveRoom;
import com.RobinNotBad.BiliClient.model.Opus;
import com.RobinNotBad.BiliClient.model.Reply;
import com.RobinNotBad.BiliClient.model.UserInfo;
import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.model.VideoInfo;
import com.RobinNotBad.BiliClient.service.AudioPlayerService;

import java.util.concurrent.Future;

/**
 * @author silent碎月
 * @date 2024/11/03
 * 哔哩终端的中央上下文，所有不方便传的
 * 希望在任何地方都能拿得到，不想再额外建工具类的话
 * 扔这里就好，这里是屎山的集中地
 * 所有的工具类，也可以往这里扔一个实现
 */
public class TerminalContext {

    //要转发的东西的数据源
    private Object forwardContent;
    /**
     * 详情页以及对应数据对象的存储， 每进入一个页面，例如动态，动态点击进入视频， 视频下面有个专栏
     * 然后再返回，此时的逻辑就是像栈一样。
     */
    private final LruCache<String, Object> contentLruCache;

    private TerminalContext() {
        contentLruCache = new LruCache<>(10);
    }

    // ------------------------转发功能数据源上下文 start-------------------------------
    public void setForwardContent(Object forwardContent) {
        this.forwardContent = forwardContent;
    }

    public Object getForwardContent() {
        return forwardContent;
    }
    //-------------------------转发功能数据源上下文 end ----------------------------------

    // --------------------------详情页跳转功能 start  ----------------------------------
    // 视频详情页跳转
    public void enterVideoDetailPage(Context context, long aid) {
        enterVideoDetailPage(context, aid, null, "video", -1);
    }

    public void enterVideoDetailPage(Context context, String bvid) {
        enterVideoDetailPage(context, -1, bvid, "video", -1);
    }

    public void enterVideoDetailPage(Context context, long aid, String bvid) {
        enterVideoDetailPage(context, aid, bvid, null, -1);
    }

    public void enterVideoDetailPage(Context context, long aid, String bvid, String type) {
        enterVideoDetailPage(context, aid, bvid, type, -1);
    }

    public void enterVideoDetailPage(Context context, long aid, String bvid, String type, long seekReply) {
        //创建intent并填充信息
        Intent intent = new Intent(context, VideoInfoActivity.class);
        intent.putExtra("aid", aid);
        if (!TextUtils.isEmpty(bvid)) {
            intent.putExtra("bvid", bvid);
        }
        if (type != null) {
            intent.putExtra("type", type);
        }
        intent.putExtra("seekReply", seekReply);
        //启动activity
        context.startActivity(intent);
    }

    private Result<VideoInfo> fetchVideoInfoByAid(long aid, boolean saveToCache) {
        VideoInfo videoInfo;
        try {
            Logu.v("aid");
            videoInfo = VideoInfoApi.getVideoInfo(aid);
            if (videoInfo != null) {
                if (saveToCache) {
                    contentLruCache.put(ContentType.Video.getTypeCode() + "_" + aid, videoInfo);
                }
                return Result.success(videoInfo);
            }
        } catch (Exception e) {
            return Result.failure(e);
        }
        return Result.failure(new IllegalTerminalStateException("video object is null"));
    }

    private Result<VideoInfo> fetchVideoInfoByBvId(String bvid, boolean saveToCache) {
        VideoInfo videoInfo;
        try {
            Logu.v("bvid");
            videoInfo = VideoInfoApi.getVideoInfo(bvid);
            if (videoInfo != null) {
                if (saveToCache) {
                    contentLruCache.put(ContentType.Video.getTypeCode() + "_" + videoInfo.aid, videoInfo);
                }
                return Result.success(videoInfo);
            }
        } catch (Exception e) {
            return Result.failure(e);
        }
        return Result.failure(new IllegalTerminalStateException("video object is null"));
    }

    private Result<VideoInfo> fetchVideoInfoByAidOrBvId(long aid, String bvid, boolean saveToCache) {
        if (aid > 0) {
            return fetchVideoInfoByAid(aid, saveToCache);
        } else {
            return fetchVideoInfoByBvId(bvid, saveToCache);
        }
    }

    //专栏详情页跳转
    public void enterArticleDetailPage(Context context, long cvid) {
        enterArticleDetailPage(context, cvid, -1);
    }

    public void enterArticleDetailPage(Context context, long cvid, long seekReply) {
        Intent intent = new Intent(context, OpusInfoActivity.class);
        intent.putExtra("id", cvid);
        intent.putExtra("seekReply", seekReply);
        context.startActivity(intent);
    }

    //内置网页页（Toy 等只能在网页里玩/看的内容）
    public void enterWebViewPage(Context context, String url) {
        enterWebViewPage(context, url, null);
    }

    public void enterWebViewPage(Context context, String url, @Nullable String title) {
        WebViewActivity.start(context, url, title);
    }

    //文章详情页跳转
    public void enterOpusDetailPage(Context context, long id) {
        enterOpusDetailPage(context, id, -1);
    }

    public void enterOpusDetailPage(Context context, long id, long seekReply) {
        Intent intent = new Intent(context, OpusInfoActivity.class);
        intent.putExtra("id", id);
        intent.putExtra("seekReply", seekReply);
        context.startActivity(intent);
    }

    private Result<ArticleInfo> fetchArticleInfo(long cvid, boolean saveToCache) {
        try {
            ArticleInfo article = ArticleApi.getArticle(cvid);
            if (article != null && saveToCache) {
                contentLruCache.put(ContentType.Article.getTypeCode() + "_" + cvid, article);
            }
            return Result.success(article);
        } catch (Exception t) {
            return Result.failure(t);
        }
    }

    // 动态详情页跳转
    public void enterDynamicDetailPage(Context context, long id) {
        enterDynamicDetailPage(context, id, 0, -1);
    }

    public void enterDynamicDetailPage(Context context, long id, int position) {
        enterDynamicDetailPage(context, id, position, -1);
    }

    public void enterDynamicDetailPage(Context context, long id, int position, long seekReply) {
        enterDynamicDetailPage(context, id, position, seekReply, -1);
    }

    /**
     * @param seekChild 被回复的子评论 rpid（-1 表示没有）：评论列表用它高亮目标子评论。
     *                  <p>调用方注意：带子评论时 seekReply 本身也应该传子评论 rpid——
     *                  服务端只有收到子评论 rpid 才会把它排进主评论预览的第一位。
     */
    public void enterDynamicDetailPage(Context context, long id, int position, long seekReply, long seekChild) {
        //动态默认进卡片模式（DynamicInfoActivity）：转发/投票/点赞/评论入口、删除后回传列表都在这里。
        //图文混排的全文由卡片上的「以图文模式查看」入口跳 OpusInfoActivity（2026-11-27 反馈：
        //所有动态都被当成文章打开，动态本身的卡片信息丢了）
        Intent intent = new Intent(context, DynamicInfoActivity.class);
        intent.putExtra("position", position);
        intent.putExtra("id", id);
        intent.putExtra("seekReply", seekReply);
        intent.putExtra("seekChild", seekChild);
        context.startActivity(intent);
    }

    /*
     * 由于动态有可删除的特性，部分页面依赖动态页面activity的result实现页面更新，这里加入额外的一个兼容方法
     */
    public void enterDynamicDetailPageForResult(Activity activity, long id, int position, int requestId) {
        //必须指向 DynamicInfoActivity：删除动态后它才会 setResult(RESULT_OK)，
        //列表页（DynamicActivity:403 / UserInfoActivity:73）据此刷新。OpusInfoActivity 没有删除入口
        Intent intent = new Intent(activity, DynamicInfoActivity.class);
        intent.putExtra("id", id);
        intent.putExtra("position", position);
        activity.startActivityForResult(intent, requestId);
    }

    private Result<Opus> fetchOpus(long id, boolean saveToCache) {
        try {
            Opus opus = OpusApi.getOpus(id);
            if (saveToCache) {
                contentLruCache.put(ContentType.Opus.getTypeCode() + "_" + id, opus);
            }
            return Result.success(opus);
        } catch (Exception t) {
            return Result.failure(t);
        }
    }

    private Result<Dynamic> fetchDynamic(long id, boolean saveToCache) {
        try {
            Dynamic dynamic = DynamicApi.getDynamic(id);
            if (saveToCache) {
                contentLruCache.put(ContentType.Dynamic.getTypeCode() + "_" + id, dynamic);
            }
            return Result.success(dynamic);
        } catch (Exception t) {
            return Result.failure(t);
        }
    }

    /**
     * 进行一个直播详情页的启动
     *
     * @param context Android上下文对象
     * @param roomId  直播房间号
     */
    public void enterLiveDetailPage(Context context, long roomId) {
        Intent intent = new Intent(context, LiveInfoActivity.class);
        intent.putExtra("room_id", roomId);
        context.startActivity(intent);
    }

    // -------------------------- B 站音乐（音频 au）跳转 --------------------------

    /**
     * 打开音乐播放页（au 链接 / 评论、简介、私信里的音频链接都走这里）。
     *
     * <p>与收藏夹「听全部」统一到 {@link AudioPlayerService} + {@link AudioPlayerActivity}，
     * 区别仅在队列长度：这里起一个只有这一首的单曲队列（mediaId=-1，不续播、不懒加载后续页）。
     */
    public void enterAudioPage(Context context, long sid) {
        if (context == null || sid <= 0) return;
        AudioPlayerService.startSingleAudio(context, sid);
        context.startActivity(new Intent(context, AudioPlayerActivity.class));
    }

    /** 收藏夹等列表里的音频卡片：复用已加载的标题/封面/UP 主信息，同样以单曲队列起播 */
    public void enterAudioPage(Context context, VideoCard card) {
        if (context == null || card == null || !"audio".equals(card.type) || card.aid <= 0) return;
        AudioPlayerService.startSingleAudio(context, card);
        context.startActivity(new Intent(context, AudioPlayerActivity.class));
    }

    public Result<LiveInfo> fetchLiveInfo(long roomId, boolean saveToCache) {
        Future<LivePlayInfo> livePlayInfoFuture = CenterThreadPool.supplyAsyncWithFuture(() -> LiveApi.getRoomPlayInfo(roomId, 80));
        //利用future的特性让UserInfo在后面慢慢下着，同时开始下载LiveRoom，这里要等待LiveRoom下载完成。
        try {
            LiveRoom liveRoom = LiveApi.getRoomInfo(roomId);
            if (liveRoom == null) {
                return Result.failure(new IllegalTerminalStateException("liveRoom is null"));
            }
            //LiveRoom下载完成后下UserInfo
            UserInfo userInfo = UserInfoApi.getUserInfo(liveRoom.uid);
            LivePlayInfo playInfo = livePlayInfoFuture.get();
            LiveInfo liveInfo = new LiveInfo(userInfo, liveRoom, playInfo);
            if (saveToCache) {
                contentLruCache.put(ContentType.Live.getTypeCode() + "_" + roomId, liveInfo);
            }
            return Result.success(liveInfo);
        } catch (Exception t) {
            return Result.failure(t);
        }
    }
    // ---------------------------详情页跳转功能 end---------------------------------------

    /**
     * 退出详情页的调用，所有启动详情页的Activity中需要再onDestroy的回调中调用该方法，释放自己的上下文对象
     */
    public void leaveDetailPage() {
        //详情页退出时清空缓存：这里缓存的是 VideoInfo/Opus/Dynamic/LiveInfo 等大 JSON 模型，
        //低内存设备上不清会常驻整个进程周期（转发数据源 forwardContent 与此无关，不动）
        contentLruCache.evictAll();
    }

    public Result<Reply> fetchReply(ContentType contentType, long contentId, long replyId, boolean saveToCache) {
        Result<Reply> replyResult = ReplyApi.getRootReply(contentType, contentId, replyId);
        if (replyResult.isSuccess() && saveToCache) {
            Reply reply = replyResult.getOrNull();
            if (reply != null) {
                contentLruCache.put(contentType.getTypeCode() + "_" + contentId + "_" + replyId, reply);
            }
        }
        return replyResult;
    }

    // ---------------------------- 数据源上下文 ----------------------------------------
    public LiveData<Result<VideoInfo>> getVideoInfoByAidOrBvId(long aid, String bvid) {
        String key = aid > 0 ? ContentType.Video.getTypeCode() + "_" + aid : ContentType.Video.getTypeCode() + "_" + bvid;
        Object obj = contentLruCache.get(key);
        if (obj instanceof VideoInfo) {
            return new MutableLiveData<>(Result.success((VideoInfo) obj));
        }
        return asyncToLiveData(() -> fetchVideoInfoByAidOrBvId(aid, bvid, true));
    }

    public LiveData<Result<ArticleInfo>> getArticleInfoByCvId(long cvid) {
        String key = ContentType.Article.getTypeCode() + "_" + cvid;
        Object obj = contentLruCache.get(key);
        if (obj instanceof ArticleInfo) {
            return new MutableLiveData<>(Result.success((ArticleInfo) obj));
        }
        return asyncToLiveData(() -> fetchArticleInfo(cvid, true));
    }

    public LiveData<Result<Dynamic>> getDynamicById(long id) {
        String key = ContentType.Dynamic.getTypeCode() + "_" + id;
        Object obj = contentLruCache.get(key);
        if (obj instanceof Dynamic) {
            return new MutableLiveData<>(Result.success((Dynamic) obj));
        }
        return asyncToLiveData(() -> fetchDynamic(id, true));
    }

    public LiveData<Result<Opus>> getOpusById(long id) {
        //key 必须与写入侧（fetchOpus 用 ContentType.Opus）一致。
        //这里原来写成 ContentType.Dynamic，于是本方法**永远读不到缓存**：
        //详情页的 Activity 与 Fragment 各自调一次，就是两次完整的「请求 + 解析」，
        //而且写给 Opus 的那份缓存谁都不读、白占内存（leaveDetailPage 才统一清）。
        String key = ContentType.Opus.getTypeCode() + "_" + id;
        Object obj = contentLruCache.get(key);
        if (obj instanceof Opus) {
            return new MutableLiveData<>(Result.success((Opus) obj));
        }
        return asyncToLiveData(() -> fetchOpus(id, true));
    }

    public LiveData<Result<LiveInfo>> getLiveInfoByRoomId(long roomId) {
        String key = ContentType.Live.getTypeCode() + "_" + roomId;
        Object obj = contentLruCache.get(key);
        if (obj instanceof LiveInfo) {
            return new MutableLiveData<>(Result.success((LiveInfo) obj));
        }
        return asyncToLiveData(() -> fetchLiveInfo(roomId, true));
    }

    public LiveData<Result<Reply>> getReply(ContentType contentType, long contentId, long replyId) {
        String key = contentType.getTypeCode() + "_" + contentId + "_" + replyId;
        Object obj = contentLruCache.get(key);
        if (obj instanceof Reply) {
            return new MutableLiveData<>(Result.success((Reply) obj));
        }
        return asyncToLiveData(() -> fetchReply(contentType, contentId, replyId, true));
    }

    /**
     * 将 fetch 任务（返回 Result）包装为 LiveData<Result>，且不抛出异常：
     * fetch 失败时仅 emit Result.failure，由各 Activity/Fragment 的 onFailure 统一以友好 Toast 提示用户。
     * 修复前使用 supplyAsyncWithLiveData(...getOrThrow())，fetch 失败时异常逃逸触发 CenterThreadPool 内部的
     * MsgUtil.err 弹底层异常对话框（如"video object is null"），用户体验差且不必要。
     */
    private <T> LiveData<Result<T>> asyncToLiveData(java.util.concurrent.Callable<Result<T>> supplier) {
        MutableLiveData<Result<T>> liveData = new MutableLiveData<>();
        CenterThreadPool.run(() -> {
            try {
                liveData.postValue(supplier.call());
            } catch (Exception e) {
                liveData.postValue(Result.failure(e));
            }
        });
        return liveData;
    }


    public String getTerminalKey(Object item) {
        if (item instanceof VideoInfo) {
            VideoInfo videoInfo = (VideoInfo) item;
            if (TextUtils.isEmpty(videoInfo.bvid)) {
                return ContentType.Video.getTypeCode() + "_" + videoInfo.aid;
            } else {
                return ContentType.Video.getTypeCode() + "_" + videoInfo.bvid;
            }
        } else if (item instanceof ArticleInfo) {
            return ContentType.Article.getTypeCode() + "_" + ((ArticleInfo) item).id;
        } else if (item instanceof Dynamic) {
            return ContentType.Dynamic.getTypeCode() + "_" + ((Dynamic) item).dynamicId;
        } else if (item instanceof LiveInfo) {
            return ContentType.Live.getTypeCode() + "_" + ((LiveInfo) item).getLiveRoom().roomid;
        } else if (item instanceof Reply) {
            Reply reply = (Reply) item;
        }
        return null;
    }
    // ------------------------- 数据源上下文 end ------------------------------------


    //----------------------------------私有函数区----------------------------------------
    private static final class InstanceHolder {
        static final TerminalContext INSTANCE = new TerminalContext();
    }

    public static TerminalContext getInstance() {
        return InstanceHolder.INSTANCE;
    }

    public static class IllegalTerminalStateException extends Exception {
        private final String description;

        public IllegalTerminalStateException() {
            description = "";
        }

        public IllegalTerminalStateException(String description) {
            this.description = description;
        }

        @Nullable
        @org.jetbrains.annotations.Nullable
        @Override
        public String getMessage() {
            return this.description;
        }

        @Nullable
        @org.jetbrains.annotations.Nullable
        @Override
        public String getLocalizedMessage() {
            return this.description;
        }
    }
}
