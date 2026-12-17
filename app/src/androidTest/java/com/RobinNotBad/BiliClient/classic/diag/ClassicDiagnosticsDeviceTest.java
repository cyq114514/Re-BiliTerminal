package com.RobinNotBad.BiliClient.classic.diag;

import android.content.Context;
import android.os.SystemClock;
import android.view.View;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.RobinNotBad.BiliClient.activity.settings.ClassicDiagnosticsActivity;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.Assert.*;

/**
 * Run only on the experiment's empty test AVD, never on a personal device/account.
 * Synthetic fault events exercise the writer and are marked as such; real IJK decoding
 * is independently asserted by ClassicPortDeviceTest.
 */
@RunWith(AndroidJUnit4.class)
public final class ClassicDiagnosticsDeviceTest {
    private static final String CANARY = "DO_NOT_EXPORT_TEST_SENTINEL_C941B";
    private static final String[] REQUIRED = {"device_info.json", "api_requests.jsonl", "dash_streams.json",
            "player.log", "native.log", "performance.csv", "av_sync.csv", "crash.log",
            "timeline.jsonl", "summary.json"};

    @Test public void releaseHonorsToggleAndCreatesReadableLocalZipWithoutAChooser() throws Exception {
        Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertTrue("experiment application only",app.getPackageName().contains(".classiclab"));
        ClassicDiag.install(app);
        assertTrue("diagnostics must ship on by default", ClassicDiag.enabled());
        int previous = ClassicDiag.level();
        int capacity = ClassicDiag.limitMiB();
        try (ActivityScenario<ClassicDiagnosticsActivity> page = ActivityScenario.launch(ClassicDiagnosticsActivity.class)) {
            captureWatchIfRequested(page,app);
            click(page,"classic-enabled");
            assertFalse(ClassicDiag.enabled());
            int before = ClassicDiag.history().size();
            String disabled = ClassicDiag.begin(app,"fixture");
            assertEquals("",disabled);
            long off = issueSamples(disabled);
            assertEquals("disabled must not create a session",before,ClassicDiag.history().size());
            click(page,"classic-enabled");
            assertTrue(ClassicDiag.enabled());
            click(page,"classic-level");
            assertEquals((previous+1)%3,ClassicDiag.level());
            ClassicDiag.setLevel(1);
            click(page,"classic-capacity");
            assertNotEquals(capacity,ClassicDiag.limitMiB());
            ClassicDiag.setLimitMiB(capacity);

            String id = ClassicDiag.begin(app,"fixture");
            assertFalse(id.isEmpty());
            ClassicDiag.event(id,"api_request","simulated",true,"requested_qn",112,"endpoint","/x/player/wbi/playurl",
                    "access_token",CANARY,"Cookie",CANARY,"headers",CANARY,"method","GET","has_ua",true);
            ClassicDiag.event(id,"auth","simulated",true,"login",true,"vip",true,"cookie_valid",true);
            ClassicDiag.event(id,"api_response","simulated",true,"status",200,"returned_qn",80,"raw",CANARY);
            ClassicDiag.event(id,"quality","simulated",true,"requested_qn",112,"returned_qn",80,"reason","no_stream");
            ClassicDiag.event(id,"track","simulated",true,"id",80,"width",1920,"height",1080,"codec","avc1.640029");
            ClassicDiag.event(id,"selection","simulated",true,"selected_qn",80,"actual_qn",80,"dash",true);
            ClassicDiag.event(id,"native","simulated",true,"what",3,"extra",0,"reason",CANARY);
            ClassicDiag.event(id,"buffer_start","simulated",true);
            ClassicDiag.event(id,"buffer_end","simulated",true);
            ClassicDiag.event(id,"first_frame","simulated",true,"actual_width",1920,"actual_height",1080);
            ClassicDiag.event(id,"frame","simulated",true,"phase","first_audio","first_audio_ms",3281);
            ClassicDiag.event(id,"seek","simulated",true,"target_ms",64800);
            ClassicDiag.event(id,"frame","simulated",true,"phase","seek_first_video","post_seek_ms",1234);
            ClassicDiag.event(id,"sync","simulated",true,"av_delta_ms",1042);
            ClassicDiag.event(id,"sync","simulated",true,"av_delta_ms",22);
            ClassicDiag.event(id,"seek_end","simulated",true);
            ClassicDiag.event(id,"surface","simulated",true,"state","destroyed");
            ClassicDiag.event(id,"black_screen","simulated",true,"reason","no_frame");
            ClassicDiag.event(id,"network","simulated",true,"state","disconnect");
            ClassicDiag.event(id,"timeout","simulated",true,"phase","media");
            ClassicDiag.error(id,"media",new SocketTimeoutException("synthetic " + CANARY));
            ClassicDiag.history(); // Drain before timing the producer separately.
            long on = issueSamples(id);
            ClassicDiag.event(id,"sample","simulated",true,"speed_bps",641920,"position_ms",64800);
            ClassicDiag.end(id,"complete");
            assertFalse("journal I/O failed",ClassicDiag.writeFailed());
            assertEquals(id,ClassicDiag.history().get(0).id);
            assertEquals("closed",ClassicDiag.history().get(0).state);
            android.util.Log.i("ClassicLabBench","controlled producer only: 512 disabled_ns=" + off + " enabled_ns=" + on);
            android.os.Bundle bench = new android.os.Bundle();
            bench.putString("stream","controlled producer only: 512 disabled_ns=" + off + " enabled_ns=" + on + "\n");
            InstrumentationRegistry.getInstrumentation().sendStatus(2,bench);

            ClassicExport.Saved last = save(page,false);
            Map<String,String> single = readZip(app,last,id);
            assertEquals(REQUIRED.length,single.size());
            for (String name : REQUIRED) {
                assertNotNull(name,single.get(name));
                assertTrue("missing session in " + name,single.get(name).contains(id));
            }
            verifyFixture(single,id);
            ClassicExport.Saved all = save(page,true);
            assertNotEquals(last.path,all.path);
            verifyFixture(readZip(app,all,id),id);
            // Leave the actual user-visible exports for CI to collect, not app-private data.
            System.out.println("CLASSIC_ZIP_OK signed experiment local export, latest + all verified");
        } finally {
            ClassicDiag.setEnabled(true);
            ClassicDiag.setLevel(previous);
            ClassicDiag.setLimitMiB(capacity);
        }
    }

