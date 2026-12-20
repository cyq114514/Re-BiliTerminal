package com.RobinNotBad.BiliClient.source;
import android.content.SharedPreferences;
import androidx.test.core.app.ApplicationProvider;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import com.RobinNotBad.BiliClient.source.model.SourceInfo;
import com.RobinNotBad.BiliClient.util.SettingsBackupUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.util.Collections;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=33)
public class SourceCatalogRestoreTest {
    @Test public void importRejectsFutureRuleAndDoesNotEchoInvalidContent() {
        String future="{\"factoryId\":\"web-selector\",\"version\":99,\"arguments\":{\"name\":\"sample\"}}";
        SourceSubscriptions.Parsed parsed=SourceSubscriptions.parse(future);
        assertFalse(parsed.ok());assertEquals(1,parsed.skippedUnsupported);
        assertFalse(SourceSubscriptions.parse("not-json-sensitive-marker").error.contains("sensitive-marker"));
    }
    @Test public void restoreImmediatelyReplacesCachedCatalogAndHonorsEmptyList() throws Exception {
        SharedPreferences saved=SharedPreferencesUtil.getSharedPreferences();
        SharedPreferences sp=((android.content.Context)ApplicationProvider.getApplicationContext()).getSharedPreferences("rewrite-fixture",0);
        SharedPreferencesUtil.sharedPreferences=sp; SourceStore.invalidateCache();
        String key="third_sources_v1", seeded="third_sources_seeded_v1";
        String before=sp.getString(key,null); boolean hadSeed=sp.contains(seeded), seed=sp.getBoolean(seeded,false);
        try {
            SourceInfo old=new SourceInfo();old.name="fixture-old";old.id="old";old.rawConfig="{}";
            SourceStore.save(Collections.singletonList(old));assertEquals("old",SourceStore.load().get(0).id);
            JSONObject record=new JSONObject().put("name","fixture-new").put("id","new").put("rawConfig","{}")
                    .put("enabled",false).put("tier",7);
            java.util.Map<String, ?> original=sp.getAll();
            for (String broken : new String[]{"[null]", "[{}]", "[]trailing",
                    new JSONArray().put(record).put(new JSONObject().put("name","broken")
                            .put("rawConfig",JSONObject.NULL)).toString()}) {
                JSONObject bad=new JSONObject().put(key,broken).put(seeded,true).put("dpi",1.8);
                assertEquals(-1,SettingsBackupUtil.importFromJson(bad.toString()));
                assertEquals(original,sp.getAll());
                assertEquals("old",SourceStore.load().get(0).id);
            }
            JSONObject backup=new JSONObject().put(key,new JSONArray().put(record).toString()).put(seeded,true);
            assertTrue(SettingsBackupUtil.importFromJson(backup.toString())>0);
            SourceInfo restored=SourceStore.load().get(0);assertEquals("new",restored.id);
            assertFalse(restored.enabled);assertEquals(7,restored.tier);
            SourceInfo update=new SourceInfo();update.name="fixture-new";update.id="new";update.rawConfig="{\"fixture\":true}";
            update.tier=0; update.enabled=true; assertEquals(0,SourceStore.upsert(Collections.singletonList(update)));
            assertFalse(SourceStore.load().get(0).enabled);assertEquals(7,SourceStore.load().get(0).tier);
            assertTrue(SettingsBackupUtil.importFromJson(new JSONObject().put(key,"[]").toString())>0);
            assertTrue(SourceStore.load().isEmpty());assertTrue(sp.getBoolean(seeded,false));
            assertEquals(-1,SettingsBackupUtil.importFromJson(new JSONObject().put(key,1).toString()));
            assertTrue(SourceStore.load().isEmpty());
        } finally {
            SharedPreferences.Editor e=sp.edit();
            if(before==null)e.remove(key);else e.putString(key,before);
            if(hadSeed)e.putBoolean(seeded,seed);else e.remove(seeded);
            e.commit();SharedPreferencesUtil.sharedPreferences=saved;SourceStore.invalidateCache();SourceManager.get().resetCatalogState();
        }
    }
}
