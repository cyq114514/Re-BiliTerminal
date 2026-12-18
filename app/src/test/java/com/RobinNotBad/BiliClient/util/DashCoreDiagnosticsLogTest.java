package com.RobinNotBad.BiliClient.util;

import java.io.File;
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
}
