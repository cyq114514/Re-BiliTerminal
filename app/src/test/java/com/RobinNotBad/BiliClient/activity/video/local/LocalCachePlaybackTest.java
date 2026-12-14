package com.RobinNotBad.BiliClient.activity.video.local;

import java.io.File;
import java.io.FileOutputStream;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class LocalCachePlaybackTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    @Test public void rejectsMissingEmptyAndDirectoryButAcceptsRegularNonemptyMedia() throws Exception {
        assertFalse(LocalCachePlayback.isAvailable(null));
        assertFalse(LocalCachePlayback.isAvailable(new File(tmp.getRoot(), "missing.mp4")));
        assertFalse(LocalCachePlayback.isAvailable(tmp.newFolder()));
        File media = tmp.newFile("video.mp4");
        assertFalse(LocalCachePlayback.isAvailable(media));
        try (FileOutputStream out = new FileOutputStream(media)) {
            out.write(1);
        }
        assertTrue(LocalCachePlayback.isAvailable(media));
    }
}
