package com.RobinNotBad.BiliClient.helper.sql;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import androidx.annotation.Nullable;

import com.RobinNotBad.BiliClient.util.MsgUtil;

public class DownloadSqlHelper extends SQLiteOpenHelper {

    /** Prefer the explicitly retried row, then an interrupted or waiting task in FIFO order. */
    public static android.database.Cursor nextTask(SQLiteDatabase db, long preferred) {
        if (preferred >= 0) {
            android.database.Cursor cursor = db.rawQuery(
                    "select * from download where id=? and state!=? limit 1",
                    new String[]{String.valueOf(preferred), "error"});
            if (cursor.getCount() > 0) return cursor;
            cursor.close();
        }
        return db.rawQuery("select * from download where state!=? order by id limit 1",
                new String[]{"error"});
    }

    public static int requeue(SQLiteDatabase db, long id) {
        android.content.ContentValues row = new android.content.ContentValues();
        row.put("state", "none");
        return db.update("download", row, "id=?", new String[]{String.valueOf(id)});
    }

    public static int countFailed(SQLiteDatabase database) {
        try (android.database.Cursor rows = database.rawQuery(
                "select count(*) from download where state=?", new String[]{"error"})) {
            return rows.moveToFirst() ? rows.getInt(0) : 0;
        }
    }
    public DownloadSqlHelper(@Nullable Context context) {
        super(context, "download.db", null, 6);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("create table download(id INTEGER primary key autoincrement," +
                "type TEXT," +
                "state TEXT," +
                "aid BIGINT," +
                "cid BIGINT," +
                "qn INTEGER," +
                "title TEXT," +
                "child TEXT," +
                "cover TEXT," +
                "download_type TEXT DEFAULT 'video'," + // 下载类型：video / audio_only / video_dash / video_pgc
                "audio_url TEXT," + // 音频流URL
                "epid BIGINT DEFAULT 0," + // 番剧剧集 id（pgc/player/web/v2/playurl 按集定位）
                "season_id BIGINT DEFAULT 0," +
                "season_type INTEGER DEFAULT 0," + // 国创/电视剧等分区取流必须带真实值
                //v6：第三方源直链缓存（download_type=third_mp4）。B 站条目这两列为空，语义不变
                "media_url TEXT," + // 源站直链（几小时过期，失败只能重新解析）
                "media_headers TEXT)"); // 源站请求头，SourceMedia.headersForIntent() 的扁平串
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion >= newVersion) return;
        try {
            //逐级迁移：任何旧版本升上来都先尝试 ALTER 补列，保住历史下载记录；
            //只有表结构异常（ALTER 失败，如列已存在/表损坏）才降级重建
            if (oldVersion < 4) {
                try {
                    db.execSQL("ALTER TABLE download ADD COLUMN download_type TEXT DEFAULT 'video'");
                    db.execSQL("ALTER TABLE download ADD COLUMN audio_url TEXT");
                } catch (Throwable e) {
                    db.execSQL("drop table if exists download");
                    onCreate(db);
                }
            }
            //v4 → v5（番剧缓存）：三列逐条独立 ALTER，某列已存在只跳过这一列，
            //绝不 drop table —— 用户几十条历史下载记录比一次表结构修正重要得多。
            if (oldVersion < 5) {
                try {
                    db.execSQL("ALTER TABLE download ADD COLUMN epid BIGINT DEFAULT 0");
                } catch (Throwable ignored) {
                }
                try {
                    db.execSQL("ALTER TABLE download ADD COLUMN season_id BIGINT DEFAULT 0");
                } catch (Throwable ignored) {
                }
                try {
                    db.execSQL("ALTER TABLE download ADD COLUMN season_type INTEGER DEFAULT 0");
                } catch (Throwable ignored) {
                }
            }
            //v5 → v6（第三方源直链缓存）：同样是逐列独立 ALTER，历史记录一条不动
            if (oldVersion < 6) {
                try {
                    db.execSQL("ALTER TABLE download ADD COLUMN media_url TEXT");
                } catch (Throwable ignored) {
                }
                try {
                    db.execSQL("ALTER TABLE download ADD COLUMN media_headers TEXT");
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable e) {
            MsgUtil.err(e);
        }
    }
}
