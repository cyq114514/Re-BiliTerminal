package com.RobinNotBad.BiliClient.hiwear;
import java.io.*;
import java.nio.file.Files;
import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;
public class HiwearDownloadFilesTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();
    @Test public void destinationMustResolveToExternalPackageAndUid(){
        assertTrue(HiwearDownloadFiles.unqualified("other.fixture","other.fixture"));
        for(String a:new String[]{null,"","0@self","invalid@self","self:80","19%40self","a/b"})
            assertFalse(HiwearDownloadFiles.unqualified(a,a));
        assertFalse(HiwearDownloadFiles.unqualified("a%2Eb","a.b"));
        assertTrue(HiwearDownloadFiles.externalOwner("docs","alias;docs","files","files",55,"self",44));
        assertFalse(HiwearDownloadFiles.externalOwner("other","docs","files","files",55,"self",44));
        assertFalse(HiwearDownloadFiles.externalOwner("docs","docs","self","self",55,"self",44));
        assertFalse(HiwearDownloadFiles.externalOwner("docs","docs","files","files",44,"self",44));
        assertFalse(HiwearDownloadFiles.externalOwner("docs","docs","files","unverified",55,"self",44));
        assertFalse(HiwearDownloadFiles.externalOwner("docs",null,null,null,-1,"self",44));
    }
    @Test public void providerCloseFailureAndLateCancellationNeverConfirmExternalSave()throws Exception {
        File root=temp.newFolder("export-private"),source=new File(root,"complete.bin");
        byte[] original={7,8,9};Files.write(source.toPath(),original);
        final int[] closes={0};
        ByteArrayOutputStream failed=new ByteArrayOutputStream(){
            @Override public void close()throws IOException {closes[0]++;throw new IOException("synthetic provider commit failed");}
        };
        assertFalse(HiwearDownloadFiles.export(root,source,()->failed,()->false));
        assertEquals(1,closes[0]);assertArrayEquals(original,failed.toByteArray());
        assertArrayEquals(original,Files.readAllBytes(source.toPath()));assertEquals(java.util.Arrays.asList(source),HiwearDownloadFiles.history(root));
        final boolean[] cancelled={false};
        ByteArrayOutputStream stopped=new ByteArrayOutputStream(){
            @Override public void close(){cancelled[0]=true;}
        };
        assertFalse(HiwearDownloadFiles.export(root,source,()->stopped,()->cancelled[0]));
        assertArrayEquals(original,Files.readAllBytes(source.toPath()));
        ByteArrayOutputStream ok=new ByteArrayOutputStream();
        assertTrue(HiwearDownloadFiles.export(root,source,()->ok,()->false));assertArrayEquals(original,ok.toByteArray());
        assertFalse(HiwearDownloadFiles.export(root,source,()->null,()->false));
    }
    @Test public void historyEnumeratesOnlyCompletePrivateChildrenAndExplicitCopyPreservesBytes()throws Exception{
        File root=temp.newFolder("private"),good=new File(root,"keep.bin"),partial=new File(root,"hidden.part"),outside=temp.newFile("else.bin");
        byte[] b={4,5,6};Files.write(good.toPath(),b);Files.write(partial.toPath(),b);Files.write(outside.toPath(),b);
        assertEquals(java.util.Arrays.asList(good),HiwearDownloadFiles.history(root));
        ByteArrayOutputStream copy=new ByteArrayOutputStream();HiwearDownloadFiles.copy(root,good,copy,()->false);
        assertArrayEquals(b,copy.toByteArray());assertTrue(good.exists());
        try{HiwearDownloadFiles.copy(root,outside,copy,()->false);fail();}catch(IOException expected){}
        try{HiwearDownloadFiles.copy(root,good,copy,()->true);fail();}catch(IOException expected){}
        assertEquals(java.util.Arrays.asList(good),HiwearDownloadFiles.history(root));
    }
}
