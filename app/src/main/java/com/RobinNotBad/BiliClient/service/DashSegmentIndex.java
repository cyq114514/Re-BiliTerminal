package com.RobinNotBad.BiliClient.service;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

/** Strict, bounded, opt-in conversion of a flat ISO-BMFF SIDX to a DASH SegmentList. */
final class DashSegmentIndex {
    static final int MAX_INDEX_BYTES = 32 * 1024;
    static final int MAX_PREFIX_BYTES = MAX_INDEX_BYTES + 64 * 1024;
    static final int MAX_ENTRIES = 2048;
    static final long MAX_INIT_BYTES = 64 * 1024;
    private static final long UINT32 = 0xffffffffL;
    private static final int SIDX = 0x73696478;

    final long initLast, scale, endTime, fileLength;
    final long[] offsets, sizes, starts, durations;

    private DashSegmentIndex(long initLast, long scale, long endTime, long fileLength,
                             long[] offsets, long[] sizes, long[] starts, long[] durations) {
        this.initLast = initLast;
        this.scale = scale;
        this.endTime = endTime;
        this.fileLength = fileLength;
        this.offsets = offsets;
        this.sizes = sizes;
        this.starts = starts;
        this.durations = durations;
    }

    enum Failure { BAD_BOUNDS, BOX_LAYOUT, FULL_BOX, TIMELINE_ORIGIN, REFERENCE_COUNT,
        HIERARCHY, BAD_MEDIA_RANGE, BAD_SAP }
    interface Rejection { void rejected(Failure failure); }

    static DashSegmentIndex parse(byte[] raw, long indexStart, long initLast, long fileLength) {
        return parseIndexRange(raw, indexStart, initLast, fileLength, false, failure -> {});
    }

    // BiliClassic's IJK route uses fragment index ranges. Convert a verified flat SIDX
    // to SegmentList because the Re IJK build does not consume SegmentBase.
    // Design reference: AktuelleKamera/BiliClassic (GPL-3.0), util/LocalStreamProxy.java.
    static DashSegmentIndex parseIndexRange(byte[] raw, long rangeStart, long initLast, long fileLength,
                                            boolean independentAacLc, Rejection rejection) {
        return parseIndexRange(raw, rangeStart, initLast, fileLength, independentAacLc, false, rejection);
    }

    // A nonzero origin is not sufficient to publish a new timeline. A small AAC-LC
    // origin may only supply a byte-offset guess for an unchanged native request.
    static DashSegmentIndex audioRangeHint(byte[] raw, long rangeStart, long initLast, long fileLength) {
        return parseIndexRange(raw, rangeStart, initLast, fileLength, true, true, why -> {});
    }

    private static DashSegmentIndex parseIndexRange(byte[] raw, long rangeStart, long initLast, long fileLength,
            boolean independentAacLc, boolean transportHint, Rejection rejection) {
        if (raw == null || raw.length < 32 || raw.length > MAX_INDEX_BYTES || initLast < 15
                || initLast >= MAX_INIT_BYTES || rangeStart <= initLast || rangeStart >= fileLength
                || raw.length > fileLength - rangeStart)
            return fail(rejection, Failure.BAD_BOUNDS);
        ByteBuffer b = ByteBuffer.wrap(raw).order(ByteOrder.BIG_ENDIAN);
        int start = -1, stop = -1;
        for (int count = 0; b.hasRemaining(); count++) {
            if (count >= 8 || b.remaining() < 8) return fail(rejection, Failure.BOX_LAYOUT);
            int at = b.position();
            long len = b.getInt() & UINT32;
            int kind = b.getInt();
            if (len == 1 && b.remaining() >= 8) len = b.getLong();
            if (len < b.position() - at || len > raw.length - at)
                return fail(rejection, Failure.BOX_LAYOUT);
            if (kind == SIDX && start < 0) {
                start = at;
                stop = at + (int)len;
            } else if (kind != 0x66726565 && kind != 0x736b6970 && kind != 0x73747970) {
                return fail(rejection, Failure.BOX_LAYOUT);
            }
            ((java.nio.Buffer)b).position(at + (int)len);
        }
        if (start < 0) return fail(rejection, Failure.BOX_LAYOUT);
        byte[] box = start == 0 && stop == raw.length ? raw : Arrays.copyOfRange(raw, start, stop);
        return parseSidx(box, rangeStart + start, initLast, fileLength, independentAacLc, transportHint, rejection);
    }

