package dev.mudkip.cake.clip;

import org.bytedeco.ffmpeg.avcodec.AVCodecContext;
import org.bytedeco.ffmpeg.avcodec.AVPacket;
import org.bytedeco.ffmpeg.avutil.AVBufferRef;
import org.bytedeco.ffmpeg.avutil.AVDictionary;
import org.bytedeco.ffmpeg.avutil.AVFrame;
import org.bytedeco.ffmpeg.avutil.AVHWFramesContext;
import org.bytedeco.ffmpeg.global.avcodec;
import org.bytedeco.ffmpeg.global.avutil;
import org.bytedeco.ffmpeg.global.swscale;
import org.bytedeco.ffmpeg.swscale.SwsContext;
import org.bytedeco.javacpp.BytePointer;
import org.bytedeco.javacpp.DoublePointer;
import org.bytedeco.javacpp.Pointer;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

final class ClipEncoder implements AutoCloseable {
    private static final int AUDIO_BIT_RATE = 160000;
    private static final Logger LOGGER = LoggerFactory.getLogger(ClipEncoder.class);
    private final String name;
    private final AVCodecContext context;
    private final AVFrame frame;
    private final AVFrame source;
    private final AVFrame hardware;
    private final AVPacket packet;
    private @Nullable SwsContext converter;
    private long nextKey;

    private ClipEncoder(String name) {
        this.name = name;
        var codec = avcodec.avcodec_find_encoder_by_name(name);

        if (codec == null) {
            throw new IllegalArgumentException("Unavailable encoder: " + name);
        }

        this.context = avcodec.avcodec_alloc_context3(codec);
        this.context.flags(avcodec.AV_CODEC_FLAG_GLOBAL_HEADER);
        this.frame = avutil.av_frame_alloc();
        this.source = avutil.av_frame_alloc();
        this.hardware = avutil.av_frame_alloc();
        this.packet = avcodec.av_packet_alloc();
    }

    static void check(int result) {
        if (result < 0) {
            try (var message = new BytePointer(256L)) {
                avutil.av_strerror(result, message, 256L);
                throw new IllegalStateException(message.limit(0).getString() + " (" + result + ")");
            }
        }
    }

    static ClipEncoder audio() {
        var encoder = new ClipEncoder("aac");

        try {
            var context = encoder.context;
            context.sample_fmt(avutil.AV_SAMPLE_FMT_FLTP).sample_rate(48000).bit_rate(AUDIO_BIT_RATE);
            context.time_base().num(1).den(48000);
            avutil.av_channel_layout_default(context.ch_layout(), 2);
            encoder.open();
            encoder.frame.format(context.sample_fmt()).sample_rate(48000).nb_samples(context.frame_size());
            avutil.av_channel_layout_default(encoder.frame.ch_layout(), 2);
            check(avutil.av_frame_get_buffer(encoder.frame, 0));
            return encoder;
        } catch (Throwable error) {
            encoder.close();
            throw error;
        }
    }

    static ClipEncoder video(ClipRecorder.Settings settings, int width, int height, Set<String> failed) throws IOException {
        var codecs = settings.codec() == ClipCodec.AUTO ? List.of(ClipCodec.AV1, ClipCodec.HEVC, ClipCodec.H264) : List.of(settings.codec());
        var preference = settings.encoder();
        var backends = switch (preference) {
            case AUTO -> List.of("nvenc", "videotoolbox", "vaapi", "qsv", "amf");
            case SOFTWARE -> List.<String>of();
            default -> List.of(preference.getId());
        };
        var candidates = new ArrayList<String>();

        for (var codec : codecs) {
            for (var backend : backends) {
                candidates.add(codec.getId() + "_" + backend);
            }
        }

        candidates.add(switch (settings.codec()) {
            case AUTO, H264 -> "libx264";
            case HEVC -> "libx265";
            case AV1 -> "libsvtav1";
            case VP9 -> "libvpx-vp9";
        });

        if (settings.codec() == ClipCodec.AV1) {
            candidates.add("libaom-av1");
        }

        for (var name : candidates) {
            if (failed.contains(name)) {
                continue;
            }

            if (avcodec.avcodec_find_encoder_by_name(name) == null) {
                LOGGER.info("Replay: {} is missing from the loaded FFmpeg build", name);
                continue;
            }

            var devices = name.endsWith("_vaapi") ? ClipEncoder.renderNodes() : List.of("");

            if (devices.isEmpty()) {
                LOGGER.info("Replay: no DRM render nodes visible for {}", name);
            }

            for (var device : devices) {
                var encoder = new ClipEncoder(name);

                try {
                    encoder.configure(width, height, settings, device);

                    if (name.startsWith("lib") && preference != ClipEncoderPreference.SOFTWARE) {
                        LOGGER.warn("Replay: hardware encoding unavailable, using CPU encoder {} at {}x{} {} FPS", name, width, height, settings.fps());
                    }

                    return encoder;
                } catch (RuntimeException error) {
                    encoder.close();
                    LOGGER.info("Replay: cannot initialize {} on {}: {}", name, device.isEmpty() ? "default device" : device, error.getMessage());
                }
            }
        }

        throw new IOException("No working " + settings.codec() + " encoder for " + width + "x" + height);
    }

