package com.RobinNotBad.BiliClient.activity.settings;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import androidx.appcompat.view.ContextThemeWrapper;
import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.R;

import java.io.InputStream;
import java.security.MessageDigest;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class WolfSslNoticeTest {
    @Test
    public void aboutExposesWolfSslAndPackagesTheVerbatimLicense() throws Exception {
        Context context = new ContextThemeWrapper(
                ApplicationProvider.getApplicationContext(), R.style.Theme_BiliClient);
        View view = LayoutInflater.from(context).inflate(R.layout.activity_setting_about, null);
        assertNotNull(view.findViewById(R.id.wolfssl_license_entry));
        assertTrue(context.getString(R.string.about_source).contains("wolfSSL"));
        assertTrue(context.getString(R.string.about_wolfssl_notice).contains("GPL v3"));

        MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
        try (InputStream license = context.getResources().openRawResource(R.raw.wolfssl_gpl_v3)) {
            byte[] buffer = new byte[4096];
            int count;
            while ((count = license.read(buffer)) != -1) sha256.update(buffer, 0, count);
        }
        String expected = "8ceb4b9ee5adedde47b31e975c1d90c73ad27b6b165a1dcd80c7c545eb65b903";
        byte[] expectedBytes = new byte[32];
        for (int i = 0; i < expectedBytes.length; i++) {
            expectedBytes[i] = (byte) Integer.parseInt(expected.substring(i * 2, i * 2 + 2), 16);
        }
        assertArrayEquals(expectedBytes, sha256.digest());
    }
}
