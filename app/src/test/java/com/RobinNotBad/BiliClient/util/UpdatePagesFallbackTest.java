package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.*;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.model.UpdateInfo;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.IOException;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class)
public class UpdatePagesFallbackTest {
    private static final String API = "https://api.github.com/repos/"
            + UpdateManager.REPO_OWNER_SLASH_NAME + "/releases/latest";
    private final List<String> requests = new ArrayList<>();
    private final Map<String, String> responses = new HashMap<>();
    private final Map<Field, Object> previous = new HashMap<>();
    private SharedPreferences previousPrefs;

    @Before public void setUp() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        previousPrefs = SharedPreferencesUtil.sharedPreferences;
        SharedPreferencesUtil.sharedPreferences = context.getSharedPreferences("pages-test", Context.MODE_PRIVATE);
        SharedPreferencesUtil.sharedPreferences.edit().clear().commit();
        OkHttpClient fake = new OkHttpClient.Builder().addInterceptor(chain -> {
            String url = chain.request().url().toString();
            requests.add(url);
            String payload = responses.get(url);
            return new Response.Builder().request(chain.request()).message("test")
                    .protocol(Protocol.HTTP_1_1).code(payload == null ? 503 : 200)
                    .body(ResponseBody.create(null, payload == null ? "" : payload)).build();
        }).build();
        replaceField("metadataClient", fake);
        replaceField("shortProbeClient", fake);
        replaceField("cachedInfo", null);
    }

    @After public void tearDown() throws Exception {
        SharedPreferencesUtil.sharedPreferences = previousPrefs;
        for (Map.Entry<Field, Object> entry : previous.entrySet()) entry.getKey().set(null, entry.getValue());
    }

    @Test public void healthyLiveSourceWinsOverOutdatedSnapshot() throws Exception {
        responses.put(UpdateManager.UPDATE_JSON_URL, metadata("1.5.2", 20261214, "release.apk"));
        responses.put(UpdateManager.PAGES_UPDATE_JSON_URL, metadata("1.5.0", 20261212, "release.apk"));

        UpdateInfo info = UpdateManager.fetchLatestFromConfiguredSources(null);
        assertEquals("1.5.2", info.versionName);
        assertFalse(requests.contains(UpdateManager.PAGES_UPDATE_JSON_URL));
        assertTrue(info.apkUrl.endsWith("/releases/download/v1.5.2/release.apk"));
    }

    @Test public void unavailableLiveSourcesFallBackToTagPinnedPagesAsset() throws Exception {
        responses.put(UpdateManager.PAGES_UPDATE_JSON_URL, metadata("1.5.1", 20261213, "release.apk"));
        UpdateInfo info = UpdateManager.fetchLatestFromConfiguredSources(null);

        assertEquals("1.5.1", info.versionName);
        assertEquals(20261213, info.versionCode);
        assertEquals(123456, info.size);
        assertTrue(info.apkUrl.endsWith("/releases/download/v1.5.1/release.apk"));
        assertTrue(requests.indexOf(API) < requests.indexOf(UpdateManager.PAGES_UPDATE_JSON_URL));
        assertEquals(UpdateManager.PAGES_UPDATE_JSON_URL, requests.get(requests.size() - 1));
    }

    @Test public void partialLiveApiMetadataDoesNotHidePages() throws Exception {
        responses.put(API, "{\"tag_name\":\"v1.5.2\",\"assets\":[]}");
        responses.put(UpdateManager.PAGES_UPDATE_JSON_URL, metadata("1.5.1", 20261213, "release.apk"));
        assertEquals("1.5.1", UpdateManager.fetchLatestFromConfiguredSources(null).versionName);
    }

    @Test public void liveApiAssetDigestIsRetainedWithoutReleaseComment() throws Exception {
        String digest = "7".repeat(64);
        JSONObject asset = new JSONObject().put("name", "release.apk")
                .put("browser_download_url", "https://github.com/" + UpdateManager.REPO_OWNER_SLASH_NAME
                        + "/releases/download/v1.5.2/release.apk")
                .put("digest", "sha256:" + digest);
        responses.put(API, new JSONObject().put("tag_name", "v1.5.2")
                .put("assets", new JSONArray().put(asset)).toString());
        assertEquals(digest, UpdateManager.fetchLatestFromConfiguredSources(null).sha256);
        assertFalse(requests.contains(UpdateManager.PAGES_UPDATE_JSON_URL));
    }

    @Test public void explicitMirrorSelectionDoesNotUseEitherWebsite() throws Exception {
        UpdateManager.setOfficialFirstEnabled(false);
        String mirror = "https://mirror.example.com/";
        UpdateManager.setMirrorPrefix(mirror);
        responses.put(mirror + UpdateManager.UPDATE_JSON_URL, metadata("1.5.2", 20261214, "release.apk"));

        assertTrue(UpdateManager.fetchLatestFromConfiguredSources(null).apkUrl.startsWith(mirror));
        assertEquals(2, requests.size());
        assertFalse(requests.contains(UpdateManager.OFFICIAL_UPDATE_JSON_URL));
        assertFalse(requests.contains(UpdateManager.PAGES_UPDATE_JSON_URL));
    }

    @Test public void snapshotWithoutInstallableAssetOrIntegrityIsRejected() throws Exception {
        for (String bad : new String[]{
                metadata("1.5.1", 20261213, "../release.apk"),
                metadata("1.5.1", 20261213, "release-unsigned.apk"),
                new JSONObject(metadata("1.5.1", 20261213, "release.apk")).put("size", -1).toString()
        }) {
            responses.put(UpdateManager.PAGES_UPDATE_JSON_URL, bad);
            assertThrows(IOException.class, () -> UpdateManager.fetchLatestFromConfiguredSources(null));
        }
    }

    @Test public void labBlocksUpdateChecksAndDownloadsWithoutNetwork() {
        assertThrows(IOException.class, () -> UpdateManager.fetchLatest());
        assertThrows(IOException.class, () -> UpdateManager.downloadApk(null, null, null));
        assertTrue(requests.isEmpty());
    }

    private void replaceField(String name, Object value) throws Exception {
        Field field = UpdateManager.class.getDeclaredField(name);
        field.setAccessible(true);
        previous.put(field, field.get(null));
        field.set(null, value);
    }

    private static String metadata(String version, long code, String asset) throws Exception {
        return new JSONObject().put("versionName", version).put("versionCode", code)
                .put("fileName", asset).put("size", 123456).toString();
    }
}