    /** Explicitly wired only in the two fresh API 30 emulator jobs. Never screenshot the
     * device, system chrome, other windows, private wallpaper or Android's share UI. */
    private static void captureWatchIfRequested(ActivityScenario<ClassicDiagnosticsActivity> page,
                                                 Context context) throws Exception {
        if (!"true".equals(InstrumentationRegistry.getArguments().getString("classicCapture"))) return;
        assertTrue("watch screenshot requires API 30+",android.os.Build.VERSION.SDK_INT >= 30);
        String hw = android.os.Build.HARDWARE;
        assertTrue("emulator only", "ranchu".equals(hw) || "goldfish".equals(hw) ||
                android.os.Build.FINGERPRINT.contains("generic") || android.os.Build.MODEL.contains("sdk_gphone"));
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        SystemClock.sleep(400);
        AtomicReference<android.graphics.Bitmap> ref = new AtomicReference<>();
        page.onActivity(activity -> {
            View content = activity.findViewById(android.R.id.content);
            assertNotNull(content.findViewWithTag("classic-enabled"));
            assertTrue(content.getWidth() > 0 && content.getHeight() > 0);
            android.graphics.Bitmap bitmap = android.graphics.Bitmap.createBitmap(
                    content.getWidth(),content.getHeight(),android.graphics.Bitmap.Config.ARGB_8888);
            android.graphics.Canvas canvas = new android.graphics.Canvas(bitmap);
            // The ambient wallpaper is a separate DecorView sibling, deliberately excluded.
            canvas.drawColor(android.graphics.Color.BLACK);
            content.draw(canvas);
            ref.set(bitmap);
        });
        android.graphics.Bitmap bitmap=ref.get();
        assertNotNull(bitmap);
        try { WatchEvidence.save(context,bitmap); }
        finally { bitmap.recycle(); }
    }

