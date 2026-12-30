package com.watchtv.ui;

import android.os.Build;
import android.os.Handler;
import android.view.Surface;
import androidx.annotation.Keep;
import androidx.media3.common.C;
import androidx.media3.common.ColorInfo;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.decoder.CryptoConfig;
import androidx.media3.decoder.Decoder;
import androidx.media3.decoder.DecoderException;
import androidx.media3.decoder.DecoderInputBuffer;
import androidx.media3.decoder.VideoDecoderOutputBuffer;
import androidx.media3.exoplayer.RendererCapabilities;
import androidx.media3.exoplayer.video.DecoderVideoRenderer;
import androidx.media3.exoplayer.video.VideoRendererEventListener;
import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashSet;

@Keep
@UnstableApi
public final class SoftwareAvcRenderer extends DecoderVideoRenderer {
    private final boolean mpegOnly;

    public SoftwareAvcRenderer(long joiningTimeMs, Handler handler, VideoRendererEventListener listener,
            int maxDroppedFrames, boolean mpegOnly) {
        super(joiningTimeMs, handler, listener, maxDroppedFrames);
        this.mpegOnly = mpegOnly;
    }

    private static final class Library {
        static final boolean AVAILABLE = load();

        private static boolean load() {
            if (Arrays.asList(Build.SUPPORTED_ABIS).contains("arm64-v8a")) {
                try {
                    System.loadLibrary("watchtvAvc");
                    return true;
                } catch (LinkageError | SecurityException unavailable) { return false; }
            }
            if (!Arrays.asList(Build.SUPPORTED_ABIS).contains("armeabi-v7a")
                    || Runtime.getRuntime().availableProcessors() < 4) return false;
            // 32 位 ARM 库使用了 NEON 指令。旧 ARMv7 设备不一定支持。
            try (BufferedReader cpu = new BufferedReader(new FileReader("/proc/cpuinfo"))) {
                String line;
                while ((line = cpu.readLine()) != null) {
                    if (line.startsWith("Features") && Arrays.asList(line.split("\\s+")).contains("neon")) {
                        System.loadLibrary("watchtvAvc");
                        return true;
                    }
                }
            } catch (IOException | SecurityException | LinkageError unavailable) {
                return false;
            }
            return false;
        }
    }

    public static boolean isAvailable() {
        return Library.AVAILABLE;
    }

    public static boolean supportsClearAvc(Format format) {
        return MimeTypes.VIDEO_H264.equals(format.sampleMimeType) && format.drmInitData == null
                && format.width > 0 && format.height > 0 && format.width <= 1920 && format.height <= 1200
                && (format.width & 1) == 0 && (format.height & 1) == 0
                && (format.frameRate == Format.NO_VALUE || format.frameRate <= 30)
                && (format.colorInfo == null || (format.colorInfo.lumaBitdepth <= 8
                    && format.colorInfo.chromaBitdepth <= 8 && !ColorInfo.isTransferHdr(format.colorInfo)));
    }

    public static boolean supportsMpeg2(Format f) {
        return MimeTypes.VIDEO_MPEG2.equals(f.sampleMimeType) && f.drmInitData == null
                && f.width > 0 && f.height > 0 && f.width <= 1920 && f.height <= 1200
                && (f.width & 1) == 0 && (f.height & 1) == 0;
    }

    private boolean accepts(Format f) {
        return supportsMpeg2(f) || (!mpegOnly && supportsClearAvc(f));
    }

    @Override public String getName() { return "WatchTvSoftwareVideo"; }

    @Override public int supportsFormat(Format format) {
        return RendererCapabilities.create(accepts(format) && isAvailable()
                ? C.FORMAT_HANDLED : C.FORMAT_UNSUPPORTED_SUBTYPE);
    }

    @Override protected Decoder<DecoderInputBuffer, Frame, DecoderException> createDecoder(
            Format format, CryptoConfig cryptoConfig) throws DecoderException {
        if (cryptoConfig != null || !accepts(format)) throw new DecoderException("不支持此视频软解格式");
        return new AvcDecoder(format);
    }

    @Override protected void setDecoderOutputMode(int outputMode) {
        // Watch-TV 的 PlayerView 通过 TextureView 提供 Surface。
    }

    private Surface lastSurface;
    private int lastWidth, lastHeight;

