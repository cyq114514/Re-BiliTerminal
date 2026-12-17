package com.RobinNotBad.BiliClient.cast;

import android.content.Context;
import android.net.wifi.WifiManager;

import com.RobinNotBad.BiliClient.util.Logu;

import java.net.DatagramPacket;
import java.net.InetAddress;
import java.net.MulticastSocket;
import java.net.SocketTimeoutException;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * SSDP 设备发现（DLNA 的发现阶段）。
 *
 * <p>流程：往 {@code 239.255.255.250:1900} 发 M-SEARCH，电视回一个单播响应，
 * 里面带设备描述地址 {@code LOCATION}；再拉描述 XML 拿到 AVTransport 控制地址。
 *
 * <p>Android 默认会丢组播包，所以搜索期间要持有 {@link WifiManager.MulticastLock}；
 * 权限 {@code CHANGE_WIFI_MULTICAST_STATE} 在清单里声明（普通权限，无运行时弹窗）。
 *
 * <p>搜索是阻塞的，跑在独立线程；{@link #cancel(int)} 可在页面关闭时提前结束。
 */
public final class SsdpDiscovery {

    private static final String TAG = "cast-ssdp";
    private static final String SSDP_ADDRESS = "239.255.255.250";
    private static final int SSDP_PORT = 1900;

    private static final String[] SEARCH_TARGETS = {
            "urn:schemas-upnp-org:device:MediaRenderer:1",
            "ssdp:all"
    };

    public interface Callback {
        /** 进度文案（搜索中/失败原因） */
        void onProgress(String message);

        /** 发现一台可用设备。回调在后台线程，UI 操作请自行 post 到主线程 */
        void onDevice(DlnaDevice device);

        /** 本轮搜索结束（无论成功与否） */
        void onFinished();
    }

    private static final SearchRounds<MulticastSocket> ROUNDS = new SearchRounds<>();

    /** 同一把锁内认领、注册、取消和结束，旧线程不会更改新轮状态。 */
    static final class SearchRounds<T> {
        private int active;
        private int sequence;
        private T socket;

        synchronized int begin() {
            if (active != 0) return 0;
            sequence = sequence == Integer.MAX_VALUE ? 1 : sequence + 1;
            return active = sequence;
        }

        synchronized boolean isRunning() {
            return active != 0;
        }

        synchronized boolean owns(int round) {
            return shouldContinueRound(round, active);
        }

        synchronized boolean publish(int round, T value) {
            if (!owns(round)) return false;
            socket = value;
            return true;
        }

        synchronized T cancel(int round) {
            if (!owns(round)) return null;
            T closing = socket;
            finish(round);
            return closing;
        }

        synchronized boolean finish(int round) {
            if (!owns(round)) return false;
            active = 0;
            socket = null;
            return true;
        }
    }

    private SsdpDiscovery() {
    }

    public static boolean isRunning() {
        return ROUNDS.isRunning();
    }

    /** 轮次隔离纯判断：取消后旧轮的 activeGeneration 已变，它的收尾不能再动新轮。 */
    public static boolean shouldContinueRound(int generation, int currentGeneration) {
        return generation > 0 && generation == currentGeneration;
    }

    public static int search(Context context, Callback callback) {
        return search(context, 8000, callback);
    }

    /**
     * 开始一轮搜索。
     *
     * @param timeoutMs 等待电视响应的时长，建议 8-12 秒（电视的 SSDP 响应经常延迟 2-3 秒）
     */
    public static int search(Context context, int timeoutMs, Callback callback) {
        final int generation = ROUNDS.begin();
        if (generation == 0) return 0;
        final Context appContext = context.getApplicationContext();
        Thread thread = new Thread(() -> runSearch(appContext, timeoutMs, callback, generation), "cast-ssdp");
        thread.setDaemon(true);
        thread.start();
        return generation;
    }

    /** 只取消调用方持有的搜索轮次。关闭 socket 不占状态锁。 */
    public static void cancel(int generation) {
        close(ROUNDS.cancel(generation));
    }

    private static void close(MulticastSocket socket) {
        if (socket == null) return;
        socket.close();
    }

    private static void runSearch(Context context, int timeoutMs, Callback callback, final int generation) {
        WifiManager.MulticastLock lock = null;
        MulticastSocket local = null;
        try {
            try {
                WifiManager wifi = (WifiManager) context.getSystemService(Context.WIFI_SERVICE);
                if (wifi != null) {
                    lock = wifi.createMulticastLock("bili-cast");
                    lock.setReferenceCounted(false);
                    lock.acquire();
                }
            } catch (Throwable t) {
                Logu.w(TAG, "多播锁不可用：" + t);
            }

            local = new MulticastSocket(0);
            if (!ROUNDS.publish(generation, local)) return;
            local.setSoTimeout(600);
            local.setTimeToLive(4);
            InetAddress group = InetAddress.getByName(SSDP_ADDRESS);

            // 连发两轮：不少电视会丢掉第一个 M-SEARCH
            for (int round = 0; round < 2 && ROUNDS.owns(generation); round++) {
                for (String target : SEARCH_TARGETS) {
                    byte[] data = buildSearch(target).getBytes("UTF-8");
                    local.send(new DatagramPacket(data, data.length, group, SSDP_PORT));
                }
                sleep(320);
            }

            if (ROUNDS.owns(generation)) callback.onProgress("正在搜索局域网设备…");

            Set<String> seen = new HashSet<>();
            byte[] buffer = new byte[4096];
            long deadline = System.currentTimeMillis() + Math.max(2000, timeoutMs);
            while (ROUNDS.owns(generation) && System.currentTimeMillis() < deadline) {
                DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                try {
                    local.receive(packet);
                } catch (SocketTimeoutException timeout) {
                    continue;
                } catch (Throwable closed) {
                    break;
                }
                String text = new String(packet.getData(), 0, packet.getLength(), "UTF-8");
                String location = header(text, "LOCATION");
                if (location.isEmpty() || !seen.add(location)) continue;
                try {
                    DlnaDevice device = DlnaDevice.fetch(location);
                    if (device.isUsable() && ROUNDS.owns(generation)) callback.onDevice(device);
                } catch (Throwable t) {
                    // 单个设备描述拉取失败不影响其它设备
                    Logu.w(TAG, "设备描述失败 " + location + "：" + t);
                }
            }
        } catch (Throwable t) {
            Logu.e(TAG, "SSDP 搜索失败：" + t);
            if (ROUNDS.owns(generation)) {
                callback.onProgress("搜索失败，请确认手机与电视在同一 Wi-Fi");
            }
        } finally {
            close(local);
            final boolean stillCurrent = ROUNDS.finish(generation);
            try {
                if (lock != null && lock.isHeld()) lock.release();
            } catch (Throwable ignored) {
            }
            if (stillCurrent) callback.onFinished();
        }
    }

    private static String buildSearch(String target) {
        return "M-SEARCH * HTTP/1.1\r\n"
                + "HOST: " + SSDP_ADDRESS + ":" + SSDP_PORT + "\r\n"
                + "MAN: \"ssdp:discover\"\r\n"
                + "MX: 3\r\n"
                + "ST: " + target + "\r\n"
                + "USER-AGENT: Android/1.0 UPnP/1.1 BiliTerminal/1.0\r\n"
                + "\r\n";
    }

    private static String header(String response, String key) {
        String[] lines = response.split("\r\n");
        for (String line : lines) {
            int colon = line.indexOf(':');
            if (colon <= 0) continue;
            if (line.substring(0, colon).trim().toLowerCase(Locale.ROOT).equals(key.toLowerCase(Locale.ROOT))) {
                return line.substring(colon + 1).trim();
            }
        }
        return "";
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }
}
