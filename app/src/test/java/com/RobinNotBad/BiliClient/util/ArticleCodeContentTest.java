package com.RobinNotBad.BiliClient.util;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 33, application = android.app.Application.class)
public class ArticleCodeContentTest {
    @Test
    public void parsesScreenshotWithoutInventingAUrlFromMalformedImage() throws Exception {
        JSONObject code = new JSONObject().put("pic", new JSONObject().put("url", "//i0.hdslb.com/sample.png"));
        assertEquals("https://i0.hdslb.com/sample.png", ArticleCodeContent.imageUrl(code));
        code.put("pic", new JSONObject().put("url", "file:///sdcard/local.png"));
        assertEquals("", ArticleCodeContent.imageUrl(code));
    }

    @Test
    public void keepsIndentationAndDoesNotRenderObjectsAsCode() throws Exception {
        JSONObject code = new JSONObject().put("text", JSONObject.NULL)
                .put("words", new JSONObject()).put("content", "line 1\n    line 2");
        assertEquals("line 1\n    line 2", ArticleCodeContent.plainText(code));
        code.put("text", "preferred");
        assertEquals("preferred", ArticleCodeContent.plainText(code));
    }

    @Test
    public void preservesFormulaSourceAndToleratesMissingContent() throws Exception {
        JSONObject node = new JSONObject().put("formula", new JSONObject().put("latex_content", "x^2 + y^2"));
        assertEquals("x^2 + y^2", ArticleCodeContent.formula(node));
        assertEquals("", ArticleCodeContent.formula(new JSONObject()));
        assertEquals("", ArticleCodeContent.plainText(null));
    }
}
