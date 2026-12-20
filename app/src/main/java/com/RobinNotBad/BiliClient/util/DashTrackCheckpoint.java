package com.RobinNotBad.BiliClient.util;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Locale;
import java.util.regex.Pattern;

import okhttp3.HttpUrl;
import okhttp3.Response;

/**
 * DASH sources stay in a private, per-queue directory until the merged file is published.
 * A partial uses only bytes from the same HTTPS representation and strong validator.
 * A finished source is revalidated with a one-byte tail request rather than transferred again.
 */
public final class DashTrackCheckpoint {
    public enum Track {
        VIDEO("video.mp4"), AUDIO("audio.m4a"), MUXED("muxed.mp4");

        final String name;
        Track(String name) { this.name = name; }
    }

    public enum Result { OK, UNAVAILABLE, INTERRUPTED, CANCELED, FILE_ERROR, NO_SPACE }

    public interface Fetch {
        Response get(ArrayList<String> headers) throws IOException;
    }

    private static final Pattern STRONG_TAG = Pattern.compile("\"[A-Za-z0-9_.:-]{1,128}\"");
    private static final int VERSION = 1;
    private static final long SAFETY_MARGIN = 8L * 1024 * 1024;
    private final File part, meta, fresh, metaPending;
    private final File directory;
    private final String identity;
    private final CompletedDownload.Active active;
    private long verifiedBytes;

    public DashTrackCheckpoint(File filesDir, long id, long aid, long cid, int qn,
                               Track track, CompletedDownload.Active active) {
        directory = directory(filesDir, id);
        part = new File(directory, track.name);
        meta = new File(directory, track.name + ".state");
        fresh = new File(directory, track.name + ".fresh");
        metaPending = new File(directory, track.name + ".state.new");
        identity = "dash-v1:" + id + ":" + aid + ":" + cid + ":" + qn + ":" + track.name + ":";
        this.active = active;
    }

    private static File directory(File filesDir, long id) {
        return new File(filesDir, ".dash-download-" + id);
    }

    public static void discard(File filesDir, long id) {
        File dir = directory(filesDir, id);
        for (Track track : Track.values()) {
            for (String suffix : new String[]{"", ".state", ".fresh", ".state.new"}) {
                new File(dir, track.name + suffix).delete();
            }
        }
        dir.delete();
    }

    public File sourceFile() { return part; }

    public CompletedDownload.Result publishMuxed(File target, CompletedDownload.Progress progress) {
        if (!active.get()) return CompletedDownload.Result.CANCELED;
        if (verifiedBytes <= 0 || part.length() != verifiedBytes) return CompletedDownload.Result.FILE_ERROR;
        try (InputStream input = new FileInputStream(part)) {
            return CompletedDownload.publish(input, target, verifiedBytes, active, progress);
        } catch (IOException | SecurityException failure) {
            return active.get() ? CompletedDownload.Result.FILE_ERROR : CompletedDownload.Result.CANCELED;
        }
    }

