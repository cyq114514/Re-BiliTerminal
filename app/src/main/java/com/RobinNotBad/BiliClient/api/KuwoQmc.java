package com.RobinNotBad.BiliClient.api;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * 酷我加密音质（mflac / mgg）的解密实现。
 *
 * <p>取流接口对加密格式返回 {@code ekey}（kwDES 解密后是一段 QQ 音乐 QMC 格式的密钥），
 * 音频内容是完整加密的 QMCv2 流（从字节 0 开始），必须按绝对偏移解密后才能交给播放器。
 * 这里把 HotDownloader 依赖的 um_crypto（tc_tea CBC + QMCv2 Map/RC4）按纯 Java 重写，
 * 不引入 NDK/新依赖；未加密的 flac / mp3 / ogg / aac 不经过本类。
 */
public final class KuwoQmc {

    private static final int TEA_ROUNDS = 16;
    private static final int DELTA = 0x9e3779b9;
    private static final byte[] EKEY_V2_PREFIX =
            "UVFNdXNpYyBFbmNWMixLZXk6".getBytes(StandardCharsets.US_ASCII);
    private static final int[] EKEY_V2_KEY1 = {
            0x33, 0x38, 0x36, 0x5A, 0x4A, 0x59, 0x21, 0x40, 0x23, 0x2A, 0x24, 0x25, 0x5E, 0x26, 0x29, 0x28
    };
    private static final int[] EKEY_V2_KEY2 = {
            0x2A, 0x2A, 0x23, 0x21, 0x28, 0x23, 0x24, 0x25, 0x26, 0x5E, 0x61, 0x31, 0x63, 0x5A, 0x2C, 0x54
    };
    private static final byte[] EKEY_SIMPLE_KEY = makeSimpleKey();

    private static final int V1_KEY_SIZE = 128;
    private static final int FIRST_SEGMENT_SIZE = 0x80;
    private static final int OTHER_SEGMENT_SIZE = 0x1400;
    private static final int RC4_STREAM_CACHE_SIZE = OTHER_SEGMENT_SIZE + 512;
    private static final int INDEX_OFFSET = 71214;

    private KuwoQmc() {
    }

    private static byte[] makeSimpleKey() {
        byte[] out = new byte[8];
        for (int i = 0; i < out.length; i++) {
            double v = Math.abs(Math.tan(106.0 + i * 0.1)) * 100.0;
            out[i] = (byte) ((int) v);
        }
        return out;
    }

    // ==================== tc_tea（Tencent modified TEA，16 轮，CBC） ====================

    private static int[] parseTeaKey(byte[] key) {
        if (key == null || key.length != 16) throw new IllegalArgumentException("tc_tea 密钥必须为 16 字节");
        int[] out = new int[4];
        for (int i = 0; i < 4; i++) {
            out[i] = ((key[i * 4] & 0xFF) << 24) | ((key[i * 4 + 1] & 0xFF) << 16)
                    | ((key[i * 4 + 2] & 0xFF) << 8) | (key[i * 4 + 3] & 0xFF);
        }
        return out;
    }

    private static int ecbSingleRound(int value, int sum, int key1, int key2) {
        int left = (value << 4) + key1;
        int right = (value >>> 5) + key2;
        int mid = sum + value;
        return left ^ mid ^ right;
    }

    private static long ecbDecrypt(long block, int[] key) {
        int y = (int) (block >>> 32);
        int z = (int) block;
        int sum = DELTA * TEA_ROUNDS;
        for (int i = 0; i < TEA_ROUNDS; i++) {
            z -= ecbSingleRound(y, sum, key[2], key[3]);
            y -= ecbSingleRound(z, sum, key[0], key[1]);
            sum -= DELTA;
        }
        return ((long) y << 32) | (z & 0xFFFFFFFFL);
    }

    private static long readBe64(byte[] buf, int off) {
        long v = 0L;
        for (int i = 0; i < 8; i++) v = (v << 8) | (buf[off + i] & 0xFFL);
        return v;
    }

    private static void writeBe64(byte[] buf, int off, long v) {
        for (int i = 7; i >= 0; i--) {
            buf[off + i] = (byte) v;
            v >>>= 8;
        }
    }

