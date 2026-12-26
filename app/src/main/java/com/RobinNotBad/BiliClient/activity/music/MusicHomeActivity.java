package com.RobinNotBad.BiliClient.activity.music;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.InstanceActivity;
import com.RobinNotBad.BiliClient.util.KuwoDownloadManager;
import com.RobinNotBad.BiliClient.util.KuwoFavoriteStore;

/**
 * 音乐首页（主菜单「音乐」入口）：三行入口——搜索 / 收藏 / 下载。
 *
 * <ul>
 *   <li>搜索：进入 {@link MusicSearchActivity}（搜索框 + 酷我热搜 + 搜索建议）；</li>
 *   <li>收藏：进入 {@link KuwoFavoriteActivity}（本地收藏夹，可新建/重命名/删除）；</li>
 *   <li>下载：进入 {@link KuwoDownloadActivity}（已下载到本地的音乐）。</li>
 * </ul>
 * 内容放在 ScrollView 中（圆屏手表等矮屏可下滑看全三行）；副标题在 onResume 时刷新，
 * 显示收藏夹数与已下载歌曲数。
 */
public class MusicHomeActivity extends InstanceActivity {

    private TextView favoriteSubtitle;
    private TextView downloadSubtitle;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_music_home);
        setMenuClick();
        // 圆屏时给 ScrollView 留出上下圆弧滚到边缘的余量，保证三行入口都能完整露出
        View scroll = findViewById(R.id.musicScroll);
        if (scroll instanceof ViewGroup) allowRoundEdgeScroll((ViewGroup) scroll);

        favoriteSubtitle = findViewById(R.id.entryFavoriteSubtitle);
        downloadSubtitle = findViewById(R.id.entryDownloadSubtitle);

        findViewById(R.id.entrySearch).setOnClickListener(v ->
                startActivity(new Intent(this, MusicSearchActivity.class)));
        findViewById(R.id.entryFavorite).setOnClickListener(v ->
                startActivity(new Intent(this, KuwoFavoriteActivity.class)));
        findViewById(R.id.entryDownload).setOnClickListener(v ->
                startActivity(new Intent(this, KuwoDownloadActivity.class)));
    }

    @Override
    protected void onResume() {
        super.onResume();
        try {
            int folders = KuwoFavoriteStore.load(this).size();
            favoriteSubtitle.setText(folders > 0 ? folders + " 个收藏夹" : "收藏的歌曲与收藏夹");
        } catch (Throwable ignored) {
        }
        try {
            int count = KuwoDownloadManager.list(this).size();
            downloadSubtitle.setText(count > 0 ? count + " 首已下载歌曲" : "已下载的音乐");
        } catch (Throwable ignored) {
        }
    }
}
