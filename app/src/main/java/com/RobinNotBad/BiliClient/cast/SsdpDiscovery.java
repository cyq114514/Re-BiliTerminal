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
 * <p>搜索是阻塞的，跑在独立线程；{@link #cancel()} 可在页面关闭时提前结束。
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

    /** 当前搜索轮次；0=没有进行中的搜索。取消后新一轮使用新编号，旧轮次收尾不得改它。 */
    private static volatile int activeGeneration = 0;
    private static volatile int generationSeq = 0;
    private static volatile MulticastSocket socket;

    private SsdpDiscovery() {
    }

    public static boolean isRunning() {
        return activeGeneration != 0;
    }

    /** 轮次隔离纯判断：取消后旧轮的 activeGeneration 已变，它的收尾不能再动新轮。 */
    public static boolean shouldContinueRound(int generation, int currentGeneration) {
        return generation > 0 && generation == currentGeneration;
    }

    public static void search(Context context, Callback callback) {
        search(context, 8000, callback);
    }

    /**
     * 开始一轮搜索。
     *
     * @param timeoutMs 等待电视响应的时长，建议 8-12 秒（电视的 SSDP 响应经常延迟 2-3 秒）
     */
    public static void search(Context context, int timeoutMs, Callback callback) {
        if (isRunning()) return;
        final int generation = ++generationSeq;
        activeGeneration = generation;
        final Context appContext = context.getApplicationContext();
        Thread thread = new Thread(() -> runSearch(appContext, timeoutMs, callback, generation), "cast-ssdp");
        thread.setDaemon(true);
        thread.start();
    }

    /** 提前结束当前搜索（页面退出时调用）。只作废当前轮，不影响之后发起的新轮。 */
    public static void cancel() {
        activeGeneration = 0;
        MulticastSocket current = socket;
        if (current != null) {
            try {
                current.close();
            } catch (Throwable ignored) {
            }
        }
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
            socket = local;
            local.setSoTimeout(600);
            local.setTimeToLive(4);
            InetAddress group = InetAddress.getByName(SSDP_ADDRESS);

            // 连发两轮：不少电视会丢掉第一个 M-SEARCH
            for (int round = 0; round < 2 && shouldContinueRound(generation, activeGeneration); round++) {
                for (String target : SEARCH_TARGETS) {
                    byte[] data = buildSearch(target).getBytes("UTF-8");
                    local.send(new DatagramPacket(data, data.length, group, SSDP_PORT));
                }
                sleep(320);
            }

            if (shouldContinueRound(generation, activeGeneration)) callback.onProgress("正在搜索局域网设备…");

            Set<String> seen = new HashSet<>();
            byte[] buffer = new byte[4096];
            long deadline = System.currentTimeMillis() + Math.max(2000, timeoutMs);
            while (shouldContinueRound(generation, activeGeneration) && System.currentTimeMillis() < deadline) {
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
                    if (device.isUsable() && shouldContinueRound(generation, activeGeneration)) callback.onDevice(device);
                } catch (Throwable t) {
                    // 单个设备描述拉取失败不影响其它设备
                    Logu.w(TAG, "设备描述失败 " + location + "：" + t);
                }
            }
        } catch (Throwable t) {
            Logu.e(TAG, "SSDP 搜索失败：" + t);
            if (shouldContinueRound(generation, activeGeneration)) {
                callback.onProgress("搜索失败，请确认手机与电视在同一 Wi-Fi");
            }
        } finally {
            final boolean stillCurrent = shouldContinueRound(generation, activeGeneration);
            if (stillCurrent) activeGeneration = 0;
            //正常超时结束也要关：此前只有 cancel() 与异常打断会 close，每轮搜索漏一个 UDP fd，
            //要等 GC 才回收；close 幂等，cancel() 已关过时无副作用。
            //按轮次收口：只清/关本轮自己的 socket，只结束仍属于本轮的状态与回调；
            //快速「取消→再搜索」时，旧轮 finally 不能再把新轮的 running/UI 收掉。
            MulticastSocket closing = local;
            if (closing != null && socket == closing) socket = null;
            if (closing != null) {
                try {
                    closing.close();
                } catch (Throwable ignored) {
                }
            }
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
