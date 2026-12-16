package com.RobinNotBad.BiliClient.util;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/** Stream cap applied before Android's image decoder sees the staged file. */
public final class WallpaperCopy {
    private WallpaperCopy() {}

    public static void copy(InputStream in, OutputStream out, int limit) throws IOException {
        byte[] buffer = new byte[8192];
        if (limit < 0) throw new IOException("Invalid wallpaper limit");
        int remaining = limit;
        while (true) {
            if (remaining == 0) {
                if (in.read() != -1) throw new IOException("Wallpaper exceeds limit");
                return;
            }
            int n = in.read(buffer, 0, Math.min(buffer.length, remaining));
            if (n < 0) return;
            if (n == 0) {
                int one = in.read();
                if (one < 0) return;
                out.write(one);
                remaining--;
            } else {
                out.write(buffer, 0, n);
                remaining -= n;
            }
        }
    }
}