    private static List<String> renderNodes() {
        try (var nodes = Files.list(Path.of("/dev/dri"))) {
            return nodes.filter(node -> node.getFileName().toString().startsWith("renderD"))
                    .map(Path::toString).sorted().toList();
        } catch (IOException error) {
            LOGGER.info("Replay: cannot list DRM devices: {}", error.getMessage());
            return List.of();
        }
    }

    String getName() {
        return this.name;
    }

    AVCodecContext getContext() {
        return this.context;
    }

    void copyVideo(FrameCapture.Frame capture) {
        var width = this.context.width();
        var height = this.context.height();
        var format = capture.packed() ? avutil.AV_PIX_FMT_NV12 : avutil.AV_PIX_FMT_RGBA;
        check(avutil.av_frame_make_writable(this.frame));

        try (var bytes = new BytePointer(capture.view().data())) {
            if (capture.packed()) {
                this.source.data(0, bytes).linesize(0, width);
                this.source.data(1, bytes.getPointer((long) width * height)).linesize(1, width);
            } else {
                this.source.data(0, bytes.getPointer((height - 1L) * width * 4L)).linesize(0, -width * 4);
            }

            if (format == this.frame.format()) {
                avutil.av_image_copy(this.frame.data(), this.frame.linesize(), this.source.data(), this.source.linesize(), format, width, height);
            } else {
                if (this.converter == null) {
                    this.converter = swscale.sws_getContext(width, height, format, width, height, this.frame.format(),
                            swscale.SWS_BILINEAR, null, null, (DoublePointer) null);

                    if (this.converter == null) {
                        throw new IllegalStateException("No video color converter");
                    }

                    if (!capture.packed()) {
                        var coefficients = swscale.sws_getCoefficients(swscale.SWS_CS_ITU709);
                        check(swscale.sws_setColorspaceDetails(this.converter, coefficients, 1, coefficients, 0, 0, 65536, 65536));
                    }
                }

                check(swscale.sws_scale(this.converter, this.source.data(), this.source.linesize(), 0, height, this.frame.data(), this.frame.linesize()));
            }
        }
    }

    void video(long nanos, ReplayHistory history) {
        var input = this.frame;

        if (this.context.pix_fmt() == avutil.AV_PIX_FMT_VAAPI) {
            input = this.hardware;
            avutil.av_frame_unref(input);
            check(avutil.av_hwframe_get_buffer(this.context.hw_frames_ctx(), input, 0));
            check(avutil.av_hwframe_transfer_data(input, this.frame, 0));
        }

        var key = nanos >= this.nextKey;

        if (key) {
            this.nextKey = nanos + 1_000_000_000L;
        }

        input.pict_type(key ? avutil.AV_PICTURE_TYPE_I : avutil.AV_PICTURE_TYPE_NONE);
        input.pts(avutil.av_rescale(nanos, 90000L, 1_000_000_000L));
        this.send(input, history, false);
    }

    void audio(float[] left, float[] right, long samples, ReplayHistory history) {
        check(avutil.av_frame_make_writable(this.frame));
        this.frame.data(0).capacity(left.length * 4L).asBuffer().asFloatBuffer().put(left);
        this.frame.data(1).capacity(right.length * 4L).asBuffer().asFloatBuffer().put(right);
        this.frame.pts(samples);
        this.send(this.frame, history, true);
    }

    @Override
    public void close() {
        if (this.converter != null) {
            swscale.sws_freeContext(this.converter);
        }

        avutil.av_frame_free(this.hardware);
        avutil.av_frame_free(this.source);
        avutil.av_frame_free(this.frame);
        avcodec.av_packet_free(this.packet);
        avcodec.avcodec_free_context(this.context);
    }

