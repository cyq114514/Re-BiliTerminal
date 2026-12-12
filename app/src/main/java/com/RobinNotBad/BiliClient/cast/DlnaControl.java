package com.RobinNotBad.BiliClient.cast;

import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * DLNA AVTransport / RenderingControl 的 SOAP 客户端。
 *
 * <p>只做投屏真正用得到的动作：设置片源、播放、暂停、停止、跳转、查询位置、调音量。
 * 事件订阅（GENA）不做——电视已经在放了，手机这边每秒拉一次 GetPositionInfo 就够，
 * 少一个常驻的 HTTP 回调服务，也少一类兼容问题。
 *
 * <p>所有方法都是阻塞调用，必须在后台线程执行。
 */
public final class DlnaControl {

    private static final MediaType SOAP = MediaType.parse("text/xml; charset=\"utf-8\"");
    private static final String AV = "urn:schemas-upnp-org:service:AVTransport:1";
    private static final String RC = "urn:schemas-upnp-org:service:RenderingControl:1";

    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .followRedirects(true)
            .build();

    private final String avUrl;
    private final String rcUrl;

    public DlnaControl(DlnaDevice device) {
        this.avUrl = device.avTransportUrl;
        this.rcUrl = device.renderingControlUrl;
    }

    /** 电视端返回的位置信息。 */
    public static final class Position {
        public long positionMs = 0;
        public long durationMs = 0;
        /** PLAYING / PAUSED_PLAYBACK / STOPPED / TRANSITIONING / NO_MEDIA_PRESENT */
        public String state = "";
    }

    public void setAvTransportUri(String url, String title, String mime) throws IOException {
        String metadata = didl(title, url, mime);
        String body = envelope(AV, "SetAVTransportURI",
                "<InstanceID>0</InstanceID>"
                        + "<CurrentURI>" + escape(url) + "</CurrentURI>"
                        + "<CurrentURIMetaData>" + escape(metadata) + "</CurrentURIMetaData>");
        post(avUrl, AV + "#SetAVTransportURI", body);
    }

    public void play() throws IOException {
        post(avUrl, AV + "#Play", envelope(AV, "Play", "<InstanceID>0</InstanceID><Speed>1</Speed>"));
    }

    public void pause() throws IOException {
        post(avUrl, AV + "#Pause", envelope(AV, "Pause", "<InstanceID>0</InstanceID>"));
    }

    public void stop() throws IOException {
        post(avUrl, AV + "#Stop", envelope(AV, "Stop", "<InstanceID>0</InstanceID>"));
    }

    public void seek(long positionMs) throws IOException {
        String target = timeText(Math.max(0, positionMs));
        post(avUrl, AV + "#Seek", envelope(AV, "Seek",
                "<InstanceID>0</InstanceID><Unit>REL_TIME</Unit><Target>" + target + "</Target>"));
    }

    public Position position() throws IOException {
        String xml = post(avUrl, AV + "#GetPositionInfo", envelope(AV, "GetPositionInfo", ""));
        Position position = new Position();
        position.positionMs = parseTime(tag(xml, "RelTime"));
        position.durationMs = parseTime(tag(xml, "TrackDuration"));
        return position;
    }

    public String transportState() throws IOException {
        String xml = post(avUrl, AV + "#GetTransportInfo", envelope(AV, "GetTransportInfo", ""));
        return tag(xml, "CurrentTransportState");
    }

    /** @param percent 0-100；设备不支持 RenderingControl 时静默忽略 */
    public void setVolume(int percent) throws IOException {
        if (rcUrl == null || rcUrl.isEmpty()) return;
        int value = Math.max(0, Math.min(100, percent));
        post(rcUrl, RC + "#SetVolume", envelope(RC, "SetVolume",
                "<InstanceID>0</InstanceID><Channel>Master</Channel><DesiredVolume>" + value + "</DesiredVolume>"));
    }

    // ---------------- SOAP / XML ----------------