    private static DashSegmentIndex fail(Rejection rejection, Failure failure) {
        rejection.rejected(failure);
        return null;
    }

    private static DashSegmentIndex parseSidx(byte[] raw, long indexStart, long initLast, long fileLength,
                                              boolean independentAacLc, boolean transportHint, Rejection rejection) {
        ByteBuffer b = ByteBuffer.wrap(raw).order(ByteOrder.BIG_ENDIAN);
        long length = b.getInt() & UINT32;
        b.getInt(); // sidx
        if (length == 1) {
            if (raw.length < 40) return fail(rejection, Failure.FULL_BOX);
            length = b.getLong();
        }
        if (length != raw.length || b.remaining() < 24) return fail(rejection, Failure.FULL_BOX);
        int full = b.getInt();
        int version = full >>> 24;
        if (version > 1 || (full & 0x00ffffff) != 0 || b.remaining() < (version == 1 ? 28 : 20))
            return fail(rejection, Failure.FULL_BOX);
        b.getInt(); // reference_ID
        long scale = b.getInt() & UINT32;
        if (scale == 0) return fail(rejection, Failure.FULL_BOX);
        long time = version == 0 ? b.getInt() & UINT32 : b.getLong();
        long firstOffset = version == 0 ? b.getInt() & UINT32 : b.getLong();
        // Nonzero origins need verified MP4 edit/tfdt alignment before they can be exposed.
        if (time != 0 && (!transportHint || time < 0 || time > scale / 2))
            return fail(rejection, Failure.TIMELINE_ORIGIN);
        int reserved = b.getShort() & 0xffff;
        int count = b.getShort() & 0xffff;
        if (reserved != 0 || count < 2 || count > MAX_ENTRIES || b.remaining() != count * 12)
            return fail(rejection, Failure.REFERENCE_COUNT);
        long offset = indexStart + raw.length;
        if (firstOffset < 0 || firstOffset > fileLength - offset) return fail(rejection, Failure.BAD_MEDIA_RANGE);
        offset += firstOffset;
        long[] offsets = new long[count], sizes = new long[count], starts = new long[count], durations = new long[count];
        for (int i = 0; i < count; i++) {
            int ref = b.getInt();
            long duration = b.getInt() & UINT32;
            int sap = b.getInt();
            if (ref < 0) return fail(rejection, Failure.HIERARCHY);
            if (ref == 0 || ref > fileLength - offset || duration == 0)
                return fail(rejection, Failure.BAD_MEDIA_RANGE);
            // Do not apply video keyframe metadata requirements to a declared AAC-LC
            // fragment with unspecified SAP. A declared delayed SAP still falls back.
            if (!((sap & 0x80000000) != 0 && (sap & 0x0fffffff) == 0)
                    && !(independentAacLc && sap == 0))
                return fail(rejection, Failure.BAD_SAP);
            offsets[i] = offset;
            sizes[i] = ref;
            starts[i] = time;
            durations[i] = duration;
            offset += ref;
            time += duration;
        }
        return new DashSegmentIndex(initLast, scale, time, fileLength, offsets, sizes, starts, durations);
    }

