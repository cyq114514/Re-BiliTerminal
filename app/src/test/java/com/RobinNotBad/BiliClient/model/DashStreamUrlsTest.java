package com.RobinNotBad.BiliClient.model;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 33, application = android.app.Application.class)
public class DashStreamUrlsTest {
    private static final String CAMEL = "https://upos-sz-one.bilivideo.com/resource.m4s?sig=a%2Bb%2F";
    private static final String SECOND = "https://upos-sz-two.bilivideo.com/resource.m4s?sig=b%2Bc&tag=Z";
    private static final String THIRD = "https://other.example.org/resource.m4s?x=1";

    @Test public void emptyCamelDoesNotSwallowSnakeBackupOrBase() throws Exception {
        JSONObject entry = new JSONObject()
                .put("baseUrl", "").put("base_url", CAMEL)
                .put("backupUrl", new JSONArray()).put("backup_url", new JSONArray().put(SECOND));
        DashVideoStream video = DashVideoStream.fromJson(entry);
        DashAudioStream audio = DashAudioStream.fromJson(entry);
        assertEquals(CAMEL, video.baseUrl);
        assertEquals(CAMEL, audio.baseUrl);
        assertEquals(Collections.singletonList(SECOND), video.backupUrl);
        assertEquals(Collections.singletonList(SECOND), audio.backupUrl);
    }

    @Test public void mixedAliasesKeepDistinctSignedUrlsInTheOriginalOrder() throws Exception {
        JSONObject entry = new JSONObject()
                .put("baseUrl", CAMEL).put("base_url", THIRD)
                .put("backupUrl", new JSONArray().put(CAMEL).put(SECOND).put(CAMEL))
                .put("backup_url", new JSONArray().put(SECOND).put(THIRD));
        DashVideoStream video = DashVideoStream.fromJson(entry);
        DashAudioStream audio = DashAudioStream.fromJson(entry);
        assertEquals(CAMEL, video.baseUrl);
        assertEquals(CAMEL, audio.baseUrl);
        assertEquals(Arrays.asList(CAMEL, SECOND, THIRD), video.backupUrl);
        assertEquals(Arrays.asList(CAMEL, SECOND, THIRD), audio.backupUrl);
    }

    @Test public void oneAliasAndAbsentFieldsKeepWorking() throws Exception {
        DashVideoStream camel = DashVideoStream.fromJson(new JSONObject()
                .put("id", 80).put("codecid", 7).put("baseUrl", CAMEL)
                .put("backupUrl", new JSONArray().put(SECOND)));
        assertEquals(80, camel.id);
        assertEquals(7, camel.codecid);
        assertEquals(CAMEL, camel.baseUrl);
        assertEquals(Collections.singletonList(SECOND), camel.backupUrl);
        DashAudioStream snake = DashAudioStream.fromJson(new JSONObject()
                .put("id", 30280).put("codecs", "mp4a.40.2").put("base_url", SECOND)
                .put("backup_url", new JSONArray().put(THIRD)));
        assertEquals(30280, snake.id);
        assertEquals("mp4a.40.2", snake.codecs);
        assertEquals(SECOND, snake.baseUrl);
        assertEquals(Collections.singletonList(THIRD), snake.backupUrl);
        assertTrue(DashAudioStream.fromJson(new JSONObject()).backupUrl.isEmpty());
    }
}