    private byte[] key(HttpUrl source) {
        if (!source.isHttps() || !source.username().isEmpty() || !source.password().isEmpty()) return null;
        // The transient URL signature is never stored. No candidate/track can borrow this prefix.
        String value = identity + source.host() + ":" + source.port() + ":" + source.encodedPath();
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private static final class Saved {
        final long total, length;
        final String tag;
        Saved(long total, long length, String tag) {
            this.total = total;
            this.length = length;
            this.tag = tag;
        }
    }

    private Saved saved(byte[] key) {
        long length = part.length();
        if (key == null || length <= 0 || !part.isFile() || !meta.isFile() || meta.length() > 192) return null;
        try (DataInputStream in = new DataInputStream(new FileInputStream(meta))) {
            if (in.readInt() != VERSION) return null;
            byte[] stored = new byte[key.length];
            in.readFully(stored);
            long total = in.readLong();
            String tag = in.readUTF();
            return MessageDigest.isEqual(key, stored) && length <= total
                    && STRONG_TAG.matcher(tag).matches() && in.read() == -1
                    ? new Saved(total, length, tag) : null;
        } catch (IOException invalid) {
            return null;
        }
    }

    public boolean canContinue(HttpUrl source) {
        return saved(key(source)) != null;
    }

    public Result download(HttpUrl source, Fetch fetch, CompletedDownload.Progress progress) {
        verifiedBytes = 0;
        Result result = receive(source, fetch, progress);
        if (result == Result.OK) {
            verifiedBytes = part.length();
            if (verifiedBytes <= 0) return Result.FILE_ERROR;
        }
        return result;
    }

    private Result receive(HttpUrl source, Fetch fetch, CompletedDownload.Progress progress) {
        try {
            if (!active.get()) return Result.CANCELED;
            if (!directory.isDirectory() && !directory.mkdirs()) return Result.FILE_ERROR;
            byte[] key = key(source);
            Saved saved = saved(key);
            if (saved != null) {
                long from = Math.min(saved.length, saved.total - 1);
                // A complete one-byte resource has no prefix to append. Always force If-Range here.
                final Response response;
                try {
                    response = fetch.get(headers(from, saved.tag));
                } catch (IOException broke) {
                    return active.get() ? Result.INTERRUPTED : Result.CANCELED;
                }
                try (Response r = response) {
                    if (!active.get()) return Result.CANCELED;
                    if (validTail(source, r, saved, from)) {
                        if (saved.length < saved.total) {
                            return transfer(r, part, saved.length, saved.total, true, progress);
                        }
                        // Process death after the last write and before mux is also recoverable.
                        // Match the last byte as well as the strong entity validator and exact length.
                        int last;
                        try (RandomAccessFile old = new RandomAccessFile(part, "r")) {
                            old.seek(from);
                            last = old.read();
                        }
                        InputStream body = r.body().byteStream();
                        final boolean matches;
                        try {
                            matches = last >= 0 && body.read() == last && body.read() == -1;
                        } catch (IOException broke) {
                            return active.get() ? Result.INTERRUPTED : Result.CANCELED;
                        }
                        if (matches) {
                            if (progress != null) progress.update(saved.total, saved.total);
                            return active.get() ? Result.OK : Result.CANCELED;
                        }
                    } else if (r.code() == 200) {
                        // If-Range mismatch/server ignored Range: use the whole replacement, never append.
                        return fresh(source, r, key, progress);
                    } else if (r.code() == 429 || r.code() >= 500) {
                        return Result.INTERRUPTED;
                    }
                    // A malformed 206, 416 or redirect is not a proof of either identity or completion.
                }
            }
            if (!active.get()) return Result.CANCELED;
            final Response response;
            try {
                response = fetch.get(headers(-1, null));
            } catch (IOException failedRoute) {
                return active.get() ? Result.UNAVAILABLE : Result.CANCELED;
            }
            try (Response r = response) {
                return fresh(source, r, key, progress);
            }
        } catch (IOException | SecurityException local) {
            return active.get() ? Result.FILE_ERROR : Result.CANCELED;
        }
    }

    private static ArrayList<String> headers(long offset, String tag) {
        ArrayList<String> fields = new ArrayList<>(6);
        fields.add("Accept-Encoding"); fields.add("identity");
        if (tag != null) {
            fields.add("Range"); fields.add("bytes=" + offset + "-");
            fields.add("If-Range"); fields.add(tag);
        }
        return fields;
    }

    private static boolean media(Response r) {
        String type = r.header("Content-Type", "").toLowerCase(Locale.US);
        return r.body() != null
                && r.headers("Content-Type").size() <= 1
                && r.headers("Content-Length").size() <= 1
                && r.headers("Content-Range").size() <= 1
                && r.headers("Content-Encoding").size() <= 1
                && r.headers("ETag").size() <= 1
                && "identity".equalsIgnoreCase(r.header("Content-Encoding", "identity"))
                && !type.startsWith("text/") && !type.startsWith("multipart/")
                && !type.startsWith("application/json") && !type.startsWith("application/xml");
    }

    private static boolean exactLength(Response r, long length) {
        return length > 0 && r.header("Transfer-Encoding") == null
                && Long.toString(length).equals(r.header("Content-Length"))
                && r.body().contentLength() == length;
    }

    private static boolean validTail(HttpUrl source, Response r, Saved saved, long from) {
        return r.code() == 206 && source.equals(r.request().url())
                && media(r) && exactLength(r, saved.total - from)
                && saved.tag.equals(r.header("ETag"))
                && ("bytes " + from + "-" + (saved.total - 1) + "/" + saved.total)
                .equals(r.header("Content-Range"));
    }

    private Result fresh(HttpUrl source, Response r, byte[] key,
                         CompletedDownload.Progress progress) throws IOException {
        if (!active.get()) return Result.CANCELED;
        if (!media(r)) return Result.UNAVAILABLE;
        long total = CompletedDownload.expectedLength(r.code(), r.header("Content-Range"), r.body().contentLength());
        if (total == 0) return Result.UNAVAILABLE;
        if (!hasSpace(total)) return Result.NO_SPACE;
        String tag = r.header("ETag", "");
        if (key != null && source.equals(r.request().url()) && exactLength(r, total)
                && STRONG_TAG.matcher(tag).matches() && !"none".equalsIgnoreCase(r.header("Accept-Ranges"))) {
            // Clear the previous representation before committing the new identity. A stop at
            // any point here cannot pair the old media bytes with the new tag.
            try (FileOutputStream truncate = new FileOutputStream(part)) {
                truncate.getFD().sync();
            }
            try {
                try (FileOutputStream raw = new FileOutputStream(metaPending);
                     DataOutputStream header = new DataOutputStream(raw)) {
                    header.writeInt(VERSION);
                    header.write(key);
                    header.writeLong(total);
                    header.writeUTF(tag);
                    header.flush();
                    raw.getFD().sync();
                }
                if (!active.get()) return Result.CANCELED;
                if (!FileUtil.replaceFile(metaPending, meta)) return Result.FILE_ERROR;
            } finally {
                metaPending.delete();
            }
            return transfer(r, part, 0, total, true, progress);
        }

        // No trustworthy byte identity: complete transfer only. A failed alternate is not
        // allowed to overwrite the only verifiable prefix from a previous candidate.
        try {
            Result copied = transfer(r, fresh, 0, total, false, progress);
            if (copied != Result.OK) return copied;
            if (!active.get()) return Result.CANCELED;
            if (meta.exists() && !meta.delete()) return Result.FILE_ERROR;
            return FileUtil.replaceFile(fresh, part) ? Result.OK : Result.FILE_ERROR;
        } finally {
            fresh.delete();
        }
    }

    private boolean hasSpace(long remaining) {
        long free = directory.getUsableSpace();
        return free > SAFETY_MARGIN && (remaining <= 0 || remaining <= free - SAFETY_MARGIN);
    }

    private Result transfer(Response r, File output, long position, long size, boolean resumable,
                            CompletedDownload.Progress progress) {
        if (!hasSpace(size < 0 ? size : size - position)) return Result.NO_SPACE;
        long done = position;
        try (RandomAccessFile out = new RandomAccessFile(output, "rw")) {
            if (position == 0) out.setLength(0);
            if (out.length() != position) return Result.FILE_ERROR;
            out.seek(position);
            InputStream input = r.body().byteStream();
            byte[] buffer = new byte[32768];
            long nextSpaceCheck = position + SAFETY_MARGIN;
            while (active.get()) {
                final int count;
                try {
                    count = input.read(buffer);
                } catch (IOException disconnect) {
                    return !active.get() ? Result.CANCELED
                            : resumable && done > 0 ? Result.INTERRUPTED : Result.UNAVAILABLE;
                }
                if (count < 0) break;
                if (!active.get()) return Result.CANCELED;
                if (size >= 0 && count > size - done) {
                    // Invalid body; this response must not extend the previously validated prefix.
                    out.setLength(position);
                    return Result.UNAVAILABLE;
                }
                try {
                    out.write(buffer, 0, count);
                } catch (IOException disk) {
                    // A hard filesystem limit can split a single write. Keep only confirmed bytes.
                    out.setLength(done);
                    return Result.FILE_ERROR;
                }
                done += count;
                if (done >= nextSpaceCheck) {
                    if (!hasSpace(0)) return Result.NO_SPACE;
                    nextSpaceCheck = done + SAFETY_MARGIN;
                }
                if (progress != null) progress.update(done, size);
            }
            if (!active.get()) return Result.CANCELED;
            if (done == 0 || (size >= 0 && done != size))
                return resumable && done > 0 ? Result.INTERRUPTED : Result.UNAVAILABLE;
            out.getFD().sync();
            return Result.OK;
        } catch (IOException | SecurityException local) {
            return active.get() ? Result.FILE_ERROR : Result.CANCELED;
        }
    }
}