    /** tc_tea CBC 解密（自动去掉 pad/salt 与零填充）。 */
    static byte[] tcTeaDecrypt(byte[] cipher, int[] key) {
        int inputLen = cipher.length;
        if (inputLen < 10 || inputLen % 8 != 0) {
            throw new IllegalArgumentException("tc_tea 密文长度非法: " + inputLen);
        }
        byte[] plain = new byte[inputLen];
        long iv1 = 0L;
        long iv2 = 0L;
        for (int off = 0; off < inputLen; off += 8) {
            long cipherBlock = readBe64(cipher, off);
            long result = cipherBlock ^ iv2;
            long nextIv2 = ecbDecrypt(result, key);
            long plainBlock = nextIv2 ^ iv1;
            writeBe64(plain, off, plainBlock);
            iv1 = cipherBlock;
            iv2 = nextIv2;
        }
        int padSize = plain[0] & 0b111;
        int start = 1 + padSize + 2;
        int end = inputLen - 7;
        if (end < start) throw new IllegalArgumentException("tc_tea 明文长度非法");
        for (int i = end; i < inputLen; i++) {
            if (plain[i] != 0) throw new IllegalArgumentException("tc_tea 填充校验失败");
        }
        return Arrays.copyOfRange(plain, start, end);
    }

    // ==================== ekey 解密（QMC 格式） ====================

    private static byte[] base64Decode(byte[] data) {
        String encoded = new String(data, StandardCharsets.US_ASCII);
        okio.ByteString decoded = okio.ByteString.decodeBase64(encoded);
        if (decoded == null) throw new IllegalArgumentException("Base64 解码失败");
        return decoded.toByteArray();
    }

    private static boolean startsWith(byte[] data, byte[] prefix) {
        if (data.length < prefix.length) return false;
        for (int i = 0; i < prefix.length; i++) {
            if (data[i] != prefix[i]) return false;
        }
        return true;
    }

    private static byte[] decryptEkeyV1(byte[] ekey) {
        byte[] decoded = base64Decode(ekey);
        if (decoded.length < 12) throw new IllegalArgumentException("ekey 过短");
        byte[] header = Arrays.copyOfRange(decoded, 0, 8);
        byte[] cipher = Arrays.copyOfRange(decoded, 8, decoded.length);
        byte[] teaKey = new byte[16];
        for (int i = 0; i < 8; i++) {
            teaKey[i * 2] = EKEY_SIMPLE_KEY[i];
            teaKey[i * 2 + 1] = header[i];
        }
        byte[] plain = tcTeaDecrypt(cipher, parseTeaKey(teaKey));
        byte[] out = new byte[8 + plain.length];
        System.arraycopy(header, 0, out, 0, 8);
        System.arraycopy(plain, 0, out, 8, plain.length);
        return out;
    }

    private static byte[] decryptEkeyV2(byte[] ekey) {
        byte[] decoded = base64Decode(ekey);
        decoded = tcTeaDecrypt(decoded, EKEY_V2_KEY1);
        decoded = tcTeaDecrypt(decoded, EKEY_V2_KEY2);
        int n = 0;
        while (n < decoded.length && decoded[n] != 0) n++;
        byte[] inner = Arrays.copyOf(decoded, n);
        return decryptEkeyV1(inner);
    }

    /**
     * 解密取流接口的 ekey 得到 QMCv2 原始密钥。
     *
     * @param ekey 已去掉 kwDES user 前缀的 ekey 字符串
     */
    public static byte[] decryptEkey(String ekey) {
        if (ekey == null || ekey.isEmpty()) throw new IllegalArgumentException("ekey 为空");
        byte[] raw = ekey.getBytes(StandardCharsets.US_ASCII);
        if (startsWith(raw, EKEY_V2_PREFIX)) {
            byte[] rest = Arrays.copyOfRange(raw, EKEY_V2_PREFIX.length, raw.length);
            return decryptEkeyV2(rest);
        }
        return decryptEkeyV1(raw);
    }

    // ==================== QMCv2 文件解密 ====================

    /** 解密器：按绝对文件偏移流式解密（mflac / mgg 从字节 0 起整体加密）。 */
    public interface Cipher {
        void decrypt(byte[] data, int off, int len, long offset);
    }

    public static Cipher createCipher(byte[] key) {
        if (key == null || key.length == 0) throw new IllegalArgumentException("QMC 密钥为空");
        if (key.length > 300) return new Rc4Cipher(key);
        return new MapCipher(key);
    }

    /** 从 ekey 直接创建解密器。 */
    public static Cipher fromEkey(String ekey) {
        return createCipher(decryptEkey(ekey));
    }

    /** QMCv2 Map 型（密钥 1..300 字节）。 */
    private static final class MapCipher implements Cipher {
        private final byte[] key;

        MapCipher(byte[] longKey) {
            this.key = compressKey(longKey);
        }

        @Override
        public void decrypt(byte[] data, int off, int len, long offset) {
            for (int i = 0; i < len; i++) {
                long pos = offset + i;
                if (pos > 0x7FFF) pos %= 0x7FFF;
                data[off + i] ^= key[(int) (pos % V1_KEY_SIZE)];
            }
        }
    }

