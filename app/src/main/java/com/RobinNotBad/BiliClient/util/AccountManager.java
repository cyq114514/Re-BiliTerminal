package com.RobinNotBad.BiliClient.util;

import android.content.SharedPreferences;

import com.RobinNotBad.BiliClient.api.UserInfoApi;
import com.RobinNotBad.BiliClient.model.UserInfo;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 多账号管理：登录成功后把当前登录态快照进 account_list（SP 内 JSON 数组，明文，与 cookies 同级），
 * 切换账号时把所选快照覆写回全局登录态（mid/cookies/csrf/refresh_token）。
 * 快照的 cookie 依赖登录与 Cookie 自动刷新的钩子回写，否则切回时可能已过期。
 */
public class AccountManager {

    private static final String ACCOUNT_LIST_KEY = "account_list";
    private static final String CURRENT_ACCOUNT_KEY = "current_account_mid";
    private static final Object lock = new Object();

    public static class AccountInfo {
        public long mid;
        public String name;
        public String cookies;
        public String refreshToken;
        public String accessKey;
        public String csrf;
        public String avatar;

        public AccountInfo(long mid, String name, String cookies, String refreshToken, String accessKey, String csrf, String avatar) {
            this.mid = mid;
            this.name = name != null ? name : "";
            this.cookies = cookies != null ? cookies : "";
            this.refreshToken = refreshToken != null ? refreshToken : "";
            this.accessKey = accessKey != null ? accessKey : "";
            this.csrf = csrf != null ? csrf : "";
            this.avatar = avatar != null ? avatar : "";
        }

        public static AccountInfo fromJson(JSONObject json) throws JSONException {
            if (json == null) return null;
            return new AccountInfo(
                    json.optLong("mid", 0),
                    json.optString("name", ""),
                    json.optString("cookies", ""),
                    json.optString("refresh_token", ""),
                    json.optString("access_key", ""),
                    json.optString("csrf", ""),
                    json.optString("avatar", "")
            );
        }

        public JSONObject toJson() throws JSONException {
            JSONObject json = new JSONObject();
            json.put("mid", mid);
            json.put("name", name);
            json.put("cookies", cookies);
            json.put("refresh_token", refreshToken);
            json.put("access_key", accessKey);
            json.put("csrf", csrf);
            json.put("avatar", avatar);
            return json;
        }

        public boolean isValid() {
            return mid > 0 && cookies != null && !cookies.isEmpty();
        }
    }

    public static List<AccountInfo> getAccounts() {
        synchronized (lock) {
            List<AccountInfo> accounts = new ArrayList<>();
            String jsonStr = SharedPreferencesUtil.getString(ACCOUNT_LIST_KEY, "");
            if (jsonStr.isEmpty()) return accounts;
            try {
                JSONArray array = new JSONArray(jsonStr);
                for (int i = 0; i < array.length(); i++) {
                    AccountInfo info = AccountInfo.fromJson(array.getJSONObject(i));
                    if (info != null && info.isValid()) {
                        accounts.add(info);
                    }
                }
            } catch (JSONException e) {
                e.printStackTrace();
            }
            return accounts;
        }
    }

    private static String encodeAccounts(List<AccountInfo> accounts) {
        JSONArray array = new JSONArray();
        for (AccountInfo account : accounts) {
            if (account == null || !account.isValid()) continue;
            try {
                array.put(account.toJson());
            } catch (JSONException e) {
                Logu.e("login", "无法保存账号摘要");
            }
        }
        return array.toString();
    }

    private static void saveAccounts(List<AccountInfo> accounts) {
        synchronized (lock) {
            SharedPreferencesUtil.putString(ACCOUNT_LIST_KEY, encodeAccounts(accounts));
        }
    }

    public static WebSession currentWebSession() {
        return NetWorkUtil.captureWebSession();
    }