    @Override protected void renderOutputBufferToSurface(VideoDecoderOutputBuffer output, Surface surface)
            throws DecoderException {
        try {
            if (surface.isValid()) {
                boolean configure = surface != lastSurface || output.width != lastWidth || output.height != lastHeight;
                int result = renderFrame(((Frame) output).handle, surface, configure);
                if (result != 0) {
                    if (!surface.isValid()) return;
                    throw new DecoderException("视频软解画面提交失败（" + result + "）");
                }
                lastSurface = surface;
                lastWidth = output.width;
                lastHeight = output.height;
            }
        } finally {
            output.release();
        }
    }

    @Override protected void onDisabled() {
        lastSurface = null;
        super.onDisabled();
    }

    private static final class Frame extends VideoDecoderOutputBuffer {
        long handle;
        Frame(Owner<VideoDecoderOutputBuffer> owner) { super(owner); }
    }

    private static final class AvcDecoder implements Decoder<DecoderInputBuffer, Frame, DecoderException> {
        private static final int MAX_OUTPUTS = 16;
        private final Object lock = new Object();
        private final ArrayDeque<DecoderInputBuffer> availableInputs = new ArrayDeque<>();
        private final ArrayDeque<DecoderInputBuffer> inputs = new ArrayDeque<>();
        private final ArrayDeque<Frame> outputs = new ArrayDeque<>();
        private final ArrayDeque<Frame> availableOutputs = new ArrayDeque<>(MAX_OUTPUTS);
        private final HashSet<Frame> dequeuedOutputs = new HashSet<>();
        private final VideoDecoderOutputBuffer.Owner<VideoDecoderOutputBuffer> frameOwner = this::freeOutput;
        private final Thread worker;
        private final long context;
        private final Format format;
        private DecoderInputBuffer dequeued;
        private DecoderException failure;
        private long outputStartUs = Long.MIN_VALUE;
        private int generation;
        private int outstanding;
        private int skipped;
        private boolean closed;

        AvcDecoder(Format format) throws DecoderException {
            this.format = format;
            // 拆封后的 H.264 初始化数据按 Media3 提供的 Annex B 顺序拼接。
            int length = 0;
            for (byte[] bytes : format.initializationData) {
                if (bytes.length > 1024 * 1024 - length) throw new DecoderException("视频初始化数据过大");
                length += bytes.length;
            }
            byte[] configuration = new byte[length];
            int offset = 0;
            for (byte[] bytes : format.initializationData) {
                System.arraycopy(bytes, 0, configuration, offset, bytes.length);
                offset += bytes.length;
            }
            context = openDecoder(configuration, supportsMpeg2(format));
            if (context == 0) throw new DecoderException("无法初始化视频软解器");
            for (int i = 0; i < 8; i++) availableInputs.add(
                    new DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_DIRECT));
            worker = new Thread(this::run, "WatchTvAvcDecoder");
            worker.start();
        }

        @Override public String getName() { return "FFmpeg video"; }

        @Override public void setOutputStartTimeUs(long timeUs) {
            synchronized (lock) { outputStartUs = timeUs; }
        }

        @Override public DecoderInputBuffer dequeueInputBuffer() throws DecoderException {
            synchronized (lock) {
                if (failure != null) throw failure;
                if (dequeued != null) throw new IllegalStateException("上一个软解输入仍未提交");
                dequeued = availableInputs.pollFirst();
                return dequeued;
            }
        }

        @Override public void queueInputBuffer(DecoderInputBuffer input) throws DecoderException {
            synchronized (lock) {
                if (failure != null) throw failure;
                if (dequeued != input) throw new IllegalStateException("无效软解输入缓冲");
                dequeued = null;
                inputs.addLast(input);
                lock.notifyAll();
            }
        }

        @Override public Frame dequeueOutputBuffer() throws DecoderException {
            synchronized (lock) {
                if (failure != null) throw failure;
                Frame frame = outputs.pollFirst();
                if (frame != null) dequeuedOutputs.add(frame);
                return frame;
            }
        }

        private void recycleInput(DecoderInputBuffer input) {
            input.clear();
            availableInputs.addLast(input);
        }

        private void freeOutput(VideoDecoderOutputBuffer output) {
            Frame frame = (Frame) output;
            if (frame.handle != 0) {
                freeFrame(frame.handle);
                frame.handle = 0;
            }
            synchronized (lock) {
                dequeuedOutputs.remove(frame);
                frame.clear();
                availableOutputs.addLast(frame);
                outstanding--;
                lock.notifyAll();
            }
        }

