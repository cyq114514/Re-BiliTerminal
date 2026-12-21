package com.RobinNotBad.BiliClient.activity.video.local;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.view.View;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.image.BuiltinImagePickerActivity;
import com.RobinNotBad.BiliClient.ui.widget.CacheTopBar;
import com.RobinNotBad.BiliClient.util.ScreenProfile;
import com.RobinNotBad.BiliClient.activity.base.InstanceActivity;
import com.RobinNotBad.BiliClient.activity.player.AudioPlayerActivity;
import com.RobinNotBad.BiliClient.adapter.video.LocalVideoAdapter;
import com.RobinNotBad.BiliClient.api.PlayerApi;
import com.RobinNotBad.BiliClient.model.AudioQueue;
import com.RobinNotBad.BiliClient.model.LocalVideo;
import com.RobinNotBad.BiliClient.model.PlayerData;
import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.service.AudioPlayerService;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.FileUtil;
import com.RobinNotBad.BiliClient.util.DownloadDestination;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.audio.AudioExportManager;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

//本地列表
//2023-08-07

public class LocalListActivity extends InstanceActivity {

    /** 二级「听歌模式」：只列纯音频缓存，主缓存页不再混入音频卡 */
    public static final String EXTRA_AUDIO_ONLY = "audio_only";

    private SwipeRefreshLayout swipeRefreshLayout;
    private RecyclerView recyclerView;
    private final ArrayList<LocalVideo> videoList = new ArrayList<>(10);
    private final ArrayList<LocalVideo> visibleVideos = new ArrayList<>(10);
    private String searchQuery = "";
    private int scanGeneration;
    private boolean storagePermissionMissing;
    private boolean readingQueueFailures;
    private boolean queueFailureReadPending;
    private final Set<File> pendingDeletes = new HashSet<>();

    /** 全量扫描里的纯音频条目；主页面只把它作为队列来源，二级页才显示 */
    private final ArrayList<LocalVideo> audioList = new ArrayList<>(10);
    private boolean audioOnlyMode;
    private LocalVideoAdapter adapter;

    private boolean started;

    //缓存排序：只影响展示顺序，默认下载时间倒序（与扫描出来的自然顺序基本一致）
    private static final String SORT_TIME = "time";
    private static final String SORT_NAME = "name";
    private static final String SORT_SIZE = "size";
    private String localSort = SORT_TIME;

    //本地视频播放（2026-11-15 反馈：内置播放器播放本地视频）：SAF 选任意视频文件，
    //解析真实路径后走 TYPE_LOCAL 播放链，与缓存视频同一套内置播放器；不落缓存列表
    private boolean launchingExternalVideoPicker;

    // Android 4.x/5.x may deliver RESULT_CANCELED from ActivityManager even for a launch
    // that synchronously throws. Each candidate needs its own result key: a late cancel
    // from an unavailable handler must not consume the actual selection from a later one.
    private final ActivityResultLauncher<Intent> getVideo = videoResultLauncher();
    private final ActivityResultLauncher<Intent> openVideo = videoResultLauncher();
    private final ActivityResultLauncher<Intent> pickVideo = videoResultLauncher();
    private final ActivityResultLauncher<Intent> builtinVideo = videoResultLauncher();

