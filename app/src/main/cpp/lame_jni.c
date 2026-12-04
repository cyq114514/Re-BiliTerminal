/*
 * LAME JNI 桥：把 Java 侧送来的 16bit 交错 PCM 编成 mp3 字节流。
 *
 * 只暴露 4 个方法：init / encode / flush / close。编码器实例用 jlong 句柄传递，
 * Java 侧负责 MediaCodec 解码（AAC → PCM），这里只管编码。
 */
#include <jni.h>
#include <stdlib.h>
#include <string.h>

#include "lame.h"

typedef struct {
    lame_global_flags *gfp;
    unsigned char *mp3buf;
    int mp3buf_size;
} EncoderHandle;

JNIEXPORT jlong JNICALL
Java_com_RobinNotBad_BiliClient_util_audio_Mp3Encoder_nativeInit(JNIEnv *env, jclass clazz,
                                                               jint inSampleRate,
                                                               jint outSampleRate,
                                                               jint channels,
                                                               jint bitrateKbps) {
    if (inSampleRate <= 0 || channels < 1 || channels > 2) return 0;

    lame_global_flags *gfp = lame_init();
    if (gfp == NULL) return 0;

    lame_set_in_samplerate(gfp, inSampleRate);
    lame_set_out_samplerate(gfp, outSampleRate > 0 ? outSampleRate : inSampleRate);
    lame_set_num_channels(gfp, channels);
    lame_set_mode(gfp, channels == 1 ? MONO : JOINT_STEREO);
    lame_set_brate(gfp, bitrateKbps > 0 ? bitrateKbps : 192);
    lame_set_quality(gfp, 3); /* 0 最好 / 9 最快；3 在手机上速度与质量平衡 */

    if (lame_init_params(gfp) < 0) {
        lame_close(gfp);
        return 0;
    }

    EncoderHandle *handle = (EncoderHandle *) calloc(1, sizeof(EncoderHandle));
    if (handle == NULL) {
        lame_close(gfp);
        return 0;
    }
    handle->gfp = gfp;
    handle->mp3buf_size = (int) (1.25 * 1152 * channels + 7200);
    handle->mp3buf = (unsigned char *) malloc((size_t) handle->mp3buf_size);
    if (handle->mp3buf == NULL) {
        free(handle);
        lame_close(gfp);
        return 0;
    }
    return (jlong) (intptr_t) handle;
}

JNIEXPORT jbyteArray JNICALL
Java_com_RobinNotBad_BiliClient_util_audio_Mp3Encoder_nativeEncode(JNIEnv *env, jclass clazz,
                                                                 jlong handle,
                                                                 jshortArray pcm,
                                                                 jint samplesPerChannel) {
    EncoderHandle *h = (EncoderHandle *) (intptr_t) handle;
    if (h == NULL || pcm == NULL || samplesPerChannel <= 0) return NULL;

    jshort *buf = (*env)->GetShortArrayElements(env, pcm, NULL);
    if (buf == NULL) return NULL;

    int written = lame_encode_buffer_interleaved(h->gfp, (short int *) buf,
                                                 samplesPerChannel,
                                                 h->mp3buf, h->mp3buf_size);
    (*env)->ReleaseShortArrayElements(env, pcm, buf, JNI_ABORT);

    if (written < 0) return NULL;

    jbyteArray out = (*env)->NewByteArray(env, written);
    if (out == NULL) return NULL;
    (*env)->SetByteArrayRegion(env, out, 0, written, (const jbyte *) h->mp3buf);
    return out;
}

JNIEXPORT jbyteArray JNICALL
Java_com_RobinNotBad_BiliClient_util_audio_Mp3Encoder_nativeFlush(JNIEnv *env, jclass clazz,
                                                                jlong handle) {
    EncoderHandle *h = (EncoderHandle *) (intptr_t) handle;
    if (h == NULL) return NULL;

    int written = lame_encode_flush(h->gfp, h->mp3buf, h->mp3buf_size);
    if (written < 0) written = 0;

    jbyteArray out = (*env)->NewByteArray(env, written);
    if (out == NULL) return NULL;
    if (written > 0) {
        (*env)->SetByteArrayRegion(env, out, 0, written, (const jbyte *) h->mp3buf);
    }
    return out;
}

JNIEXPORT void JNICALL
Java_com_RobinNotBad_BiliClient_util_audio_Mp3Encoder_nativeClose(JNIEnv *env, jclass clazz,
                                                                jlong handle) {
    EncoderHandle *h = (EncoderHandle *) (intptr_t) handle;
    if (h == NULL) return;
    if (h->gfp != NULL) lame_close(h->gfp);
    if (h->mp3buf != NULL) free(h->mp3buf);
    free(h);
}
