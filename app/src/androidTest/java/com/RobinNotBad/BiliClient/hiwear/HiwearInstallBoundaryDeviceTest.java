package com.RobinNotBad.BiliClient.hiwear;

import android.content.Context;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.File;
import java.util.Arrays;
import okhttp3.Cookie;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

/** Uses the TEST APK sandbox only. Never inspect an actual installed user's account/files. */
@RunWith(AndroidJUnit4.class)
public class HiwearInstallBoundaryDeviceTest {
    @Test public void currentApiStoresOnlyExplicitPersistenceInPrivateInstallRoot() throws Exception {
        verifyInstallBoundary(InstrumentationRegistry.getInstrumentation().getTargetContext());
    }
    static void verifyInstallBoundary(Context test) throws Exception {
        File root=HiwearPrivateStore.privateRoot(test).getCanonicalFile();
        assertEquals(new File(test.getApplicationInfo().dataDir,"no_backup").getCanonicalFile(),root);
        File fixture=new File(root,"hiwear-test-"+System.nanoTime());
        try {
            HiwearCredentialFile disk=new HiwearCredentialFile(fixture,Runnable::run);
            HiwearSessions first=new HiwearSessions(disk);
            HiwearSessions.Handle transientOnly=first.begin("offline",true,true);
            transientOnly.saveFromResponse(HiwearSessions.ORIGIN,Arrays.asList(Cookie.parse(HiwearSessions.ORIGIN,"xf_session=fixture; Path=/; Secure")));
            assertTrue(transientOnly.stageConfirmation("offline"));assertTrue(transientOnly.acceptConfirmation());first.flush();
            assertFalse(new HiwearSessions(new HiwearCredentialFile(fixture,Runnable::run)).active().signedIn());
            HiwearSessions.Handle keep=first.begin("offline",true,false);
            keep.saveFromResponse(HiwearSessions.ORIGIN,Arrays.asList(Cookie.parse(HiwearSessions.ORIGIN,"xf_user=fixture; Max-Age=300; Path=/; Secure")));
            assertTrue(keep.stageConfirmation("offline"));assertTrue(keep.acceptConfirmation());first.flush();
            HiwearSessions restored=new HiwearSessions(new HiwearCredentialFile(fixture,Runnable::run));
            assertTrue(restored.active().signedIn());restored.logout();restored.flush();
            assertFalse(new HiwearSessions(new HiwearCredentialFile(fixture,Runnable::run)).active().signedIn());
        } finally {
            File owned=new File(fixture,"hiwear");
            new File(owned,"session-v1").delete();new File(owned,".pending").delete();
            owned.delete();fixture.delete();
        }
    }
}
