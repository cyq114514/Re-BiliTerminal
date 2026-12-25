package com.RobinNotBad.BiliClient.activity.video.info;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.ImageView;
import android.widget.RelativeLayout;

import androidx.fragment.app.Fragment;
import androidx.viewpager.widget.ViewPager;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.MenuActivity;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.activity.reply.ReplyFragment;
import com.RobinNotBad.BiliClient.adapter.viewpager.ViewPagerFragmentAdapter;
import com.RobinNotBad.BiliClient.event.ReplyEvent;
import com.RobinNotBad.BiliClient.event.CloseVideoDetailsEvent;
import com.RobinNotBad.BiliClient.util.TitleNavigationPolicy;

import org.greenrobot.eventbus.EventBus;
import com.RobinNotBad.BiliClient.helper.TutorialHelper;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.AnimationUtils;
import com.RobinNotBad.BiliClient.util.ScreenProfile;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.TerminalContext;
import com.RobinNotBad.BiliClient.util.ToolsUtil;

import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

//视频详情页，但这只是个壳，瓤是VideoInfoFragment、VideoReplyFragment、VideoRcmdFragment

public class VideoInfoActivity extends BaseActivity {

    private View detailTitleLongPressHost;
    private long aid;
    private String bvid;

    //页面内容完全由 intent 参数决定，冷启动可恢复
    @Override
    public boolean isRestorablePage() {
        return true;
    }

    private List<Fragment> fragmentList;
    public ReplyFragment replyFragment;
    public Fragment contentFragment;
    private long seek_reply;
    private ImageView loading;
    private ViewPager viewPager;

    //private MediaViewPager2Adapter mediaViewPager2Adapter;

