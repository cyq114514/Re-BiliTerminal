package com.RobinNotBad.BiliClient.activity.base;

import android.content.Intent;
import android.os.Bundle;
import android.view.KeyEvent;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.MenuActivity;

public class InstanceActivity extends BaseActivity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        BiliTerminal.setInstance(this);
        super.onCreate(savedInstanceState);
    }

    @Override
    protected void onResume() {
        super.onResume();
        //1.4.5 页面复用：关掉「进入页面自动刷新」后，菜单切页用 REORDER_TO_FRONT 复用旧页，
        //不会走 onCreate，instance 弱引用就可能还指向上一个页（已 finish）。回到前台时在这里
        //重新指回当前页，保证菜单「回到旧页」、退出、推荐刷新等拿到的一直是可见的那一页。
        BiliTerminal.setInstance(this);
    }

    //浏览类页面（菜单入口的各个列表页）统一可恢复
    @Override
    public boolean isRestorablePage() {
        return true;
    }

    public void setMenuClick() {
        findViewById(R.id.top).setOnClickListener(view -> menuClick.run());
    }

    public Runnable menuClick = (() -> {
        Intent intent = new Intent();
        intent.setClass(this, MenuActivity.class);
        if (getIntent().hasExtra("from"))
            intent.putExtra("from", getIntent().getStringExtra("from"));
        startActivity(intent);
        //「关闭界面过渡动画」打开时不要再强行加转场（BaseActivity.startActivity 已经置成 0,0）
        if (!com.RobinNotBad.BiliClient.util.SharedPreferencesUtil.getBoolean(
                com.RobinNotBad.BiliClient.util.SharedPreferencesUtil.DISABLE_ANIMATION, false)) {
            overridePendingTransition(R.anim.anim_activity_in_down, 0);
        }
    });

    /**
     * 打开菜单，但<b>不</b>把本页的 from 带过去。
     *
     * <p>给"不希望菜单回跳到本页"的调用方备用：菜单若带着 from，点同一个入口会命中
     * {@code MenuActivity} 的"回到旧页"分支（只关菜单、不重建）。当前没有调用方——
     * 短视频页 1.3.3 起改回带 from 的 {@link #menuClick}（留在栈里，关菜单即回本页）。
     */
    public void openMenuWithoutFrom() {
        Intent intent = new Intent(this, MenuActivity.class);
        startActivity(intent);
        if (!com.RobinNotBad.BiliClient.util.SharedPreferencesUtil.getBoolean(
                com.RobinNotBad.BiliClient.util.SharedPreferencesUtil.DISABLE_ANIMATION, false)) {
            overridePendingTransition(R.anim.anim_activity_in_down, 0);
        }
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_MENU) menuClick.run();
        return super.onKeyDown(keyCode, event);
    }
}
