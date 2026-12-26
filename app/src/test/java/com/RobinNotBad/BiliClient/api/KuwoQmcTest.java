package com.RobinNotBad.BiliClient.api;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.nio.charset.StandardCharsets;

/** QMC 解密（tc_tea / Map / RC4）固定向量单测，向量取自 um_crypto 的 Rust 单测。 */
@RunWith(RobolectricTestRunner.class)
public class KuwoQmcTest {

    @Test
    public void tcTeaDecryptsKnownVector() {
        byte[] cipher = new byte[]{
                (byte) 0x91, 0x09, 0x51, 0x62, (byte) 0xe3, (byte) 0xf5, (byte) 0xb6, (byte) 0xdc,
                0x6b, 0x41, 0x4b, 0x50, (byte) 0xd1, (byte) 0xa5, (byte) 0xb8, 0x4e,
                (byte) 0xc5, 0x0d, 0x0c, 0x1b, 0x11, (byte) 0x96, (byte) 0xfd, 0x3c};
        int[] key = {0x31323334, 0x35363738, 0x41424344, 0x45464748};
        byte[] plain = KuwoQmc.tcTeaDecrypt(cipher, key);
        assertArrayEquals(new byte[]{1, 2, 3, 4, 5, 6, 7, 8}, plain);
    }

    @Test
    public void compressKeyMatchesRustVector() {
        byte[] longKey = new byte[325];
        String cycle = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
        for (int i = 0; i < longKey.length; i++) {
            longKey[i] = (byte) cycle.charAt(i % cycle.length());
        }
        byte[] expected = new byte[]{
                (byte) 0x79, (byte) 0xf4, 0x00, 0x75, (byte) 0x9e, 0x36, 0x00, 0x14,
                (byte) 0x8a, 0x63, 0x00, (byte) 0xb4, (byte) 0xbe, 0x77, 0x00, 0x17,
                (byte) 0xba, 0x00, 0x37, 0x00, 0x00, 0x00, (byte) 0xbf, (byte) 0x80,
                0x41, (byte) 0xbf, (byte) 0x83, (byte) 0xdd, (byte) 0xbc, 0x5c, 0x02, 0x43,
                0x14, (byte) 0x82, 0x49, 0x02, 0x00, 0x55, (byte) 0xbe, 0x6d,
                (byte) 0xbf, 0x49, (byte) 0x80, (byte) 0x8e, 0x43, 0x00, (byte) 0xfa, 0x41,
                0x67, (byte) 0xa8, 0x17, (byte) 0xf4, (byte) 0xae, 0x16, 0x15, 0x00,
                (byte) 0xc1, 0x37, (byte) 0x82, (byte) 0xdd, 0x36, 0x21, 0x38, 0x55,
                0x00, 0x79, 0x41, (byte) 0x9e, 0x42, (byte) 0xc1, 0x36, (byte) 0xfa,
                (byte) 0xcf, 0x35, 0x00, 0x00, 0x41, (byte) 0xdd, 0x43, 0x42,
                0x17, 0x4d, (byte) 0x8e, (byte) 0x8a, (byte) 0xdd, 0x00, (byte) 0xbe, (byte) 0xf5,
                0x38, (byte) 0xb4, (byte) 0xbf, 0x00, 0x7a, (byte) 0xcc, 0x4d, 0x02,
                0x00, (byte) 0xcf, (byte) 0xc1, (byte) 0xc1, 0x02, (byte) 0xa8, 0x00, 0x16,
                (byte) 0xc1, (byte) 0xbf, (byte) 0xc2, 0x42, 0x00, 0x49, 0x00, (byte) 0xc1,
                (byte) 0xc2, (byte) 0xf5, 0x00, 0x17, 0x41, (byte) 0xdc, (byte) 0x83, (byte) 0xc2,
                0x00, (byte) 0x9e, 0x41, (byte) 0xc1, 0x71, 0x36, 0x00, (byte) 0x80};
        assertEquals(128, expected.length);
        assertArrayEquals(expected, KuwoQmc.compressKey(longKey));
    }

    @Test
    public void cipherFactoryHandlesMapAndRc4KeySizes() {
        KuwoQmc.Cipher map = KuwoQmc.createCipher(new byte[120]);
        assertNotNull(map);
        byte[] mapData = new byte[16];
        map.decrypt(mapData, 0, 16, 0);

        KuwoQmc.Cipher rc4 = KuwoQmc.createCipher(new byte[512]);
        assertNotNull(rc4);
        byte[] rc4Data = new byte[200];
        rc4.decrypt(rc4Data, 0, 40, 0);
        rc4.decrypt(rc4Data, 40, 60, 40);
        rc4.decrypt(rc4Data, 100, 80, 100);
        rc4.decrypt(rc4Data, 180, 20, 180);
        // 分块顺序解密与整块一次解密一致
        KuwoQmc.Cipher rc4Whole = KuwoQmc.createCipher(new byte[512]);
        byte[] whole = new byte[200];
        rc4Whole.decrypt(whole, 0, 200, 0);
        assertArrayEquals(whole, rc4Data);
    }

    @Test
    public void plaintextAndInvalidInputsAreRejected() {
        byte[] key = "test".getBytes(StandardCharsets.UTF_8);
        assertTrue(KuwoQmc.createCipher(key) != null);
        try {
            KuwoQmc.createCipher(new byte[0]);
            throw new AssertionError("empty key should fail");
        } catch (IllegalArgumentException expected) {
        }
        try {
            KuwoQmc.decryptEkey("");
            throw new AssertionError("empty ekey should fail");
        } catch (IllegalArgumentException expected) {
        }
    }
}