        private void discardQueues() {
            if (dequeued != null) {
                recycleInput(dequeued);
                dequeued = null;
            }
            while (!inputs.isEmpty()) recycleInput(inputs.removeFirst());
            while (!outputs.isEmpty()) outputs.removeFirst().release();
        }

        @Override public void flush() {
            synchronized (lock) {
                generation++;
                skipped = 0;
                discardQueues();
                lock.notifyAll();
            }
        }

        @Override public void release() {
            synchronized (lock) {
                closed = true;
                discardQueues();
                while (!dequeuedOutputs.isEmpty()) dequeuedOutputs.iterator().next().release();
                lock.notifyAll();
            }
            boolean interrupted = false;
            while (true) {
                try {
                    worker.join();
                    break;
                } catch (InterruptedException ignored) {
                    interrupted = true;
                }
            }
            if (interrupted) Thread.currentThread().interrupt();
        }

        private void run() {
            int activeGeneration = 0;
            long[] frameInfo = new long[3];
            try {
                while (true) {
                    DecoderInputBuffer input;
                    int inputGeneration;
                    synchronized (lock) {
                        while (!closed && inputs.isEmpty()) lock.wait();
                        if (closed) return;
                        input = inputs.removeFirst();
                        inputGeneration = generation;
                    }
                    boolean end = input.isEndOfStream();
                    int code;
                    try {
                        if (activeGeneration != inputGeneration) {
                            flushDecoder(context);
                            activeGeneration = inputGeneration;
                        }
                        ByteBuffer data = input.data;
                        if (input.isEncrypted()) throw new DecoderException("视频软解不支持加密样本");
                        code = end ? sendPacket(context, null, 0, 0, 0)
                                : data == null || !data.hasRemaining() ? 0
                                : sendPacket(context, data, data.position(), data.remaining(), input.timeUs);
                    } finally {
                        synchronized (lock) { recycleInput(input); }
                    }
                    if (code < 0) throw new DecoderException("视频软解输入失败（" + code + "）");
                    while (true) {
                        long handle = receiveFrame(context, frameInfo);
                        if (handle < 0) throw new DecoderException("视频软解输出失败（" + handle + "）");
                        if (handle == 0) {
                            if (end) publish(0, frameInfo, inputGeneration);
                            break;
                        }
                        if (!publish(handle, frameInfo, inputGeneration)) break;
                    }
                }
            } catch (DecoderException | InterruptedException error) {
                synchronized (lock) {
                    if (!closed) failure = error instanceof DecoderException
                            ? (DecoderException) error : new DecoderException(error);
                }
            } finally {
                closeDecoder(context);
            }
        }

        private boolean publish(long handle, long[] info, int inputGeneration) throws InterruptedException {
            boolean submitted = false;
            try {
                synchronized (lock) {
                    while (!closed && generation == inputGeneration && outstanding == MAX_OUTPUTS) lock.wait();
                    if (closed || generation != inputGeneration) return false;
                    if (handle != 0 && info[0] < outputStartUs) {
                        skipped++;
                        return true;
                    }
                    Frame frame = availableOutputs.pollFirst();
                    if (frame == null) frame = new Frame(frameOwner);
                    frame.skippedOutputBufferCount = skipped;
                    skipped = 0;
                    if (handle == 0) {
                        frame.addFlag(C.BUFFER_FLAG_END_OF_STREAM);
                    } else {
                        frame.init(info[0], C.VIDEO_OUTPUT_MODE_SURFACE_YUV, null);
                        frame.initForPrivateFrame((int) info[1], (int) info[2]);
                        frame.format = format;
                        frame.handle = handle;
                    }
                    outputs.addLast(frame);
                    outstanding++;
                    submitted = true;
                    return true;
                }
            } finally {
                if (!submitted && handle != 0) freeFrame(handle);
            }
        }
    }

    private static native long openDecoder(byte[] configuration, boolean mpeg2);
    private static native void closeDecoder(long context);
    private static native void flushDecoder(long context);
    private static native int sendPacket(long context, ByteBuffer data, int offset, int size, long timeUs);
    private static native long receiveFrame(long context, long[] info);
    private static native int renderFrame(long frame, Surface surface, boolean configure);
    private static native void freeFrame(long frame);
}
