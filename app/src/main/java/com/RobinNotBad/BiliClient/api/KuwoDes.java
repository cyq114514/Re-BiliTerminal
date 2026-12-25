package com.RobinNotBad.BiliClient.api;

import java.nio.charset.StandardCharsets;

import okio.ByteString;

/**
 * 酷我音乐非标准 DES（kwDES）加解密，以及取流接口 {@code ekey} 的解密。
 *
 * <p>酷我的 DES 变体与标准 DES 有三处不同：位序为 LSB-first、S-box 按字节对齐分组、
 * 密钥/轮密钥的装箱方式不同，所以标准 JCE 的 DES 不能直接通用，这里按酷我客户端的
 * 实现独立重写了一遍（纯 Java，无 Android 依赖，方便 JVM 单测）。
 *
 * <p>取流接口对加密格式（mflac / mgg 等）返回的 {@code ekey} 是
 * 「Base64(kwDES(随机 user 前缀 + 真实密钥))」，{@link #decryptEkey(String, String)}
 * 会先 Base64 解码、kwDES 解密，再校验并去掉本次请求的 user 前缀。
 */
public final class KuwoDes {

    /** 酷我取流接口固定使用的基础密钥 */
    private static final byte[] DEFAULT_KEY = "ylzsxkwm".getBytes(StandardCharsets.US_ASCII);

    private static final int[] EXPANSION = {
            31, 0, 1, 2, 3, 4, -1, -1, 3, 4, 5, 6, 7, 8, -1, -1,
            7, 8, 9, 10, 11, 12, -1, -1, 11, 12, 13, 14, 15, 16, -1, -1,
            15, 16, 17, 18, 19, 20, -1, -1, 19, 20, 21, 22, 23, 24, -1, -1,
            23, 24, 25, 26, 27, 28, -1, -1, 27, 28, 29, 30, 31, 30, -1, -1
    };

    private static final int[] INITIAL_PERMUTATION = {
            57, 49, 41, 33, 25, 17, 9, 1, 59, 51, 43, 35, 27, 19, 11, 3,
            61, 53, 45, 37, 29, 21, 13, 5, 63, 55, 47, 39, 31, 23, 15, 7,
            56, 48, 40, 32, 24, 16, 8, 0, 58, 50, 42, 34, 26, 18, 10, 2,
            60, 52, 44, 36, 28, 20, 12, 4, 62, 54, 46, 38, 30, 22, 14, 6
    };

    private static final int[] INVERSE_PERMUTATION = {
            39, 7, 47, 15, 55, 23, 63, 31, 38, 6, 46, 14, 54, 22, 62, 30,
            37, 5, 45, 13, 53, 21, 61, 29, 36, 4, 44, 12, 52, 20, 60, 28,
            35, 3, 43, 11, 51, 19, 59, 27, 34, 2, 42, 10, 50, 18, 58, 26,
            33, 1, 41, 9, 49, 17, 57, 25, 32, 0, 40, 8, 48, 16, 56, 24
    };

    private static final int[] SHIFT_SCHEDULE = {1, 1, 2, 2, 2, 2, 2, 2, 1, 2, 2, 2, 2, 2, 2, 1};
    private static final long[] SHIFT_MASKS = {0L, 0x100001L, 0x300003L};

    private static final int[] PERMUTATION = {
            15, 6, 19, 20, 28, 11, 27, 16, 0, 14, 22, 25, 4, 17, 30, 9,
            1, 7, 23, 13, 31, 26, 2, 8, 18, 12, 29, 5, 21, 10, 3, 24
    };

    private static final int[] PC1 = {
            56, 48, 40, 32, 24, 16, 8, 0, 57, 49, 41, 33, 25, 17, 9, 1,
            58, 50, 42, 34, 26, 18, 10, 2, 59, 51, 43, 35, 62, 54, 46, 38,
            30, 22, 14, 6, 61, 53, 45, 37, 29, 21, 13, 5, 60, 52, 44, 36,
            28, 20, 12, 4, 27, 19, 11, 3
    };

    private static final int[] PC2 = {
            13, 16, 10, 23, 0, 4, -1, -1, 2, 27, 14, 5, 20, 9, -1, -1,
            22, 18, 11, 3, 25, 7, -1, -1, 15, 6, 26, 19, 12, 1, -1, -1,
            40, 51, 30, 36, 46, 54, -1, -1, 29, 39, 50, 44, 32, 47, -1, -1,
            43, 48, 38, 55, 33, 52, -1, -1, 45, 41, 49, 35, 28, 31, -1, -1
    };

