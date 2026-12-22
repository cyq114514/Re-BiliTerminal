package qa.offline;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import com.RobinNotBad.BiliClient.util.SettingsBackupUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import java.io.File;
import org.json.JSONObject;

/** Public-directory export, local read, legacy import and process restart on an empty AVD only. */
public final class BackupProbe extends Instrumentation {
    private static final String CRASH = "crash_report_enabled_v2";
    private static final String USAGE = "usage_stats_enabled_v2";
    private String phase;

    @Override public void onCreate(Bundle args) {
        phase = args.getString("phase");
        start();
    }

    private static void require(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    @Override public void onStart() {
        waitForIdleSync();
        try {
            require("com.RobinNotBad.BiliClient.re.test".equals(getTargetContext().getPackageName()), "target");
            SharedPreferences p = SharedPreferencesUtil.getSharedPreferences();
            if ("fresh".equals(phase)) {
                require(!p.contains("cookies") && p.getLong("mid",0)==0, "expected no account");
                require(!SettingsBackupUtil.getExportFile().exists(), "unexpected existing file");
                require(p.edit().putBoolean(CRASH,false).putBoolean(USAGE,false)
                        .putFloat("dpi",1.0f).putLong("dynamic_update_baseline",7L).commit(), "seed");
                File out=SettingsBackupUtil.exportToFile(getTargetContext(),false);
                require(out!=null && out.isFile() && out.length()>0, "public export");
                require(out.getPath().endsWith("bilibili/备份/settings_backup.json"), "public path");
                String read=SettingsBackupUtil.readUri(getTargetContext(),Uri.fromFile(out));
                JSONObject doc=new JSONObject(read);
                JSONObject types=doc.getJSONObject("_types");
                require("f".equals(types.getString("dpi")) && "l".equals(types.getString("dynamic_update_baseline")), "metadata");
                for (String key:new String[]{CRASH,USAGE,"mid","cookies","account_list","csrf","access_key"})
                    require(!doc.has(key) && !types.has(key), "unexpected private key");
                require(p.edit().remove("dpi").remove("dynamic_update_baseline").commit(), "remove");
                require(SettingsBackupUtil.importFromJson(read)>=2, "restore");
                require(p.getFloat("dpi",0)==1f && p.getLong("dynamic_update_baseline",0)==7L,"types");
                JSONObject legacy=new JSONObject().put("ui_rotatory_scroll",1.2).put("dpi",1)
                        .put(CRASH,true).put(USAGE,true).put("qa_unsupported_setting",true);
                int[] skipped={0};
                require(SettingsBackupUtil.importFromJson(legacy.toString(),skipped)==2 && skipped[0]==3, "legacy filtering");
                require(!p.contains("qa_unsupported_setting"), "unknown setting imported");
                require(p.edit().putBoolean("qa_round_trip",true).commit(), "flush");
            } else {
                require("restart".equals(phase) && p.getBoolean("qa_round_trip",false), "process restart");
            }
            require(!p.getBoolean(CRASH,true) && !p.getBoolean(USAGE,true), "consent changed by import");
            require(p.getFloat("dpi",0)==1f && p.getLong("dynamic_update_baseline",0)==7L,"restored types");
            require(p.getInt("ui_rotatory_sensitivity",0)==120, "legacy rotary");
            Bundle result=new Bundle();
            result.putString("stream","\nPASS BACKUP "+phase+" SDK "+Build.VERSION.SDK_INT+"\n");
            finish(Activity.RESULT_OK,result);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }
}
