package com.RobinNotBad.BiliClient.activity.player;

import android.graphics.Color;

import androidx.annotation.NonNull;

import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import android.os.Handler;
import android.os.Looper;
import java.util.ArrayDeque;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;

import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okio.ByteString;

public class PlayerDanmuClientListener extends WebSocketListener {
    public long mid = 0;
    public long roomid = 0;
    public String key = "";
    private int seq = 1;
    private final MessageData messageData = new MessageData();

    private final int generation;
    private final Handler queueHandler = new Handler(Looper.getMainLooper());
    // A slow watch must not accumulate one main-looper message per chat. Normal bursts keep FIFO
    // order; under sustained overload discard the oldest display-only item, never heartbeats.
    private final ArrayDeque<Runnable> displayQueue = new ArrayDeque<>();
    private static final int QUEUE_LIMIT = 128, PER_TICK = 8;
    private boolean drainScheduled;
    private final Runnable drain = new Runnable() {
        @Override public void run() {
            // DFM may synchronously collect old items on insertion. Yield even if fewer than
            // PER_TICK were displayed; do not run a whole burst inside one slow watch UI frame.
            long deadline = android.os.SystemClock.uptimeMillis() + 4;
            for (int i = 0; i < PER_TICK; i++) {
                Runnable action;
                synchronized (displayQueue) {
                    action = displayQueue.pollFirst();
                    if (action == null) { drainScheduled = false; return; }
                }
                PlayerActivity a = activity();
                if (a != null && !a.isDestroyed() && !a.isFinishing()) action.run();
                if (android.os.SystemClock.uptimeMillis() >= deadline) break;
            }
            synchronized (displayQueue) {
                if (displayQueue.isEmpty()) drainScheduled = false;
                else queueHandler.postDelayed(this, 16);
            }
        }
    };
    private void postDisplay(PlayerActivity a, Runnable action) {
        synchronized (displayQueue) {
            if (a == null || a != activity()) return;
            if (displayQueue.size() == QUEUE_LIMIT) displayQueue.removeFirst();
            displayQueue.addLast(action);
            if (!drainScheduled) { drainScheduled = true; queueHandler.post(drain); }
        }
    }

    PlayerDanmuClientListener(int generation) {
        this.generation = generation;
    }

    //弱引用持有 Activity：onDestroy 里的 ws.close 不保证触发 onClosed（如进程级销毁），
    //连接回调不能继续持有整个 Activity、View 树和已经释放的播放器
    private WeakReference<PlayerActivity> playerActivityRef;

    public void setPlayerActivity(PlayerActivity activity) {
        playerActivityRef = new WeakReference<>(activity);
    }

    public void destroy() {
        synchronized (displayQueue) {
            if (playerActivityRef != null) playerActivityRef.clear();
            displayQueue.clear();
            queueHandler.removeCallbacks(drain);
            drainScheduled = false;
        }
    }

    private void disconnected() {
        PlayerActivity owner = activity();
        postToUi(owner, () -> owner.retryLiveDanmu(generation));
    }

    boolean heartbeat(WebSocket socket) {
        return socket.send(messageData.getData(1, 2));
    }

    //弹幕与人数更新必须回到主线程：本类回调跑在 OkHttp 的 WS reader 线程上，
    //直接操作 DanmakuView 会与 DFM 绘制线程并发改弹幕队列（错乱/CME）
    private void postToUi(PlayerActivity activity, Runnable action) {
        if (activity == null || activity.isDestroyed() || activity.isFinishing()) return;
        activity.runOnUiThread(() -> {
            if (activity == activity() && !activity.isDestroyed() && !activity.isFinishing()) action.run();
        });
    }

    private PlayerActivity activity() {
        return playerActivityRef != null ? playerActivityRef.get() : null;
    }

    @Override
    public void onOpen(@NonNull WebSocket webSocket, @NonNull Response response) {
        super.onOpen(webSocket, response);
        Logu.v("live-ws", "WebSocket已连接");

        if (activity() == null) return;

        //发送认证包
        try {
            JSONObject object = new JSONObject();
            if (SharedPreferencesUtil.getBoolean("live_by_guest", false)) object.put("uid", 0);
            else object.put("uid", mid);
            object.put("roomid", roomid);
            object.put("protover", LiveDanmuFrames.PROTOCOL);
            object.put("platform", "web");
            object.put("buvid", NetWorkUtil.getCookies().getOrDefault("buvid3", ""));
            object.put("type", 2);
            object.put("key", key);

            byte[] auth = object.toString().getBytes(StandardCharsets.UTF_8);
            if (!webSocket.send(messageData.getData(1, 7, auth))) disconnected();
        } catch (Exception e) {
            Logu.w("live-ws", "认证发送失败 " + e.getClass().getSimpleName());
            disconnected();
        }
    }

    private class MessageData {

        private synchronized byte[] getPacket(int protocolVersion, int actionCode, byte... data) {
            int headerSize = 16;
            int totalSize = headerSize + data.length;
            byte[] packet = new byte[totalSize];

            packet[0] = (byte) (totalSize >> 24);
            packet[1] = (byte) (totalSize >> 16);
            packet[2] = (byte) (totalSize >> 8);
            packet[3] = (byte) (totalSize);

            packet[4] = (byte) (0);
            packet[5] = (byte) (headerSize);

            packet[6] = (byte) 0;
            packet[7] = (byte) protocolVersion;

            packet[8] = (byte) 0;
            packet[9] = (byte) 0;
            packet[10] = (byte) 0;
            packet[11] = (byte) actionCode;

            packet[12] = (byte) (seq >> 24);
            packet[13] = (byte) (seq >> 16);
            packet[14] = (byte) (seq >> 8);
            packet[15] = (byte) (seq);
            seq++;

            System.arraycopy(data, 0, packet, headerSize, data.length);
            //不打印包内容：认证包（action=7）含直播间 token/key，且原生 Log 不受日志开关控制
            return packet;
        }

