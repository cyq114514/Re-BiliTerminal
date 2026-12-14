package com.RobinNotBad.BiliClient.activity.player;

import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import static org.junit.Assert.*;

public class ImportedMp4DataSourceTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    @Test public void readsIndependentSeekOffsetsAndStopsAtPrivateCopyBoundary() throws IOException {
        File file = folder.newFile("incoming-sample.mp4");
        try (FileOutputStream out = new FileOutputStream(file)) {
            for (int i = 0; i < 32; ++i) out.write(i);
        }
        ImportedMp4DataSource data = new ImportedMp4DataSource(file);
        try {
            assertEquals(32, data.getSize());
            byte[] bytes = new byte[4];
            assertEquals(2, data.readAt(30, bytes, 1, 3));
            assertArrayEquals(new byte[]{0, 30, 31, 0}, bytes);
            assertEquals(1, data.readAt(2, bytes, 0, 1));
            assertEquals(2, bytes[0]);
            assertEquals(-1, data.readAt(-1, bytes, 0, 1));
            assertEquals(-1, data.readAt(32, bytes, 0, 1));
        } finally {
            data.close();
        }
        assertEquals(-1, data.readAt(0, new byte[1], 0, 1));
        data.close();
    }

    @Test public void rejectsEmptyCopy() throws IOException {
        File file = folder.newFile("incoming-empty.mp4");
        assertThrows(IOException.class, () -> new ImportedMp4DataSource(file));
    }
}
