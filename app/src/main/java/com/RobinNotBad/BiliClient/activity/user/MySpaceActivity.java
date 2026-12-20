package com.RobinNotBad.BiliClient.activity.user;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ImageView;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.InstanceActivity;
import com.RobinNotBad.BiliClient.activity.settings.login.LoginActivity;
import com.RobinNotBad.BiliClient.activity.user.favorite.FavoriteFolderListActivity;
import com.RobinNotBad.BiliClient.activity.user.info.UserInfoActivity;
import com.RobinNotBad.BiliClient.api.UserInfoApi;
import com.RobinNotBad.BiliClient.model.UserInfo;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.EchoTipsPicker;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.GlideUtil;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.AccountManager;
import com.RobinNotBad.BiliClient.util.WebSession;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.StringUtil;
import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.request.RequestOptions;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.button.MaterialButton;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class MySpaceActivity extends InstanceActivity {

    private ImageView userAvatar;
    private TextView userName, userFans, userExp;
    private MaterialCardView myInfo, follow, watchLater, favorite, bangumi, history, blacklist, creative, vip, loginRecord, coinLog, expLog, editSign, logout;

    private final Map<String, MaterialCardView> entryCards = new LinkedHashMap<>();
    private final Map<MaterialCardView, ViewGroup> originalParents = new LinkedHashMap<>();
    private final Map<MaterialCardView, ViewGroup.LayoutParams> originalParams = new LinkedHashMap<>();
    private final List<LinearLayout> roundRows = new ArrayList<>();
    private final List<View> addedViews = new ArrayList<>();
    private LinearLayout entriesRoot;
    private String appliedSections = "";
    private int columns;

    private boolean confirmLogout = false;
    private UserInfo currentUserInfo;
    private TextView pageEchoTip;

    @SuppressLint({"SetTextI18n", "InflateParams"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        //界面设置「我的页圆形按钮」：开启时用圆形网格版布局（所有 id 一致，下方逻辑无需改）。
        columns = SharedPreferencesUtil.mySpaceColumns();
        int layoutId = columns != 1
                ? R.layout.activity_myspace_round : R.layout.activity_myspace;
        asyncInflate(layoutId, (layoutView, resId) -> {
            Log.e("debug", "进入个人页");

            userAvatar = findViewById(R.id.userAvatar);
            userName = findViewById(R.id.userName);
            userFans = findViewById(R.id.userFans);
            userExp = findViewById(R.id.userExp);

            myInfo = findViewById(R.id.myinfo);
            follow = findViewById(R.id.follow);
            watchLater = findViewById(R.id.watchlater);
            favorite = findViewById(R.id.favorite);
            bangumi = findViewById(R.id.bangumi);
            history = findViewById(R.id.history);
            blacklist = findViewById(R.id.blacklist);
            creative = findViewById(R.id.creative);
            vip = findViewById(R.id.vip);
            loginRecord = findViewById(R.id.login_record);
            coinLog = findViewById(R.id.coin_log);
            expLog = findViewById(R.id.exp_log);
            editSign = findViewById(R.id.edit_sign);
            logout = findViewById(R.id.logout);
            //本轮：我的页顶部内缩区加 tips（取自回声洞，点击弹全文）
            updateTipsHeader();

            //导航入口只依赖页面本身，与用户信息加载成败无关：全部移出成功分支绑定。
            //此前监听器都在成功分支里，加载失败时整页是"死按钮"且无重试（D-02）。
            //当前用户 mid 一律读 SP（与成功分支里的 userInfo.mid 同源）
            myInfo.setOnClickListener(view -> {
                Intent intent = new Intent();
                intent.setClass(MySpaceActivity.this, UserInfoActivity.class);
                intent.putExtra("mid", SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0));
                startActivity(intent);
            });

            follow.setOnClickListener(view -> {
                Intent intent = new Intent();
                intent.setClass(MySpaceActivity.this, FollowUsersActivity.class);
                intent.putExtra("mid", SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0));
                intent.putExtra("mode", 0);
                startActivity(intent);
            });

            watchLater.setOnClickListener(view -> startActivity(new Intent(MySpaceActivity.this, WatchLaterActivity.class)));
            favorite.setOnClickListener(view -> startActivity(new Intent(MySpaceActivity.this, FavoriteFolderListActivity.class)));
            bangumi.setOnClickListener(view -> startActivity(new Intent(MySpaceActivity.this, FollowingBangumisActivity.class)));
            history.setOnClickListener(view -> startActivity(new Intent(MySpaceActivity.this, HistoryActivity.class)));

            blacklist.setOnClickListener(view -> startActivity(new Intent(this, BlacklistActivity.class)));

            creative.setOnClickListener(view -> startActivity(new Intent(MySpaceActivity.this, CreativeCenterActivity.class)));
            if (!SharedPreferencesUtil.getBoolean("creative_enable", true))
                creative.setVisibility(View.GONE);

            vip.setOnClickListener(view -> startActivity(new Intent(MySpaceActivity.this, VipActivity.class)));
            loginRecord.setOnClickListener(view -> startActivity(new Intent(MySpaceActivity.this, LoginRecordActivity.class)));
            coinLog.setOnClickListener(view -> startActivity(new Intent(MySpaceActivity.this, CoinLogActivity.class)));
            expLog.setOnClickListener(view -> startActivity(new Intent(MySpaceActivity.this, ExpLogActivity.class)));
            editSign.setOnClickListener(view -> startActivity(new Intent(MySpaceActivity.this, EditProfileActivity.class)));

            logout.setOnClickListener(view -> {
                if (confirmLogout) {
                    WebSession previous = AccountManager.clearWebSessionForLogout();
                    CenterThreadPool.run(() -> UserInfoApi.exitLogin(previous));
                    MsgUtil.showMsg("账号已退出");
                    Intent intent = new Intent(this, LoginActivity.class);
                    startActivity(intent);
                    finish();
                } else {
                    confirmLogout = true;
                    MsgUtil.showMsg("再点一次退出登录！");
                    //3 秒内不点就复位：此前置位后永久有效，之后任意时刻误触一次即直接登出（X-29）
                    logout.postDelayed(() -> confirmLogout = false, 3000);
                }
            });

            //圆形按钮版：按设置控制名字显示，长名字交给 MarqueeTextView 滚动
            applyRoundLabelVisibility();
            initEntrySections();
            applyEntrySections();

            loadUserInfo();

            View scrollView = findViewById(R.id.scrollView);
            scrollView.setFocusable(true);
            scrollView.setFocusableInTouchMode(true);
            scrollView.requestFocus();
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        // MenuActivity can keep this page in the stack with REORDER_TO_FRONT.
        // Re-inflate the appropriate layout when returning after changing the selector.
        if (columns != 0 && columns != SharedPreferencesUtil.mySpaceColumns()) {
            recreate();
            return;
        }
        applyEntrySections();
        updateTipsHeader();
    }

    private void initEntrySections() {
        MaterialCardView[] cards = {follow, watchLater, favorite, bangumi, history, creative,
                vip, loginRecord, coinLog, expLog, editSign, blacklist};
        if (!(myInfo.getParent() instanceof LinearLayout)) return;
        entriesRoot = (LinearLayout) myInfo.getParent();
        for (int i = 0; i < cards.length; i++) {
            MaterialCardView card = cards[i];
            entryCards.put(MySpaceSections.KNOWN.get(i), card);
            rememberEntryParent(card);
        }
        rememberEntryParent(logout);
        // Use the original inflated cards, preserving click listeners, visibility and IDs.
        // Existing list/three-column defaults stay in XML. Repack only the new two-column mode.
        if (columns == 2) {
            appliedSections = null;
            for (LinearLayout row : roundRows) row.setVisibility(View.GONE);
            for (MaterialCardView card : originalParents.keySet()) {
                TextView label = card.findViewById(R.id.btn_label);
                card.setContentDescription(label.getText());
                label.setSingleLine(false);
                label.setHorizontallyScrolling(false);
                label.setEllipsize(null);
                label.setFocusable(false);
            }
        }
    }

    private void rememberEntryParent(MaterialCardView card) {
        ViewGroup parent = (ViewGroup) card.getParent();
        originalParents.put(card, parent);
        originalParams.put(card, card.getLayoutParams());
        if (parent != entriesRoot && parent instanceof LinearLayout && !roundRows.contains(parent))
            roundRows.add((LinearLayout) parent);
    }

    private void detach(View view) {
        if (view.getParent() instanceof ViewGroup) ((ViewGroup) view.getParent()).removeView(view);
    }

    private void applyEntrySections() {
        if (entriesRoot == null) return;
        String saved = MySpaceSections.decode(SharedPreferencesUtil.getString(MySpaceSections.PREF, "")).encode();
        if (saved.equals(appliedSections)) return; // Default has no layout work.
        appliedSections = saved;
        for (View added : addedViews) detach(added);
        addedViews.clear();
        for (MaterialCardView card : originalParents.keySet()) detach(card);

        if (saved.isEmpty() && columns != 2) {
            for (Map.Entry<MaterialCardView, ViewGroup> entry : originalParents.entrySet()) {
                MaterialCardView card = entry.getKey();
                entry.getValue().addView(card, originalParams.get(card));
            }
            for (LinearLayout row : roundRows) row.setVisibility(View.VISIBLE);
            return;
        }

        MySpaceSections sections = MySpaceSections.decode(saved);
        int placed = 0;
        LinearLayout pair = null;
        for (String key : sections.primary) {
            MaterialCardView card = entryCards.get(key);
            if (card == null || card.getVisibility() == View.GONE) continue;
            if (columns == 2) {
                if (placed % 2 == 0) pair = addPairRow();
                pair.addView(card, originalParams.get(card));
            } else {
                ViewGroup parent = roundRows.isEmpty() ? entriesRoot : roundRows.get(placed / 3);
                parent.addView(card, originalParams.get(card));
            }
            placed++;
        }
        for (LinearLayout row : roundRows)
            row.setVisibility(row.getChildCount() == 0 ? View.GONE : View.VISIBLE);

        List<String> more = new ArrayList<>();
        for (String key : sections.more) {
            MaterialCardView card = entryCards.get(key);
            if (card != null && card.getVisibility() != View.GONE) more.add(key);
        }
        if (!more.isEmpty()) {
            MaterialButton button = new MaterialButton(this);
            button.setText(R.string.myspace_entries_more);
            button.setOnClickListener(v -> showMoreEntries(more));
            addTrailingView(button);
        }

        if (roundRows.isEmpty()) {
            entriesRoot.addView(logout, originalParams.get(logout));
        } else {
            LinearLayout logoutRow = new LinearLayout(this);
            logoutRow.setGravity(Gravity.CENTER_HORIZONTAL);
            logoutRow.setWeightSum(columns);
            logoutRow.addView(logout, originalParams.get(logout));
            addTrailingView(logoutRow);
        }
    }

    private LinearLayout addPairRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_HORIZONTAL);
        row.setWeightSum(2f);
        addTrailingView(row);
        return row;
    }

    private void addTrailingView(View view) {
        entriesRoot.addView(view, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        addedViews.add(view);
    }

    private void showMoreEntries(List<String> keys) {
        String[] labels = new String[keys.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = MySpaceSections.label(keys.get(i));
        new AdaptiveDialog.Builder(this)
                .setTitle(R.string.myspace_entries_more)
                .setItems(labels, (dialog, which) -> entryCards.get(keys.get(which)).performClick())
                .setNegativeButton("取消", null)
                .show();
    }

    /** 拉取当前用户信息刷新头部；失败时给出可见错误态与重试入口（D-02） */
    private void loadUserInfo() {
        CenterThreadPool.run(() -> {
            try {
                UserInfo userInfo = UserInfoApi.getCurrentUserInfo();
                currentUserInfo = userInfo;
                int userCoin = UserInfoApi.getCurrentUserCoin();
                runOnUiThread(() -> {
                    //判断必须放在 runnable 内部：post 出去到真正执行之间页面可能已被销毁，
                    //Glide.with(Activity) 在 destroyed/finishing 后会抛
                    //"You cannot start a load for a destroyed activity"（线上 1 例）
                    if (isDestroyed() || isFinishing()) return;
                    Glide.with(MySpaceActivity.this).load(GlideUtil.url(userInfo.avatar))
                            .transition(GlideUtil.getTransitionOptions())
                            .placeholder(R.mipmap.akari).apply(RequestOptions.circleCropTransform())
                            .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                            .into(userAvatar);
                    userName.setText(userInfo.name);
                    userName.setOnClickListener(null);
                    userFans.setText(StringUtil.toWan(userInfo.fans) + "粉丝 " + userCoin + "硬币");
                    userExp.setText("EXP:" + userInfo.current_exp + (userInfo.level >= 6 ? "" : "/" + userInfo.next_exp));
                });
            } catch (Exception e) {
                report(e);
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    //失败可见+可重试：此前只 report(e)，页面停留「加载中...」占位
                    userName.setText("加载失败，点此重试");
                    userName.setOnClickListener(view -> {
                        userName.setText("加载中……");
                        loadUserInfo();
                    });
                    userFans.setText("");
                    userExp.setText("");
                });
            }
        });
    }
    /** 圆形按钮版：按界面设置控制每个按钮下方名字是否显示；长名字由 MarqueeTextView 滚动。 */
    private void applyRoundLabelVisibility() {
        boolean show = SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.MYSPACE_SHOW_LABELS, true);
        MaterialCardView[] cards = {follow, watchLater, favorite, bangumi, history, blacklist, creative,
                vip, loginRecord, coinLog, expLog, editSign, logout};
        for (MaterialCardView card : cards) {
            if (card == null) continue;
            View label = card.findViewById(R.id.btn_label);
            if (label != null) {
                label.setVisibility(show ? View.VISIBLE : View.GONE);
                label.setSelected(true); // 让跑马灯自动滚动
            }
        }
    }

    /** 本轮：我的页顶部内缩区 tips——取回声洞文案，单行摘要可点，点击弹窗看全文。 */
    private void updateTipsHeader() {
        if (!SharedPreferencesUtil.pageEchoTipsEnabled()) {
            if (pageEchoTip != null) {
                if (pageEchoTip.getParent() instanceof android.view.ViewGroup) {
                    ((android.view.ViewGroup) pageEchoTip.getParent()).removeView(pageEchoTip);
                }
                pageEchoTip = null;
            }
            return;
        }
        if (pageEchoTip != null) return;
        try {
            View scroll = findViewById(R.id.scrollView);
            if (!(scroll instanceof android.view.ViewGroup)) return;
            android.view.ViewGroup content = (android.view.ViewGroup) ((android.view.ViewGroup) scroll).getChildAt(0);
            if (content == null) return;
            String[] eggs = getResources().getStringArray(R.array.eggs);
            if (eggs == null || eggs.length == 0) return;
            int seen = SharedPreferencesUtil.getInt("egg_seen_count", 0);
            int[] picked = EchoTipsPicker.pickIndices(eggs.length, seen, new java.util.Random(), 1);
            if (picked.length < 1) return;
            final String full = eggs[picked[0]];
            String line = EchoTipsPicker.tipLine(full);
            if (line == null || line.isEmpty()) return;
            TextView tip = new TextView(this);
            tip.setText(line);
            tip.setTextSize(12f);
            tip.setGravity(Gravity.CENTER);
            tip.setSingleLine(true);
            tip.setEllipsize(android.text.TextUtils.TruncateAt.MARQUEE);
            tip.setMarqueeRepeatLimit(-1);
            tip.setSelected(true);
            tip.setAlpha(0.7f);
            int pad = Math.round(12 * getResources().getDisplayMetrics().density);
            tip.setPadding(pad, pad, pad, pad);
            tip.setOnClickListener(v -> new AdaptiveDialog.Builder(MySpaceActivity.this)
                    .setTitle("回声洞")
                    .setMessage(full)
                    .setPositiveButton("知道了", null)
                    .show());
            content.addView(tip, 0);
            pageEchoTip = tip;
        } catch (Throwable ignored) {
        }
    }
}
