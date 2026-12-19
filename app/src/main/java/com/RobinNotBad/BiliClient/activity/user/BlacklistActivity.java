package com.RobinNotBad.BiliClient.activity.user;

import android.app.Dialog;
import android.os.Bundle;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.RefreshListActivity;
import com.RobinNotBad.BiliClient.adapter.user.UserListAdapter;
import com.RobinNotBad.BiliClient.api.BlacklistApi;
import com.RobinNotBad.BiliClient.model.UserInfo;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class BlacklistActivity extends RefreshListActivity {
    private final List<UserInfo> users = new ArrayList<>();
    private final Set<Long> seen = new HashSet<>();
    private UserListAdapter adapter;
    private long mid;
    private long generation;
    private int requestId;
    private boolean unblocking;
    private Dialog confirmation;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setPageName(getString(R.string.blacklist_title));
        generation = NetWorkUtil.getAccountGeneration();
        mid = NetWorkUtil.getLoginMid();
        if (!requireAccount()) return;

        adapter = new UserListAdapter(this, users);
        adapter.setOnUserPickListener(this::confirmUnblock);
        adapter.setRowHint(getString(R.string.blacklist_unblock));
        setAdapter(adapter);
        setOnRefreshListener(this::refresh);
        setOnLoadMoreListener(this::load);
        refresh();
    }

    @Override protected void onResume() {
        super.onResume();
        if (!isFinishing()) requireAccount();
    }

    @Override protected void onStop() {
        dismissConfirmation();
        super.onStop();
    }

    private void dismissConfirmation() {
        if (confirmation != null) {
            confirmation.dismiss();
            confirmation = null;
        }
    }

    private boolean requireAccount() {
        if (isFinishing() || isDestroyed()) return false;
        if (BlacklistApi.isCurrent(mid, generation)) return true;
        ++requestId;
        dismissConfirmation();
        users.clear();
        seen.clear();
        if (adapter != null) adapter.notifyDataSetChanged();
        setRefreshing(false);
        MsgUtil.showMsg(getString(mid > 0 && generation != NetWorkUtil.getAccountGeneration()
                ? R.string.blacklist_account_changed : R.string.blacklist_login));
        finish();
        return false;
    }

    private void refresh() {
        page = 1;
        bottom = false;
        load(page);
    }

    private void load(int pageNumber) {
        load(pageNumber, 2);
    }

    private void load(int pageNumber, int duplicateBudget) {
        if (!requireAccount()) return;
        final int request = ++requestId;
        setRefreshing(true);
        CenterThreadPool.run(() -> {
            BlacklistApi.Page result;
            try {
                result = BlacklistApi.fetch(mid, generation, pageNumber);
            } catch (Exception ignored) {
                result = null; // Show an actionable error without logging account-private data.
            }
            final BlacklistApi.Page batch = result;
            runOnUiThread(() -> {
                if (request != requestId || !requireAccount()) return;
                if (batch == null) {
                    setRefreshing(false);
                    page = Math.max(1, pageNumber - 1);
                    bottom = pageNumber == 1;
                    if (users.isEmpty()) showEmptyView(getString(R.string.blacklist_failed));
                    else MsgUtil.showMsg(getString(R.string.blacklist_failed));
                    return;
                }
                if (pageNumber == 1) {
                    users.clear();
                    seen.clear();
                }
                int start = users.size();
                for (UserInfo user : batch.users) if (seen.add(user.mid)) users.add(user);
                bottom = batch.last || pageNumber >= BlacklistApi.MAX_PAGES;
                if (!bottom && pageNumber > 1 && users.size() == start && duplicateBudget > 0) {
                    // A concurrent removal can shift rows between pages. Don't drop later unique users.
                    page = pageNumber + 1;
                    load(page, duplicateBudget - 1);
                    return;
                }
                setRefreshing(false);
                if (pageNumber == 1) adapter.notifyDataSetChanged();
                else if (users.size() > start) adapter.notifyItemRangeInserted(start, users.size() - start);
                if (users.isEmpty()) showEmptyView(getString(R.string.blacklist_empty));
                else hideEmptyView();
            });
        });
    }

    private void confirmUnblock(UserInfo user) {
        if (unblocking || (confirmation != null && confirmation.isShowing())
                || !requireAccount() || !seen.contains(user.mid)) return;
        confirmation = new AdaptiveDialog.Builder(this)
                .setTitle(getString(R.string.blacklist_unblock))
                .setMessage(getString(R.string.blacklist_confirm, user.name))
                .setNegativeButton("取消", null)
                .setPositiveButton(getString(R.string.blacklist_unblock), (dialog, button) -> unblock(user.mid))
                .show();
    }

    private void unblock(long blockedMid) {
        if (unblocking || !requireAccount() || !seen.contains(blockedMid)) return;
        unblocking = true;
        CenterThreadPool.run(() -> {
            boolean ok;
            try {
                ok = BlacklistApi.unblock(mid, generation, blockedMid);
            } catch (Exception ignored) {
                ok = false;
            }
            final boolean success = ok;
            runOnUiThread(() -> {
                if (!requireAccount()) return;
                unblocking = false;
                if (!success) {
                    MsgUtil.showMsg(getString(R.string.blacklist_unblock_failed));
                    return;
                }
                // Removing an item shifts page boundaries; restart at page one.
                for (int i = 0; i < users.size(); i++) {
                    if (users.get(i).mid != blockedMid) continue;
                    users.remove(i);
                    seen.remove(blockedMid);
                    adapter.notifyItemRemoved(i);
                    break;
                }
                MsgUtil.showMsg(getString(R.string.blacklist_unblocked));
                refresh();
            });
        });
    }
}
