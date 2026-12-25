package com.RobinNotBad.BiliClient.api;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

/** kwDES / ekey 解密纯 JVM 单测（无 Android 依赖）。 */
public class KuwoDesTest {

    @Test
    public void encryptMatchesKnownVectorAndDecryptsBack() {
        //与上游酷我 kwDES 实现共用的已知向量
        String cipher = KuwoDes.base64Encrypt("12345");
        assertEquals("6kgYe3imgc4=", cipher);
        assertEquals("12345", KuwoDes.base64Decrypt(cipher));
    }

    @Test
    public void decryptEkeyStripsUserPrefix() {
        String user = "3456789012";
        String secret = "a1b2c3d4e5f6";
        //取流接口的 ekey = Base64(kwDES(user + 真实密钥))
        String rawEkey = KuwoDes.base64Encrypt(user + secret);
        String decrypted = KuwoDes.decryptEkey(rawEkey, user);
        assertEquals(secret, decrypted);
        assertFalse(decrypted.startsWith(user));
    }

    @Test
    public void decryptEkeyRejectsMismatchedUser() {
        String rawEkey = KuwoDes.base64Encrypt("1234567890secret");
        try {
            KuwoDes.decryptEkey(rawEkey, "999999999");
            fail("user 前缀不匹配应抛异常");
        } catch (IllegalArgumentException expected) {
            assertNotNull(expected.getMessage());
        }
    }

    @Test
    public void decryptEkeyRejectsInvalidBase64() {
        try {
            KuwoDes.decryptEkey("@@not-base64@@", "123");
            fail("非法 Base64 应抛异常");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().length() > 0);
        }
    }
}
