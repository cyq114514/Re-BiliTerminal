package com.RobinNotBad.BiliClient.util.audio;

import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ShortBuffer;

/**
 * 把下载缓存里的音频（DASH 音轨，fMP4 + AAC）转成 mp3。
 *
 * <p>链路：{@link MediaExtractor} 读源 → {@link MediaCodec} 解码成 16bit PCM →
 * {@link Mp3Encoder}（LAME，JNI）编码 → 写进调用方给的 {@link OutputStream}。
 * 调用方先往同一个流里写 ID3 标签，再调本类，这样标签和音频一次落盘、不用回读整个文件。
 *
 * <p>限制（如实）：只处理 1/2 声道；源是 mp3 时直接原样复制不做二次编码；
 * FLAC/杜比等多声道或 MediaCodec 不支持的源会返回失败原因而不是产出坏文件。
 */
public final class Mp3Transcoder {

    /** 编码码率：192kbps 是「听感接近原曲、体积可接受」的常用值 */
    private static final int BITRATE_KBPS = 192;
    /** 每次交给 LAME 的 PCM 缓冲（short 个数，够 4096 个双声道样本就刷一次） */
    private static final int PCM_BUFFER_SHORTS = 8192;

    private Mp3Transcoder() {
    }

    public interface Listener {
        void onProgress(int percent);

        boolean isCancelled();
    }

    public static class Result {
        public boolean ok;
        public String message = "";
        public long bytes;
        public boolean cancelled;

        static Result ok(long bytes) {
            Result r = new Result();
            r.ok = true;
            r.bytes = bytes;
            return r;
        }

        static Result fail(String message) {
            Result r = new Result();
            r.ok = false;
            r.message = message;
            return r;
        }

        static Result cancelled() {
            Result r = new Result();
            r.cancelled = true;
            r.message = "已取消";
            return r;
        }
    }

    /**
     * @param src      源音频文件（audio.m4a / 任意含音频轨的容器）
     * @param out      目标输出流（调用方负责关闭）
     * @param listener 进度与取消回调，可为 null
     */
    public static Result transcode(File src, OutputStream out, Listener listener) {
        if (!Mp3Encoder.isAvailable()) {
            return Result.fail("当前设备没有 mp3 编码库（libmp3lame.so 未加载）");
        }
        MediaExtractor extractor = new MediaExtractor();
        MediaCodec codec = null;
        Mp3Encoder encoder = null;
        try {
            extractor.setDataSource(src.getAbsolutePath());
            int audioTrack = -1;
            MediaFormat format = null;
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                MediaFormat f = extractor.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    audioTrack = i;
                    format = f;
                    break;
                }
            }
            if (audioTrack < 0 || format == null) {
                return Result.fail("源文件里没有音频轨（可能是分片不完整的缓存）");
            }
            String mime = format.getString(MediaFormat.KEY_MIME);
            extractor.selectTrack(audioTrack);

            //源已经是 mp3：不做二次编码（有损转有损只会更差）
            if ("audio/mpeg".equals(mime)) {
                long copied = copyRaw(extractor, out, listener);
                return Result.ok(copied);
            }

