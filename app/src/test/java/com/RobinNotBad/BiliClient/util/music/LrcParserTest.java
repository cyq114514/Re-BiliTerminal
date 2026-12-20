package com.RobinNotBad.BiliClient.util.music;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;

public class LrcParserTest {

    @Test
    public void parsesTimestampsAndPicksCurrentLine() {
        String lrc = "[ar:测试歌手]\n[ti:测试歌曲]\n[00:01.50]第一句\n[00:10.00][00:20.00]重复句\n[01:02.5]最后一句\n";
        List<LrcParser.Line> lines = LrcParser.parse(lrc);
        assertEquals(4, lines.size());
        assertEquals(1500L, lines.get(0).timeMs);
        assertEquals("第一句", lines.get(0).text);
        assertEquals(10000L, lines.get(1).timeMs);
        assertEquals("重复句", lines.get(1).text);
        assertEquals(20000L, lines.get(2).timeMs);
        assertEquals("重复句", lines.get(2).text);
        assertEquals(62500L, lines.get(3).timeMs);
        assertEquals("最后一句", lines.get(3).text);

        assertEquals(-1, LrcParser.findLine(lines, 500L));
        assertEquals("", LrcParser.lineAt(lines, 500L));
        assertEquals("第一句", LrcParser.lineAt(lines, 1500L));
        assertEquals("第一句", LrcParser.lineAt(lines, 9999L));
        assertEquals("重复句", LrcParser.lineAt(lines, 20000L));
        assertEquals("最后一句", LrcParser.lineAt(lines, 100000L));
    }

    @Test
    public void emptyOrMetadataOnlyLyricsReturnEmptyList() {
        assertEquals(0, LrcParser.parse("").size());
        assertEquals(0, LrcParser.parse(null).size());
        assertEquals(0, LrcParser.parse("[ar:只有元信息]\n[by:someone]").size());
        assertEquals(-1, LrcParser.findLine(null, 1000L));
        assertEquals("", LrcParser.lineAt(java.util.Collections.<LrcParser.Line>emptyList(), 1000L));
    }
}
