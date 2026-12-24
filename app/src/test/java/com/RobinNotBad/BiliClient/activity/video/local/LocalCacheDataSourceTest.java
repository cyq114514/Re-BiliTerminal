package com.RobinNotBad.BiliClient.activity.video.local;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import static org.junit.Assert.*;

public class LocalCacheDataSourceTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    @Test public void seekableHandleKeepsTheOpenedMediaRatherThanReopeningThePath() throws Exception {
        File root=temporary.newFolder("cache");
        File dir=new File(root,"episode");
        assertTrue(dir.mkdir());
        File video=new File(dir,"video.mp4");
        write(video,new byte[]{1,2,3,4,5});
        LocalCacheDataSource handle=LocalCacheDataSource.open(root,video.getPath());
        try {
            assertEquals(5,handle.getSize());
            assertTrue(video.renameTo(new File(dir,"retired.mp4")));
            write(video,new byte[]{9,8,7});
            byte[] got=new byte[2];
            assertEquals(2,handle.readAt(2,got,0,2));
            assertArrayEquals(new byte[]{3,4},got);
            assertEquals(1,handle.readAt(4,got,0,2));
            assertEquals(-1,handle.readAt(5,got,0,2));
            assertEquals(0,handle.readAt(1,got,0,0));
            LocalCacheDataSource replacement=LocalCacheDataSource.open(root,video.getPath());
            try {
                assertEquals(3,replacement.getSize());
                assertEquals(2,replacement.readAt(0,got,0,2));
                assertArrayEquals(new byte[]{9,8},got);
            } finally { replacement.close(); }
        } finally {
            handle.close();
            handle.close();
        }
        assertEquals(-1,handle.readAt(0,new byte[1],0,1));
    }

    @Test public void refusesOutsideAliasMissingAndIncompleteMediaWithoutPrivateErrorPaths() throws Exception {
        File root=temporary.newFolder("cache2");
        File dir=new File(root,"episode");
        assertTrue(dir.mkdir());
        File outside=new File(temporary.newFolder("outside"),"video.mp4");
        write(outside,new byte[]{2});
        File video=new File(dir,"video.mp4");
        Files.createSymbolicLink(video.toPath(),outside.toPath());
        refused(root,video);
        assertTrue(video.delete());
        refused(root,video);
        write(video,new byte[]{1});
        assertTrue(new File(dir,".DOWNLOADING").createNewFile());
        refused(root,video);
    }
    private static void write(File f,byte[] data) throws IOException {
        try (FileOutputStream out=new FileOutputStream(f)) { out.write(data); }
    }
    private static void refused(File root,File video) throws Exception {
        try {
            LocalCacheDataSource opened=LocalCacheDataSource.open(root,video.getPath());
            opened.close();
            fail("the source was not supposed to be opened");
        } catch (IOException unavailable) {
            assertEquals("Cache media unavailable",unavailable.getMessage());
        }
    }
}
