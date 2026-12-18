package com.RobinNotBad.BiliClient.service.dash;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Bounded ISO BMFF top-level SIDX reader. Offsets and ranges refer to the same representation. */
public final class DashIndex {
    private DashIndex() {}
    public static final int MAX_INDEX_BYTES = 256 * 1024;
    public static final int MAX_INIT_BYTES = 1024 * 1024; // FFmpeg dash demuxer's init cap
    public static final int MAX_PARTS = 4096;

    public static final class Range {
        public final long first, last;
        public Range(long first, long last) {
            if (first < 0 || last < first || last == Long.MAX_VALUE)
                throw new IllegalArgumentException("invalid byte range");
            this.first = first;
            this.last = last;
        }
        public long length() { return last - first + 1; }
        @Override public String toString() { return first + "-" + last; }
        /** Strict finite inclusive ASCII interval, null for malformed or overflowing input. */
        public static Range parse(String value) {
            if (value == null || value.length() < 3 || value.length() > 39) return null;
            int dash = value.indexOf('-');
            if (dash < 1 || dash == value.length() - 1) return null;
            long start = decimal(value, 0, dash), end = decimal(value, dash + 1, value.length());
            return start < 0 || end < start || end == Long.MAX_VALUE ? null : new Range(start, end);
        }
        private static long decimal(String s, int start, int end) {
            long n = 0;
            for (int i = start; i < end; i++) {
                int digit = s.charAt(i) - '0';
                if (digit < 0 || digit > 9 || n > (Long.MAX_VALUE - digit) / 10) return -1;
                n = n * 10 + digit;
            }
            return n;
        }
    }
    public static final class Hints {
        public final Range init, index;
        private Hints(Range init, Range index) { this.init = init; this.index = index; }
        public static Hints parse(String initialization, String indexRange) {
            return of(Range.parse(initialization), Range.parse(indexRange));
        }
        public static Hints of(Range init, Range index) {
            if (init == null || index == null || init.first != 0 || init.last >= index.first
                    || init.length() > MAX_INIT_BYTES || index.length() > MAX_INDEX_BYTES) return null;
            return new Hints(init, index);
        }
    }
    public static final class Part {
        public final Range range;
        public final long duration; // in the containing SIDX timescale
        private Part(Range range, long duration) { this.range = range; this.duration = duration; }
    }
    public static final class Sidx {
        public final Range box;
        /** Set only when the prefix begins at zero and complete ftyp + moov precede the index. */
        public final Hints inferred;
        public final long timescale, earliest;
        public final List<Part> segments;
        private Sidx(Range box, Hints inferred, long timescale, long earliest, List<Part> parts) {
            this.box = box; this.inferred = inferred; this.timescale = timescale; this.earliest = earliest;
            this.segments = Collections.unmodifiableList(parts);
        }
    }
    /** Parse a verified response body starting at a known box boundary. Never scan for literal 'sidx'. */
    public static Sidx parse(byte[] bytes, long absoluteOffset, long totalLength) throws IOException {
        if (bytes == null || bytes.length < 8 || bytes.length > MAX_INDEX_BYTES
                || absoluteOffset < 0 || totalLength <= 0 || absoluteOffset > totalLength - bytes.length)
            throw invalid("invalid index window");
        boolean ftyp = false; long initEnd = -1;
        for (int pos = 0; pos <= bytes.length - 8; ) {
            int head = 8;
            long size = u32(bytes, pos);
            if (size == 1) {
                if (bytes.length - pos < 16) throw invalid("short extended size");
                size = u64(bytes, pos + 8); head = 16;
            } else if (size == 0) { size = totalLength - absoluteOffset - pos; }
            if (size < head || size > bytes.length - pos) throw invalid("incomplete box");
            int end = pos + (int) size;
            long kind = u32(bytes, pos + 4);
            if (kind == 0x66747970L && pos == 0) ftyp = true; // ftyp
            if (kind == 0x6d6f6f76L && ftyp) initEnd = end - 1L; // moov
            if (kind == 0x73696478L) { // sidx
                Range box = new Range(absoluteOffset + pos, absoluteOffset + end - 1);
                Hints hints = absoluteOffset == 0 && initEnd >= 0 ? Hints.of(new Range(0, initEnd), box) : null;
                return readIndex(bytes, pos + head, end, absoluteOffset, totalLength, box, hints);
            }
            pos = end;
        }
        throw invalid("index not present");
    }

    private static Sidx readIndex(byte[] b, int p, int end, long offset, long total, Range box, Hints hints)
            throws IOException {
        if (end - p < 24) throw invalid("truncated fields");
        int version = b[p] & 255;
        if (version > 1 || b[p+1] != 0 || b[p+2] != 0 || b[p+3] != 0) throw invalid("unknown index version");
        long scale = u32(b,p+8);
        if (scale == 0 || scale > Integer.MAX_VALUE) throw invalid("unsupported timescale");
        p += 12;
        if (version == 1 && end - p < 20) throw invalid("truncated wide offsets");
        long earliest = version == 1 ? u64(b,p) : u32(b,p);
        p += version == 1 ? 8 : 4;
        long firstOffset = version == 1 ? u64(b,p) : u32(b,p);
        p += version == 1 ? 8 : 4;
        int count = ((b[p+2] & 255) << 8) | (b[p+3] & 255);
        if (b[p] != 0 || b[p+1] != 0) throw invalid("reserved field");
        p += 4;
        if (count == 0 || count > MAX_PARTS || end - p != count * 12) throw invalid("reference table length");
        long next = add(offset + end, firstOffset);
        long time = earliest;
        ArrayList<Part> parts = new ArrayList<>(count);
        for (int i=0; i<count; i++,p+=12) {
            long n = u32(b,p), duration = u32(b,p+4);
            if ((n & 0x80000000L) != 0 || n == 0 || duration == 0) throw invalid("nested or empty reference");
            long stop = add(next,n); time = add(time,duration);
            if (stop > total || time > Long.MAX_VALUE / 1000L) throw invalid("reference exceeds bounds");
            parts.add(new Part(new Range(next,stop-1),duration)); next = stop;
        }
        return new Sidx(box,hints,scale,earliest,parts);
    }
    private static long add(long a,long b) throws IOException {
        if (a < 0 || b < 0 || a > Long.MAX_VALUE-b) throw invalid("offset overflow");
        return a+b;
    }
    private static long u32(byte[] b,int p) {
        return ((long)(b[p]&255)<<24) | ((long)(b[p+1]&255)<<16)
                | ((long)(b[p+2]&255)<<8) | (b[p+3]&255);
    }
    private static long u64(byte[] b,int p) throws IOException {
        long hi = u32(b,p);
        if (hi > Integer.MAX_VALUE) throw invalid("unsigned value too large");
        return (hi<<32) | u32(b,p+4);
    }
    private static IOException invalid(String reason) { return new IOException(reason); }
}