            int sampleRate = format.containsKey(MediaFormat.KEY_SAMPLE_RATE)
                    ? format.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 44100;
            int channels = format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)
                    ? format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 2;
            long durationUs = format.containsKey(MediaFormat.KEY_DURATION)
                    ? format.getLong(MediaFormat.KEY_DURATION) : 0L;
            if (channels > 2) {
                return Result.fail("该音源是 " + channels + " 声道（FLAC/杜比等），暂不支持导出 mp3");
            }
            if (sampleRate < 8000 || sampleRate > 48000) {
                return Result.fail("采样率 " + sampleRate + "Hz 超出 mp3 支持范围（8k-48k）");
            }

            encoder = new Mp3Encoder(sampleRate, channels, BITRATE_KBPS);
            if (!encoder.isReady()) {
                return Result.fail("mp3 编码器初始化失败（采样率 " + sampleRate + "/" + channels + "声道）");
            }

            codec = MediaCodec.createDecoderByType(mime);
            codec.configure(format, null, null, 0);
            codec.start();

            ByteBuffer[] inBufs = codec.getInputBuffers();
            ByteBuffer[] outBufs = codec.getOutputBuffers();
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            short[] pcm = new short[PCM_BUFFER_SHORTS];
            int pcmFill = 0;
            long totalBytes = 0;
            boolean inputDone = false;
            boolean outputDone = false;
            int lastPercent = -1;
            boolean floatOutput = false;

            while (!outputDone) {
                if (listener != null && listener.isCancelled()) {
                    return Result.cancelled();
                }
                if (!inputDone) {
                    int inIndex = codec.dequeueInputBuffer(10000);
                    if (inIndex >= 0) {
                        ByteBuffer input = inBufs[inIndex];
                        input.clear();
                        int size = extractor.readSampleData(input, 0);
                        if (size < 0) {
                            codec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            codec.queueInputBuffer(inIndex, 0, size, extractor.getSampleTime(), 0);
                            extractor.advance();
                            if (listener != null && durationUs > 0) {
                                int percent = (int) Math.min(99,
                                        Math.max(0, extractor.getSampleTime() * 100 / durationUs));
                                if (percent != lastPercent) {
                                    lastPercent = percent;
                                    listener.onProgress(percent);
                                }
                            }
                        }
                    }
                }

                int outIndex = codec.dequeueOutputBuffer(info, 10000);
                if (outIndex == MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED) {
                    outBufs = codec.getOutputBuffers();
                } else if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    //个别解码器会切到 float PCM；按 16bit 读会全是噪声，这里记下来做转换
                    MediaFormat of = codec.getOutputFormat();
                    if (of.containsKey("pcm-encoding")) {
                        try {
                            floatOutput = of.getInteger("pcm-encoding") == 4; // AudioFormat.ENCODING_PCM_FLOAT
                        } catch (Throwable ignored) {
                        }
                    }
                } else if (outIndex >= 0) {
                    if (info.size > 0) {
                        ByteBuffer output = outBufs[outIndex];
                        if (floatOutput) {
                            output.position(info.offset);
                            output.limit(info.offset + info.size);
                            java.nio.FloatBuffer fb = output.asFloatBuffer();
                            for (int i = 0; i < fb.remaining(); i++) {
                                float f = fb.get(i);
                                pcm[pcmFill++] = (short) Math.max(Short.MIN_VALUE,
                                        Math.min(Short.MAX_VALUE, Math.round(f * 32767f)));
                                if (pcmFill == pcm.length) {
                                    long written = flushChunk(encoder, pcm, pcmFill, channels, out);
                                    if (written < 0) return Result.fail("写入 mp3 失败");
                                    totalBytes += written;
                                    pcmFill = 0;
                                }
                            }
                        } else {
                            output.position(info.offset);
                            output.limit(info.offset + info.size);
                            ShortBuffer sb = output.asShortBuffer();
                            int available = sb.remaining();
                            for (int i = 0; i < available; i++) {
                                pcm[pcmFill++] = sb.get(i);
                                if (pcmFill == pcm.length) {
                                    long written = flushChunk(encoder, pcm, pcmFill, channels, out);
                                    if (written < 0) return Result.fail("写入 mp3 失败");
                                    totalBytes += written;
                                    pcmFill = 0;
                                }
                            }
                        }
                    }
                    codec.releaseOutputBuffer(outIndex, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true;
                }
            }

            //尾部残余 PCM + 编码器收尾
            if (pcmFill > 0) {
                long written = flushChunk(encoder, pcm, pcmFill, channels, out);
                if (written > 0) totalBytes += written;
            }
            byte[] tail = encoder.flush();
            if (tail != null && tail.length > 0) {
                out.write(tail);
                totalBytes += tail.length;
            }
            out.flush();
            if (listener != null) listener.onProgress(100);
            if (totalBytes <= 0) return Result.fail("没有解码出任何音频数据");
            return Result.ok(totalBytes);
        } catch (IOException e) {
            return Result.fail("读写失败：" + e.getMessage());
        } catch (Throwable t) {
            return Result.fail("转码失败：" + t.getClass().getSimpleName()
                    + (t.getMessage() == null ? "" : "（" + t.getMessage() + "）"));
        } finally {
            if (codec != null) {
                try {
                    codec.stop();
                } catch (Throwable ignored) {
                }
                try {
                    codec.release();
                } catch (Throwable ignored) {
                }
            }
            try {
                extractor.release();
            } catch (Throwable ignored) {
            }
            if (encoder != null) encoder.close();
        }
    }

    /** 已经是 mp3：原样复制采样数据 */
    private static long copyRaw(MediaExtractor extractor, OutputStream out, Listener listener) throws IOException {
        ByteBuffer buffer = ByteBuffer.allocate(64 * 1024);
        long total = 0;
        while (true) {
            if (listener != null && listener.isCancelled()) return -1;
            buffer.clear();
            int size = extractor.readSampleData(buffer, 0);
            if (size < 0) break;
            buffer.position(0);
            buffer.limit(size);
            byte[] chunk = new byte[size];
            buffer.get(chunk);
            out.write(chunk);
            total += size;
            extractor.advance();
        }
        out.flush();
        return total;
    }

    /** 把累积的 PCM 刷给编码器，返回写入的字节数（-1 表示写失败） */
    private static long flushChunk(Mp3Encoder encoder, short[] pcm, int fill, int channels, OutputStream out) {
        int samplesPerChannel = fill / channels;
        if (samplesPerChannel <= 0) return 0;
        byte[] mp3 = encoder.encode(pcm, samplesPerChannel);
        if (mp3 == null || mp3.length == 0) return 0;
        try {
            out.write(mp3);
        } catch (IOException e) {
            return -1;
        }
        return mp3.length;
    }
}