    static byte[] compressKey(byte[] longKey) {
        int n = longKey.length;
        if (n == 0) throw new IllegalArgumentException("QMC 密钥为空");
        byte[] result = new byte[V1_KEY_SIZE];
        for (int i = 0; i < V1_KEY_SIZE; i++) {
            int idx = (i * i + INDEX_OFFSET) % n;
            int b = longKey[idx] & 0xFF;
            int shift = (idx + 4) % 8;
            result[i] = (byte) (((b << shift) | (b >>> shift)) & 0xFF);
        }
        return result;
    }

    /** QMCv2 RC4 型（密钥 > 300 字节）。 */
    private static final class Rc4Cipher implements Cipher {
        private final byte[] key;
        private final double hash;
        private final byte[] keyStream = new byte[RC4_STREAM_CACHE_SIZE];

        Rc4Cipher(byte[] key) {
            this.key = key;
            this.hash = hashKey(key);
            Rc4 rc4 = new Rc4(key);
            for (int i = 0; i < keyStream.length; i++) keyStream[i] = rc4.generate();
        }

        private static double hashKey(byte[] key) {
            long hash = 1L;
            for (byte b : key) {
                int v = b & 0xFF;
                if (v == 0) continue;
                long next = (hash * v) & 0xFFFFFFFFL;
                if (next == 0L || next <= hash) break;
                hash = next;
            }
            return (double) hash;
        }

        private static long segmentKey(long id, int seed, double hash) {
            if (seed == 0) return 0L;
            long denom = (id + 1L) * (seed & 0xFFL);
            if (denom <= 0) return 0L;
            return (long) (hash / (double) denom * 100.0);
        }

        private void processFirst(byte[] data, int off, int len, long offset) {
            int n = key.length;
            for (int i = 0; i < len; i++) {
                long pos = offset + i;
                long idx = segmentKey(pos, key[(int) (pos % n)] & 0xFF, hash);
                int keyIndex = (int) (idx % n);
                data[off + i] ^= key[keyIndex];
            }
        }

        private void processOther(byte[] data, int off, int len, long offset) {
            int n = key.length;
            long id = offset / OTHER_SEGMENT_SIZE;
            int blockOffset = (int) (offset % OTHER_SEGMENT_SIZE);
            int seed = key[(int) (id % n)] & 0xFF;
            long skip = segmentKey(id, seed, hash) & 0x1FF;
            int start = (int) skip + blockOffset;
            for (int i = 0; i < len; i++) {
                data[off + i] ^= keyStream[start + i];
            }
        }

        @Override
        public void decrypt(byte[] data, int off, int len, long offset) {
            int pos = off;
            long abs = offset;
            int remaining = len;
            if (abs < FIRST_SEGMENT_SIZE) {
                int n = (int) Math.min(FIRST_SEGMENT_SIZE - abs, remaining);
                processFirst(data, pos, n, abs);
                pos += n;
                abs += n;
                remaining -= n;
            }
            int excess = (int) (abs % OTHER_SEGMENT_SIZE);
            if (excess != 0 && remaining > 0) {
                int n = Math.min(OTHER_SEGMENT_SIZE - excess, remaining);
                processOther(data, pos, n, abs);
                pos += n;
                abs += n;
                remaining -= n;
            }
            while (remaining > 0) {
                int n = Math.min(OTHER_SEGMENT_SIZE, remaining);
                processOther(data, pos, n, abs);
                pos += n;
                abs += n;
                remaining -= n;
            }
        }
    }

    private static final class Rc4 {
        private final byte[] state;
        private int i;
        private int j;

        Rc4(byte[] key) {
            int n = key.length;
            state = new byte[n];
            for (int k = 0; k < n; k++) state[k] = (byte) k;
            int jj = 0;
            for (int k = 0; k < n; k++) {
                jj = (jj + (state[k] & 0xFF) + (key[k % n] & 0xFF)) % n;
                swap(k, jj);
            }
        }

        private void swap(int a, int b) {
            byte tmp = state[a];
            state[a] = state[b];
            state[b] = tmp;
        }

        byte generate() {
            int n = state.length;
            i = (i + 1) % n;
            j = (j + (state[i] & 0xFF)) % n;
            swap(i, j);
            int si = state[i] & 0xFF;
            int sj = state[j] & 0xFF;
            return state[(si + sj) % n];
        }
    }

    // ==================== 便捷流式解密 ====================

    /**
     * 边读边解密整个流到输出；{@code inputSize} 仅用于提前终止，实际以 EOF 为准。
     */
    public static long decryptStream(java.io.InputStream in, java.io.OutputStream out,
                                     Cipher cipher) throws IOException {
        byte[] buf = new byte[64 * 1024];
        long offset = 0L;
        int n;
        while ((n = in.read(buf)) != -1) {
            if (n == 0) continue;
            cipher.decrypt(buf, 0, n, offset);
            out.write(buf, 0, n);
            offset += n;
        }
        return offset;
    }
}