    private String post(String url, String soapAction, String body) throws IOException {
        Request request = new Request.Builder()
                .url(url)
                .post(RequestBody.create(SOAP, body))
                .header("Content-Type", "text/xml; charset=\"utf-8\"")
                .header("SOAPAction", "\"" + soapAction + "\"")
                .header("Connection", "close")
                .build();
        Response response = HTTP.newCall(request).execute();
        try {
            ResponseBody responseBody = response.body();
            String text = responseBody == null ? "" : responseBody.string();
            if (!response.isSuccessful()) {
                // 部分电视把 SOAP Fault 放在 500 响应体里，取出 errorCode 便于定位
                String code = tag(text, "errorCode");
                throw new IOException("DLNA " + response.code() + (code.isEmpty() ? "" : " / errorCode=" + code));
            }
            return text;
        } finally {
            response.close();
        }
    }

    private static String envelope(String service, String action, String inner) {
        return "<?xml version=\"1.0\" encoding=\"utf-8\" standalone=\"yes\"?>"
                + "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" "
                + "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\">"
                + "<s:Body><u:" + action + " xmlns:u=\"" + service + "\">"
                + inner
                + "</u:" + action + "></s:Body></s:Envelope>";
    }

    /**
     * DIDL-Lite 元数据。协议信息按 mp4 填：电视端据此判断能不能解；
     * 填 {@code http-get:*:*:*} 虽然更宽松，但部分设备会因此拒绝播放。
     */
    private static String didl(String title, String url, String mime) {
        String mimeType = mime == null || mime.isEmpty() ? "video/mp4" : mime;
        return "<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" "
                + "xmlns:dc=\"http://purl.org/dc/elements/1.1/\" "
                + "xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\" "
                + "xmlns:dlna=\"urn:schemas-dlna-org:metadata-1-0/\">"
                + "<item id=\"bili-cast\" parentID=\"0\" restricted=\"0\">"
                + "<dc:title>" + escape(title == null ? "哔哩终端投屏" : title) + "</dc:title>"
                + "<upnp:class>object.item.videoItem</upnp:class>"
                + "<res protocolInfo=\"http-get:*:" + mimeType + ":*\">" + escape(url) + "</res>"
                + "</item></DIDL-Lite>";
    }

    static String escape(String text) {
        if (text == null) return "";
        StringBuilder sb = new StringBuilder(text.length() + 16);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '&': sb.append("&amp;"); break;
                case '<': sb.append("&lt;"); break;
                case '>': sb.append("&gt;"); break;
                case '"': sb.append("&quot;"); break;
                case '\'': sb.append("&apos;"); break;
                default: sb.append(c);
            }
        }
        return sb.toString();
    }

    /**
     * 取标签文本。兼容带命名空间前缀的响应（{@code <u:RelTime>}）：
     * 先定位标签名，再取同名前缀的闭合标签，避免把 {@code Duration} 误匹配到
     * {@code TrackDuration} 之外的其它字段。
     */
    static String tag(String xml, String name) {
        if (xml == null || name == null || name.isEmpty()) return "";
        int from = 0;
        while (true) {
            int nameAt = xml.indexOf(name, from);
            if (nameAt < 0) return "";
            int lt = xml.lastIndexOf('<', nameAt);
            boolean startsTag = lt >= 0 && (nameAt == lt + 1 || xml.charAt(nameAt - 1) == ':');
            if (startsTag) {
                int gt = xml.indexOf('>', nameAt);
                if (gt < 0) return "";
                String close = "</" + xml.substring(lt + 1, gt) + ">";
                int end = xml.indexOf(close, gt + 1);
                if (end < 0) return "";
                return xml.substring(gt + 1, end).trim();
            }
            from = nameAt + name.length();
        }
    }

    /** 毫秒 → {@code H:MM:SS}（DLNA REL_TIME 格式） */
    static String timeText(long ms) {
        long totalSeconds = ms / 1000;
        long hours = totalSeconds / 3600;
        long minutes = (totalSeconds % 3600) / 60;
        long seconds = totalSeconds % 60;
        return String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds);
    }

    /** {@code H:MM:SS} / {@code MM:SS} → 毫秒 */
    static long parseTime(String text) {
        if (text == null || text.isEmpty()) return 0;
        String[] parts = text.trim().split(":");
        try {
            long total = 0;
            for (String part : parts) total = total * 60 + Long.parseLong(part.trim());
            return total * 1000;
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