    private static final int[][] S_BOXES = {
            {
                    14, 4, 3, 15, 2, 13, 5, 3, 13, 14, 6, 9, 11, 2, 0, 5,
                    4, 1, 10, 12, 15, 6, 9, 10, 1, 8, 12, 7, 8, 11, 7, 0,
                    0, 15, 10, 5, 14, 4, 9, 10, 7, 8, 12, 3, 13, 1, 3, 6,
                    15, 12, 6, 11, 2, 9, 5, 0, 4, 2, 11, 14, 1, 7, 8, 13
            },
            {
                    15, 0, 9, 5, 6, 10, 12, 9, 8, 7, 2, 12, 3, 13, 5, 2,
                    1, 14, 7, 8, 11, 4, 0, 3, 14, 11, 13, 6, 4, 1, 10, 15,
                    3, 13, 12, 11, 15, 3, 6, 0, 4, 10, 1, 7, 8, 4, 11, 14,
                    13, 8, 0, 6, 2, 15, 9, 5, 7, 1, 10, 12, 14, 2, 5, 9
            },
            {
                    10, 13, 1, 11, 6, 8, 11, 5, 9, 4, 12, 2, 15, 3, 2, 14,
                    0, 6, 13, 1, 3, 15, 4, 10, 14, 9, 7, 12, 5, 0, 8, 7,
                    13, 1, 2, 4, 3, 6, 12, 11, 0, 13, 5, 14, 6, 8, 15, 2,
                    7, 10, 8, 15, 4, 9, 11, 5, 9, 0, 14, 3, 10, 7, 1, 12
            },
            {
                    7, 10, 1, 15, 0, 12, 11, 5, 14, 9, 8, 3, 9, 7, 4, 8,
                    13, 6, 2, 1, 6, 11, 12, 2, 3, 0, 5, 14, 10, 13, 15, 4,
                    13, 3, 4, 9, 6, 10, 1, 12, 11, 0, 2, 5, 0, 13, 14, 2,
                    8, 15, 7, 4, 15, 1, 10, 7, 5, 6, 12, 11, 3, 8, 9, 14
            },
            {
                    2, 4, 8, 15, 7, 10, 13, 6, 4, 1, 3, 12, 11, 7, 14, 0,
                    12, 2, 5, 9, 10, 13, 0, 3, 1, 11, 15, 5, 6, 8, 9, 14,
                    14, 11, 5, 6, 4, 1, 3, 10, 2, 12, 15, 0, 13, 2, 8, 5,
                    11, 8, 0, 15, 7, 14, 9, 4, 12, 7, 10, 9, 1, 13, 6, 3
            },
            {
                    12, 9, 0, 7, 9, 2, 14, 1, 10, 15, 3, 4, 6, 12, 5, 11,
                    1, 14, 13, 0, 2, 8, 7, 13, 15, 5, 4, 10, 8, 3, 11, 6,
                    10, 4, 6, 11, 7, 9, 0, 6, 4, 2, 13, 1, 9, 15, 3, 8,
                    15, 3, 1, 14, 12, 5, 11, 0, 2, 12, 14, 7, 5, 10, 8, 13
            },
            {
                    4, 1, 3, 10, 15, 12, 5, 0, 2, 11, 9, 6, 8, 7, 6, 9,
                    11, 4, 12, 15, 0, 3, 10, 5, 14, 13, 7, 8, 13, 14, 1, 2,
                    13, 6, 14, 9, 4, 1, 2, 14, 11, 13, 5, 0, 1, 10, 8, 3,
                    0, 11, 3, 5, 9, 4, 15, 2, 7, 8, 12, 15, 10, 7, 6, 12
            },
            {
                    13, 7, 10, 0, 6, 9, 5, 15, 8, 4, 3, 10, 11, 14, 12, 5,
                    2, 11, 9, 6, 15, 12, 0, 3, 4, 1, 14, 13, 1, 2, 7, 8,
                    1, 2, 12, 15, 10, 4, 0, 3, 13, 14, 6, 9, 7, 8, 9, 6,
                    15, 1, 5, 12, 3, 10, 14, 5, 8, 7, 11, 0, 4, 13, 2, 11
            }
    };

    private KuwoDes() {
    }

    /** 按位映射：mapper 中 -1 占位输出 0，其余把输入的 mapper[i] 位搬到输出的 i 位。 */
    private static long permute(long data, int[] mapper) {
        long result = 0L;
        for (int i = 0; i < mapper.length; i++) {
            int source = mapper[i];
            if (source < 0) continue;
            if ((data & (1L << source)) != 0L) result |= 1L << i;
        }
        return result;
    }