    @android.annotation.TargetApi(30)
    private static final class WatchEvidence {
        static void save(Context app,android.graphics.Bitmap image) throws Exception {
            android.content.ContentResolver resolver=app.getContentResolver();
            android.content.ContentValues values=new android.content.ContentValues();
            values.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME,"ClassicDiagnostics-UI.png");
            values.put(android.provider.MediaStore.MediaColumns.MIME_TYPE,"image/png");
            values.put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH,"Download/ReBiliClassicLab/");
            values.put(android.provider.MediaStore.MediaColumns.IS_PENDING,1);
            android.net.Uri uri=resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,values);
            assertNotNull("no destination for watch UI evidence",uri);
            boolean complete=false;
            try {
                try (java.io.OutputStream output=resolver.openOutputStream(uri,"w")) {
                    assertNotNull(output);
                    assertTrue(image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,output));
                }
                values.clear();
                values.put(android.provider.MediaStore.MediaColumns.IS_PENDING,0);
                assertEquals(1,resolver.update(uri,values,null,null));
                try (InputStream input=resolver.openInputStream(uri)) {
                    assertNotNull(input);
                    android.graphics.BitmapFactory.Options options=new android.graphics.BitmapFactory.Options();
                    options.inJustDecodeBounds=true;
                    android.graphics.BitmapFactory.decodeStream(input,null,options);
                    assertEquals(image.getWidth(),options.outWidth);
                    assertEquals(image.getHeight(),options.outHeight);
                }
                complete=true;
            } finally {
                if (!complete) resolver.delete(uri,null,null);
            }
        }
    }

    private static long issueSamples(String id) throws Exception {
        long elapsed=0;
        for (int n=0; n<8; n++) {
            long start=System.nanoTime();
            for (int i=0; i<64; i++) {
                ClassicDiag.event(id,"sample","simulated",true,"speed_bps",102400L,"position_ms",i*500L);
            }
            elapsed += System.nanoTime()-start;
            ClassicDiag.history(); // Drain outside timed interval to avoid measuring dropped calls.
        }
        return elapsed;
    }

    private static void click(ActivityScenario<ClassicDiagnosticsActivity> page, String tag) {
        page.onActivity(activity -> {
            View row=activity.getWindow().getDecorView().findViewWithTag(tag);
            assertNotNull(tag,row);
            assertTrue(tag,row.performClick());
        });
    }

    private static ClassicExport.Saved save(ActivityScenario<ClassicDiagnosticsActivity> page, boolean all) {
        click(page,all ? "classic-all" : "classic-latest");
        long end=SystemClock.elapsedRealtime()+30000;
        AtomicReference<ClassicExport.Saved> output = new AtomicReference<>();
        while (output.get()==null && SystemClock.elapsedRealtime()<end) {
            page.onActivity(activity -> output.set(activity.lastSaved()));
            if (output.get()==null) SystemClock.sleep(100);
        }
        ClassicExport.Saved file=output.get();
        assertNotNull("settings save click did not produce a ZIP",file);
        assertTrue("ZIP did not reach public Downloads",file.publicFile);
        assertTrue(file.path.contains("Download/ReBiliClassicLab/Classic-"+(all ? "all-" : "latest-")));
        assertNotNull("cannot reopen public ZIP",file.uri);
        return file;
    }

    private static Map<String,String> readZip(Context app, ClassicExport.Saved file, String id) throws Exception {
        Map<String,String> result=new HashMap<>();
        try (InputStream in=app.getContentResolver().openInputStream(file.uri);
             ZipInputStream zip=new ZipInputStream(in)) {
            ZipEntry entry;
            while ((entry=zip.getNextEntry())!=null) {
                assertFalse(entry.getName().contains(".."));
                ByteArrayOutputStream out=new ByteArrayOutputStream();
                byte[] buf=new byte[4096];
                int n;
                while ((n=zip.read(buf))!=-1) {
                    out.write(buf,0,n);
                    assertTrue("unexpected file length",out.size()<4*1024*1024);
                }
                String data=new String(out.toByteArray(),StandardCharsets.UTF_8);
                assertFalse("redaction failed",data.contains(CANARY));
                assertFalse("raw URL in export",data.contains("://"));
                if (entry.getName().startsWith(id+"/")) {
                    result.put(entry.getName().substring(id.length()+1),data);
                }
            }
        }
        return result;
    }

    private static void verifyFixture(Map<String,String> data, String id) throws Exception {
        JSONObject summary = new JSONObject(data.get("summary.json"));
        assertEquals(id,summary.getString("session_id"));
        assertEquals(112,summary.getInt("requested_qn"));
        assertEquals(80,summary.getInt("actual_qn"));
        assertEquals(1,summary.getInt("buffer_count"));
        assertTrue(summary.getBoolean("simulated"));
        assertTrue(summary.getInt("errors")>=3);
        assertTrue(data.get("crash.log").contains("SocketTimeoutException"));
        assertTrue(data.get("crash.log").contains("black_screen"));
        assertTrue(data.get("timeline.jsonl").contains("disconnect"));
        assertTrue(data.get("av_sync.csv").contains("1042"));
        assertTrue(data.get("performance.csv").contains("641920"));
        assertTrue(data.get("performance.csv").contains(",3281,"));
        assertTrue(data.get("av_sync.csv").contains(",1234,"));
        assertTrue(data.get("api_requests.jsonl").contains("\"vip\":true"));
        assertTrue(data.get("dash_streams.json").contains("no_stream"));
        long previous=0;
        for (String row: data.get("timeline.jsonl").split("\n")) {
            JSONObject event=new JSONObject(row);
            assertEquals(id,event.getString("session_id"));
            long next=event.getLong("event_id");
            assertTrue(next>previous);
            previous=next;
        }
    }
}
