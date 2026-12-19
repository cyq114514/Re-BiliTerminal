package com.RobinNotBad.BiliClient.source;
import android.content.SharedPreferences;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import com.RobinNotBad.BiliClient.source.model.SourceInfo;
import com.RobinNotBad.BiliClient.util.SettingsBackupUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.util.Collections;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class SourceCatalogRestoreDeviceTest {
    @Test public void restoreImmediatelyReplacesCachedCatalogAndHonorsEmptyList() throws Exception {
        SharedPreferences sp=SharedPreferencesUtil.getSharedPreferences();
        String key="third_sources_v1", seeded="third_sources_seeded_v1";
        String beforeSnapshot=sp.getString("__backup_types",null);
        String before=sp.getString(key,null); boolean hadSeed=sp.contains(seeded), seed=sp.getBoolean(seeded,false);
        try {
            SourceInfo old=new SourceInfo();old.name="fixture-old";old.id="old";old.rawConfig="{}";
            SourceStore.save(Collections.singletonList(old));assertEquals("old",SourceStore.load().get(0).id);
            JSONObject record=new JSONObject().put("name","fixture-new").put("id","new").put("rawConfig","{}")
                    .put("enabled",false).put("tier",7);
            JSONObject backup=new JSONObject().put(key,new JSONArray().put(record).toString()).put(seeded,true);
            assertTrue(SettingsBackupUtil.importFromJson(backup.toString())>0);
            SourceInfo restored=SourceStore.load().get(0);assertEquals("new",restored.id);
            assertFalse(restored.enabled);assertEquals(7,restored.tier);
            assertTrue(SettingsBackupUtil.importFromJson(new JSONObject().put(key,"[]").toString())>0);
            assertTrue(SourceStore.load().isEmpty());assertTrue(sp.getBoolean(seeded,false));
            assertEquals(-1,SettingsBackupUtil.importFromJson(new JSONObject().put(key,1).toString()));
            assertTrue(SourceStore.load().isEmpty());
        } finally {
            SharedPreferences.Editor e=sp.edit();
            if(beforeSnapshot==null) e.remove("__backup_types"); else e.putString("__backup_types",beforeSnapshot);
            if(before==null)e.remove(key);else e.putString(key,before);
            if(hadSeed)e.putBoolean(seeded,seed);else e.remove(seeded);
            e.commit();SourceStore.invalidateCache();SourceManager.get().resetCatalogState();
        }
    }
}
