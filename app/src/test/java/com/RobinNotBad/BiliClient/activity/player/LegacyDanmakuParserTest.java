package com.RobinNotBad.BiliClient.activity.player;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import master.flame.danmaku.danmaku.model.BaseDanmaku;
import master.flame.danmaku.danmaku.model.DanmakuTimer;
import master.flame.danmaku.danmaku.model.IDanmakuIterator;
import master.flame.danmaku.danmaku.model.android.DanmakuContext;
import master.flame.danmaku.danmaku.parser.android.AndroidFileSource;
import master.flame.danmaku.danmaku.parser.android.BiliDanmukuParser;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 33)
public class LegacyDanmakuParserTest {
    @Test public void malformedRowsDoNotHideValidNeighbours() {
        List<BaseDanmaku> rows = parse("<i>"
                + "<d p=\"1.25,1,25,16777215\">first &amp; <![CDATA[second]]></d>"
                + "<d>no header</d><d p=\"2,1\">truncated</d>"
                + "<d p=\"NaN,1,25,1\">nonfinite time</d>"
                + "<d p=\"2,wrong,25,1\">bad type</d>"
                + "<d p=\"2,1,Infinity,1\">nonfinite size</d>"
                + "<d p=\"2,1,25,\">empty colour</d>"
                + "<d p=\"2,1,25,1\">outer<d p=\"3,1,25,1\">inner</d></d>"
                + "<d p=\"4,5,32,255,metadata\">last</d></i>");
        assertEquals(2, rows.size());
        assertEquals(1250, rows.get(0).time);
        assertEquals("first & second", rows.get(0).text.toString());
        assertEquals(4000, rows.get(1).time);
        assertEquals("last", rows.get(1).text.toString());
    }

    @Test public void malformedAdvancedFieldsAndMotionPathAreSkipped() {
        List<BaseDanmaku> rows = parse("<i>"
                + "<d p=\"1,7,25,1\">[0,0,\"-\",3,\"bad alpha\"]</d>"
                + "<d p=\"2,7,25,1\">[0,0,\"1\",3,\"bad path\",0,0,0,0,100,0,false,0,0,\"M0,0L1\"]</d>"
                + "<d p=\"2.5,7,25,1\">[[[[0]]]],0,\"1\",3,\"nested type\"]</d>"
                + "<d p=\"3,7,25,1\">[0,0,\"1\",3,\"valid <![CDATA[advanced]]>\",0,0,0,0,100,0,false,0,0,\"M0,0L1,1\"]</d>"
                + "</i>");
        assertEquals(1, rows.size());
        assertEquals("valid advanced", rows.get(0).text.toString());
        assertEquals(3000, rows.get(0).time);
    }

    @Test public void invalidDocumentReturnsUsableEmptyCollection() {
        assertTrue(parse("<i><d p=\"1,1,25,1\">partial").isEmpty());
    }

    private static List<BaseDanmaku> parse(String xml) {
        DanmakuContext config = DanmakuContext.create();
        config.getDisplayer().setSize(320, 320);
        config.getDisplayer().setDensities(1f, 160, 1f);
        List<BaseDanmaku> rows = new ArrayList<>();
        BiliDanmukuParser parser = new BiliDanmukuParser();
        IDanmakuIterator iterator = parser.setConfig(config).setDisplayer(config.getDisplayer())
                .setTimer(new DanmakuTimer())
                .load(new AndroidFileSource(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8))))
                .getDanmakus().iterator();
        while (iterator.hasNext()) rows.add(iterator.next());
        return rows;
    }
}
