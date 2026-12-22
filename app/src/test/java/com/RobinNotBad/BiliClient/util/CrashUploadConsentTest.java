package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.*;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.lang.reflect.Field;
import java.net.Proxy;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class)
public class CrashUploadConsentTest {
    private static final String KEY = SharedPreferencesUtil.CRASH_REPORT_ENABLE;
    private Context context;
    private SharedPreferences prefs;
    private SharedPreferences previous;
    private Field client;
    private Object previousClient;
    private final AtomicBoolean canceled = new AtomicBoolean();
    private final AtomicInteger posts = new AtomicInteger();

    @Before public void setUp() throws Exception {
        context = ApplicationProvider.getApplicationContext();
        previous = SharedPreferencesUtil.sharedPreferences;
        prefs = context.getSharedPreferences("crash-upload-consent", Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = prefs;
        client = CrashUploader.class.getDeclaredField("client");
        client.setAccessible(true);
        previousClient = client.get(null);
        installFake(() -> {}, 200);
    }

    @After public void tearDown() throws Exception {
        SharedPreferencesUtil.sharedPreferences = previous;
        client.set(null, previousClient);
    }

    @Test public void freshInstallEnablesBothUploads() throws Exception {
        JSONObject report = new JSONObject();
        assertTrue(CrashReportUtil.isEnabled());
        assertTrue(CrashReportUtil.isUsageStatsEnabled());
        assertTrue(CrashUploader.submit(context, report));
        assertTrue(CrashUploader.postUsageStats(context, report));
        assertEquals(2, posts.get());
    }

    @Test public void upgradeIgnoresOldSwitchesButKeepsNewOptOut() throws Exception {
        JSONObject report = new JSONObject();
        prefs.edit().putBoolean("crash_report_enable", false)
                .putBoolean("crash_report_opt_in", false)
                .putBoolean("crash_report_notice_121", true)
                .putBoolean("usage_stats_enable", false)
                .putBoolean("usage_stats_opt_in", false).commit();
        assertTrue(CrashReportUtil.isUsageStatsEnabled());
        assertTrue(CrashReportUtil.isEnabled());
        prefs.edit().putBoolean(KEY, false).commit();
        assertFalse(CrashUploader.submit(context, report));
        prefs.edit().putBoolean(SharedPreferencesUtil.USAGE_STATS_ENABLE, false)
                .putBoolean("usage_stats_enable", true)
                .putBoolean("usage_stats_opt_in", true).commit();
        assertFalse(CrashUploader.postUsageStats(context, report));
        assertEquals(0, posts.get());
        assertEquals(0, CrashUploader.pendingCount(context));
    }

    @Test public void settingsImportAndMalformedPreferenceCannotGrantConsent() throws Exception {
        prefs.edit().putBoolean(KEY, false).putBoolean(SharedPreferencesUtil.USAGE_STATS_ENABLE, false).commit();
        JSONObject backup = new JSONObject().put(KEY, true)
                .put(SharedPreferencesUtil.USAGE_STATS_ENABLE, true)
                .put(CrashReportUtil.KEY_NOTICE_SHOWN, true);
        assertEquals(0, SettingsBackupUtil.importFromJson(backup.toString()));
        assertFalse(prefs.contains(CrashReportUtil.KEY_NOTICE_SHOWN));
        assertFalse(CrashReportUtil.isEnabled());
        assertFalse(CrashReportUtil.isUsageStatsEnabled());
        prefs.edit().putString(KEY, "true")
                .putString(SharedPreferencesUtil.USAGE_STATS_ENABLE, "true").commit();
        assertFalse(CrashReportUtil.isEnabled());
        assertFalse(CrashReportUtil.isUsageStatsEnabled());
    }

    @Test public void statisticsAndCrashSwitchesAreIndependent() throws Exception {
        JSONObject report = new JSONObject();
        prefs.edit().putBoolean(KEY, false).putBoolean(SharedPreferencesUtil.USAGE_STATS_ENABLE, true).commit();
        assertTrue(CrashUploader.postUsageStats(context, report));
        assertFalse(CrashUploader.submit(context, report));
        assertEquals(1, posts.get());

        prefs.edit().putBoolean(SharedPreferencesUtil.USAGE_STATS_ENABLE, false)
                .putBoolean(KEY, true).commit();
        assertFalse(CrashUploader.postUsageStats(context, report));
        assertTrue(CrashUploader.submit(context, report));
        assertEquals(2, posts.get());
    }

    @Test public void disabledBeforeNoticeBlocksEveryEntryAndRetainsQueuedFile() throws Exception {
        JSONObject report = new JSONObject().put("type", "java");
        File queued = CrashUploader.enqueue(context, report);
        assertNotNull(queued);
        prefs.edit().putBoolean(KEY, false).commit();
        assertFalse(CrashReportUtil.isEnabled());

        CrashUploader.flushPending(context);
        assertFalse(CrashUploader.tryUpload(context, report, queued));
        assertFalse(CrashUploader.submit(context, report));
        assertFalse(CrashUploader.post(context, CrashUploader.PROXY_ENDPOINT, report));

        assertEquals(0, posts.get());
        assertTrue(queued.isFile());
        assertEquals(1, CrashUploader.pendingCount(context));
        assertFalse(new File(queued.getPath() + ".fail").exists());
    }

    @Test public void disablingDuringProxyAttemptDoesNotRetryOrPenalizeTheQueue() throws Exception {
        // Start with explicit consent so this still exercises cancellation of an actual in-flight call.
        CrashReportUtil.setEnabled(context, true);
        installFake(() -> CrashReportUtil.setEnabled(context, false), 503);
        File queued = CrashUploader.enqueue(context, new JSONObject().put("type", "java"));
        assertNotNull(queued);
        CrashUploader.flushPending(context);

        assertEquals(1, posts.get());
        assertTrue(canceled.get());
        assertTrue(queued.isFile());
        assertFalse(new File(queued.getPath() + ".fail").exists());

        installFake(() -> {}, 200);
        CrashReportUtil.setEnabled(context, true);
        CrashUploader.flushPending(context);
        assertEquals(2, posts.get());
        assertFalse(queued.exists());
    }

    @Test public void unavailablePreferencesFailClosed() {
        SharedPreferencesUtil.sharedPreferences = null;
        assertFalse(CrashReportUtil.isEnabled());
        assertFalse(CrashUploader.post(context, CrashUploader.PROXY_ENDPOINT, new JSONObject()));
        assertEquals(0, posts.get());
    }

    private void installFake(Runnable onPost, int status) throws IllegalAccessException {
        client.set(null, new OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
                .addInterceptor(chain -> {
                    assertEquals("POST", chain.request().method());
                    posts.incrementAndGet();
                    onPost.run();
                    canceled.set(chain.call().isCanceled());
                    return new Response.Builder().request(chain.request())
                            .protocol(Protocol.HTTP_1_1).code(status).message("test")
                            .body(ResponseBody.create(null, "")).build();
                }).build());
    }
}