    /** 同一事务写入活动凭证与切号快照。保持账号锁 -> 网络会话锁的顺序。 */
    private static boolean writeSession(WebSession session, boolean markSetup, boolean writeRefreshFlag,
                                        boolean durable, boolean renewal) {
        List<AccountInfo> accounts = getAccounts();
        upsertSession(accounts, session, null);
        NetWorkUtil.bumpAccountGeneration();
        SharedPreferences.Editor editor = SharedPreferencesUtil.sharedPreferences.edit()
                .putLong(SharedPreferencesUtil.mid, session.mid)
                .putString(SharedPreferencesUtil.cookies, session.cookies)
                .putString(SharedPreferencesUtil.refresh_token, session.token)
                .putString(SharedPreferencesUtil.csrf, session.csrf)
                .putLong(CURRENT_ACCOUNT_KEY, session.mid)
                .putString(ACCOUNT_LIST_KEY, encodeAccounts(accounts));
        if (writeRefreshFlag) editor.putBoolean(SharedPreferencesUtil.cookie_refresh, true);
        if (markSetup) editor.putBoolean(SharedPreferencesUtil.setup, true);
        boolean stored = true;
        if (durable) stored = editor.commit();
        else editor.apply();
        NetWorkUtil.updateWebHeaders();
        NotifyHelper.onSessionChanged(renewal && stored);
        return stored;
    }

    private static void upsertSession(List<AccountInfo> accounts, WebSession session, UserInfo userInfo) {
        if (session.mid <= 0 || session.cookies.isEmpty()) return;
        for (AccountInfo a : accounts) {
            if (a.mid != session.mid) continue;
            a.cookies = session.cookies;
            a.refreshToken = session.token;
            a.csrf = session.csrf;
            a.accessKey = "";
            if (userInfo != null) {
                a.avatar = userInfo.avatar;
                a.name = userInfo.name;
            }
            return;
        }
        accounts.add(new AccountInfo(session.mid, userInfo == null ? "UID:" + session.mid : userInfo.name,
                session.cookies, session.token, "", session.csrf, userInfo == null ? "" : userInfo.avatar));
    }

    public static boolean completeQrLogin(long generation, WebSession issued) {
        synchronized (lock) {
            synchronized (NetWorkUtil.class) {
                if (generation != NetWorkUtil.getAccountGeneration()) return false;
                return writeSession(issued, true, true, true, false);
            }
        }
    }

    /** Password/SMS 仍使用原有结果与令牌兼容规则；仅把写回合并为一次。 */
    public static long completeOtherWebLogin(String refreshToken) {
        synchronized (lock) {
            synchronized (NetWorkUtil.class) {
                WebSession old = currentWebSession();
                long mid = old.mid;
                try {
                    mid = Long.parseLong(NetWorkUtil.getInfoFromCookie("DedeUserID", old.cookies));
                } catch (NumberFormatException ignored) {
                    // 保留原登录路径行为。
                }
                String token = WebSession.normalizeToken(refreshToken);
                if (token.isEmpty() && old.mid == mid) token = old.token;
                writeSession(new WebSession(0, mid, old.cookies, token), true, true, false, false);
                return mid;
            }
        }
    }

    public static void importWebSession(WebSession imported) {
        synchronized (lock) {
            synchronized (NetWorkUtil.class) {
                writeSession(imported, true, false, false, false);
            }
        }
    }

    public enum RenewalCommit { SAVED, STALE, STORAGE_ERROR }

    /** 确认会废止旧凭证，发确认前必须先成功持久化新凭证。 */
    public static RenewalCommit commitRenewedWebSession(WebSession expected, WebSession issued) {
        synchronized (lock) {
            synchronized (NetWorkUtil.class) {
                WebSession active = currentWebSession();
                if (!expected.matches(active) || issued.mid != active.mid) return RenewalCommit.STALE;
                return writeSession(issued.mergeInto(active.cookies), false, false, true, true)
                        ? RenewalCommit.SAVED : RenewalCommit.STORAGE_ERROR;
            }
        }
    }

