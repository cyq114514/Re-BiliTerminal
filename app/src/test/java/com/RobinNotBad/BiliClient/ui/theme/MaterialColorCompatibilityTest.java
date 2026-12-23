package com.RobinNotBad.BiliClient.ui.theme;

import com.RobinNotBad.BiliClient.thirdparty.mcu.quantize.QuantizerCelebi;
import com.RobinNotBad.BiliClient.thirdparty.mcu.score.Score;

import org.junit.Test;

import java.util.Arrays;
import java.util.Map;

import static org.junit.Assert.assertEquals;

public class MaterialColorCompatibilityTest {
    @Test public void themeTonesMatchPreviousMaterial190Output() {
        // Reference ARGB values from Material 1.9.0, at minimum chroma 48.
        int[] tones = {10, 40, 50, 90};
        int[][] cases = {
                {0xfffe679a, 0xff3f001b, 0xffae285d, 0xffcf4275, 0xffffd9e1},
                {0xff4285f4, 0xff001a41, 0xff005ac1, 0xff2b74e2, 0xffd8e2ff},
                {0xff00ff00, 0xff002200, 0xff026e00, 0xff038b00, 0xff77ff61},
                {0xff888888, 0xff001f24, 0xff006874, 0xff008391, 0xff97f0ff},
                {0xff000000, 0xff3e001d, 0xff984061, 0xffb6587a, 0xffffd9e2},
                {0xffffffff, 0xff001f24, 0xff006874, 0xff008391, 0xff97f0ff}
        };
        for (int[] sample : cases) {
            TonalPalette palette = TonalPalette.of(sample[0], 48);
            for (int i = 0; i < tones.length; i++) {
                assertEquals(Integer.toHexString(sample[0]) + " tone " + tones[i],
                        sample[i + 1], palette.tone(tones[i]));
            }
        }
    }

    @Test public void imageFallbackPreservesPopulationsAndRanking() {
        int red = 0xffff0000, green = 0xff00ff00, blue = 0xff0000ff;
        Map<Integer, Integer> colors = QuantizerCelebi.quantize(new int[]{red, red, green, blue}, 3);
        assertEquals(3, colors.size());
        assertEquals(Integer.valueOf(2), colors.get(red));
        assertEquals(Integer.valueOf(1), colors.get(green));
        assertEquals(Integer.valueOf(1), colors.get(blue));
        assertEquals(Arrays.asList(red, green, blue), Score.score(colors));
    }
}
