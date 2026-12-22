package qa.offline;
import android.content.SharedPreferences;
import android.view.View;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.MenuActivity;
import com.RobinNotBad.BiliClient.activity.reply.ReplyFragment;
import com.RobinNotBad.BiliClient.activity.video.local.DownloadListActivity;
import com.RobinNotBad.BiliClient.api.ReplyApi;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import java.lang.reflect.Field;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class OfflinePageTest {
    private SharedPreferences prefs;
    @Before public void noAccount() {
        assertEquals("isolated", InstrumentationRegistry.getArguments().getString("scope"));
        prefs = SharedPreferencesUtil.getSharedPreferences();
        assertEquals(0L, prefs.getLong("mid",0));
        assertTrue(prefs.edit().putBoolean("setup",true).putBoolean("disclaimer_shown",true)
                .putBoolean("crash_report_enabled_v2",false).putBoolean("usage_stats_enabled_v2",false)
                .putBoolean("crash_report_notice_v2",true).putBoolean("night_reminder_enable",false)
                .putBoolean("update_check_on_start",false).putBoolean("qookie_menu_enable",false)
                .putInt("update_log_seen_code",Integer.MAX_VALUE).commit());
    }
    @Test public void videoRetryHidesOnlyLoading() { verifyFooter(ReplyApi.REPLY_TYPE_VIDEO,View.GONE); }
    @Test public void articleStillShowsLoading() { verifyFooter(ReplyApi.REPLY_TYPE_ARTICLE,View.VISIBLE); }
    private void verifyFooter(int type,int loading) {
        try (ActivityScenario<DownloadListActivity> host=ActivityScenario.launch(DownloadListActivity.class)) {
            host.onActivity(activity -> {
                ReplyFragment replies=ReplyFragment.newInstance(1L,type,true);
                activity.getSupportFragmentManager().beginTransaction().add(android.R.id.content,replies).commitNow();
                AtomicInteger page=new AtomicInteger();
                replies.setOnLoadMoreListener(page::set);
                TextView tip=replies.requireView().findViewById(R.id.loadMoreTip);
                replies.markLoadFailed(2);
                assertEquals(View.VISIBLE,tip.getVisibility());
                assertTrue(tip.performClick());
                assertEquals(2,page.get());
                assertTrue(replies.isRefreshing());
                assertEquals(loading,tip.getVisibility());
                if(loading==View.GONE) assertEquals("",tip.getText().toString());
                replies.setBottom(true);
                replies.setRefreshing(false);
                assertEquals(View.VISIBLE,tip.getVisibility());
                assertEquals(activity.getString(R.string.load_more_no_more),tip.getText().toString());
            });
        }
    }
    @Test public void privateBadgeRejectsForeignCountsThenUpdates() throws Exception {
        // Anonymous emulator fixture with synthetic local owner identifiers and no credentials.
        assertTrue(prefs.edit().putLong("mid",901L).putBoolean("new_ui_design",false)
                .putBoolean("message_update_check_enable",true).putBoolean("menu_private_dnd",false)
                .putLong("menu_unread_account",902L).putInt("message_update_num",4).commit());
        Field field=MenuActivity.class.getDeclaredField("messageButton");
        field.setAccessible(true);
        try (ActivityScenario<MenuActivity> host=ActivityScenario.launch(MenuActivity.class)) {
            check(host,field,"消息");
            assertTrue(prefs.edit().putLong("menu_unread_account",901L).putInt("message_update_num",3).commit());
            check(host,field,"消息 ● 3");
            assertTrue(prefs.edit().putBoolean("message_update_check_enable",false).commit());
            check(host,field,"消息");
        } finally {
            assertTrue(prefs.edit().remove("mid").remove("menu_unread_account").remove("message_update_num").commit());
        }
    }
    private static void check(ActivityScenario<MenuActivity> host,Field field,String expected) {
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        host.onActivity(a -> {
            try { assertEquals(expected,((TextView)field.get(a)).getText().toString()); }
            catch(IllegalAccessException e){throw new AssertionError(e);}
        });
    }
}
