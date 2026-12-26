package com.RobinNotBad.BiliClient.hiwear;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import okhttp3.Interceptor;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

/** In-process responses only: no DNS, destination account, TLS endpoint, or real attachment. */
public class HiwearTransferTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    final HiwearSessions sessions=new HiwearSessions(new HiwearSessionsTest.Mem());
    final String first="https://bbs.hiwear.net/attachments/12/?signature=PRIVATE_FIXTURE";
    final String finalPath="https://bbs.hiwear.net/attachments/a.12/";
    final byte[] data=new byte[]{80,75,3,4,1,2,3,4};
    static Response res(Request r,int code,String type,byte[] payload,String loc) {
        Response.Builder b=new Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(code).message("fixture")
                .header("Content-Type",type).header("Content-Disposition","attachment; filename=fixture.bin").body(ResponseBody.create(MediaType.parse(type),payload));
        if(loc!=null) b.header("Location",loc);
        return b.build();
    }
    private File save(Interceptor fake,HiwearAttachmentTransfer.Job job,String name,long expect) throws Exception {
        return new HiwearAttachmentTransfer(new OkHttpClient.Builder().addInterceptor(fake).build())
            .save(job,sessions.active(),12,first,name,expect,temp.getRoot());
    }
    @Test public void acceptedAttachmentAndRedirectsPreserveBytesNeverOverwrite() throws Exception {
        List<String> trace=new ArrayList<>();
        Interceptor fake=c->{Request r=c.request();trace.add(r.url().encodedPath());assertEquals("identity",r.header("Accept-Encoding"));
            return r.url().query()!=null ? res(r,302,"text/plain",new byte[0],finalPath):res(r,200,"application/zip",data,null);};
        File existing=temp.newFile("app.apk"); Files.write(existing.toPath(),new byte[]{4});
        File a=save(fake,new HiwearAttachmentTransfer.Job(),"app.apk",data.length);
        assertEquals("app (1).apk",a.getName()); assertArrayEquals(data,Files.readAllBytes(a.toPath()));
        assertArrayEquals(new byte[]{4},Files.readAllBytes(existing.toPath()));assertEquals(2,trace.size());
        assertEquals(2,temp.getRoot().list().length);
    }
    @Test public void completedPartNamedAttachmentSelectableWithoutExposingOrRemovingOlderOrphans() throws Exception {
        File orphan=temp.newFile("sample.part");Files.write(orphan.toPath(),new byte[]{12});
        File saved=save(c->res(c.request(),200,"application/octet-stream",data,null),new HiwearAttachmentTransfer.Job(),"sample.part",data.length);
        assertEquals("sample.part.download",saved.getName());assertArrayEquals(data,Files.readAllBytes(saved.toPath()));
        assertEquals(java.util.Collections.singletonList(saved),HiwearDownloadFiles.history(temp.getRoot()));
        assertTrue(HiwearDownloadFiles.completed(temp.getRoot(),saved));assertFalse(HiwearDownloadFiles.completed(temp.getRoot(),orphan));
        java.io.ByteArrayOutputStream out=new java.io.ByteArrayOutputStream();
        assertTrue(HiwearDownloadFiles.export(temp.getRoot(),saved,()->out,()->false));assertArrayEquals(data,out.toByteArray());
        assertArrayEquals(new byte[]{12},Files.readAllBytes(orphan.toPath()));
    }
    @Test public void insecureOrUnrelatedRedirectsNeverGetAnotherRequestAndNoPartialLeaks() throws Exception {
        for(String bad:Arrays.asList("http://bbs.hiwear.net/attachments/12/", "https://else.invalid/attachments/12/",
                "https://bbs.hiwear.net/attachments/13/","https://u@bbs.hiwear.net/attachments/12/",first)) {
            int[] attempts={0};
            try {save(c->{attempts[0]++;return res(c.request(),302,"text/plain",new byte[0],bad);},
                    new HiwearAttachmentTransfer.Job(),"clip.bin",0);fail();}
            catch(IOException expected){assertFalse(expected.toString().contains("PRIVATE_FIXTURE"));}
            assertEquals(1,attempts[0]); assertEquals(0,temp.getRoot().list().length);
        }
    }
    @Test public void wrongStatusTruncatedMimeBadMagicAndCancellationCannotPublishFiles() throws Exception {
        for(int i=0;i<6;i++){final int n=i; final HiwearAttachmentTransfer.Job job=new HiwearAttachmentTransfer.Job();
            try {save(c->{if(n==5)job.cancel();return res(c.request(),n==0?206:200,
                    n==1?"text/html":"application/octet-stream",n==2?"<!doctype html>".getBytes(StandardCharsets.US_ASCII):
                    n==4?new byte[]{1,2,3,4}:data,null);},job,"clip.apk",n==3?20:0);fail();}
            catch(IOException expected) {assertFalse(expected.toString().contains("PRIVATE_FIXTURE"));}
            assertEquals(0,temp.getRoot().list().length);
        }
    }
    @Test public void unknownLengthStreamStillHonorsActualLimitAndKnownLengths() throws Exception {
        for(int mode=0;mode<4;mode++) {
            int m=mode;
            OkHttpClient client=new OkHttpClient.Builder().addInterceptor(c->{
                okio.Buffer bytes=new okio.Buffer().write(data);
                ResponseBody body=new ResponseBody() {
                    public MediaType contentType(){return MediaType.parse("application/octet-stream");}
                    public long contentLength(){return m==2?14:-1;}
                    public okio.BufferedSource source(){return bytes;}
                };
                return res(c.request(),200,"application/octet-stream",new byte[0],null).newBuilder().body(body).build();
            }).build();
            try{
                File file=new HiwearAttachmentTransfer(client,m==0?7:16).save(new HiwearAttachmentTransfer.Job(),
                        sessions.active(),12,first,"clip.bin",m==1?9:0,temp.getRoot());
                assertEquals(3,m);assertArrayEquals(data,Files.readAllBytes(file.toPath()));
            }catch(IOException ex){assertTrue(m<3);assertEquals(0,temp.getRoot().list().length);}
        }
    }
    @Test public void encodedLocalSlugMatchesOnlyItsOwnAttachment() {
        assertTrue(HiwearAttachmentTransfer.permitted(okhttp3.HttpUrl.parse("https://bbs.hiwear.net/attachments/功能.12/"),12));
        assertFalse(HiwearAttachmentTransfer.permitted(okhttp3.HttpUrl.parse("https://bbs.hiwear.net/attachments/a%2fb.12/"),12));
    }
    @Test public void leavesNeverDependOnSignedUrlsAndOldOwnersCannotPublish() throws Exception {
        assertEquals("attachment-12",HiwearAttachmentTransfer.filename(first,"attachment-12"));
        assertEquals("attachment-12",HiwearAttachmentTransfer.filename("../outside","attachment-12"));
        try{save(c->{sessions.begin("new",false,false);return res(c.request(),200,"application/zip",data,null);},
                new HiwearAttachmentTransfer.Job(),"x.apk",data.length);fail();}catch(IOException expected){}
        assertEquals(0,temp.getRoot().list().length);
    }
    @Test public void disguisedHtmlBomLongPreambleAndUnknownGenericWithoutDispositionReject() throws Exception {
        byte[] utf16="\ufeff <body>Blocked".getBytes(java.nio.charset.StandardCharsets.UTF_16LE);
        byte[] longSpace=new byte[4100];java.util.Arrays.fill(longSpace,(byte)' ');
        for(byte[] b:new byte[][]{"\ufeff\t<body>Blocked".getBytes(StandardCharsets.UTF_8),utf16,longSpace,"<head>Denied".getBytes(StandardCharsets.UTF_8)}){
            try {save(c->res(c.request(),200,"application/octet-stream",b,null),new HiwearAttachmentTransfer.Job(),"file.bin",0);fail();}
            catch(IOException expected){}
            assertEquals(0,temp.getRoot().list().length);
        }
        try{save(c->res(c.request(),200,"application/octet-stream",data,null).newBuilder().removeHeader("Content-Disposition").build(),
                new HiwearAttachmentTransfer.Job(),"file.bin",0);fail();}catch(IOException expected){}
        assertEquals(0,temp.getRoot().list().length);
    }

    @Test public void workerCancellationAndExplicitEntryCleanupStayInsideOwnStaging() throws Exception {
        File stage=new File(temp.getRoot(),".hiwear-staging");assertTrue(stage.mkdir());
        File stale=new File(stage,"hiwear-dead.part");assertTrue(stale.createNewFile());
        File preserve=temp.newFile("unrelated.part");
        HiwearForegroundTest.Pump cancel=new HiwearForegroundTest.Pump();
        HiwearCallSlot slot=new HiwearCallSlot(cancel);HiwearAttachmentTransfer.Job job=new HiwearAttachmentTransfer.Job(slot);
        try{
            save(c->{
                assertFalse(stale.exists());assertTrue(preserve.exists());
                job.cancel();
                assertFalse(c.call().isCanceled()); // UI schedules close, never closes here
                assertEquals(1,cancel.q.size());cancel.run();assertTrue(c.call().isCanceled());
                return res(c.request(),200,"application/octet-stream",data,null);
            },job,"fixture.bin",data.length);fail();
        }catch(IOException expected){}
        assertFalse(stage.exists());assertTrue(preserve.exists());assertEquals(1,temp.getRoot().list().length);
    }
}
