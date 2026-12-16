package com.RobinNotBad.BiliClient.activity.user.info;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;

import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.viewpager.widget.ViewPager;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.adapter.dynamic.DynamicHolder;
import com.RobinNotBad.BiliClient.adapter.viewpager.ViewPagerFragmentAdapter;
import com.RobinNotBad.BiliClient.helper.TutorialHelper;

import java.util.ArrayList;
import java.util.List;

//用户信息页面
//2023-08-07

public class UserInfoActivity extends BaseActivity {

    UserDynamicFragment udFragment;
    private ViewPager viewPager;

    //页面内容完全由 intent 的 mid 决定，冷启动可恢复
    @Override
    public boolean isRestorablePage() {
        return true;
    }

    @SuppressLint({"MissingInflatedId", "InflateParams"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_simple_viewpager);

        Intent intent = getIntent();
        long mid = intent.getLongExtra("mid", 114514);

        setPageName("用户信息");

        TutorialHelper.showTutorialList(this, R.array.tutorial_space, 2);

        viewPager = findViewById(R.id.viewPager);

        List<Fragment> fragmentList = new ArrayList<>();
        udFragment = UserDynamicFragment.newInstance(mid);
        fragmentList.add(udFragment);
        UserVideoFragment uvFragment = UserVideoFragment.newInstance(mid);
        fragmentList.add(uvFragment);
        UserArticleFragment acFragment = UserArticleFragment.newInstance(mid);
        fragmentList.add(acFragment);
        //UserSeasonFragment ssFragment = UserSeasonFragment.newInstance(mid);
        //fragmentList.add(ssFragment);
        viewPager.setOffscreenPageLimit(fragmentList.size());

        ViewPagerFragmentAdapter vpfAdapter = new ViewPagerFragmentAdapter(getSupportFragmentManager(), fragmentList);

        viewPager.setAdapter(vpfAdapter);  //没啥好说的，教科书式的ViewPager使用方法

        findViewById(R.id.loading).setVisibility(View.GONE);

        TutorialHelper.showPagerTutorial(this, 3);

    }

    @Nullable
    @Override
    protected View rotaryScrollScope() {
        if (viewPager == null || !(viewPager.getAdapter() instanceof ViewPagerFragmentAdapter)) {
            return null;
        }
        View tutorial = findViewById(R.id.text_tutorial_pager);
        if (tutorial != null && tutorial.getVisibility() == View.VISIBLE) return tutorial;

        ViewPagerFragmentAdapter adapter = (ViewPagerFragmentAdapter) viewPager.getAdapter();
        Fragment active = adapter.getFragment(viewPager.getCurrentItem());
        View activeView = active == null ? null : active.getView();
        // 首次布局还没有子页时，不回退去滚动已附着的离屏页。
        return activeView != null ? activeView : findViewById(R.id.loading);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == DynamicHolder.GO_TO_INFO_REQUEST && resultCode == RESULT_OK) {
            if (data != null) {
                udFragment.onDynamicRemove(data.getIntExtra("position", 0) - 1);
            }
        }
    }
}