    /** Scan only complete, top-level ISO-BMFF boxes in a validated range starting at zero. */
    static DashSegmentIndex parsePrefix(byte[] prefix, long fileLength) {
        if (prefix == null || prefix.length > MAX_PREFIX_BYTES || prefix.length > fileLength) return null;
        ByteBuffer b = ByteBuffer.wrap(prefix).order(ByteOrder.BIG_ENDIAN);
        boolean ftyp = false, moov = false;
        for (int boxes = 0; boxes < 16 && b.remaining() >= 8; boxes++) {
            int start = b.position();
            long size = b.getInt() & UINT32;
            int type = b.getInt();
            if (size == 1 && b.remaining() >= 8) size = b.getLong();
            if (size < b.position() - start || size > prefix.length - start) return null;
            if (type == SIDX) {
                if (!ftyp || !moov || size > MAX_INDEX_BYTES || start == 0 || start > MAX_INIT_BYTES) return null;
                return parse(Arrays.copyOfRange(prefix, start, start + (int) size), start, start - 1, fileLength);
            }
            if (type == 0x66747970) ftyp = true;
            else if (type == 0x6d6f6f76) moov = true;
            else if (type != 0x66726565 && type != 0x736b6970 && type != 0x73747970) return null;
            ((java.nio.Buffer) b).position(start + (int) size);
        }
        return null;
    }

    String rangeFor(long positionMs) {
        if (positionMs < 0 || positionMs >= endTime * 1000 / scale) return null;
        long time = positionMs * scale / 1000;
        int index = Arrays.binarySearch(starts, time);
        if (index < 0) index = -index - 2;
        if (index < 0) return null;
        return "bytes=" + offsets[index] + "-" + (offsets[index] + sizes[index] - 1);
    }

    long hintOffset(long positionMs, long durationMs) {
        if (!contains(positionMs, durationMs)) return -1;
        long[] bounded = DashIndexedResume.bounds(rangeFor(positionMs));
        return bounded == null ? -1 : bounded[0];
    }

    static String build(String base, long durationMs, long targetMs, DashSegmentIndex video,
                        DashSegmentIndex audio, long videoBandwidth, long audioBandwidth) {
        if (video == null || audio == null || !video.contains(targetMs, durationMs)
                || !audio.contains(targetMs, durationMs)) return null;
        StringBuilder out = new StringBuilder(1024);
        out.append("<?xml version='1.0' encoding='UTF-8'?>")
                .append("<MPD xmlns='urn:mpeg:dash:schema:mpd:2011' type='static' minBufferTime='PT1S'")
                .append(" profiles='urn:mpeg:dash:profile:isoff-on-demand:2011' mediaPresentationDuration='PT")
                .append(durationMs / 1000.0).append("S'><Period id='0'>");
        video.appendAdaptation(out, false, base + "video.mp4", videoBandwidth);
        audio.appendAdaptation(out, true, base + "audio.m4a", audioBandwidth);
        return out.append("</Period></MPD>").toString();
    }

    boolean contains(long targetMs, long durationMs) {
        if (targetMs <= 0 || targetMs >= durationMs) return false;
        long actual = endTime * 1000 / scale;
        return targetMs < actual && rangeFor(targetMs) != null && Math.abs(actual - durationMs) <= 2000;
    }

    /** URL must be a local, simple endpoint from the proxy, not an untrusted media URL. */
    void appendAdaptation(StringBuilder out, boolean isAudio, String localUrl, long bandwidth) {
        String kind = isAudio ? "audio" : "video";
        out.append("<AdaptationSet contentType='").append(kind).append("' mimeType='").append(kind)
                .append("/mp4'><SegmentList startNumber='0' timescale='").append(scale).append("'><SegmentTimeline>");
        for (int i = 0; i < starts.length; i++)
            out.append("<S t='").append(starts[i]).append("' d='").append(durations[i]).append("'/>");
        out.append("</SegmentTimeline></SegmentList><Representation id='").append(kind)
                .append("' bandwidth='").append(Math.max(1, bandwidth)).append("'><BaseURL>")
                .append(localUrl.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"))
                .append("</BaseURL><SegmentList><Initialization range='0-").append(initLast).append("'/>");
        for (int i = 0; i < starts.length; i++)
            out.append("<SegmentURL mediaRange='").append(offsets[i]).append('-')
                    .append(offsets[i] + sizes[i] - 1).append("'/>");
        out.append("</SegmentList></Representation></AdaptationSet>");
    }
}
