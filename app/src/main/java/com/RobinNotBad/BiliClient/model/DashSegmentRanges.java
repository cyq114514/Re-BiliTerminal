package com.RobinNotBad.BiliClient.model;

import org.json.JSONObject;

/** Exact API hints for the selected representation; the core validates all ranges again. */
public final class DashSegmentRanges {
    public final String initialization;
    public final String indexRange;

    private DashSegmentRanges(String initialization, String indexRange) {
        this.initialization = initialization;
        this.indexRange = indexRange;
    }

    static DashSegmentRanges fromJson(JSONObject stream) {
        JSONObject obj = stream.optJSONObject("SegmentBase");
        if (obj == null) obj = stream.optJSONObject("segment_base");
        if (obj == null) obj = stream.optJSONObject("segmentBase");
        if (obj == null) return null;
        String init = value(obj, "Initialization", "initialization");
        String index = value(obj, "indexRange", "index_range");
        return init == null || index == null ? null : new DashSegmentRanges(init, index);
    }

    private static String value(JSONObject obj, String preferred, String alternate) {
        Object value = obj.opt(preferred);
        if (!(value instanceof String)) value = obj.opt(alternate);
        if (!(value instanceof String)) return null;
        String range = (String) value;
        return range.length() <= 41 && range.matches("[0-9]{1,19}-[0-9]{1,19}") ? range : null;
    }
}