    private ActivityResultLauncher<Intent> videoResultLauncher() {
        return registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null) {
                playPickedVideo(result.getData().getData());
            }
        });
    }

    @SuppressLint("MissingInflatedId")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        audioOnlyMode = getIntent().getBooleanExtra(EXTRA_AUDIO_ONLY, false);
        setContentView(R.layout.activity_local_list);
        setMenuClick();
        if (savedInstanceState != null)
            searchQuery = savedInstanceState.getString(LocalListSearch.STATE_QUERY, "");

        recyclerView = findViewById(R.id.recyclerView);

        swipeRefreshLayout = findViewById(R.id.swipeRefreshLayout);
        swipeRefreshLayout.setOnRefreshListener(this::refresh);

        TextView pageName = findViewById(R.id.pageName);
        pageName.setText(audioOnlyMode ? "听歌模式" : "缓存");

        //本地视频播放入口（2026-11-15 反馈）：SAF 挑一个视频文件直接播；听歌模式页不需要
        View localVideoBtn = findViewById(R.id.local_video_btn);
        localVideoBtn.setVisibility(audioOnlyMode ? View.GONE : View.VISIBLE);
        localVideoBtn.setOnClickListener(v -> {
            if (tryExternalVideoPicker(getVideo, new Intent(Intent.ACTION_GET_CONTENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("video/*"))) return;
            Intent open = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("video/*");
            if (tryExternalVideoPicker(openVideo, open)) return;
            if (tryExternalVideoPicker(pickVideo, new Intent(Intent.ACTION_PICK, MediaStore.Video.Media.EXTERNAL_CONTENT_URI))) return;
            builtinVideo.launch(BuiltinImagePickerActivity.videoIntent(this));
        });

        //排序 chip：跟着缓存列表一起出现，点开选「名称/下载时间/大小」
        TextView sortBtn = findViewById(R.id.local_sort_btn);
        if (sortBtn != null) {
            localSort = SharedPreferencesUtil.getString("local_cache_sort", SORT_TIME);
            sortBtn.setVisibility(audioOnlyMode ? View.GONE : View.VISIBLE);
            sortBtn.setOnClickListener(v -> showSortDialog());
        }

        adapter = new LocalVideoAdapter(this, visibleVideos, audioOnlyMode);
        adapter.setOnSearchClickListener(this::showSearch);
        adapter.setStoragePermissionActions(() -> {
            if (hasCacheStorageAccess()) refresh();
            else FileUtil.requestStoragePermission(this);
        }, this::openStoragePermissionSettings);
        // 搜索只改变显示；点中一首仍然从它在全量队列中的位置开始播放。
        adapter.setOnAudioItemClickListener(position -> {
            if (position < 0 || position >= visibleVideos.size()) return;
            int sourceIndex = videoList.indexOf(visibleVideos.get(position));
            if (sourceIndex >= 0) startAudioQueue(audioIndexOf(sourceIndex));
        });
        if (audioOnlyMode) {
            adapter.setOnAudioEntryClickListener(() -> startAudioQueue(0));
        } else {
            adapter.setOnAudioEntryClickListener(this::openAudioOnlyPage);
            adapter.setOnVideoEntryClickListener(this::startVideoAudioQueue);
        }
        adapter.setOnLongClickListener(position -> {
            if (position < 0 || position >= visibleVideos.size()) return;
            final LocalVideo target = visibleVideos.get(position);
            if (!target.audioOnly) {
                confirmDeleteLocal(target);
                return;
            }
            new AdaptiveDialog.Builder(this)
                    .setTitle(target.title)
                    .setItems(new String[]{"导出为 MP3", "删除缓存"}, (dialog, which) -> {
                        if (which == 0) confirmExportMp3(target);
                        else confirmDeleteLocal(target);
                    })
                    .setNegativeButton("取消", null)
                    .show();
        });
        recyclerView.setLayoutManager(getLayoutManager());
        recyclerView.setAdapter(adapter);
        started = true;
    }

    private boolean tryExternalVideoPicker(ActivityResultLauncher<Intent> launcher, Intent intent) {
        // The shared BaseActivity normally consumes ActivityNotFoundException. Let this
        // caller handle it *only* for this synchronous launch; cancellation is not fallback.
        launchingExternalVideoPicker = true;
        try {
            launcher.launch(intent);
            return true;
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            return false;
        } finally {
            launchingExternalVideoPicker = false;
        }
    }

    @Override protected boolean rethrowMissingResultHandler() {
        return launchingExternalVideoPicker;
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
        refreshQueueFailureCount();
    }

    private boolean hasCacheStorageAccess() {
        // KitKat/Lollipop grant manifest storage permissions at install time.
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.M || FileUtil.checkStoragePermission();
    }

    private void openStoragePermissionSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", getPackageName(), null)));
        } catch (ActivityNotFoundException | SecurityException ignored) {
            MsgUtil.showMsg(getString(R.string.cache_storage_permission_manual));
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == FileUtil.STORAGE_PERMISSION_REQUEST_CODE) refresh();
    }

    @Override
    protected void onStart() {
        super.onStart();
        CacheTopBar top = findViewById(R.id.top);
        top.setGeometry(ScreenProfile.isRoundLayoutEnabled(this),
                SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.TIME_CENTER_TITLE, false));
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        outState.putString(LocalListSearch.STATE_QUERY, searchQuery);
        super.onSaveInstanceState(outState);
    }

    private void showSearch() {
        LocalListSearch.show(this, audioOnlyMode ? R.string.local_list_search_audio
                : R.string.local_list_search_cache, searchQuery, query -> {
            searchQuery = query;
            renderSearchResults();
            recyclerView.scrollToPosition(0);
        });
    }

    private void renderSearchResults() {
        visibleVideos.clear();
        visibleVideos.addAll(LocalListSearch.cacheResults(videoList, searchQuery));
        if (adapter != null) adapter.setListState(searchQuery, !videoList.isEmpty(),
                swipeRefreshLayout.isRefreshing(), storagePermissionMissing);
    }

    private void scan(ArrayList<LocalVideo> into, File folder) {
        File[] files = folder.listFiles();
        if (files == null)
            return;

        for (File video : files) {
            if (video.isDirectory()) {
                LocalVideo localVideo = new LocalVideo();
                localVideo.directory = video;
                localVideo.lastModified = video.lastModified();
                localVideo.title = DownloadDestination.label(video);

                //作品层封面：B 站多集/单集与新版第三方单集都落在这里
                File rootCover = new File(video, "cover.png");
                localVideo.cover = rootCover.toString();

                localVideo.pageList = new ArrayList<>();
                localVideo.danmakuFileList = new ArrayList<>();
                localVideo.videoFileList = new ArrayList<>();
                localVideo.sizeList = new ArrayList<>();

                File videoFile = new File(video, "video.mp4");
                File audioFile = new File(video, "audio.m4a"); // 仅音频文件
                File danmakuFile = new File(video, "danmaku.xml");

                // 优先检查视频文件，其次检查音频文件
                File mediaFile = videoFile.exists() ? videoFile : (audioFile.exists() ? audioFile : null);

                if (mediaFile != null) {
                    File mark = new File(video, ".DOWNLOADING");
                    if (mark.exists())
                        continue;

                    //只有音频文件、没有 video.mp4：这条要收进二级「听歌模式」，不再混在视频列表
                    localVideo.audioOnly = !videoFile.exists() && audioFile.exists();
                    localVideo.sizeList.add(mediaFile.length());
                    localVideo.videoFileList.add(mediaFile.toString());
                    localVideo.danmakuFileList.add(danmakuFile.toString()); // 单集视频

                    localVideo.calcTotalSize();
                    into.add(localVideo);
                } else {
                    File[] pages = video.listFiles(); // 分页视频
                    if (pages != null) {
                        boolean allAudio = true;
                        //旧版第三方单集（以及把封面写在集目录的其他缓存）没有作品层封面：
                        //记下第一个有媒体的分集封面，循环后回落，避免卡片恒为占位图
                        File pageCover = null;
                        for (File page : pages) {
                            if (page.isDirectory()) {
                                File mark = new File(page, ".DOWNLOADING");
                                if (mark.exists())
                                    continue;

                                File pageVideoFile = new File(page, "video.mp4");
                                File pageAudioFile = new File(page, "audio.m4a"); // 仅音频文件
                                File pageDanmakuFile = new File(page, "danmaku.xml");

                                // 优先检查视频文件，其次检查音频文件
                                File pageMediaFile = pageVideoFile.exists() ? pageVideoFile
                                        : (pageAudioFile.exists() ? pageAudioFile : null);

                                if (pageMediaFile != null) {
                                    if (pageMediaFile == pageVideoFile) allAudio = false;
                                    if (pageCover == null) {
                                        File childCover = new File(page, "cover.png");
                                        if (childCover.exists()) pageCover = childCover;
                                    }
                                    localVideo.pageList.add(DownloadDestination.label(page));
                                    localVideo.sizeList.add(pageMediaFile.length());
                                    localVideo.videoFileList.add(pageMediaFile.toString());
                                    localVideo.danmakuFileList.add(pageDanmakuFile.toString());
                                }
                            }
                        }
                        if (!rootCover.exists() && pageCover != null)
                            localVideo.cover = pageCover.toString();
                        localVideo.audioOnly = allAudio && !localVideo.videoFileList.isEmpty();
                        localVideo.calcTotalSize();
                        if (localVideo.videoFileList.size() > 0)
                            into.add(localVideo);
                    }
                }
            }
        }
    }

    /** 按 audioOnly 拆成视频/音频两张表；二级页把音频表当主列表。 */
    private void applyScan(ArrayList<LocalVideo> all) {
        videoList.clear();
        audioList.clear();
        for (LocalVideo item : all) {
            if (item == null || pendingDeletes.contains(item.directory)) continue;
            if (item.audioOnly) audioList.add(item);
            else videoList.add(item);
        }
        if (audioOnlyMode) {
            videoList.clear();
            videoList.addAll(audioList);
        }
        sortLocalList(videoList);
    }

    /**
     * 缓存列表排序（对齐 RE 2026-12-03 的「缓存页按字段排序」）。
     *
     * <p>只排本地列表的展示顺序，不碰磁盘、不改下载数据库；默认按目录修改时间倒序，
     * 与扫描出来的自然顺序基本一致，老用户观感不变。
     */
    private void sortLocalList(ArrayList<LocalVideo> list) {
        if (list == null || list.size() < 2) return;
        Collections.sort(list, (a, b) -> {
            if (a == null || b == null) return 0;
            switch (localSort) {
                case SORT_NAME:
                    return String.valueOf(a.title).compareToIgnoreCase(String.valueOf(b.title));
                case SORT_SIZE:
                    return Long.compare(b.size, a.size);
                default:
                    return Long.compare(b.lastModified, a.lastModified);
            }
        });
    }

    /** 「排序」入口：名称 / 下载时间 / 大小 三档，选择后立刻重排并记住 */
    private void showSortDialog() {
        String[] labels = {"下载时间（新→旧）", "名称", "大小（大→小）"};
        int checked = SORT_NAME.equals(localSort) ? 1 : (SORT_SIZE.equals(localSort) ? 2 : 0);
        new AdaptiveDialog.Builder(this)
                .setTitle("缓存排序")
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    localSort = which == 1 ? SORT_NAME : (which == 2 ? SORT_SIZE : SORT_TIME);
                    SharedPreferencesUtil.putString("local_cache_sort", localSort);
                    sortLocalList(videoList);
                    renderSearchResults();
                    dialog.dismiss();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 主缓存页 → 二级「听歌模式」页（只列音频）。 */
    private void openAudioOnlyPage() {
        if (audioList.isEmpty()) {
            MsgUtil.showMsg("还没有缓存音频");
            return;
        }
        Intent intent = new Intent(this, LocalListActivity.class);
        intent.putExtra(EXTRA_AUDIO_ONLY, true);
        startActivity(intent);
    }

    /**
     * 把缓存列表展开成音频队列条目：单集 1 条，多P 每 P 一条，顺序与列表一致。
     *
     * <p>只负责组装，不决定从哪首开始——听歌按钮传 0，点某条音频则传该条的展开下标。
     * 主页面从 audioList 取，二级页 videoList 本身就是音频表；顺带过滤掉混在
     * 多P 目录里的 video.mp4，避免听歌队列里混进视频文件。
     */
    private ArrayList<VideoCard> buildAudioItems() {
        ArrayList<VideoCard> items = new ArrayList<>();
        ArrayList<LocalVideo> source = audioOnlyMode ? videoList : audioList;
        for (LocalVideo localVideo : source) {
            for (int i = 0; i < localVideo.videoFileList.size(); i++) {
                String path = localVideo.videoFileList.get(i);
                if (!path.endsWith("audio.m4a")) continue;
                VideoCard card = new VideoCard();
                //单集标题=文件夹名；分P 标题=文件夹名·分P 名，与本地选集页口径一致
                boolean single = localVideo.videoFileList.size() == 1;
                card.title = single ? localVideo.title
                        : localVideo.title + " · " + localVideo.pageList.get(i);
                card.upName = "本地缓存";
                card.cover = localVideo.cover;
                card.localPath = path;
                items.add(card);
            }
        }
        return items;
    }

    /**
     * 缓存主列表 → 听视频队列：video.mp4 / audio.m4a 都直读本地文件。
     *
     * <p>缓存视频的 video.mp4 是下载时已经把音轨合进去的单文件，MediaPlayer 在没有 Surface
     * 的音频服务里会只出声；多P 按列表顺序展开成多条，和「听歌模式」的队列口径一致。
     */
    private ArrayList<VideoCard> buildVideoAudioItems() {
        return buildVideoAudioItems(videoList);
    }

    /**
     * 缓存主列表 → 听视频队列：video.mp4 / audio.m4a 都直读本地文件。
     *
     * <p>缓存视频的 video.mp4 是下载时已经把音轨合进去的单文件，MediaPlayer 在没有 Surface
     * 的音频服务里会只出声；多P 按列表顺序展开成多条，和「听歌模式」的队列口径一致。
     */
    static ArrayList<VideoCard> buildVideoAudioItems(java.util.List<LocalVideo> source) {
        ArrayList<VideoCard> items = new ArrayList<>();
        if (source == null) return items;
        for (LocalVideo localVideo : source) {
            if (localVideo == null || localVideo.videoFileList == null) continue;
            for (int i = 0; i < localVideo.videoFileList.size(); i++) {
                String path = localVideo.videoFileList.get(i);
                if (path == null || !new File(path).isFile()) continue;
                VideoCard card = new VideoCard();
                boolean single = localVideo.videoFileList.size() == 1;
                String page = localVideo.pageList != null && i < localVideo.pageList.size()
                        ? localVideo.pageList.get(i) : "";
                card.title = single || page == null || page.isEmpty()
                        ? localVideo.title : localVideo.title + " · " + page;
                card.upName = "本地缓存";
                card.cover = localVideo.cover;
                card.localPath = path;
                items.add(card);
            }
        }
        return items;
    }

    /** 从第一条缓存视频开始听（只出声，不在视频页显示画面） */
    private void startVideoAudioQueue() {
        ArrayList<VideoCard> items = buildVideoAudioItems();
        if (items.isEmpty()) {
            MsgUtil.showMsg("还没有可听的缓存视频");
            return;
        }
        //mediaId=-1：本地队列没有下一页，播完最后一首正常回卷到第一首
        AudioPlayerService.startQueue(this, items, -1, "", "缓存视频", 0, 0);
        if (AudioQueue.get().current() == null) {
            MsgUtil.showMsg("这些缓存无法加入播放队列");
            return;
        }
        startActivity(new Intent(this, AudioPlayerActivity.class));
    }

    /** 从展开后的第 startIndex 条起播，并打开全屏听歌页 */
    /**
     * SAF 选中的视频 → 播放。本应用 targetSdk26 + 页内已申请存储权限，
     * MediaProvider 对 legacy 应用仍会下发 _data 真实路径，内置播放器直接吃路径；
     * 个别云盘/第三方文档给不出 _data，此时提示换来源，不硬塞一个假路径给播放器。
     */
    private void playPickedVideo(Uri uri) {
        if (uri == null) return;
        CenterThreadPool.run(() -> {
            try {
                String path = null;
                String name = null;
                Cursor cursor = getContentResolver().query(uri, null, null, null, null);
                if (cursor != null) {
                    try {
                        if (cursor.moveToFirst()) {
                            int dataIdx = cursor.getColumnIndex("_data");
                            if (dataIdx >= 0) path = cursor.getString(dataIdx);
                            int nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                            if (nameIdx >= 0) name = cursor.getString(nameIdx);
                        }
                    } finally {
                        cursor.close();
                    }
                }
                if (path == null || path.isEmpty()) {
                    runOnUiThread(() -> MsgUtil.showMsg("该来源不支持直接播放，请从相册或本机文件里选"));
                    return;
                }
                if (name == null || name.isEmpty()) {
                    int cut = path.lastIndexOf('/');
                    name = cut >= 0 ? path.substring(cut + 1) : path;
                }
                final String mediaPath = path;
                final String title = name;
                runOnUiThread(() -> {
                    try {
                        PlayerData playerData = new PlayerData(PlayerData.TYPE_LOCAL);
                        playerData.videoUrl = mediaPath;
                        playerData.title = title;
                        startActivity(PlayerApi.jumpToPlayer(playerData));
                    } catch (Exception e) {
                        MsgUtil.showMsg("播放失败: " + e.getClass().getSimpleName());
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> MsgUtil.showMsg("播放失败: " + e.getClass().getSimpleName()));
            }
        });
    }

    private void startAudioQueue(int startIndex) {
        ArrayList<VideoCard> items = buildAudioItems();
        if (items.isEmpty()) {
            MsgUtil.showMsg("还没有可听的缓存");
            return;
        }
        if (startIndex < 0 || startIndex >= items.size()) startIndex = 0;
        //mediaId 用 -1：不与任何收藏夹冲突，续播记录天然隔离；
        //同时 AudioQueue 据此判定"没有下一页"，播完最后一首会正常回卷到第一首
        AudioPlayerService.startQueue(this, items, -1, "", "本地缓存", startIndex, 0);
        if (AudioQueue.get().current() == null) {
            //队列被过滤空时不要打开听歌页——那里只会弹"没有正在播放的音频"，反而看不出原因
            MsgUtil.showMsg("这些缓存无法加入播放队列");
            return;
        }
        startActivity(new Intent(this, AudioPlayerActivity.class));
    }

    /** 第 videoIndex 个缓存文件夹在展开后的音频条目里的起始下标 */
    private int audioIndexOf(int videoIndex) {
        int index = 0;
        for (int i = 0; i < videoIndex && i < videoList.size(); i++)
            index += videoList.get(i).videoFileList.size();
        return index;
    }

    /** 删除一条缓存：先把行拿掉给即时反馈，文件在后台删；删失败再按磁盘真实内容刷回来 */
    /** 删除缓存的二次确认（长按菜单里的「删除缓存」复用） */
    private void confirmDeleteLocal(final LocalVideo target) {
        //原来靠"4 秒内再长按一次"确认，用户不知道要按第二下，表现为"点好几下没反应"
        //（2026-11-21 反馈：缓存删除反应慢）。改成标准确认框：一次长按 + 一次点按，
        //确认后先把行拿掉给即时反馈，文件在后台删。
        new AdaptiveDialog.Builder(this)
                .setTitle("删除缓存")
                .setMessage("将删除「" + target.title + "」的本地文件，确定吗？")
                .setPositiveButton("删除", (dialog, which) -> deleteLocal(target))
                .setNegativeButton("取消", null)
                .show();
    }

    /**
     * 导出为 mp3（仅纯音频缓存）：重编码 + 写 ID3（标题/封面/歌词），
     * 输出到公共下载目录 {@code Download/Re-BiliTerminal/Music/}。
     */
    private void confirmExportMp3(final LocalVideo target) {
        if (!AudioExportManager.isAvailable()) {
            MsgUtil.showMsg("当前设备不支持 mp3 导出（缺少编码库）");
            return;
        }
        if (target.videoFileList == null || target.videoFileList.isEmpty()) {
            MsgUtil.showMsg("找不到该条目的音频文件");
            return;
        }
        final java.io.File dir = new java.io.File(target.videoFileList.get(0)).getParentFile();
        if (dir == null) {
            MsgUtil.showMsg("缓存目录不可用");
            return;
        }
        new AdaptiveDialog.Builder(this)
                .setTitle("导出为 MP3")
                .setMessage("将把「" + target.title + "」转成 mp3，并写入封面与歌词标签。\n\n"
                        + "输出到 Download/Re-BiliTerminal/Music/；转码需要几秒到几十秒，"
                        + "完成前请勿退出应用。")
                .setPositiveButton("导出", (dialog, which) -> doExportMp3(target, dir))
                .setNegativeButton("取消", null)
                .show();
    }

    private void doExportMp3(final LocalVideo target, final java.io.File dir) {
        MsgUtil.showMsg("正在导出 mp3…");
        CenterThreadPool.run(() -> {
            AudioExportManager.Result result = AudioExportManager.export(dir, target.title, "", null);
            MsgUtil.showMsg(result.ok
                    ? "导出完成\n" + result.output.getAbsolutePath()
                    : result.message);
        });
    }

    private void deleteLocal(final LocalVideo target) {
        final int index = videoList.indexOf(target);
        if (index < 0) return;
        final File file = target.directory;
        if (file == null) return;
        pendingDeletes.add(file);
        videoList.remove(index);
        if (audioOnlyMode) audioList.remove(target);
        renderSearchResults();
        CenterThreadPool.run(() -> {
            FileUtil.deleteFolder(file);
            final boolean gone = !file.exists();
            runOnUiThread(() -> {
                pendingDeletes.remove(file);
                MsgUtil.showMsg(gone ? "已删除" : "删除失败，请检查存储权限");
                // Invalidate any scan that observed the directory during deletion.
                refresh();
            });
        });
    }

    public void refresh() {
        // DownloadService may call this from a worker when a file has been published.
        runOnUiThread(this::refreshOnMainThread);
    }

    /** Coalesce callbacks during a batch and never rescan media or query SQL on the UI thread. */
    public void refreshQueueFailureCount() {
        runOnUiThread(() -> {
            if (!started || audioOnlyMode || isFinishing() || isDestroyed()) return;
            if (readingQueueFailures) {
                queueFailureReadPending = true;
                return;
            }
            readingQueueFailures = true;
            CenterThreadPool.run(() -> {
                int count = com.RobinNotBad.BiliClient.service.DownloadService.queueFailureCount();
                runOnUiThread(() -> {
                    readingQueueFailures = false;
                    if (!started || isFinishing() || isDestroyed()) return;
                    if (count >= 0) adapter.setQueueFailureCount(count);
                    if (queueFailureReadPending) {
                        queueFailureReadPending = false;
                        refreshQueueFailureCount();
                    }
                });
            });
        });
    }

    private void refreshOnMainThread() {
        if (!started || isFinishing() || isDestroyed()) return;
        int generation = ++scanGeneration;
        storagePermissionMissing = !hasCacheStorageAccess();
        if (storagePermissionMissing) {
            videoList.clear();
            audioList.clear();
            swipeRefreshLayout.setRefreshing(false);
            renderSearchResults();
            return;
        }
        swipeRefreshLayout.setRefreshing(true);
        renderSearchResults();
        CenterThreadPool.run(() -> {
            ArrayList<LocalVideo> newList = new ArrayList<>(10);
            scan(newList, FileUtil.getVideoDownloadPath());
            runOnUiThread(() -> {
                if (generation != scanGeneration || isFinishing() || isDestroyed()) return;
                if (!hasCacheStorageAccess()) {
                    refreshOnMainThread();
                    return;
                }
                applyScan(newList);
                swipeRefreshLayout.setRefreshing(false);
                renderSearchResults();
            });
        });
    }
}
