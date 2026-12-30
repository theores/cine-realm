#include <android/native_window_jni.h>
#include <errno.h>
#include <stdint.h>
#include <string.h>

#include "libavcodec/avcodec.h"
#include "libavutil/mem.h"

#define JNI_AVC(name) Java_com_watchtv_ui_SoftwareAvcRenderer_##name

JNIEXPORT jlong JNICALL JNI_AVC(openDecoder)(JNIEnv *env, jclass type, jbyteArray configuration, jboolean mpeg2) {
    const AVCodec *codec = avcodec_find_decoder(mpeg2 ? AV_CODEC_ID_MPEG2VIDEO : AV_CODEC_ID_H264);
    if (!codec) return 0;
    AVCodecContext *context = avcodec_alloc_context3(codec);
    if (!context) return 0;
    context->thread_count = 4;
    context->max_pixels = 1920 * 1216;
    context->pkt_timebase = (AVRational){1, 1000000};
    jsize size = (*env)->GetArrayLength(env, configuration);
    if (size > 0) {
        context->extradata = av_mallocz((size_t)size + AV_INPUT_BUFFER_PADDING_SIZE);
        if (!context->extradata) goto failed;
        context->extradata_size = size;
        (*env)->GetByteArrayRegion(env, configuration, 0, size, (jbyte *)context->extradata);
        if ((*env)->ExceptionCheck(env)) goto failed;
    }
    if (avcodec_open2(context, codec, NULL) < 0) goto failed;
    return (jlong)(intptr_t)context;
failed:
    avcodec_free_context(&context);
    return 0;
}

JNIEXPORT void JNICALL JNI_AVC(closeDecoder)(JNIEnv *env, jclass type, jlong handle) {
    AVCodecContext *context = (AVCodecContext *)(intptr_t)handle;
    avcodec_free_context(&context);
}

JNIEXPORT void JNICALL JNI_AVC(flushDecoder)(JNIEnv *env, jclass type, jlong handle) {
    avcodec_flush_buffers((AVCodecContext *)(intptr_t)handle);
}

JNIEXPORT jint JNICALL JNI_AVC(sendPacket)(JNIEnv *env, jclass type, jlong handle,
        jobject data, jint offset, jint size, jlong time_us) {
    AVCodecContext *context = (AVCodecContext *)(intptr_t)handle;
    if (!data) return avcodec_send_packet(context, NULL);
    const uint8_t *bytes = (*env)->GetDirectBufferAddress(env, data);
    jlong capacity = (*env)->GetDirectBufferCapacity(env, data);
    if (!bytes || offset < 0 || size <= 0 || size > 8 * 1024 * 1024
            || (jlong)offset + size > capacity) return AVERROR(EINVAL);
    AVPacket *packet = av_packet_alloc();
    if (!packet) return AVERROR(ENOMEM);
    int code = av_new_packet(packet, size);
    if (code == 0) {
        // FFmpeg 需要在数据末尾补零，不能直接把 Media3 缓冲区交给解码线程。
        memcpy(packet->data, bytes + offset, size);
        packet->pts = time_us;
        code = avcodec_send_packet(context, packet);
    }
    av_packet_free(&packet);
    return code;
}

JNIEXPORT jlong JNICALL JNI_AVC(receiveFrame)(JNIEnv *env, jclass type, jlong handle, jlongArray info) {
    AVFrame *frame = av_frame_alloc();
    if (!frame) return AVERROR(ENOMEM);
    int code = avcodec_receive_frame((AVCodecContext *)(intptr_t)handle, frame);
    if (code == 0 && ((frame->format != AV_PIX_FMT_YUV420P && frame->format != AV_PIX_FMT_YUVJ420P)
            || frame->width <= 0 || frame->height <= 0 || frame->width > 1920 || frame->height > 1200
            || (frame->width & 1) || (frame->height & 1) || frame->best_effort_timestamp == AV_NOPTS_VALUE)) {
        code = AVERROR_INVALIDDATA;
    }
    if (code < 0) {
        av_frame_free(&frame);
        return code == AVERROR(EAGAIN) || code == AVERROR_EOF ? 0 : code;
    }
    jlong values[] = {frame->best_effort_timestamp, frame->width, frame->height};
    (*env)->SetLongArrayRegion(env, info, 0, 3, values);
    // ARMv7 指针必须无符号扩展，避免占用负数错误码。
    return (jlong)(uintptr_t)frame;
}