    private void open() {
        check(avcodec.avcodec_open2(this.context, avcodec.avcodec_find_encoder_by_name(this.name), (AVDictionary) null));
    }

    private void configure(int width, int height, ClipRecorder.Settings settings, String device) {
        var fps = settings.fps();
        var rate = settings.bitrate() * 1_000_000L;
        var software = this.name.startsWith("lib");
        var format = software ? avutil.AV_PIX_FMT_YUV420P : avutil.AV_PIX_FMT_NV12;
        var context = this.context;
        context.width(width).height(height).pix_fmt(format).gop_size(fps).max_b_frames(0).thread_count(software ? 3 : 1);
        context.flags(context.flags() | avcodec.AV_CODEC_FLAG_CLOSED_GOP);
        context.time_base().num(1).den(90000);
        context.framerate().num(fps).den(1);
        context.colorspace(avutil.AVCOL_SPC_BT709).color_range(avutil.AVCOL_RANGE_MPEG);
        context.bit_rate(rate).rc_max_rate(rate * 11 / 10).rc_buffer_size((int) rate);

        if (this.name.endsWith("_vaapi")) {
            this.vaapi(device);
            this.option("async_depth", "1");
        } else if (this.name.endsWith("_nvenc")) {
            this.option("preset", "p4");
            this.option("tune", "ll");
            this.option("rc", "vbr");
            this.option("zerolatency", "1");
            this.option("forced-idr", "1");
        } else if (this.name.endsWith("_qsv")) {
            this.option("async_depth", "1");
            this.option("preset", "veryfast");
        } else if (this.name.endsWith("_videotoolbox")) {
            this.option("realtime", "1");
            this.option("allow_sw", "0");
        } else if (this.name.endsWith("_amf")) {
            this.option("usage", "lowlatency");
            this.option("quality", "balanced");
        } else {
            switch (this.name) {
                case "libx264", "libx265" -> {
                    this.option("preset", this.name.equals("libx265") ? "ultrafast" : "superfast");
                    this.option("tune", "zerolatency");

                    if (this.name.equals("libx265")) {
                        var workers = Math.clamp(Runtime.getRuntime().availableProcessors() / 3, 2, 6);
                        this.option("x265-params", "pools=" + workers + ":frame-threads=2:open-gop=0");
                    }
                }
                case "libsvtav1" -> {
                    this.option("preset", "12");
                    this.option("svtav1-params", "lp=3:pred-struct=1");
                }
                default -> {
                    this.option(this.name.equals("libvpx-vp9") ? "deadline" : "usage", "realtime");
                    this.option("cpu-used", "8");
                    this.option("lag-in-frames", "0");
                }
            }
        }

        this.open();
        this.frame.width(width).height(height).format(format);
        check(avutil.av_frame_get_buffer(this.frame, 32));
    }

    private void vaapi(String node) {
        var device = new AVBufferRef(null);
        check(avutil.av_hwdevice_ctx_create(device, avutil.AV_HWDEVICE_TYPE_VAAPI, node, null, 0));
        this.context.hw_device_ctx(device).pix_fmt(avutil.AV_PIX_FMT_VAAPI);
        var pool = avutil.av_hwframe_ctx_alloc(device);

        if (Pointer.isNull(pool)) {
            throw new IllegalStateException("No VAAPI surface pool");
        }

        this.context.hw_frames_ctx(pool);
        new AVHWFramesContext(pool.data()).format(avutil.AV_PIX_FMT_VAAPI).sw_format(avutil.AV_PIX_FMT_NV12)
                .width(this.context.width()).height(this.context.height());
        check(avutil.av_hwframe_ctx_init(pool));
    }

    private void option(String key, String value) {
        if (avutil.av_opt_set(this.context, key, value, avutil.AV_OPT_SEARCH_CHILDREN) < 0) {
            LOGGER.debug("{} does not support {}={}", this.name, key, value);
        }
    }

    private void send(AVFrame input, ReplayHistory history, boolean audio) {
        check(avcodec.avcodec_send_frame(this.context, input));
        while (true) {
            var result = avcodec.avcodec_receive_packet(this.context, this.packet);

            if (result == avutil.AVERROR_EAGAIN()) {
                return;
            }

            check(result);
            history.append(this.packet, this.context, audio);
            avcodec.av_packet_unref(this.packet);
        }
    }
}
