package com.RobinNotBad.BiliClient.service.dash;

import java.io.IOException;
import java.util.Locale;

/**
 * Builds a local static MPD. The compatibility view exposes registry-owned slices as files:
 * player offsets in these files are relative, never unchecked CDN offsets.
 */
public final class DashManifest {
    private DashManifest() {}
    public static final class Track {
        public final boolean video;
        public final String localPath, codecs;
        public final int bandwidth;
        public final DashIndex.Hints hints;
        public final DashIndex.Sidx index;
        public Track(boolean video, String localPath, int bandwidth, String codecs,
                     DashIndex.Hints hints, DashIndex.Sidx index) {
            this.video=video; this.localPath=localPath; this.bandwidth=bandwidth;
            this.codecs=codecs; this.hints=hints; this.index=index;
        }
    }
    public static String build(long durationMs, Track video, Track audio, boolean explicitSegments) throws IOException {
        if (durationMs <= 0 || video == null || audio == null || !video.video || audio.video)
            throw new IOException("missing duration or tracks");
        StringBuilder xml = new StringBuilder(2048);
        xml.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
           .append("<MPD xmlns=\"urn:mpeg:dash:schema:mpd:2011\" type=\"static\" profiles=\"")
           .append(explicitSegments ? "urn:mpeg:dash:profile:full:2011" : "urn:mpeg:dash:profile:isoff-on-demand:2011")
           .append("\" minBufferTime=\"PT1S\" mediaPresentationDuration=\"PT")
           .append(seconds(durationMs)).append("S\"><Period start=\"PT0S\">");
        write(xml,video,explicitSegments); write(xml,audio,explicitSegments);
        return xml.append("</Period></MPD>").toString();
    }
    private static String seconds(long ms) {
        return String.format(Locale.US,"%d.%03d",ms/1000,ms%1000);
    }
    private static void write(StringBuilder out, Track t, boolean explicit) throws IOException {
        if (t.localPath == null || t.localPath.length() > 128
                || !t.localPath.matches("[A-Za-z0-9_-]+(?:/[A-Za-z0-9_-]+)*[.][A-Za-z0-9]+")
                || t.hints == null || t.bandwidth <= 0) throw new IOException("invalid local track");
        String type=t.video?"video":"audio";
        out.append("<AdaptationSet contentType=\"").append(type).append("\" mimeType=\"").append(type).append("/mp4\">");
        if (explicit) {
            if (t.index == null || t.index.box.first < t.hints.index.first || t.index.box.last > t.hints.index.last)
                throw new IOException("index does not match track hints");
            // FFmpeg 4.4.x reads SegmentList timelines from AdaptationSet or Period, not
            // Representation. Keep segment URLs at Representation where its reader expects them.
            out.append("<SegmentList timescale=\"").append(t.index.timescale).append("\" startNumber=\"0\"><SegmentTimeline>");
            for (int i=0;i<t.index.segments.size();) {
                long d=t.index.segments.get(i).duration;
                int stop=i+1;
                while (stop<t.index.segments.size() && t.index.segments.get(stop).duration==d) stop++;
                out.append("<S");
                if (i==0) out.append(" t=\"").append(t.index.earliest).append('"');
                out.append(" d=\"").append(d).append('"');
                if (stop>i+1) out.append(" r=\"").append(stop-i-1).append('"');
                out.append("/>"); i=stop;
            }
            out.append("</SegmentTimeline></SegmentList>");
        }
        out.append("<Representation id=\"").append(type).append("\" bandwidth=\"").append(t.bandwidth).append('"');
        // Optional metadata; unknown or unusual values are omitted rather than written into XML.
        if (t.codecs != null && t.codecs.length()<=96 && t.codecs.matches("[A-Za-z0-9.,_-]+"))
            out.append(" codecs=\"").append(t.codecs).append('"');
        out.append(">");
        if (!explicit) {
            out.append("<BaseURL>").append(t.localPath).append("</BaseURL><SegmentBase indexRange=\"")
               .append(t.hints.index).append("\"><Initialization range=\"").append(t.hints.init)
               .append("\"/></SegmentBase>");
        } else {
            out.append("<SegmentList timescale=\"").append(t.index.timescale).append("\" startNumber=\"0\">")
               .append("<Initialization sourceURL=\"").append(t.localPath).append("/init.mp4\"/>");
            for (int i=0;i<t.index.segments.size();i++) {
                out.append("<SegmentURL media=\"").append(t.localPath).append("/s").append(i).append(".m4s\"/>");
            }
            out.append("</SegmentList>");
        }
        out.append("</Representation></AdaptationSet>");
    }
}