    @SuppressLint("InflateParams")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_simple_viewpager);    //这里async是否反而会减慢速度，仅有一个viewpager的页面加载已经足够快了吧

        //不再在 onCreate 里 clearMemory：那是主线程全量释放位图+GC 的重操作，
        //列表页即将退到后台，其位图可由系统回收（点播放时的那次保留，用于给播放器腾内存）
        Intent intent = getIntent();
        String type = intent.getStringExtra("type");
        if (type == null) type = "video";
        this.aid = intent.getLongExtra("aid", 114514);
        this.bvid = intent.getStringExtra("bvid");
        this.seek_reply = intent.getLongExtra("seekReply", -1);

        //一键回首页（1.3.2 反馈）：详情→播放→详情层层嵌套，回首页要连按多次返回。
        //顶栏放一个房子图标（默认 gone，此布局被多个页面共用），点击跳菜单页；
        //不清理返回栈，从菜单按返回还能回到这个详情页。
        //「长按标题栏呼出菜单」开关（非圆屏）：隐藏小房子，改为长按标题栏弹菜单。
        //圆屏下小房子本就隐藏，不受此开关影响，保持圆屏口径不变。
        View homeBtn = findViewById(R.id.home_btn);
        boolean longPressMenu = SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.HOME_LONG_PRESS_MENU, false)
                && !ScreenProfile.isRoundLayoutEnabled(this);
        if (homeBtn != null) {
            if (longPressMenu) {
                homeBtn.setVisibility(View.GONE);
            } else {
                homeBtn.setVisibility(View.VISIBLE);
                homeBtn.setOnClickListener(v -> startActivity(new Intent(this, MenuActivity.class)));
            }
        }

        viewPager = findViewById(R.id.viewPager);
        loading = findViewById(R.id.loading);
        if (type.equals("media")) initMediaInfoView();
        else initVideoInfoView();
    }


    @Override
    protected void onStart() {
        super.onStart();
        View home = findViewById(R.id.home_btn);
        if (home != null && home.getVisibility() == View.VISIBLE) {
            // 时钟居中时让首页键靠右，避免和标题挤在时钟左侧。
            boolean centered = SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.TIME_CENTER_TITLE, false);
            RelativeLayout.LayoutParams icon = (RelativeLayout.LayoutParams) home.getLayoutParams();
            icon.addRule(RelativeLayout.START_OF, centered ? 0 : R.id.timeText);
            icon.addRule(RelativeLayout.ALIGN_PARENT_END, centered ? RelativeLayout.TRUE : 0);
            home.setLayoutParams(icon);
            View label = findViewById(R.id.pageName);
            RelativeLayout.LayoutParams title = (RelativeLayout.LayoutParams) label.getLayoutParams();
            int anchor = centered ? R.id.timeText : R.id.home_btn;
            title.addRule(RelativeLayout.START_OF, anchor);
            title.addRule(RelativeLayout.LEFT_OF, anchor);
            label.setLayoutParams(title);
        }
        View top = findViewById(R.id.top);
        if (top == null || detailTitleLongPressHost == top || top.isLongClickable()) return;
        if (!closeDetailsByTitle() && !legacyMenuByTitle()) return;
        detailTitleLongPressHost = top;
        top.setOnLongClickListener(v -> {
            if (closeDetailsByTitle()) {
                // Non-sticky: only the live detail stack of this Android task should close.
                EventBus.getDefault().post(new CloseVideoDetailsEvent(getTaskId()));
                finish();
                return true;
            }
            if (!legacyMenuByTitle()) return false;
            showHomeMenu();
            return true;
        });
    }

    private boolean closeDetailsByTitle() {
        return TitleNavigationPolicy.closesDetails(
                SharedPreferencesUtil.getInt(SharedPreferencesUtil.TITLE_NAVIGATION_MODE, 0));
    }

    private boolean legacyMenuByTitle() {
        return SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.HOME_LONG_PRESS_MENU, false)
                && !ScreenProfile.isRoundLayoutEnabled(this);
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onEvent(CloseVideoDetailsEvent event) {
        if (event.taskId == getTaskId() && !isFinishing()) finish();
    }

    /** 长按标题栏弹出的快捷菜单：当前放「回首页」，与房子图标同一目标，不清理返回栈 */
    private void showHomeMenu() {
        new AdaptiveDialog.Builder(this)
                .setTitle("页面操作")
                .setItems(new String[]{"回到首页"}, (dialog, which) -> {
                    if (which == 0) startActivity(new Intent(this, MenuActivity.class));
                })
                .setNegativeButton("取消", null)
                .show();
    }

    public void initMediaInfoView() {
        setPageName("番剧详情");

        fragmentList = new ArrayList<>(2);
        contentFragment = BangumiInfoFragment.newInstance(aid);
        fragmentList.add(contentFragment);
        replyFragment = ReplyFragment.newInstance(aid, 1, seek_reply == -1, seek_reply);
        fragmentList.add(replyFragment);

        viewPager.setOffscreenPageLimit(fragmentList.size());
        ViewPagerFragmentAdapter vpfAdapter = new ViewPagerFragmentAdapter(getSupportFragmentManager(), fragmentList);
        viewPager.setAdapter(vpfAdapter);
        if (seek_reply != -1) viewPager.setCurrentItem(1);
        if (SharedPreferencesUtil.getBoolean("first_videoinfo", true)) {
            MsgUtil.showMsgLong("提示：本页面可以左右滑动");
            SharedPreferencesUtil.putBoolean("first_videoinfo", false);
        }
    }

    protected void initVideoInfoView() {
        TutorialHelper.showTutorialList(this, R.array.tutorial_video, 1);
        TutorialHelper.showPagerTutorial(this, 3);

        setPageName("视频详情");
        TerminalContext.getInstance().getVideoInfoByAidOrBvId(aid, bvid).observe(this, (result) -> result.onSuccess((videoInfo) -> {
            if (!ToolsUtil.isHostAlive(this)) return;
            aid = videoInfo.aid;
            bvid = videoInfo.bvid;
            fragmentList = new ArrayList<>(3);
            contentFragment = VideoInfoFragment.newInstance(videoInfo.aid, bvid);
            fragmentList.add(contentFragment);
            replyFragment = ReplyFragment.newInstance(videoInfo.aid, 1, videoInfo.stats.reply, seek_reply, videoInfo.staff.isEmpty() ? 0 : videoInfo.staff.get(0).mid);
            replyFragment.setManager(videoInfo.staff);
            fragmentList.add(replyFragment);
            if (SharedPreferencesUtil.getBoolean("related_enable", true)) {
                VideoRcmdFragment vrFragment = VideoRcmdFragment.newInstance(videoInfo.aid);
                fragmentList.add(vrFragment);
            }
            viewPager.setOffscreenPageLimit(fragmentList.size());
            ViewPagerFragmentAdapter vpfAdapter = new ViewPagerFragmentAdapter(getSupportFragmentManager(), fragmentList);
            viewPager.setAdapter(vpfAdapter);
            if (seek_reply != -1) viewPager.setCurrentItem(1);
        }).onFailure((error) -> {
            loading.setImageResource(R.mipmap.loading_2233_error);
            MsgUtil.showMsgLong("获取信息失败！可能是视频不存在？");
            Logu.e("VideoInfoActivity", "getVideoInfo failed: " + error.getMessage());
            //视频已失效时2秒后自动关闭页面，避免用户看到卡住的加载界面
            CenterThreadPool.runOnUIThreadAfter(2L, TimeUnit.SECONDS, () -> {
                if (!isFinishing()) finish();
            });
        }));
    }

    public void setCurrentAid(long aid) {
        if (replyFragment != null) runOnUiThread(() -> replyFragment.refresh(aid));
    }

    public void crossFade(View fragmentView) {
        AnimationUtils.crossFade(loading, fragmentView);
        fragmentView.post(() -> {
            View scrollView = fragmentView.findViewById(R.id.scrollView);
            if (scrollView != null) {
                scrollView.setFocusable(true);
                scrollView.setFocusableInTouchMode(true);
                scrollView.requestFocus();
            }
        });
    }

    @Override
    protected View rotaryScrollScope() {
        return selectedPagerRotaryScope(viewPager, loading);
    }

    @Override
    protected boolean eventBusEnabled() {
        return true;
    }

    //必须留在主线程：notifyReplyInserted 会改 replyList 并通知 RecyclerView，后台线程回调会与布局并发冲突
    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onEvent(ReplyEvent event) {
        replyFragment.notifyReplyInserted(event);
    }

    @Override
    protected void onDestroy() {
        Logu.d("onDestroy");
        //不再在 onDestroy 里 Glide.clearMemory()：那是主线程全量释放位图+GC 的重操作，退出页面时肉眼可见地顿一下；
        //内存缓存本身有上限，退到后台的位图交给系统按需回收即可
        TerminalContext.getInstance().leaveDetailPage();
        super.onDestroy();
    }
}