package com.RobinNotBad.BiliClient.model;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.helper.sql.DownloadSqlHelper;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.io.File;
import java.util.Map;

/**
 * 第三方源直链缓存（download_type=third_mp4）的数据契约。
 *
 * <p>钉住三件事：①只有 third_mp4 走直链分支，B 站类型不能被误判；②请求头用
 * {@code SourceMedia.headersForIntent()} 的扁平格式存取，往返不丢键；③download.db v6
 * 的建表语句确实带 media_url / media_headers 两列（老库的逐列 ALTER 无法在单测里
 * 伪造 v5 库，那条路径靠真机升级验证）。
 */
@RunWith(RobolectricTestRunner.class)
public class DownloadThirdCacheTest {

    @Test
    public void onlyThirdMp4UsesDirectBranch() {
        DownloadSection third = new DownloadSection();
        third.downloadType = "third_mp4";
        assertTrue(third.isThirdDirect());

        DownloadSection ugc = new DownloadSection();
        ugc.downloadType = "video";
        assertFalse("普通视频不能走第三方直链分支", ugc.isThirdDirect());

        DownloadSection pgc = new DownloadSection();
        pgc.downloadType = "video_pgc";
        assertFalse(pgc.isThirdDirect());
    }

    @Test
    public void headersRoundTrip() {
        DownloadSection section = new DownloadSection();
        section.downloadType = "third_mp4";
        section.mediaHeaders = "Referer\u0001https://example.com/play/1\n"
                + "User-Agent\u0001Mozilla/5.0 test\n"
                + "Cookie\u0001sid=abc";

        Map<String, String> headers = section.mediaHeaderMap();
        assertEquals(3, headers.size());
        assertEquals("https://example.com/play/1", headers.get("Referer"));
        assertEquals("Mozilla/5.0 test", headers.get("User-Agent"));
        assertEquals("sid=abc", headers.get("Cookie"));
    }

    @Test
    public void emptyHeadersFallBackToEmptyMap() {
        DownloadSection section = new DownloadSection();
        assertTrue("老库没有这两个字段时必须返回空 Map（下载回退默认头）",
                section.mediaHeaderMap().isEmpty());
    }

    @Test
    public void episodeNumberParsedFromChildName() {
        //第三方条目没有 cid/ep，弹幕匹配只能靠集名里的数字；解析不出的走第 1 集
        assertEquals(12, withChild("第12话").episodeNumber());
        assertEquals(1, withChild("第01集").episodeNumber());
        assertEquals(3, withChild("03").episodeNumber());
        assertEquals(0, withChild("HD中字").episodeNumber());
        assertEquals(0, withChild("").episodeNumber());
    }

    // ---------------------------------------------------------- 封面落盘位置

    /**
     * 「缓存」页只读「作品目录/cover.png」，第三方单集的媒体目录多一层「集」：
     * 封面必须提到作品目录，否则视频能列出但卡片永远是占位图。
     */
    @Test
    public void thirdSingleCoverTargetsWorkDirectory() {
        File root = new File(System.getProperty("java.io.tmpdir"), "bili-cover-test");
        File mediaDir = new File(new File(root, "作品A"), "第01话");

        for (String type : new String[]{"third_mp4", "third_hls"}) {
            DownloadSection third = new DownloadSection();
            third.type = "video_single";
            third.downloadType = type;
            third.title = "作品A";
            third.child = "第01话";

            assertEquals(type + " 的封面应落在作品目录",
                    new File(new File(root, "作品A"), "cover.png"), third.coverFile(mediaDir));
        }
    }

    @Test
    public void thirdSingleWithoutChildKeepsMediaDirectory() {
        File root = new File(System.getProperty("java.io.tmpdir"), "bili-cover-test");
        File mediaDir = new File(root, "剧场版");

        DownloadSection third = new DownloadSection();
        third.type = "video_single";
        third.downloadType = "third_mp4";
        third.child = "";

        assertEquals(new File(mediaDir, "cover.png"), third.coverFile(mediaDir));
    }

    @Test
    public void ugcCoverKeepsMediaDirectory() {
        File root = new File(System.getProperty("java.io.tmpdir"), "bili-cover-test");
        File mediaDir = new File(root, "普通视频");

        DownloadSection ugc = new DownloadSection();
        ugc.type = "video_single";
        ugc.downloadType = "video";
        ugc.child = "";

        assertEquals(new File(mediaDir, "cover.png"), ugc.coverFile(mediaDir));
    }

    private static DownloadSection withChild(String child) {
        DownloadSection section = new DownloadSection();
        section.child = child;
        return section;
    }

    @Test
    public void databaseHasThirdCacheColumns() {
        Context context = ApplicationProvider.getApplicationContext();
        DownloadSqlHelper helper = new DownloadSqlHelper(context);
        SQLiteDatabase db = helper.getWritableDatabase();
        boolean hasUrl = false;
        boolean hasHeaders = false;
        Cursor cursor = db.rawQuery("PRAGMA table_info(download)", null);
        try {
            while (cursor.moveToNext()) {
                String name = cursor.getString(cursor.getColumnIndex("name"));
                if ("media_url".equals(name)) hasUrl = true;
                if ("media_headers".equals(name)) hasHeaders = true;
            }
        } finally {
            cursor.close();
            db.close();
        }
        assertTrue("download.db 缺 media_url 列", hasUrl);
        assertTrue("download.db 缺 media_headers 列", hasHeaders);
    }
}