        public ByteString getData(int protocolVersion, int actionCode, byte... data) {
            return ByteString.of(getPacket(protocolVersion, actionCode, data));
        }
    }

    @Override
    public void onMessage(@NonNull WebSocket socket, @NonNull ByteString bytes) {
        if (activity() == null || bytes.size() > LiveDanmuFrames.LIMIT) return;
        try {
            LiveDanmuFrames.read(bytes.toByteArray(), this::receive);
        } catch (IOException | RuntimeException e) {
            Logu.w("live-ws", "弹幕分帧失败 " + e.getClass().getSimpleName());
        }
    }

    private void receive(int operation, String body) {
        PlayerActivity owner = activity();
        if (owner == null) return;
        if (operation == 5) {
            plainPackage(body);
        } else if (operation == 3) {
            postToUi(owner, () -> owner.liveDanmuReply(generation));
        } else if (operation == 8) {
            try {
                if (new JSONObject(body).getInt("code") == 0) {
                    postToUi(owner, () -> owner.liveDanmuAuthenticated(generation));
                    return;
                }
            } catch (org.json.JSONException e) {
                Logu.w("live-ws", "认证响应格式异常");
            }
            disconnected();
        }
    }

    @Override
    public void onClosing(@NonNull WebSocket socket, int code, @NonNull String reason) {
        socket.close(1000, null);
        disconnected();
    }

    @Override
    public void onClosed(@NonNull WebSocket socket, int code, @NonNull String reason) {
        disconnected();
    }

    @Override
    public void onFailure(@NonNull WebSocket socket, @NonNull Throwable t, Response response) {
        Logu.w("live-ws", "弹幕连接中断 " + t.getClass().getSimpleName());
        disconnected();
    }

    private void plainPackage(String body) {
        try {
            JSONObject result = new JSONObject(body);
            JSONObject data;
            PlayerActivity activity = activity();
            String command = result.getString("cmd");
            if (command.startsWith("DANMU_MSG:")) command = "DANMU_MSG";
            switch (command) {

                //聊天弹幕
                case "DANMU_MSG": {
                    JSONArray info = result.getJSONArray("info");
                    JSONArray meta = info.optJSONArray(0);
                    JSONObject extra = meta == null ? null : meta.optJSONObject(15);
                    JSONObject user = extra == null ? null : extra.optJSONObject("user");
                    JSONObject base = user == null ? null : user.optJSONObject("base");
                    String nickname = base == null ? "" : base.optString("name", "");
                    JSONArray sender = info.optJSONArray(2);
                    if (nickname.isEmpty() && sender != null) nickname = sender.optString(1, "");
                    String content = info.getString(1);
                    final String text = !nickname.isEmpty() && SharedPreferencesUtil.getBoolean("player_danmaku_showsender", true)
                            ? nickname + "：" + content : content;
                    postDisplay(activity, () -> activity.addDanmaku(text, Color.WHITE));
                    break;
                }

                //看过的人数
                case "WATCHED_CHANGE": {
                    data = result.getJSONObject("data");
                    final PlayerActivity act = activity;
                    if (act != null) {
                        final String watched = data.getString("text_large");
                        //online_number 由 UI 线程的 onlineTimer 读取，跨线程写也收口到主线程
                        postDisplay(act, () -> act.online_number = watched);
                    }
                    break;
                }

                case "INTERACT_WORD": {
                    data = result.getJSONObject("data");

                    //进入直播间
                    if (data.getInt("msg_type") == 1) {
                        final String uname = data.getString("uname");
                        postDisplay(activity, () -> activity.addDanmaku(uname + " 进入了直播间", Color.CYAN, 12, 4, 0));
                    }

                    break;
                }

                //送礼弹幕
                case "SEND_GIFT": {
                    data = result.getJSONObject("data");
                    final String content2 = data.getString("uname") + " " + data.getString("action") + data.getInt("num") + "个" + data.getString("giftName");
                    postDisplay(activity, () -> activity.addDanmaku(content2, Color.WHITE, 25, 1, Color.argb(160, 255, 80, 80)));
                    break;
                }

                //特殊入场
                case "ENTRY_EFFECT": {
                    data = result.getJSONObject("data");
                    final String content3 = data.getString("copy_writing").replace("<%", "").replace("%>", "");
                    postDisplay(activity, () -> activity.addDanmaku(content3, Color.WHITE, 25, 1, Color.argb(160, 80, 80, 255)));
                    break;
                }

                //通知消息
                case "NOTICE_MSG": {
                    final String msgCommon = result.getString("msg_common");
                    postDisplay(activity, () -> activity.addDanmaku(msgCommon, Color.RED, 25, 1, Color.argb(60, 255, 255, 255)));
                    break;
                }

                //直播间消息修改
                case "ROOM_CHANGE": {
                    data = result.getJSONObject("data");
                    final PlayerActivity act = activity;
                    if (act != null) {
                        final String title = data.getString("title");
                        postDisplay(act, () -> {
                            try {
                                act.text_title.setText(title);
                            } catch (Exception ignore) {
                            }
                        });
                    }
                    break;
                }

                default:
                    break;
            }

        } catch (Exception e) {
            Logu.w("live-ws", "弹幕消息格式异常 " + e.getClass().getSimpleName());
        }
    }
}
