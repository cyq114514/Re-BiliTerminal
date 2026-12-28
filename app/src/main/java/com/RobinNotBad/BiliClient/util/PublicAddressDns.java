package com.RobinNotBad.BiliClient.util;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import okhttp3.Dns;

/** Reject the entire answer before OkHttp can choose a private or special-use endpoint. */
public final class PublicAddressDns {
    private PublicAddressDns() {}

    public static boolean routable(InetAddress ip) {
        if (ip.isAnyLocalAddress() || ip.isLinkLocalAddress() || ip.isSiteLocalAddress()
                || ip.isLoopbackAddress() || ip.isMulticastAddress()) return false;
        byte[] raw = ip.getAddress();
        int a = raw[0] & 255, b = raw[1] & 255, c = raw[2] & 255;
        if (raw.length == 16) {
            // Only global unicast, excluding special-use/transition and documentation ranges.
            return (a & 224) == 32 && !(a == 63 && b == 255 && c < 16)
                    && !(a == 32 && (b == 2 || (b == 1 &&
                    (c < 2 || (c == 13 && (raw[3] & 255) == 184)))));
        }
        return a > 0 && a < 224 && a != 127 && a != 10
                && !(a == 100 && b >= 64 && b <= 127)
                && !(a == 192 && (b == 0 || b == 168 || b == 88))
                && !(a == 198 && (b == 18 || b == 19 || (b == 51 && c == 100)))
                && !(a == 203 && b == 0 && c == 113);
    }

    public static Dns checked(Dns resolver) {
        return host -> {
            List<InetAddress> resolved = resolver.lookup(host);
            if (resolved == null) throw new UnknownHostException();
            List<InetAddress> records = new java.util.ArrayList<>(resolved);
            if (records.isEmpty()) throw new UnknownHostException();
            for (InetAddress ip : records)
                if (ip == null || !routable(ip)) throw new UnknownHostException();
            return java.util.Collections.unmodifiableList(records);
        };
    }

}
