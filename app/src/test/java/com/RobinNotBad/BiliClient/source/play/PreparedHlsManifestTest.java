package com.RobinNotBad.BiliClient.source.play;

import org.junit.Test;
import static org.junit.Assert.*;
import java.util.*;

public final class PreparedHlsManifestTest {
    private static final String BASE="https://media.example/a/b.m3u8";
    @Test public void longManifestRemainsOneSessionAndGetsRemotePathsRight()throws Exception{
        StringBuilder text=new StringBuilder("#EXTM3U\n");for(int i=0;i<1018;i++)text.append("#EXTINF:2,\ns").append(i).append(".ts\n");
        final Set<String> urls=new HashSet<>();
        String mapped=PreparedHlsManifest.convert(text.toString(),BASE,(u,k)->{assertEquals(PreparedHlsManifest.Kind.SEGMENT,k);urls.add(u);return "local";});
        assertEquals(1018,urls.size());assertTrue(urls.contains("https://media.example/a/s1017.ts"));assertFalse(mapped.contains("https:"));
    }
    @Test public void variantAndAuxiliaryUrisAreTyped()throws Exception{
        List<PreparedHlsManifest.Kind> k=new ArrayList<>();
        PreparedHlsManifest.convert("#EXTM3U\n#EXT-X-MEDIA:TYPE=AUDIO,URI=\"audio\"\n#EXT-X-STREAM-INF:BANDWIDTH=1\nvariant\n",BASE,(u,t)->{k.add(t);return "local";});
        assertEquals(Arrays.asList(PreparedHlsManifest.Kind.PLAYLIST,PreparedHlsManifest.Kind.PLAYLIST),k);
        k.clear();PreparedHlsManifest.convert("#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"key\"\n#EXT-X-MAP:URI=\"init.mp4\"\n#EXTINF:1,\na.m4s\n",BASE,(u,t)->{k.add(t);return "local";});
        assertEquals(Arrays.asList(PreparedHlsManifest.Kind.KEY,PreparedHlsManifest.Kind.MAP,PreparedHlsManifest.Kind.SEGMENT),k);
    }
    @Test public void legacyMpegSuffixesRequireAPathAndIgnoreQueryAndCase() {
        for (String ext : new String[]{".mpegts", ".mpg", ".mpeg", ".cmfv", ".cmfa", ".fmp4"}) {
            assertEquals(ext,PreparedHlsManifest.mediaSuffix(BASE + "/part" + ext.toUpperCase(Locale.US) + "?file=.ts"));
            assertEquals("",PreparedHlsManifest.mediaSuffix(BASE + "/opaque?file=" + ext));
        }
    }
    @Test public void playlistSummaryReportsStructureWithoutIdentifiers() throws Exception {
        String fixture = "#EXTM3U\n#EXT-X-MAP:URI=\"init.mp4\",BYTERANGE=\"64@0\"\n"
                + "#EXTINF:1,\npart01.MPEGTS?value=privatefixture\n#EXTINF:1,\npart02.mpg\n";
        PreparedHlsManifest.Summary result = new PreparedHlsManifest.Summary();
        PreparedHlsManifest.convert(fixture,BASE,(url,kind)->"local",result);
        assertEquals("segments=2 variants=0 keys=0 maps=1 unknown_suffix_segments=0 range=true",result.toString());
        assertFalse(result.toString().contains("privatefixture")); assertFalse(result.toString().contains("part01"));
        result = new PreparedHlsManifest.Summary();
        PreparedHlsManifest.convert("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\nchild.m3u8\n",BASE,(url,kind)->"local",result);
        assertEquals(1,result.variants);assertEquals(0,result.segments);assertFalse(result.range);
    }
    @Test public void wrongMarkerEmptyAndUnsupportedCannotBecomePrepared()throws Exception{
        for(String s:new String[]{"<html>#EXTM3U</html>","#EXTM3U\n","#EXTM3U\n#EXT-X-KEY:METHOD=SAMPLE-AES,URI=\"key\"\na.ts","#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=2\n"})
            assertThrows(PreparedHlsManifest.Rejected.class,()->PreparedHlsManifest.convert(s,BASE,(u,k)->"local"));
    }
    @Test public void suffixComesFromPathNotQueryAndTsRequiresSeveralHeaders(){
        assertEquals(".cmfv",PreparedHlsManifest.mediaSuffix(BASE+"/name.CMFV?x"));
        assertEquals("",PreparedHlsManifest.mediaSuffix(BASE+"/opaque?fake=.ts"));
        byte[] p=new byte[564];p[0]=0x47;assertFalse(PreparedHlsManifest.transportStream(p,p.length));
        for(int off:new int[]{0,188,376}){p[off]=0x47;p[off+3]=0x10;}
        assertTrue(PreparedHlsManifest.transportStream(p,p.length));p[189]=(byte)0x80;
        assertFalse(PreparedHlsManifest.transportStream(p,p.length));
    }
    @Test public void validContentRangeMatchesTheExactRequestedStartAndLength(){
        HlsByteRange.Interval r=HlsByteRange.request("bytes=10-19");
        assertNotNull(HlsByteRange.response("bytes 10-19/100",r,10));
        assertNull(HlsByteRange.response("bytes 0-19/100",r,20));
        assertNull(HlsByteRange.response("bytes 10-18/100",r,9));
        assertNull(HlsByteRange.response("bytes 10-19/100",r,11));
        assertNull(HlsByteRange.request("bytes=10-4"));
    }
    @Test public void duplicateChildReadsReuseTokensAndExplicitDiscardExpiresRoutes()throws Exception{
        HlsSessionRegistry registry=new HlsSessionRegistry();HlsSessionRegistry.Session s=new HlsSessionRegistry.Session(BASE,null);
        String first=s.add(BASE,PreparedHlsManifest.Kind.PLAYLIST,1,".m3u8",false);
        assertEquals(first,s.add(BASE,PreparedHlsManifest.Kind.PLAYLIST,1,".m3u8",false));
        registry.register(s);assertNotNull(registry.get(s.id));registry.discard(s.id);assertNull(registry.get(s.id));
        assertThrows(PreparedHlsManifest.Rejected.class,()->s.add(BASE,PreparedHlsManifest.Kind.PLAYLIST,99,".m3u8",false));
    }
}
