package com.RobinNotBad.BiliClient.activity.player;

import static org.junit.Assert.*;

import java.awt.image.BufferedImage;
import java.io.File;

import javax.imageio.ImageIO;
import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

public class PlayerVolumeIconResourceTest {
    private static final String ANDROID = "http://schemas.android.com/apk/res/android";

    @Test public void kitkatUsesWhiteCenteredRastersWhileModernKeepsItsVectors() throws Exception {
        verifyButton("cut", "down");
        verifyButton("add", "up");
    }

    private static void verifyButton(String suffix, String direction) throws Exception {
        String name = "player_volume_" + direction;
        assertEquals("@drawable/" + name, buttonSource("activity_player", suffix));
        assertEquals("@mipmap/sound" + suffix, buttonSource("activity_player_legacy", suffix));
        assertEquals("@drawable/" + name + "_kitkat", alias("values", name));
        assertEquals("@drawable/icon_sound_" + suffix, alias("values-v21", name));

        BufferedImage image = ImageIO.read(resource("drawable-xxxhdpi/" + name + "_kitkat.png"));
        assertEquals(96, image.getWidth());  // 24dp @ 4x.
        assertEquals(96, image.getHeight());
        int left = 96, top = 96, right = -1, bottom = -1, solidPixels = 0;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                int pixel = image.getRGB(x, y);
                if ((pixel >>> 24) <= 127) continue;
                if ((pixel >>> 24) == 255) {
                    assertEquals(0xEBE0E2, pixel & 0xFFFFFF);
                    solidPixels++;
                }
                left = Math.min(left, x);
                top = Math.min(top, y);
                right = Math.max(right, x);
                bottom = Math.max(bottom, y);
            }
        }
        assertTrue(solidPixels > 500);
        assertEquals(95, left + right, 1);  // centered within one source pixel.
        assertEquals(95, top + bottom, 1);
        assertTrue(left > 0 && top > 0 && right < 95 && bottom < 95);
    }

    private static String buttonSource(String layout, String suffix) throws Exception {
        NodeList nodes = parse("layout/" + layout + ".xml").getElementsByTagName("ImageButton");
        for (int i = 0; i < nodes.getLength(); i++) {
            Element node = (Element) nodes.item(i);
            if (("@+id/button_sound_" + suffix).equals(node.getAttributeNS(ANDROID, "id"))) {
                assertEquals("fitCenter", node.getAttributeNS(ANDROID, "scaleType"));
                return node.getAttributeNS(ANDROID, "src");
            }
        }
        throw new AssertionError("Missing volume button");
    }

    private static String alias(String folder, String name) throws Exception {
        NodeList nodes = parse(folder + "/player_volume_icons.xml").getElementsByTagName("item");
        for (int i = 0; i < nodes.getLength(); i++) {
            Element node = (Element) nodes.item(i);
            if (name.equals(node.getAttribute("name"))) {
                assertEquals("drawable", node.getAttribute("type"));
                return node.getTextContent().trim();
            }
        }
        throw new AssertionError("Missing volume resource alias");
    }

    private static Document parse(String path) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        return factory.newDocumentBuilder().parse(resource(path));
    }

    private static File resource(String path) {
        File file = new File("src/main/res", path);
        return file.isFile() ? file : new File("app/src/main/res", path);
    }
}
