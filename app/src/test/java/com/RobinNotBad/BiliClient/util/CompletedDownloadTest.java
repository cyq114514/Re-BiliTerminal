package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.*;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicBoolean;

import okhttp3.MediaType;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;
import okio.BufferedSource;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class CompletedDownloadTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private Response response(int code, String range, String type, long declared, String contents) {
        BufferedSource bytes = new Buffer().writeUtf8(contents);
        Response.Builder builder = new Response.Builder()
                .request(new Request.Builder().url("https://fixture.invalid/media").build())
                .protocol(Protocol.HTTP_1_1).code(code).message("offline fixture")
                .body(new ResponseBody() {
                    @Override public MediaType contentType() { return MediaType.get(type); }
                    @Override public long contentLength() { return declared; }
                    @Override public BufferedSource source() { return bytes; }
                });
        if (range != null) builder.header("Content-Range", range);
        return builder.build();
    }

    private CompletedDownload.Result save(Response response, File file) {
        try (Response fixture = response) {
            return CompletedDownload.save(fixture, file, true, () -> true, null);
        }
    }

    @Test public void onlyFullResponsesPublishedAndOldCachePreservedOnFailures() throws Exception {
        File file = tmp.newFile("video.mp4");
        Files.write(file.toPath(), "old".getBytes(StandardCharsets.UTF_8));
        for (Response response : new Response[] {
                response(416, "bytes */3", "video/mp4", 0, ""),
                response(206, "bytes 2-4/5", "video/mp4", 3, "abc"),
                response(206, "bytes 0-1/5", "video/mp4", 2, "ab"),
                response(206, "bytes 0-4/5", "video/mp4", 2, "ab"),
                response(200, null, "video/mp4", 6, "small"),
                response(200, null, "video/mp4", 2, "large"),
                response(200, null, "video/mp4", -1, ""),
                response(200, null, "text/html", 3, "bad"),
                response(204, null, "video/mp4", 0, "")
        }) {
            assertEquals(CompletedDownload.Result.RESPONSE_ERROR, save(response, file));
            assertEquals("old", read(file));
        }
        assertEquals(CompletedDownload.Result.OK,
                save(response(206, "bytes 0-4/5", "video/mp4", 5, "fresh"), file));
        assertEquals("fresh", read(file));
        assertEquals(CompletedDownload.Result.OK,
                save(response(200, null, "video/mp4", -1, "chunked"), file));
        assertEquals("chunked", read(file));
        assertEquals(1, tmp.getRoot().list().length);
    }

    @Test public void canceledTransferNeverReplacesExistingFile() throws Exception {
        File file = tmp.newFile("video.mp4");
        Files.write(file.toPath(), "old".getBytes(StandardCharsets.UTF_8));
        AtomicBoolean active = new AtomicBoolean(true);
        try (Response response = response(200, null, "video/mp4", 5, "fresh")) {
            assertEquals(CompletedDownload.Result.CANCELED,
                    CompletedDownload.save(response, file, true, active::get, (done, total) -> active.set(false)));
        }
        assertEquals("old", read(file));
        assertEquals(1, tmp.getRoot().list().length);
    }

    @Test public void equalTitlesAndRenamingCollisionsHaveDifferentDestinations() {
        File root = tmp.getRoot();
        File first = DownloadDestination.media(root, "同行", null, 1, 10, 0, false, "");
        assertNotEquals(first, DownloadDestination.media(root, "同行", null, 2, 20, 0, false, ""));
        assertNotEquals(first, DownloadDestination.media(root, "同行", null, 1, 10, 0, true, ""));
        assertNotEquals(first, new File(root, "同行"));
        File part1 = DownloadDestination.media(root, "同行", "同一集名", 1, 10, 0, false, "");
        File part2 = DownloadDestination.media(root, "同行", "同一集名", 1, 20, 0, false, "");
        assertEquals(part1.getParentFile(), part2.getParentFile());
        assertNotEquals(part1, part2);
        assertNotEquals(DownloadDestination.media(root, ".", "", 0, 0, 0, false, "source A"),
                DownloadDestination.media(root, ".", "", 0, 0, 0, false, "source B"));
    }

    @Test public void cacheLabelRequiresAppMarkerAndPreservesPathIdentity() {
        File directory = DownloadDestination.media(tmp.getRoot(), "标题", "上集", 1, 10, 0, false, "");
        assertTrue(directory.mkdirs());
        assertEquals(directory.getName(), DownloadDestination.label(directory));
        DownloadDestination.mark(directory);
        DownloadDestination.mark(directory.getParentFile());
        assertEquals("上集", DownloadDestination.label(directory));
        assertEquals("标题", DownloadDestination.label(directory.getParentFile()));
        assertTrue(directory.getName().contains("p10"));
    }

    private String read(File file) throws Exception {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }
}