    public static WebSession clearWebSessionForLogout() {
        synchronized (lock) {
            synchronized (NetWorkUtil.class) {
                WebSession previous = currentWebSession();
                clearWebSession(previous);
                return previous;
            }
        }
    }

    public static boolean clearWebSession(WebSession expected) {
        synchronized (lock) {
            synchronized (NetWorkUtil.class) {
                WebSession active = currentWebSession();
                if (!expected.matches(active)) return false;
                NetWorkUtil.bumpAccountGeneration();
                AppAuthStore.clear(active.mid);
                SharedPreferencesUtil.sharedPreferences.edit()
                        .putLong(SharedPreferencesUtil.mid, 0L)
                        .putString(SharedPreferencesUtil.cookies, "")
                        .putString(SharedPreferencesUtil.refresh_token, "")
                        .putString(SharedPreferencesUtil.csrf, "")
                        .putBoolean(SharedPreferencesUtil.cookie_refresh, false)
                        .putLong(CURRENT_ACCOUNT_KEY, 0L)
                        .apply();
                WebViewCookieSync.clear();
                NetWorkUtil.updateWebHeaders();
                NotifyHelper.onSessionChanged(false);
                return true;
            }
        }
    }

    /** 获取昵称/头像的网络请求不能阻塞切号，也不能迟到覆盖新会话。 */
    public static void saveCurrentAccount() {
        WebSession snapshot = currentWebSession();
        if (snapshot.mid <= 0 || snapshot.cookies.isEmpty()) return;
        UserInfo info = null;
        try {
            info = UserInfoApi.getUserInfo(snapshot.mid);
        } catch (Exception e) {
            Logu.e("login", "无法获取账号昵称");
        }
        synchronized (lock) {
            synchronized (NetWorkUtil.class) {
                WebSession latest = currentWebSession();
                if (!snapshot.matches(latest)) return;
                List<AccountInfo> accounts = getAccounts();
                upsertSession(accounts, latest, info);
                saveAccounts(accounts);
                SharedPreferencesUtil.putLong(CURRENT_ACCOUNT_KEY, latest.mid);
                SharedPreferencesUtil.putString(SharedPreferencesUtil.access_key, "");
            }
        }
    }

    public static AccountInfo getAccountByMid(long mid) {
        synchronized (lock) {
            List<AccountInfo> accounts = getAccounts();
            for (AccountInfo account : accounts) {
                if (account.mid == mid) {
                    return account;
                }
            }
            return null;
        }
    }

    /**覆写全局登录态为所选账号。调用方随后应重启到 Splash 以完成请求头等初始化。*/
    public static void switchToAccount(AccountInfo account) {
        if (account == null || !account.isValid()) return;

        synchronized (lock) {
            synchronized (NetWorkUtil.class) {
                // 选择页可能持有续期之前的快照；切入时取事务中最新一份。
                AccountInfo latest = getAccountByMid(account.mid);
                if (latest == null) return;
                writeSession(new WebSession(0, latest.mid, latest.cookies, latest.refreshToken),
                        true, true, false, false);
            }
        }
    }

    public static void removeAccount(long mid) {
        synchronized (lock) {
            List<AccountInfo> accounts = getAccounts();
            for (int i = accounts.size() - 1; i >= 0; i--) {
                if (accounts.get(i).mid == mid) {
                    accounts.remove(i);
                }
            }
            saveAccounts(accounts);

            long currentMid = SharedPreferencesUtil.getLong(CURRENT_ACCOUNT_KEY, 0);
            if (currentMid == mid) {
                SharedPreferencesUtil.putLong(CURRENT_ACCOUNT_KEY, 0);
            }
        }
    }

    public static boolean isCurrentAccount(long mid) {
        long currentMid = SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0);
        return currentMid == mid;
    }

    public static long getCurrentMid() {
        return SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0);
    }

    public static boolean hasAccounts() {
        return !getAccounts().isEmpty();
    }

    public static int getAccountCount() {
        return getAccounts().size();
    }
}
