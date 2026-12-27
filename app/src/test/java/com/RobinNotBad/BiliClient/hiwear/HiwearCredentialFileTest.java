package com.RobinNotBad.BiliClient.hiwear;
import java.io.File;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.Queue;
import java.util.concurrent.Executor;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class HiwearCredentialFileTest {
    @Rule public TemporaryFolder tmp=new TemporaryFolder();
    static class QueueIo implements Executor {
        Queue<Runnable> q=new ArrayDeque<>();
        public void execute(Runnable r){q.add(r);}
        void run(){while(!q.isEmpty())q.remove().run();}
    }
    @Test public void queuedWritesCannotBringOldAccountBackAfterLogout() throws Exception {
        File root=tmp.newFolder("no_backup"); QueueIo io=new QueueIo();
        HiwearCredentialFile first=new HiwearCredentialFile(root,io);assertEquals("",first.read());
        first.write("FIRST_FIXTURE");first.write("SECOND_FIXTURE");assertEquals(1,io.q.size());
        first.flush();assertEquals("SECOND_FIXTURE",new HiwearCredentialFile(root,io).read());
        first.write("");first.flush();io.run();assertEquals("",new HiwearCredentialFile(root,io).read());
        assertFalse(new File(root,"hiwear/session-v1").exists());assertFalse(new File(root,"hiwear/.pending").exists());
    }
    @Test public void changedInstallRootCannotRestoreAndEmptyDefaultDoesNotCreateCredentialFile() throws Exception {
        File a=tmp.newFolder("installA"),b=tmp.newFolder("installB");QueueIo io=new QueueIo();
        HiwearCredentialFile old=new HiwearCredentialFile(a,io);old.read();old.write("ONLY_IN_INSTALL_A");old.flush();
        HiwearCredentialFile fresh=new HiwearCredentialFile(b,io);assertEquals("",fresh.read());
        fresh.write("");fresh.flush();assertFalse(new File(b,"hiwear").exists());
        Files.write(new File(a,"hiwear/session-v1").toPath(),new byte[129*1024]);
        assertEquals("",new HiwearCredentialFile(a,io).read());
    }
    @Test public void unavailablePrivateDirectoryNeverFallsBackOntoSharedStorage() throws Exception {
        HiwearCredentialFile store=new HiwearCredentialFile(null,r->{});assertEquals("",store.read());
        store.write("FIXTURE");try{store.flush();fail();}catch(java.io.IOException expected){}
        store.write("");store.flush();
    }
}
