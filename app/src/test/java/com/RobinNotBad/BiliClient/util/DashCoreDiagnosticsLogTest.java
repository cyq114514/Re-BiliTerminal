package com.RobinNotBad.BiliClient.util;

import java.io.File;
import java.lang.reflect.Field;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.UUID;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class DashCoreDiagnosticsLogTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    @Test public void checkpointsReplaceOneSessionAndCapHistory() throws Exception {
        File dir = temp.newFolder();
        String id = UUID.randomUUID().toString();
        DashCoreDiagnosticsLog.write(dir, id, "early");
        DashCoreDiagnosticsLog.write(dir, id, "later");
        File file = new File(dir, DashCoreDiagnosticsLog.FILE_NAME);
        String text = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        assertTrue(text.contains("later")); assertFalse(text.contains("early"));
        for (int i=0; i<10; i++) DashCoreDiagnosticsLog.write(dir, UUID.randomUUID().toString(), "event-"+i);
        text = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        assertEquals(8,text.split("=== session ", -1).length-1); assertFalse(text.contains(id));
        assertTrue(file.length() <= 256 * 1024);
    }

    private static ThreadPoolExecutor disk() throws Exception {
        Field field=DashCoreDiagnosticsLog.class.getDeclaredField("DISK");
        field.setAccessible(true);
        ThreadPoolExecutor executor=(ThreadPoolExecutor)field.get(null);
        barrier(executor); // previous bounded work has finished
        return executor;
    }

    private static void barrier(ThreadPoolExecutor executor) throws Exception {
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
        // Releasing a blocker does not synchronously drain its full queue.
        while (executor.getQueue().remainingCapacity()==0 && System.nanoTime()<deadline)
            Thread.sleep(5);
        assertTrue(executor.getQueue().remainingCapacity()>0);
        executor.submit(() -> {}).get(5,TimeUnit.SECONDS);
    }

    private static String contents(File file) throws Exception {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    @Test public void rejectedCheckpointStillExportsNewestCompleteSnapshotImmediately() throws Exception {
        File dir=temp.newFolder();
        String id=UUID.randomUUID().toString();
        File live=new File(dir,DashCoreDiagnosticsLog.FILE_NAME);
        DashCoreDiagnosticsLog.write(dir,id,"previous-live-content");
        ThreadPoolExecutor executor=disk();
        CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
        executor.execute(() -> {
            entered.countDown();
            try { release.await(10,TimeUnit.SECONDS); }
            catch(InterruptedException e) { Thread.currentThread().interrupt(); }
        });
        AtomicReference<File> exportedPath = new AtomicReference<>();
        try {
            assertTrue(entered.await(5,TimeUnit.SECONDS));
            int capacity=executor.getQueue().remainingCapacity();
            for(int i=0;i<capacity;i++) executor.execute(() -> {});
            assertEquals(0,executor.getQueue().remainingCapacity());
            AtomicInteger rejected=new AtomicInteger();
            DashCoreDiagnosticsLog.save(dir,id,"native_completion,obsolete",rejected::incrementAndGet);
            DashCoreDiagnosticsLog.save(dir,id,"native_completion,current-generation\ndropped=0",rejected::incrementAndGet);
            assertEquals(2,rejected.get());
            assertTrue(contents(live).contains("previous-live-content"));
            CountDownLatch complete=new CountDownLatch(1);
            AtomicReference<File> result=new AtomicReference<>();
            AtomicReference<Boolean> failed=new AtomicReference<>();
            DashCoreDiagnosticsLog.prepareExport(dir,(file,error) -> {
                result.set(file); failed.set(error); complete.countDown();
            });
            assertTrue("export must not wait behind the full disk queue",complete.await(3,TimeUnit.SECONDS));
            assertEquals(Boolean.FALSE,failed.get());
            File exported=result.get();
            assertNotNull(exported);
            exportedPath.set(exported);
            assertEquals(DashCoreDiagnosticsLog.FILE_NAME,exported.getName());
            assertNotEquals(live,exported);
            String snapshot=contents(exported);
            assertTrue(snapshot.contains("native_completion,current-generation\ndropped=0"));
            assertFalse(snapshot.contains("obsolete"));
            assertFalse(snapshot.contains("previous-live-content"));
            assertTrue(contents(live).contains("previous-live-content"));
        } finally { release.countDown(); }
        barrier(executor);
        // A later periodic write cannot alter the export snapshot the chooser received.
        DashCoreDiagnosticsLog.save(dir,id,"later checkpoint",null);
        barrier(executor);
        File exported=exportedPath.get();
        assertTrue(contents(exported).contains("current-generation"));
        assertFalse(contents(exported).contains("later checkpoint"));
    }

    @Test public void exportSnapshotFailureIsExplicitAndLeavesLiveEvidenceIntact() throws Exception {
        File dir=temp.newFolder();
        String id=UUID.randomUUID().toString();
        DashCoreDiagnosticsLog.write(dir,id,"first preserved evidence");
        File exportDir=new File(dir,"dash-export");
        // Deterministic directory-creation failure, even under a privileged test runner.
        Files.write(exportDir.toPath(),new byte[]{1,2,3});
        CountDownLatch done=new CountDownLatch(1);
        AtomicReference<Boolean> failed=new AtomicReference<>();
        AtomicReference<File> result=new AtomicReference<>();
        DashCoreDiagnosticsLog.prepareExport(dir,(file,error) -> {
            failed.set(error); result.set(file); done.countDown();
        });
        assertTrue(done.await(3,TimeUnit.SECONDS));
        assertEquals(Boolean.TRUE,failed.get());
        assertNull(result.get());
        assertTrue(contents(new File(dir,DashCoreDiagnosticsLog.FILE_NAME)).contains("first preserved evidence"));
        assertArrayEquals(new byte[]{1,2,3},Files.readAllBytes(exportDir.toPath()));
    }

    @Test public void failingCheckpointDoesNotRetryAndExplicitExportCanRecover() throws Exception {
        File blocked=temp.newFile(); // not a directory, so the write must fail
        String id=UUID.randomUUID().toString();
        CountDownLatch failure=new CountDownLatch(1);
        AtomicInteger failures=new AtomicInteger();
        DashCoreDiagnosticsLog.save(blocked,id,"terminal recovered from memory",() -> {
            failures.incrementAndGet(); failure.countDown();
        });
        assertTrue(failure.await(5,TimeUnit.SECONDS));
        disk(); // all submitted work completed; no infinite retry
        assertEquals(1,failures.get());
        assertTrue(blocked.delete());
        assertTrue(blocked.mkdir());
        File result=DashCoreDiagnosticsLog.snapshotForExport(blocked);
        assertNotNull(result);
        assertTrue(contents(result).contains("terminal recovered from memory"));
    }

    @Test public void delayedReceiverReadsOldGenerationAndRetentionOnlyPrunesOwnSlots() throws Exception {
        File dir=temp.newFolder();
        String firstId=UUID.randomUUID().toString(), nextId=UUID.randomUUID().toString();
        DashCoreDiagnosticsLog.write(dir,firstId,"first-generation");
        File first=DashCoreDiagnosticsLog.snapshotForExport(dir);
        assertNotNull(first);
        String firstBytes=contents(first);
        DashCoreDiagnosticsLog.write(dir,nextId,"new-generation");
        File second=DashCoreDiagnosticsLog.snapshotForExport(dir);
        assertNotNull(second);
        assertNotEquals(first,second);
        assertEquals(DashCoreDiagnosticsLog.FILE_NAME,second.getName());
        // Read the receiver's first shared path only AFTER another export has completed.
        assertEquals(firstBytes,contents(first));
        assertFalse(contents(first).contains("new-generation"));
        assertTrue(contents(second).contains("new-generation"));

        File exportRoot=new File(dir,"dash-export");
        File unrelated=new File(exportRoot,"unrelated-user-file");
        Files.write(unrelated.toPath(),new byte[]{4,5,6});
        assertTrue(first.getParentFile().setLastModified(System.currentTimeMillis()-25*60*60*1000L));
        File third=DashCoreDiagnosticsLog.snapshotForExport(dir);
        assertNotNull(third);
        assertFalse("expired URI is removed, never replaced with new data",first.exists());
        for (int i=0;i<5;i++) {
            File current=DashCoreDiagnosticsLog.snapshotForExport(dir);
            assertTrue(current.isFile());
        }
        File[] slots=exportRoot.listFiles(file->file.getName().startsWith("snapshot-"));
        assertNotNull(slots);
        assertTrue(slots.length<=3);
        assertArrayEquals(new byte[]{4,5,6},Files.readAllBytes(unrelated.toPath()));
    }

    @Test public void blockedRetentionDoesNotCreateUnboundedSlotsOrDeleteUnexpectedEvidence() throws Exception {
        File dir=temp.newFolder();
        DashCoreDiagnosticsLog.write(dir,UUID.randomUUID().toString(),"complete witness");
        File oldest=DashCoreDiagnosticsLog.snapshotForExport(dir);
        File privateUnexpected=new File(oldest.getParentFile(),"unexpected");
        Files.write(privateUnexpected.toPath(),new byte[]{7,8,9});
        assertTrue(oldest.getParentFile().setLastModified(System.currentTimeMillis()-25*60*60*1000L));
        File exportRoot=oldest.getParentFile().getParentFile();
        for (int i=0;i<4;i++) {
            try {
                DashCoreDiagnosticsLog.snapshotForExport(dir);
                fail("unexpected file must block own-slot cleanup, not be deleted");
            } catch (java.io.IOException expected) {
                assertArrayEquals(new byte[]{7,8,9},Files.readAllBytes(privateUnexpected.toPath()));
                assertTrue(contents(oldest).contains("complete witness"));
                assertEquals(1,exportRoot.listFiles().length);
            }
        }
    }

    private static void expectRefused(File directory) throws Exception {
        try {
            DashCoreDiagnosticsLog.snapshotForExport(directory);
            fail("aliased or unowned diagnostic artifact must be refused");
        } catch (java.io.IOException expected) {}
    }

    @Test public void exportRootAliasCannotPruneAnotherPrivateDirectory() throws Exception {
        File terminal=temp.newFolder();
        DashCoreDiagnosticsLog.write(terminal,UUID.randomUUID().toString(),"intended terminal");
        File alternate=temp.newFolder();
        DashCoreDiagnosticsLog.write(alternate,UUID.randomUUID().toString(),"alternate private witness");
        File alternateExport=DashCoreDiagnosticsLog.snapshotForExport(alternate);
        assertNotNull(alternateExport);
        File otherRoot=alternateExport.getParentFile().getParentFile();
        assertTrue(alternateExport.getParentFile().setLastModified(System.currentTimeMillis()-25*60*60*1000L));
        byte[] first=Files.readAllBytes(alternateExport.toPath());
        File marker=new File(alternateExport.getParentFile(),".rebili-dash-export-owner");
        byte[] owner=Files.readAllBytes(marker.toPath());
        File alias=new File(terminal,"dash-export");
        Files.createSymbolicLink(alias.toPath(),otherRoot.toPath());
        expectRefused(terminal);
        assertTrue(Files.isSymbolicLink(alias.toPath()));
        assertArrayEquals(first,Files.readAllBytes(alternateExport.toPath()));
        assertArrayEquals(owner,Files.readAllBytes(marker.toPath()));
        assertEquals(1,otherRoot.list().length);
    }

    @Test public void unknownUuidSlotAndTamperedArtifactAreNotOwned() throws Exception {
        File terminal=temp.newFolder();
        DashCoreDiagnosticsLog.write(terminal,UUID.randomUUID().toString(),"intended report");
        File root=new File(terminal,"dash-export");
        assertTrue(root.mkdir());
        File unknown=new File(root,"snapshot-"+UUID.randomUUID());
        assertTrue(unknown.mkdir());
        File unrelated=new File(unknown,DashCoreDiagnosticsLog.FILE_NAME);
        Files.write(unrelated.toPath(),new byte[]{19,20,21});
        assertTrue(unknown.setLastModified(System.currentTimeMillis()-25*60*60*1000L));
        expectRefused(terminal);
        assertArrayEquals(new byte[]{19,20,21},Files.readAllBytes(unrelated.toPath()));
        assertEquals(1,root.list().length);

        File separate=temp.newFolder();
        DashCoreDiagnosticsLog.write(separate,UUID.randomUUID().toString(),"legitimate report");
        File exported=DashCoreDiagnosticsLog.snapshotForExport(separate);
        File marker=new File(exported.getParentFile(),".rebili-dash-export-owner");
        byte[] untouched=Files.readAllBytes(marker.toPath());
        Files.write(exported.toPath(),new byte[]{22,23,24});
        expectRefused(separate);
        assertArrayEquals(new byte[]{22,23,24},Files.readAllBytes(exported.toPath()));
        assertArrayEquals(untouched,Files.readAllBytes(marker.toPath()));
    }

    @Test public void aliasedSlotOrArtifactAndAliasTerminalRemainUntouched() throws Exception {
        File terminal=temp.newFolder();
        DashCoreDiagnosticsLog.write(terminal,UUID.randomUUID().toString(),"legitimate report");
        File exported=DashCoreDiagnosticsLog.snapshotForExport(terminal);
        File root=exported.getParentFile().getParentFile();
        File foreign=temp.newFile();
        Files.write(foreign.toPath(),new byte[]{44,55,66});
        assertTrue(exported.delete());
        Files.createSymbolicLink(exported.toPath(),foreign.toPath());
        expectRefused(terminal);
        assertTrue(Files.isSymbolicLink(exported.toPath()));
        assertArrayEquals(new byte[]{44,55,66},Files.readAllBytes(foreign.toPath()));

        File separate=temp.newFolder();
        DashCoreDiagnosticsLog.write(separate,UUID.randomUUID().toString(),"another report");
        File exportRoot=new File(separate,"dash-export");
        assertTrue(exportRoot.mkdir());
        File linkedSlot=new File(exportRoot,"snapshot-"+UUID.randomUUID());
        Files.createSymbolicLink(linkedSlot.toPath(),exported.getParentFile().toPath());
        expectRefused(separate);
        assertTrue(Files.isSymbolicLink(linkedSlot.toPath()));
        assertEquals(1,exportRoot.list().length);
        assertArrayEquals(new byte[]{44,55,66},Files.readAllBytes(foreign.toPath()));

        File parent=temp.newFolder();
        File terminalAlias=new File(parent,"terminal");
        Files.createSymbolicLink(terminalAlias.toPath(),terminal.toPath());
        expectRefused(terminalAlias);
        assertTrue(Files.isSymbolicLink(terminalAlias.toPath()));
        assertTrue(Files.isSymbolicLink(exported.toPath()));
        assertEquals(1,root.list().length);
    }

    @Test public void validMarkerCopiedFromAnotherPrivateRootCannotEstablishOwnership() throws Exception {
        File first=temp.newFolder(), second=temp.newFolder();
        DashCoreDiagnosticsLog.write(first,UUID.randomUUID().toString(),"copied private witness");
        DashCoreDiagnosticsLog.write(second,UUID.randomUUID().toString(),"target report");
        File original=DashCoreDiagnosticsLog.snapshotForExport(first);
        File targetRoot=new File(second,"dash-export");
        assertTrue(targetRoot.mkdir());
        File copySlot=new File(targetRoot,original.getParentFile().getName());
        assertTrue(copySlot.mkdir());
        File copied=new File(copySlot,DashCoreDiagnosticsLog.FILE_NAME);
        File marker=new File(copySlot,".rebili-dash-export-owner");
        Files.copy(original.toPath(),copied.toPath());
        Files.copy(new File(original.getParentFile(),".rebili-dash-export-owner").toPath(),marker.toPath());
        byte[] artifact=Files.readAllBytes(copied.toPath()), owner=Files.readAllBytes(marker.toPath());
        assertTrue(copySlot.setLastModified(System.currentTimeMillis()-25*60*60*1000L));
        expectRefused(second);
        assertArrayEquals(artifact,Files.readAllBytes(copied.toPath()));
        assertArrayEquals(owner,Files.readAllBytes(marker.toPath()));
        assertEquals(1,targetRoot.list().length);
    }
}
