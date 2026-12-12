/*
 * Copyright (C) 2013 Chen Hui <calmer91@gmail.com>
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package master.flame.danmaku.danmaku.parser.android;

import android.graphics.Color;
import android.text.TextUtils;

import android.util.JsonReader;
import android.util.JsonToken;

import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.XMLReader;
import org.xml.sax.helpers.DefaultHandler;
import org.xml.sax.helpers.XMLReaderFactory;

import java.io.IOException;
import java.io.StringReader;

import master.flame.danmaku.danmaku.model.AlphaValue;
import master.flame.danmaku.danmaku.model.BaseDanmaku;
import master.flame.danmaku.danmaku.model.Duration;
import master.flame.danmaku.danmaku.model.IDisplayer;
import master.flame.danmaku.danmaku.model.android.DanmakuFactory;
import master.flame.danmaku.danmaku.model.android.Danmakus;
import master.flame.danmaku.danmaku.parser.BaseDanmakuParser;
import master.flame.danmaku.danmaku.util.DanmakuUtils;

public class BiliDanmukuParser extends BaseDanmakuParser {
    
    static {
        System.setProperty("org.xml.sax.driver", "org.xmlpull.v1.sax2.Driver");
    }

    private float mDispScaleX;
    private float mDispScaleY;

    @Override
    public Danmakus parse() {

        if (mDataSource != null) {
            AndroidFileSource source = (AndroidFileSource) mDataSource;
            if (source.data() == null) return new Danmakus();
            try {
                XMLReader xmlReader = XMLReaderFactory.createXMLReader();
                XmlContentHandler contentHandler = new XmlContentHandler();
                xmlReader.setContentHandler(contentHandler);
                xmlReader.parse(new InputSource(source.data()));
                return contentHandler.getResult();
            } catch (SAXException e) {
                e.printStackTrace();
            } catch (IOException e) {
                e.printStackTrace();
            }

        }

        return new Danmakus();
    }

    public class XmlContentHandler extends DefaultHandler {

        private static final String TRUE_STRING = "true";

        public Danmakus result = null;

        public BaseDanmaku item = null;

        public boolean completed = false;

        public int index = 0;

        public Danmakus getResult() {
            return result;
        }

        @Override
        public void startDocument() {
            result = new Danmakus();
        }

        @Override
        public void endDocument() {
            completed = true;
        }

        // SAX may deliver text, entities and CDATA in separate callbacks. Decode one complete row.
        private static final int MAX_ROW_TEXT = 256 * 1024;
        private int rowDepth;
        private final StringBuilder rowText = new StringBuilder();

        @Override
        public void startElement(String uri, String localName, String qName, Attributes attributes) {
            if (rowDepth != 0) {
                rowDepth++;
                item = null; // only plain text belongs in a danmaku row
                return;
            }
            String tagName = localName.length() != 0 ? localName : qName;
            if (!"d".equalsIgnoreCase(tagName)) return;

            rowDepth = 1;
            rowText.setLength(0);
            String pValue = attributes.getValue("p");
            if (pValue == null) return;
            // Only the four fields used by the engine are required. Do not split unused metadata.
            String[] values = pValue.split(",", 5);
            if (values.length < 4) return;
            try {
                long time = secondsToMs(values[0]);
                int type = Integer.parseInt(values[1]);
                if (sharedPreferences != null && type != 7 && type != 8
                        && sharedPreferences.getBoolean("player_danmaku_forceR2L", false)) type = 1;
                float textSize = finiteFloat(values[2]);
                int color = Integer.parseInt(values[3]) | 0xFF000000;
                if (textSize <= 0f || Float.isInfinite(textSize * (mDispDensity - 0.6f))) return;
                item = mContext.mDanmakuFactory.createDanmaku(type, mContext);
                if (item != null) {
                    item.time = time;
                    item.textSize = textSize * (mDispDensity - 0.6f);
                    item.textColor = color;
                    item.textShadowColor = color <= Color.BLACK ? Color.WHITE : Color.BLACK;
                }
            } catch (NumberFormatException ignored) {
                item = null;
            }
        }

        @Override
        public void endElement(String uri, String localName, String qName) {
            if (rowDepth == 0 || --rowDepth != 0) return;
            try {
                if (item == null || rowText.length() == 0) return;
                String text = decodeXmlString(rowText.toString());
                DanmakuUtils.fillText(item, text);
                if (item.getType() == BaseDanmaku.TYPE_SPECIAL && !fillSpecial(text.trim())) return;
                if (item.duration != null) {
                    item.index = index++;
                    item.setTimer(mTimer);
                    result.addItem(item);
                }
            } catch (IOException | NumberFormatException ignored) {
                // A corrupt row must not kill the rendering worker or hide neighbouring rows.
            } finally {
                item = null;
                rowText.setLength(0);
            }
        }

        @Override
        public void characters(char[] ch, int start, int length) {
            if (item == null) return;
            if (length > MAX_ROW_TEXT - rowText.length()) {
                item = null;
                return;
            }
            rowText.append(ch, start, length);
        }

        private boolean fillSpecial(String text) throws IOException {
            // The special row format is a flat array. A streaming decoder avoids recursive
            // parsing of nested input and keeps unused metadata from growing the row's memory.
            String[] textArr = new String[15];
            int fieldCount = 0;
            try (JsonReader reader = new JsonReader(new StringReader(text))) {
                if (reader.peek() != JsonToken.BEGIN_ARRAY) return false;
                reader.beginArray();
                while (reader.hasNext()) {
                    if (fieldCount == textArr.length) {
                        reader.skipValue();
                        continue;
                    }
                    switch (reader.peek()) {
                        case NUMBER:
                        case STRING:
                            textArr[fieldCount++] = reader.nextString();
                            break;
                        case BOOLEAN:
                            textArr[fieldCount++] = Boolean.toString(reader.nextBoolean());
                            break;
                        case NULL:
                            reader.nextNull();
                            textArr[fieldCount++] = "null";
                            break;
                        default:
                            return false;
                    }
                }
                reader.endArray();
                if (reader.peek() != JsonToken.END_DOCUMENT || fieldCount < 5) return false;
            }
            item.text = textArr[4];
            float beginX = finiteFloat(textArr[0]);
            float beginY = finiteFloat(textArr[1]);
            float endX = beginX;
            float endY = beginY;
            String[] alphaArr = textArr[2].split("-", -1);
            if (alphaArr.length > 2) return false;
            int beginAlpha = (int) (AlphaValue.MAX * finiteFloat(alphaArr[0]));
            int endAlpha = beginAlpha;
            if (alphaArr.length > 1) {
                endAlpha = (int) (AlphaValue.MAX * finiteFloat(alphaArr[1]));
            }
            long alphaDuration = secondsToMs(textArr[3]);
            long translationDuration = alphaDuration;
            long translationStartDelay = 0;
            float rotateY = 0, rotateZ = 0;
            if (fieldCount >= 7 && !textArr[5].isEmpty()) {
                rotateZ = finiteFloat(textArr[5]);
                rotateY = finiteFloat(textArr[6]);
            }
            if (fieldCount >= 11 && !textArr[7].isEmpty()) {
                endX = finiteFloat(textArr[7]);
                endY = finiteFloat(textArr[8]);
                if(!"".equals(textArr[9])){
                    translationDuration = Integer.parseInt(textArr[9]);
                }
                if(!"".equals(textArr[10])){
                    translationStartDelay = (long) (finiteFloat(textArr[10]));
                }
            }
            if (isPercentageNumber(beginX)) {
                beginX *= DanmakuFactory.BILI_PLAYER_WIDTH;
            }
            if (isPercentageNumber(beginY)) {
                beginY *= DanmakuFactory.BILI_PLAYER_HEIGHT;
            }
            if (isPercentageNumber(endX)) {
                endX *= DanmakuFactory.BILI_PLAYER_WIDTH;
            }
            if (isPercentageNumber(endY)) {
                endY *= DanmakuFactory.BILI_PLAYER_HEIGHT;
            }
            float[][] points = parseMotionPath(fieldCount >= 15 ? textArr[14] : "");
            item.duration = new Duration(alphaDuration);
            item.rotationZ = rotateZ;
            item.rotationY = rotateY;
            mContext.mDanmakuFactory.fillTranslationData(item, beginX,
                    beginY, endX, endY, translationDuration, translationStartDelay, mDispScaleX, mDispScaleY);
            mContext.mDanmakuFactory.fillAlphaData(item, beginAlpha, endAlpha, alphaDuration);

            if (fieldCount >= 12) {
                // 是否有描边
                if (!TextUtils.isEmpty(textArr[11]) && TRUE_STRING.equals(textArr[11])) {
                    item.textShadowColor = Color.TRANSPARENT;
                }
            }
            if (points != null) DanmakuFactory.fillLinePathData(item, points, mDispScaleX, mDispScaleY);
            return true;
        }

        private float[][] parseMotionPath(String path) {
            if (path.isEmpty()) return null;
            if (path.charAt(0) != 'M') throw new NumberFormatException();
            String[] points = path.substring(1).split("L", -1);
            float[][] result = new float[points.length][2];
            for (int i = 0; i < points.length; i++) {
                String[] coordinate = points[i].split(",", -1);
                if (coordinate.length != 2) throw new NumberFormatException();
                result[i][0] = finiteFloat(coordinate[0]);
                result[i][1] = finiteFloat(coordinate[1]);
            }
            return result;
        }

        private float finiteFloat(String value) {
            float number = Float.parseFloat(value);
            if (Float.isNaN(number) || Float.isInfinite(number)) throw new NumberFormatException();
            return number;
        }

        private long secondsToMs(String value) {
            // Keep the original float conversion/rounding for ordinary values.
            float duration = finiteFloat(value) * 1000;
            if (duration < 0 || duration >= Long.MAX_VALUE) throw new NumberFormatException();
            return (long) duration;
        }

        private String decodeXmlString(String title) {
            if (title.contains("&amp;")) {
                title = title.replace("&amp;", "&");
            }
            if (title.contains("&quot;")) {
                title = title.replace("&quot;", "\"");
            }
            if (title.contains("&gt;")) {
                title = title.replace("&gt;", ">");
            }
            if (title.contains("&lt;")) {
                title = title.replace("&lt;", "<");
            }
            return title;
        }

    }

    private boolean isPercentageNumber(float number) {
        return number >= 0f && number <= 1f;
    }

    @Override
    public BaseDanmakuParser setDisplayer(IDisplayer disp) {
        super.setDisplayer(disp);
        mDispScaleX = mDispWidth / DanmakuFactory.BILI_PLAYER_WIDTH;
        mDispScaleY = mDispHeight / DanmakuFactory.BILI_PLAYER_HEIGHT;
        return this;
    }
}
