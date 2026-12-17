package com.RobinNotBad.BiliClient.classic.diag;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.Assert.*;

/** Real on-disk bytes, rotations, interrupted file recovery and hostile *synthetic* inputs only. */
public final class ClassicJournalTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();
    private static final String ID = "1732000000000-0123456789abcdef";
    private static final long WALL = 1732000000000L;
    private static final String CANARY = "SYNTHETIC_NEVER_PERSIST_691733";

    private SessionJournal session(String id, int budget) throws IOException {
        return new SessionJournal(folder.getRoot(),id,"ugc",Long.parseLong(id.substring(0,13)),
                0L,Collections.singletonMap("sdk",19),budget);
    }
    private static Map<String,String> zip(SessionJournal.Snapshot snapshot) throws IOException {
        ByteArrayOutputStream archive = new ByteArrayOutputStream();
        snapshot.zip(archive);
        Map<String,String> result = new LinkedHashMap<>();
        try (ZipInputStream input = new ZipInputStream(new ByteArrayInputStream(archive.toByteArray()))) {
            ZipEntry entry;
            while ((entry = input.getNextEntry()) != null) {
                ByteArrayOutputStream part = new ByteArrayOutputStream();
                byte[] buffer = new byte[512];
                int n;
                while ((n = input.read(buffer)) != -1) part.write(buffer,0,n);
                assertFalse(entry.getName().contains(".."));
                result.put(entry.getName(),new String(part.toByteArray(),StandardCharsets.UTF_8));
            }
        }
        return result;
    }
    private static String text(File f) throws IOException { return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); }
    private static JsonObject parse(String s) { return new JsonParser().parse(s).getAsJsonObject(); }
    private File part(String name) { return new File(new File(folder.getRoot(),ID),name); }

    @Test public void archiveHasTenReadableFilesAndAlignedMeasurements() throws IOException {
        try (SessionJournal s = session(ID,65536)) {
            s.append("api_request",1_000_000L,SafeEvent.clean(new Object[]{"endpoint","/x/player/wbi/playurl","requested_qn",112}));
            s.append("track",2_000_000L,SafeEvent.clean(new Object[]{"id",80,"codec","avc1.640029","width",1920}));
            s.append("selection",4_000_000L,SafeEvent.clean(new Object[]{"actual_qn",80}));
            s.append("prepared",6_000_000L,Collections.emptyMap());
            s.append("buffer_start",7_000_000L,Collections.emptyMap());
            s.append("buffer_end",9_000_000L,Collections.emptyMap());
            s.append("first_frame",11_000_000L,Collections.emptyMap());
            s.append("sample",13_000_000L,SafeEvent.clean(new Object[]{"speed_bps",8192L,"video_fps",29.5f,"elapsed_ms",999L}));
            s.append("seek",14_000_000L,SafeEvent.clean(new Object[]{"target_ms",64000}));
            s.append("seek_end",17_000_000L,Collections.emptyMap());
            s.append("end",25_000_000L,SafeEvent.clean(new Object[]{"reason","complete"}));
        }
        try (SessionJournal.Snapshot snap = new SessionJournal.Snapshot(folder.getRoot(),false)) {
            Map<String,String> data = zip(snap);
            assertEquals(11,data.size()); // ten data files + schema README
            for (String name : SessionJournal.STREAMS) assertTrue(data.containsKey(ID+"/"+name));
            for (String name : SessionJournal.SNAPSHOTS) {
                assertEquals(ID,parse(data.get(ID+"/"+name)).get("session_id").getAsString());
            }
            assertTrue(data.get(ID+"/dash_streams.json").contains("avc1.640029"));
            assertTrue(data.get(ID+"/performance.csv").contains(ID+",9,1732000000013,13,sample,"));
            assertTrue(data.get(ID+"/av_sync.csv").contains(ID+",10,1732000000014,14,seek,"));
            JsonObject summary = parse(data.get(ID+"/summary.json"));
            assertEquals(2,summary.get("buffer_total_ms").getAsLong());
            assertEquals(11,summary.get("first_frame_ms").getAsLong());
            assertEquals(3,summary.get("last_seek_callback_ms").getAsLong());
            assertEquals(112,summary.get("requested_qn").getAsInt());
            assertEquals(80,summary.get("actual_qn").getAsInt());
            assertEquals("closed",summary.get("state").getAsString());
        }
    }

    @Test public void normalLoggingAllowsOnlyMilestonesAmongFrameEvents() {
        assertFalse(SafeEvent.frameMilestone(null));
        assertFalse(SafeEvent.frameMilestone(new Object[]{"phase","post_seek_ms","frames",2}));
        assertTrue(SafeEvent.frameMilestone(new Object[]{"phase","texture","frame_ms",12}));
        assertTrue(SafeEvent.frameMilestone(new Object[]{"phase","first_audio","first_audio_ms",55}));
        assertTrue(SafeEvent.frameMilestone(new Object[]{"post_seek_ms",130,"track","video"}));
    }

    @Test public void splitLocalReadsFromProxyAudioAndVideoAndPreserveStageMeasurements() throws IOException {
        try (SessionJournal s = session(ID,65536)) {
            s.append("network",1000000,SafeEvent.clean(new Object[]{"source","proxy","track","audio",
                    "phase","read","speed_bps",10909,"request_id",1,"bytes",5041}));
            s.append("network",2000000,SafeEvent.clean(new Object[]{"source","proxy","track","video",
                    "phase","read","speed_bps",654321,"request_id",2,"bytes",208070}));
            s.append("sample",3000000,SafeEvent.clean(new Object[]{"source","ijk","speed_bps",8192L}));
            s.append("sample",4000000,SafeEvent.clean(new Object[]{"source",CANARY,"speed_bps",9000000L}));
            s.append("native",5000000,SafeEvent.clean(new Object[]{"phase","demux","demux_ms",1111}));
            s.append("decoder",6000000,SafeEvent.clean(new Object[]{"phase","decode","decode_ms",2222}));
            s.append("frame",7000000,SafeEvent.clean(new Object[]{"phase","first_audio","first_audio_ms",3333}));
            s.append("frame",8000000,SafeEvent.clean(new Object[]{"phase","seek_first_video","post_seek_ms",4444}));
            s.append("end",9000000,Collections.emptyMap());
        }
        String csv=text(part("performance.csv"));
        assertTrue(csv.contains(",proxy,audio,read,5041,"));
        assertTrue(csv.contains(",proxy,video,read,208070,"));
        for (int value : new int[]{1111,2222,3333,4444}) assertTrue(csv.contains(","+value+","));
        assertTrue(text(part("av_sync.csv")).contains(",4444,"));
        assertFalse(csv.contains(CANARY));
        JsonObject summary=parse(text(part("summary.json")));
        assertFalse(summary.has("peak_read_bps"));
        assertEquals(8192,summary.get("peak_ijk_read_bps").getAsLong());
        assertEquals(10909,summary.get("peak_proxy_audio_bps").getAsLong());
        assertEquals(654321,summary.get("peak_proxy_video_bps").getAsLong());
    }

    @Test public void nativeCountersStaySeparateFromSeekCallbacksAndUnavailableSamples() throws IOException {
        try (SessionJournal s = session(ID,65536)) {
            s.append("sync",1000000,SafeEvent.clean(new Object[]{"phase","demux_render",
                    "reason","trace_unavailable","native_trace",false}));
            s.append("sync",2000000,SafeEvent.clean(new Object[]{"phase","demux_render","native_trace",true,
                    "seek_epoch",7,"audio_clock_us",21000L,"video_clock_us",20000L,"rendered_pts_us",19953L,
                    "packet_count",89,"demux_error",-11,"audio_pts_us",21132L,"video_pts_us",20133L,
                    "audio_dts_us",20413L,"video_dts_us",18144L,"av_delta_ms",1.0}));
            s.append("end",3000000,Collections.emptyMap());
        }
        String[] rows=text(part("av_sync.csv")).split("\\n");
        assertEquals(3,rows.length);
        assertTrue(rows[0].contains("audio_clock_us,video_clock_us,rendered_pts_us"));
        assertTrue(rows[1].endsWith(",false,"));
        assertFalse(rows[1].contains("21000"));
        assertTrue(rows[2].contains(",21132,20133,20413,18144,"));
        assertTrue(rows[2].endsWith(",7,21000,20000,19953,89,-11,true,"));
        assertTrue(text(part("native.log")).contains("trace_unavailable"));
        assertTrue(text(part("native.log")).contains("demux_render"));
        JsonObject summary=parse(text(part("summary.json")));
        assertTrue(summary.get("native_trace").getAsBoolean());
        assertTrue(summary.get("packet_pts_dts").getAsString().contains("last demux"));
        assertEquals(1.0,summary.get("peak_abs_av_delta_ms").getAsDouble(),0.0001);
    }

    private void clock(SessionJournal s,long at,int epoch,long audio,long video,long render) throws IOException {
        s.append("sync",at*1000000L,SafeEvent.clean(new Object[]{"native_trace",true,
                "seek_epoch",epoch,"audio_clock_us",audio,"video_clock_us",video,"rendered_pts_us",render}));
    }

    @Test public void seekRecoveryRequiresANewEpochAndTwoAdvancingRenderedSamples() throws IOException {
        try (SessionJournal s = session(ID,65536)) {
            clock(s,10,3,100000,100000,100000);
            s.append("seek",20_000_000,Collections.emptyMap());
            s.append("seek_end",25_000_000,Collections.emptyMap());
            clock(s,30,3,120000,120000,120000); // Old generation cannot count.
            clock(s,40,3,140000,140000,140000);
            clock(s,50,4,Long.MIN_VALUE,Long.MIN_VALUE,Long.MIN_VALUE);
            clock(s,60,4,2710000,1600000,1600000); // 1110 ms early audio.
            clock(s,70,4,1730000,1720000,1720000);
            clock(s,80,4,1730000,1720000,1720000); // Repeated sample.
            s.flush();
            assertFalse(parse(text(part("summary.json"))).has("seek_clock_recovery_ms"));
            clock(s,100,4,1770000,1760000,1760000);
            s.flush();
            JsonObject summary=parse(text(part("summary.json")));
            assertEquals(5,summary.get("last_seek_callback_ms").getAsInt());
            assertEquals(80,summary.get("seek_clock_recovery_ms").getAsInt());
            assertEquals(1110,summary.get("peak_abs_av_delta_ms").getAsInt());
            assertFalse(text(part("timeline.jsonl")).contains(Long.toString(Long.MIN_VALUE)));
            assertTrue(text(part("av_sync.csv")).contains(",true,80"));
            s.append("seek",110_000_000,Collections.emptyMap());
            s.append("seek_end",130_000_000,Collections.emptyMap());
            s.append("end",150_000_000,Collections.emptyMap());
        }
        assertFalse(parse(text(part("summary.json"))).has("seek_clock_recovery_ms"));
    }

    @Test public void repeatedBackwardSeekDoesNotReuseStaleClockAgreement() throws IOException {
        try (SessionJournal s = session(ID,65536)) {
            clock(s,100,1,60000000,60000000,60000000);
            s.append("seek",200_000_000,SafeEvent.clean(new Object[]{"target_ms",45000}));
            clock(s,300,2,45000000,45000000,45000000);
            s.append("seek",400_000_000,SafeEvent.clean(new Object[]{"target_ms",5000}));
            clock(s,500,2,45200000,45200000,45200000);
            clock(s,600,3,5000000,5000000,5000000);
            clock(s,550,3,5080000,5080000,5080000); // Producer timestamps reversed.
            s.flush();
            assertFalse(parse(text(part("summary.json"))).has("seek_clock_recovery_ms"));
            clock(s,1100,3,5580000,5500000,5500000); // 80 ms is inclusive.
            s.append("end",1200_000_000,Collections.emptyMap());
        }
        assertEquals(700,parse(text(part("summary.json"))).get("seek_clock_recovery_ms").getAsInt());
    }

    @Test public void keepRecognizedCodecProfilesWithoutAcceptingFreeText() {
        for (String value : new String[]{"hev1.1.6.L120.90","hvc1.2.4.L153.B0","av01.0.05M.08","dvh1.05.06"}) {
            assertEquals(value,SafeEvent.clean(new Object[]{"codec",value}).get("codec"));
        }
        assertEquals("other",SafeEvent.clean(new Object[]{"codec","hvc1.2.4.L153.B0?"+CANARY}).get("codec"));
    }

    @Test public void privacyGateRejectsHeadersQueriesSecretsAndArbitraryExceptionMessages() throws IOException {
        Object poison = new Object() {
            @Override public String toString() { throw new AssertionError("should never serialize arbitrary values"); }
        };
        try (SessionJournal s = session(ID,65536)) {
            s.append("api_response",1,SafeEvent.clean(new Object[]{"status",200,"endpoint","/x/player/playurl?sig="+CANARY,
                    "host",CANARY+".bilivideo.com","decoder",CANARY,"auth",CANARY,"cookie",CANARY,
                    "path", CANARY, "access_token",CANARY,"response",CANARY,"code",poison,"track",poison,
                    "audio_pts_us",Double.NaN,"width",Double.POSITIVE_INFINITY,"phase", "https://"+CANARY}));
            s.append("error",2,SafeEvent.failure(CANARY,new IOException("auth="+CANARY,new IOException(CANARY))));
            s.append(CANARY,3,Collections.emptyMap());
            s.append("end",4,SafeEvent.clean(new Object[]{"reason",CANARY}));
        }
        try (SessionJournal.Snapshot snapshot = new SessionJournal.Snapshot(folder.getRoot(),true)) {
            for (Map.Entry<String,String> item : zip(snapshot).entrySet()) {
                assertFalse(item.getKey(),item.getValue().contains(CANARY));
                assertFalse(item.getValue().contains("Infinity"));
                assertFalse(item.getValue().contains("NaN"));
            }
        }
        assertTrue(text(part("crash.log")).contains("java.io.IOException"));
        assertTrue(text(part("api_requests.jsonl")).contains("*.bilivideo.com"));
    }

    @Test public void afterPowerLossTrimsTornRowsAndMarksOneRecoveryWithoutInventingCrash() throws IOException {
        try (SessionJournal s = session(ID,8192)) {
            s.append("buffer_start",9000000,Collections.emptyMap());
        }
        try (FileOutputStream o = new FileOutputStream(part("timeline.jsonl"),true)) {
            o.write("{\"bad\":".getBytes(StandardCharsets.UTF_8));
        }
        SessionJournal.recover(folder.getRoot());
        SessionJournal.recover(folder.getRoot());
        String[] lines = text(part("timeline.jsonl")).split("\n");
        assertEquals(3,lines.length);
        for (String line : lines) assertEquals(ID,parse(line).get("session_id").getAsString());
        assertEquals("interrupted",parse(lines[2]).get("event").getAsString());
        assertEquals("interrupted",parse(text(part("summary.json"))).get("state").getAsString());
        assertTrue(text(part("crash.log")).contains("interrupted"));
    }

    @Test public void snapshotCannotIncludeLaterWritesEvenAcrossRotationAndClear() throws IOException {
        try (SessionJournal s = session(ID,1024)) {
            s.append("first_frame",1,SafeEvent.clean(new Object[]{"actual_qn",80}));
            try (SessionJournal.Snapshot snapshot = new SessionJournal.Snapshot(folder.getRoot(),false)) {
                for (int i=0; i<500; i++) s.append("sample",i*1000000L,
                        SafeEvent.clean(new Object[]{"speed_bps",1234567L}));
                s.flush();
                assertTrue(part("timeline.jsonl.prev").isFile());
                assertTrue(part("timeline.jsonl").length() <= 1024);
                assertTrue(parse(text(part("summary.json"))).get("rotations").getAsInt() > 0);
                Map<String,String> frozen = zip(snapshot);
                assertFalse(frozen.get(ID+"/timeline.jsonl").contains("\"speed_bps\":1234567"));
                assertTrue(frozen.get(ID+"/timeline.jsonl").contains("first_frame"));
            }
        }
        try (SessionJournal.Snapshot snapshot = new SessionJournal.Snapshot(folder.getRoot(),true)) {
            SessionJournal.prune(folder.getRoot(),Collections.emptySet(),0,true);
            assertTrue(SessionJournal.list(folder.getRoot()).isEmpty());
            assertTrue(zip(snapshot).containsKey(ID+"/performance.csv"));
        }
    }

    @Test public void shrinkingLiveSessionKeepsHeaderCompleteRowsAndExistingSnapshot() throws IOException {
        try (SessionJournal s = session(ID,32768)) {
            for (int i=0; i<110; i++) s.append("sample",i*1000000L,
                    SafeEvent.clean(new Object[]{"speed_bps",700000+i,"position_ms",i}));
            s.flush();
            try (SessionJournal.Snapshot pinned = new SessionJournal.Snapshot(folder.getRoot(),false)) {
                s.resize(1800);
                s.append("sample",120000000L,SafeEvent.clean(new Object[]{"speed_bps",800011}));
                s.flush();
                assertTrue(zip(pinned).get(ID+"/performance.csv").contains("700000"));
                assertTrue(text(part("performance.csv")).startsWith("session_id,"));
                assertTrue(text(part("performance.csv")).contains("800011"));
                for (String stream : SessionJournal.STREAMS) {
                    assertTrue(stream,part(stream).length()<=1800);
                    assertTrue(stream,part(stream+".prev").length()<=1800);
                }
                for (String line : text(part("timeline.jsonl")).split("\\n")) {
                    assertEquals(ID,parse(line).get("session_id").getAsString());
                }
            }
        }
    }

    @Test public void unrecognizedFilesAreNotExportedAndHistoryLimitPreservesActiveSession() throws IOException {
        try (SessionJournal s = session(ID,8192)) {
            s.append("end",1,Collections.emptyMap());
        }
        assertTrue(part("unrelated.txt").createNewFile());
        String later="1732000000001-f0f0f0f0f0f0f0f0";
        try (SessionJournal s = session(later,8192)) {
            s.append("end",2,Collections.emptyMap());
        }
        try (SessionJournal.Snapshot snapshot = new SessionJournal.Snapshot(folder.getRoot(),false)) {
            Map<String,String> frozen = zip(snapshot);
            assertTrue(frozen.containsKey(later+"/summary.json"));
            assertFalse(frozen.containsKey(ID+"/summary.json"));
        }
        try (SessionJournal.Snapshot snapshot = new SessionJournal.Snapshot(folder.getRoot(),true)) {
            Map<String,String> frozen = zip(snapshot);
            assertTrue(frozen.containsKey(later+"/summary.json"));
            assertTrue(frozen.containsKey(ID+"/summary.json"));
            assertFalse(frozen.containsKey(ID+"/unrelated.txt"));
        }
        SessionJournal.prune(folder.getRoot(), Collections.singleton(ID), 1, false);
        assertEquals(1,SessionJournal.list(folder.getRoot()).size());
        assertTrue(part("summary.json").isFile());
        assertFalse(SafeEvent.validId("../"+ID));
    }
}
