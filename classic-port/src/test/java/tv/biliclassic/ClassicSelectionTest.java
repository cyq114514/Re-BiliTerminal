package tv.biliclassic;

import java.lang.reflect.Method;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import tv.biliclassic.api.PlayerApi;
import static org.junit.Assert.*;

/** Deliberately use imported selectors, not a parallel implementation of those selectors. */
public final class ClassicSelectionTest {
    private static JSONObject stream(int qn, String codec) throws org.json.JSONException {
        return new JSONObject().put("id", qn).put("codecs", codec);
    }
    private static JSONObject pick(int qn, JSONObject... choices) throws Exception {
        Method choose = PlayerApi.class.getDeclaredMethod("selectDashVideoEntry", JSONArray.class, int.class);
        choose.setAccessible(true);
        JSONArray streams = new JSONArray();
        for (JSONObject v : choices) streams.put(v);
        return (JSONObject) choose.invoke(null, streams, qn);
    }
    @Test public void exact1080WinsEvenWhen720AndUhdAppearFirst() throws Exception {
        JSONObject hd = stream(80, "avc1.42c028");
        assertSame(hd, pick(80, stream(64, "avc1"), stream(120, "hev1"), hd));
        assertSame(hd, pick(80, stream(80, "hvc1.1"), hd, stream(80, "av01")));
    }
    @Test public void preferredCodecNeverOverridesQualityIdentity() throws Exception {
        JSONObject sixty = stream(116, "hev1");
        JSONObject high = stream(112, "avc1");
        assertSame(sixty, pick(116, high, sixty));
        assertSame(high, pick(112, sixty, high));
    }
    @Test public void serviceOmissionReturnsNearestLowerNotHighestOrFirst() throws Exception {
        JSONObject lower = stream(64, "avc1");
        assertSame(lower, pick(80, stream(112, "avc1"), stream(32, "avc1"), lower));
        assertSame(lower, pick(16, stream(112, "avc1"), lower));
        assertNull(pick(80));
    }
    @Test public void baseAndBackupFieldVariantsHaveUpstreamPriority() throws Exception {
        Method select = PlayerApi.class.getDeclaredMethod("dashUrl", JSONObject.class);
        select.setAccessible(true);
        JSONObject item = new JSONObject().put("backup_url", new JSONArray().put("backup1").put("backup2"));
        assertEquals("backup1", select.invoke(null, item));
        item.put("base_url", "base");
        assertEquals("base", select.invoke(null, item));
        item.put("baseUrl", "camel");
        assertEquals("camel", select.invoke(null, item));
    }
    @Test public void kitkatAudioExceptionUsesSecureBackupForUnusualPortOnly() throws Exception {
        Method select = PlayerApi.class.getDeclaredMethod("dashAudioUrl", JSONObject.class);
        select.setAccessible(true);
        String normal = "https://official.bilivideo.com/audio";
        JSONObject item = new JSONObject().put("baseUrl", "https://a.mcdn.bilivideo.cn:8082/audio")
                .put("backupUrl", new JSONArray().put("http://old.bilivideo.com/audio")
                        .put("https://video.bilivideo.com:8443/audio").put(normal));
        // Plain local JVM returns SDK 0, i.e. the old branch. The real SDK is tested separately.
        assertEquals(normal, select.invoke(null, item));
        item.put("baseUrl", "https://primary.bilivideo.com/audio");
        assertEquals("https://primary.bilivideo.com/audio", select.invoke(null, item));
    }
}
