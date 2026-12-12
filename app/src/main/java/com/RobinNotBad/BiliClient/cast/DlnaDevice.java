package com.RobinNotBad.BiliClient.cast;

import android.util.Xml;

import com.RobinNotBad.BiliClient.util.Logu;

import org.xmlpull.v1.XmlPullParser;

import java.io.StringReader;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * 一台可投屏的 DLNA 渲染器（电视/盒子）。
 *
 * <p>数据来源是 SSDP 响应里的 {@code LOCATION}（设备描述 XML）。我们只关心两件事：
 * 友好的设备名（给用户选）和 AVTransport 服务的控制地址（后面发 SOAP 用）。
 *
 * <p><b>兼容性</b>：部分老设备的 {@code controlURL} 会写成
 * {@code _urn:schemas-upnp-org:service:...} 这种以服务名为前缀的怪值（PiliPlus 也专门修过），
 * 这里补一个 {@code ./} 让它变成相对路径。
 */
public final class DlnaDevice {

    private static final String TAG = "cast-dlna";
    private static final long MAX_DESCRIPTION_BYTES = 2L * 1024 * 1024;

    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .followRedirects(true)
            .build();

    public String friendlyName = "";
    public String modelName = "";
    public String udn = "";
    public String location = "";
    /** AVTransport 控制地址（SetAVTransportURI / Play / Pause / Seek 都发这里） */
    public String avTransportUrl = "";
    /** RenderingControl 控制地址（调音量用，部分设备没有） */
    public String renderingControlUrl = "";

    public boolean isUsable() {
        return avTransportUrl != null && !avTransportUrl.isEmpty();
    }

    /** 设备列表里显示的名字 */
    public String displayName() {
        if (friendlyName != null && !friendlyName.isEmpty()) return friendlyName;
        if (modelName != null && !modelName.isEmpty()) return modelName;
        return location;
    }

    /** 拉取并解析设备描述。 */
    public static DlnaDevice fetch(String location) throws Exception {
        DlnaDevice device = new DlnaDevice();
        device.location = location;

        Request request = new Request.Builder().url(location).get().build();
        Response response = HTTP.newCall(request).execute();
        try {
            if (!response.isSuccessful()) {
                throw new IllegalStateException("设备描述 HTTP " + response.code());
            }
            ResponseBody body = response.body();
            if (body == null) throw new IllegalStateException("设备描述为空");
            if (body.contentLength() > MAX_DESCRIPTION_BYTES) {
                throw new IllegalStateException("设备描述过大");
            }
            String xml = body.string();
            device.parse(xml);
        } finally {
            response.close();
        }
        return device;
    }

    private void parse(String xml) throws Exception {
        XmlPullParser parser = Xml.newPullParser();
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);
        parser.setInput(new StringReader(xml));

        String urlBase = "";
        String pendingServiceType = "";
        String pendingControlUrl = "";

        int event = parser.getEventType();
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                String name = localName(parser.getName());
                if ("URLBase".equals(name)) {
                    urlBase = parser.nextText().trim();
                } else if ("friendlyName".equals(name)) {
                    if (friendlyName.isEmpty()) friendlyName = parser.nextText().trim();
                } else if ("modelName".equals(name)) {
                    if (modelName.isEmpty()) modelName = parser.nextText().trim();
                } else if ("UDN".equals(name)) {
                    if (udn.isEmpty()) udn = parser.nextText().trim();
                } else if ("serviceType".equals(name)) {
                    pendingServiceType = parser.nextText().trim();
                } else if ("controlURL".equals(name)) {
                    pendingControlUrl = parser.nextText().trim();
                    applyService(urlBase.isEmpty() ? location : urlBase,
                            pendingServiceType, pendingControlUrl);
                }
            }
            event = parser.next();
        }
    }

    private void applyService(String base, String serviceType, String controlUrl) {
        if (serviceType == null || controlUrl == null || controlUrl.isEmpty()) return;
        String resolved = resolve(base, controlUrl);
        if (resolved.isEmpty()) return;
        if (serviceType.contains(":service:AVTransport:") && avTransportUrl.isEmpty()) {
            avTransportUrl = resolved;
        } else if (serviceType.contains(":service:RenderingControl:") && renderingControlUrl.isEmpty()) {
            renderingControlUrl = resolved;
        }
    }

    static String resolve(String base, String raw) {
        String value = raw.trim();
        // 老设备的怪值：把服务名当成路径前缀
        if (value.startsWith("_urn:schemas-upnp-org:service:")) value = "./" + value;
        if (value.startsWith("http://") || value.startsWith("https://")) return value;
        try {
            return new java.net.URL(new java.net.URL(base), value).toString();
        } catch (Exception e) {
            Logu.w(TAG, "controlURL 解析失败：" + value);
            return "";
        }
    }

    private static String localName(String name) {
        if (name == null) return "";
        int colon = name.indexOf(':');
        return colon >= 0 ? name.substring(colon + 1) : name;
    }
}