    private static long[] deriveKeys(long keyInt) {
        long key56 = permute(keyInt, PC1);
        long[] roundKeys = new long[16];
        for (int i = 0; i < 16; i++) {
            int shift = SHIFT_SCHEDULE[i];
            long mask = SHIFT_MASKS[shift];
            key56 = ((key56 & mask) << (28 - shift)) | ((key56 & ~mask) >>> shift);
            roundKeys[i] = permute(key56, PC2);
        }
        return roundKeys;
    }

    private static long feistel(long halfBlock, long subkey) {
        long expanded = permute(halfBlock, EXPANSION);
        long mixed = expanded ^ subkey;
        long sOutput = 0L;
        for (int i = 7; i >= 0; i--) {
            int sixBits = (int) ((mixed >>> (i * 8)) & 0x3FL);
            sOutput = (sOutput << 4) | S_BOXES[i][sixBits];
        }
        return permute(sOutput, PERMUTATION);
    }

    private static long cryptBlock(long block, long[] roundKeys) {
        long permuted = permute(block, INITIAL_PERMUTATION);
        long left = permuted & 0xFFFFFFFFL;
        long right = (permuted >>> 32) & 0xFFFFFFFFL;
        for (long subkey : roundKeys) {
            long newRight = left ^ feistel(right, subkey);
            left = right;
            right = newRight;
        }
        long combined = (left << 32) | right;
        return permute(combined, INVERSE_PERMUTATION);
    }

    /**
     * kwDES 分组加/解密（ECB，零填充到 8 字节倍数）。
     *
     * @param data    输入字节
     * @param key     8 字节密钥（酷我取流固定为 {@code ylzsxkwm}）
     * @param decrypt true 解密 / false 加密
     */
    public static byte[] desCrypt(byte[] data, byte[] key, boolean decrypt) {
        long keyInt = 0L;
        for (int i = 7; i >= 0; i--) {
            keyInt = (keyInt << 8) | (key[i] & 0xFFL);
        }
        long[] roundKeys = deriveKeys(keyInt);
        if (decrypt) {
            for (int i = 0; i < 8; i++) {
                long tmp = roundKeys[i];
                roundKeys[i] = roundKeys[15 - i];
                roundKeys[15 - i] = tmp;
            }
        }
        int blocks = (data.length + 7) / 8;
        byte[] output = new byte[blocks * 8];
        for (int b = 0; b < blocks; b++) {
            int offset = b * 8;
            int chunkLen = Math.min(8, data.length - offset);
            long blockInt = 0L;
            for (int i = 0; i < chunkLen; i++) {
                blockInt |= (data[offset + i] & 0xFFL) << (8 * i);
            }
            long processed = cryptBlock(blockInt, roundKeys);
            for (int i = 0; i < 8; i++) {
                output[offset + i] = (byte) (processed >>> (8 * i));
            }
        }
        return output;
    }

    /** kwDES 加密后 Base64 编码。 */
    public static String base64Encrypt(String msg) {
        byte[] cipher = desCrypt(msg.getBytes(StandardCharsets.UTF_8), DEFAULT_KEY, false);
        return ByteString.of(cipher).base64();
    }

    /**
     * Base64 解码后 kwDES 解密，去掉尾部 {@code \0} 填充并按 UTF-8 解码。
     *
     * @throws IllegalArgumentException Base64 或 UTF-8 解码失败
     */
    public static String base64Decrypt(String msg) {
        ByteString cipher = ByteString.decodeBase64(msg);
        if (cipher == null) throw new IllegalArgumentException("Base64 解码失败");
        byte[] decrypted = desCrypt(cipher.toByteArray(), DEFAULT_KEY, true);
        int end = decrypted.length;
        while (end > 0 && decrypted[end - 1] == 0) end--;
        return new String(decrypted, 0, end, StandardCharsets.UTF_8);
    }

    /**
     * 解密取流接口返回的 {@code ekey}：Base64 解码 → kwDES 解密 → 去掉本次 {@code user} 前缀。
     *
     * @param rawEkey 接口返回的 ekey 原文
     * @param user    本次请求使用的随机 user 字符串
     * @return 去掉 user 前缀后的真实解密密钥
     * @throws IllegalArgumentException 解密失败或前缀不匹配
     */
    public static String decryptEkey(String rawEkey, String user) {
        if (rawEkey == null || rawEkey.isEmpty()) throw new IllegalArgumentException("ekey 为空");
        String decrypted = base64Decrypt(rawEkey);
        if (user != null && !user.isEmpty() && decrypted.startsWith(user)) {
            return decrypted.substring(user.length());
        }
        String preview = decrypted.length() > 20 ? decrypted.substring(0, 20) : decrypted;
        throw new IllegalArgumentException("ekey 解密结果与 user 不匹配: " + preview);
    }
}
