package com.RobinNotBad.BiliClient.service;

import android.app.Application;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.helper.sql.DownloadSqlHelper;
import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class)
public class FavoriteBatchEnqueueTest {
    private final ThreadLocal<Boolean> atCachePreflight = new ThreadLocal<>();
    private final CyclicBarrier bothWriters = new CyclicBarrier(2);
    private final AtomicInteger observed = new AtomicInteger();
    private Context app, oldContext;
    private SharedPreferences oldPrefs;
    private DownloadSqlHelper helper, oldHelper;
    private SQLiteDatabase db;
    private boolean oldStarted;

    @Before public void setUp() {
        app = ApplicationProvider.getApplicationContext();
        oldContext = BiliTerminal.context;
        oldPrefs = SharedPreferencesUtil.sharedPreferences;
        oldStarted = DownloadService.started;
        oldHelper = ReflectionHelpers.getStaticField(DownloadService.class, "downloadDbHelper");
        helper = new DownloadSqlHelper(app);
        db = helper.getWritableDatabase();
        ReflectionHelpers.setStaticField(DownloadService.class, "downloadDbHelper", helper);
        // No real service, account, media or network request. Only the queue is under test.
        DownloadService.started = true;
        SharedPreferencesUtil.sharedPreferences = app.getSharedPreferences("queue-test", 0);
        SharedPreferencesUtil.sharedPreferences.edit()
                .putString("save_path_video", app.getCacheDir().getAbsolutePath())
                .putBoolean("save_ban_gallery", false).commit();
        BiliTerminal.context = new ContextWrapper(app) {
            @Override public String getPackageName() {
                if (Boolean.TRUE.equals(atCachePreflight.get())) {
                    atCachePreflight.remove();
                    observed.incrementAndGet();
                    // FileUtil resolves the destination before insertion. Release both callers
                    // here, without sleeps or holding a database lock in the test itself.
                    try {
                        bothWriters.await(10, TimeUnit.SECONDS);
                    } catch (Exception e) {
                        throw new AssertionError("Both batch writers must reach cache preflight", e);
                    }
                }
                return super.getPackageName();
            }
        };
    }

    @After public void tearDown() {
        BiliTerminal.context = oldContext;
        SharedPreferencesUtil.sharedPreferences = oldPrefs;
        DownloadService.started = oldStarted;
        ReflectionHelpers.setStaticField(DownloadService.class, "downloadDbHelper", oldHelper);
        helper.close();
    }

    private static VideoCard card(long cid) {
        return new VideoCard("synthetic-" + cid, "", "", "", 10L, "", Long.valueOf(cid));
    }

    private int addFromFavorite(String format) {
        atCachePreflight.set(true);
        try {
            return DownloadService.startDownloadBatchSync(
                    Collections.singletonList(card(20)), 16, format, 1);
        } finally {
            atCachePreflight.remove();
        }
    }

    @Test public void concurrentFavoriteActionsClaimExactlyOneQueueRow() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> audio = pool.submit(() -> addFromFavorite("audio_only"));
            Future<Integer> video = pool.submit(() -> addFromFavorite("video"));
            int audioAdded = audio.get(30, TimeUnit.SECONDS);
            int videoAdded = video.get(30, TimeUnit.SECONDS);
            assertEquals(2, observed.get());
            try (Cursor rows = db.rawQuery("select download_type,state,title from download where aid=10 and cid=20", null)) {
                assertEquals("Duplicate queue rows for the same aid+cid", 1, rows.getCount());
                assertEquals("Only the winning request reports an addition", 1, audioAdded + videoAdded);
                assertTrue(rows.moveToFirst());
                assertEquals(audioAdded == 1 ? "audio_only" : "video", rows.getString(0));
                assertEquals("none", rows.getString(1));
                assertEquals("synthetic-20", rows.getString(2));
            }
        } finally {
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(15, TimeUnit.SECONDS));
        }
    }

    @Test public void favoriteAuAudioKeepsItsTypeAndSharesTheQueueKey() {
        VideoCard au = card(0);
        au.type = "audio";
        assertEquals(0, DownloadService.startDownloadBatchSync(Collections.singletonList(au), 16, "video", 1));
        assertEquals(1, DownloadService.startDownloadBatchSync(Arrays.asList(au, au), 16, "audio_only", 0));
        try (Cursor rows = db.rawQuery("select download_type from download where aid=10 and cid=0", null)) {
            assertEquals(1, rows.getCount());
            assertTrue(rows.moveToFirst());
            assertEquals("au_audio", rows.getString(0));
        }
    }

    @Test public void failedRowsAreNotReplacedAndOnlyNewEpisodesCountTowardLimit() {
        db.execSQL("insert into download(aid,cid,state,qn,title) values(10,20,'error',80,'keep')");
        assertEquals(1, DownloadService.startDownloadBatchSync(
                Arrays.asList(card(20), card(21), card(22)), 16, "audio_only", 1));
        try (Cursor rows = db.rawQuery("select cid,state,qn,title from download where aid=10 order by cid", null)) {
            assertEquals(2, rows.getCount());
            assertTrue(rows.moveToFirst());
            assertEquals(20L, rows.getLong(0));
            assertEquals("error", rows.getString(1));
            assertEquals(80, rows.getInt(2));
            assertEquals("keep", rows.getString(3));
            assertTrue(rows.moveToNext());
            assertEquals(21L, rows.getLong(0));
            assertEquals("none", rows.getString(1));
        }
    }
}
