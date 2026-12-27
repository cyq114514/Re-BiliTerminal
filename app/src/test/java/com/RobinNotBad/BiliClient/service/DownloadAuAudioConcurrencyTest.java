package com.RobinNotBad.BiliClient.service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.helper.sql.DownloadSqlHelper;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/** AU 音频缓存并发入队：多次快速点击只允许产生一条下载记录。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class DownloadAuAudioConcurrencyTest {
    private static final String DB_NAME = "download.db";

    private Context context;
    private DownloadSqlHelper helper;
    private SQLiteDatabase db;

    @Before
    public void setUp() {
        context = ApplicationProvider.getApplicationContext();
        context.deleteDatabase(DB_NAME);
        helper = new DownloadSqlHelper(context);
        db = helper.getWritableDatabase();
    }

    @After
    public void tearDown() {
        if (helper != null) helper.close();
        context.deleteDatabase(DB_NAME);
    }

    @Test
    public void concurrentReservationsForSameAuInsertExactlyOneRow() throws Exception {
        final int threads = 8;
        final long auid = 770001L;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        final CyclicBarrier barrier = new CyclicBarrier(threads);
        List<Future<DownloadService.AuAudioReservation>> futures = new ArrayList<>();
        long insertedId = -1L;
        try {
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    barrier.await(3, TimeUnit.SECONDS);
                    return DownloadService.reserveAuAudioRow(db, auid, "晴天", "cover");
                }));
            }
            int inserted = 0;
            for (Future<DownloadService.AuAudioReservation> f : futures) {
                DownloadService.AuAudioReservation r = f.get(5, TimeUnit.SECONDS);
                if (r.inserted) {
                    inserted++;
                    insertedId = r.existingId;
                } else {
                    assertTrue("existing reservation must point to the winning row", r.existingId > 0);
                }
            }
            assertEquals("exactly one concurrent click may insert", 1, inserted);
            assertTrue("inserted row id must be returned", insertedId > 0);
            for (Future<DownloadService.AuAudioReservation> f : futures) {
                DownloadService.AuAudioReservation r = f.get(1, TimeUnit.SECONDS);
                assertEquals("all losing reservations must see winner id", insertedId, r.existingId);
                if (!r.inserted) assertEquals("none", r.existingState);
            }
        } finally {
            pool.shutdownNow();
        }

        try (Cursor count = db.rawQuery(
                "select count(*) from download where aid=? and cid=0 and download_type='au_audio'",
                new String[]{String.valueOf(auid)})) {
            assertTrue(count.moveToFirst());
            assertEquals(1, count.getInt(0));
        }
        try (Cursor row = db.rawQuery(
                "select id,type,state,qn,title,download_type from download where aid=? and cid=0",
                new String[]{String.valueOf(auid)})) {
            assertTrue(row.moveToFirst());
            assertEquals(insertedId, row.getLong(0));
            assertEquals("video_single", row.getString(1));
            assertEquals("none", row.getString(2));
            assertEquals(0, row.getInt(3));
            assertEquals("晴天", row.getString(4));
            assertEquals("au_audio", row.getString(5));
            assertFalse("only one row must exist", row.moveToNext());
        }
    }

    @Test
    public void sequentialReservationReusesExistingRowAndState() {
        long auid = 770002L;
        DownloadService.AuAudioReservation first =
                DownloadService.reserveAuAudioRow(db, auid, "第二首", "cover");
        assertTrue(first.inserted);
        db.execSQL("update download set state='error' where id=?", new Object[]{first.existingId});

        DownloadService.AuAudioReservation second =
                DownloadService.reserveAuAudioRow(db, auid, "第二首", "cover");
        assertFalse(second.inserted);
        assertEquals(first.existingId, second.existingId);
        assertEquals("error", second.existingState);
        try (Cursor count = db.rawQuery("select count(*) from download where aid=? and cid=0",
                new String[]{String.valueOf(auid)})) {
            assertTrue(count.moveToFirst());
            assertEquals(1, count.getInt(0));
        }
    }
}