static void copy_plane(uint8_t *dst, int dst_stride, const uint8_t *src, int src_stride,
        int columns, int rows) {
    for (int row = 0; row < rows; ++row) {
        memcpy(dst + row * dst_stride, src + row * src_stride, columns);
    }
}

static inline uint8_t clamp8(int value) {
    return value <= 0 ? 0 : value >= 255 * 256 ? 255 : value >> 8;
}

// Some older gralloc implementations reject CPU-writable YV12 buffers.
static int render_rgba(ANativeWindow *window, const AVFrame *frame) {
    int code = 0;
    if (ANativeWindow_getFormat(window) != WINDOW_FORMAT_RGBA_8888 ||
        ANativeWindow_getWidth(window) != frame->width || ANativeWindow_getHeight(window) != frame->height)
        code = ANativeWindow_setBuffersGeometry(window, frame->width, frame->height, WINDOW_FORMAT_RGBA_8888);
    if (code != 0) return code;
    ANativeWindow_Buffer b;
    code = ANativeWindow_lock(window, &b, NULL);
    if (code != 0) return code;
    if (!b.bits || b.format != WINDOW_FORMAT_RGBA_8888 || b.stride < frame->width || b.height < frame->height) {
        ANativeWindow_unlockAndPost(window);
        return -EINVAL;
    }
    for (int y = 0; y < frame->height; ++y) {
        const uint8_t *luma = frame->data[0] + y * frame->linesize[0];
        const uint8_t *u = frame->data[1] + (y / 2) * frame->linesize[1];
        const uint8_t *v = frame->data[2] + (y / 2) * frame->linesize[2];
        uint8_t *dst = (uint8_t *)b.bits + y * b.stride * 4;
        for (int x = 0; x < frame->width; ++x) {
            int yy = 298 * (luma[x] - 16) + 128;
            int cb = u[x / 2] - 128, cr = v[x / 2] - 128;
            *dst++ = clamp8(yy + 409 * cr);
            *dst++ = clamp8(yy - 100 * cb - 208 * cr);
            *dst++ = clamp8(yy + 516 * cb);
            *dst++ = 255;
        }
    }
    return ANativeWindow_unlockAndPost(window);
}

JNIEXPORT jint JNICALL JNI_AVC(renderFrame)(JNIEnv *env, jclass type, jlong handle,
        jobject surface, jboolean configure) {
    const int yv12 = 0x32315659;
    const AVFrame *frame = (const AVFrame *)(uintptr_t)handle;
    ANativeWindow *window = ANativeWindow_fromSurface(env, surface);
    if (!window) return -EINVAL;
    if (!configure && ANativeWindow_getFormat(window) == WINDOW_FORMAT_RGBA_8888) {
        int result = render_rgba(window, frame);
        ANativeWindow_release(window);
        return result;
    }
    int code = configure ? ANativeWindow_setBuffersGeometry(window, frame->width, frame->height, yv12) : 0;
    ANativeWindow_Buffer buffer;
    if (code == 0) code = ANativeWindow_lock(window, &buffer, NULL);
    if (code == 0) {
        if (!buffer.bits || buffer.format != yv12 || buffer.stride < frame->width || buffer.height < frame->height) {
            code = -EINVAL;
        } else {
            int chroma_stride = (buffer.stride / 2 + 15) & ~15;
            uint8_t *y = buffer.bits;
            uint8_t *v = y + buffer.stride * buffer.height;
            uint8_t *u = v + chroma_stride * ((buffer.height + 1) / 2);
            copy_plane(y, buffer.stride, frame->data[0], frame->linesize[0], frame->width, frame->height);
            copy_plane(u, chroma_stride, frame->data[1], frame->linesize[1], frame->width / 2, frame->height / 2);
            copy_plane(v, chroma_stride, frame->data[2], frame->linesize[2], frame->width / 2, frame->height / 2);
        }
        int post = ANativeWindow_unlockAndPost(window);
        if (code == 0) code = post;
    }
    if (code != 0) code = render_rgba(window, frame);
    ANativeWindow_release(window);
    return code;
}

JNIEXPORT void JNICALL JNI_AVC(freeFrame)(JNIEnv *env, jclass type, jlong handle) {
    AVFrame *frame = (AVFrame *)(uintptr_t)handle;
    av_frame_free(&frame);
}
