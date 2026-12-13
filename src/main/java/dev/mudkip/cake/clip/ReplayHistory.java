package dev.mudkip.cake.clip;

import org.bytedeco.ffmpeg.avcodec.AVCodecContext;
import org.bytedeco.ffmpeg.avcodec.AVCodecParameters;
import org.bytedeco.ffmpeg.avcodec.AVPacket;
import org.bytedeco.ffmpeg.avutil.AVRational;
import org.bytedeco.ffmpeg.global.avcodec;
import org.bytedeco.ffmpeg.global.avutil;
import org.jspecify.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

final class ReplayHistory implements AutoCloseable {
    static final AVRational CLOCK = new AVRational().num(1).den(1_000_000);
    private static final AtomicLong BYTES = new AtomicLong();
    private final ArrayDeque<Sample> video;
    private final ArrayDeque<Sample> audio;
    private final ArrayDeque<Long> keys;
    private long budget;
    private long retention;
    private long liveBytes;
    private int videoPackets;
    private int generation;
    private boolean waitingForKey;

    ReplayHistory() {
        this.video = new ArrayDeque<>();
        this.audio = new ArrayDeque<>();
        this.keys = new ArrayDeque<>();
    }

    void configure(int duration, int memory) {
        this.retention = duration * 1_000_000L + 500_000L;
        this.budget = memory * 1024L * 1024L;
    }

    void nextEncoder() {
        this.generation++;
        this.waitingForKey = true;
    }

    ClipRecorder.Status status(String encoder, long elapsed) {
        var seconds = this.video.isEmpty() ? 0 : (this.video.getLast().pts - this.video.getFirst().pts) / 1_000_000L;
        var fps = Math.round(this.videoPackets * 1_000_000_000.0D / elapsed);
        this.videoPackets = 0;
        return new ClipRecorder.Status(encoder, fps, seconds, BYTES.get() / 1048576L);
    }

    void append(AVPacket packet, AVCodecContext context, boolean sound) {
        if (packet.pts() == avutil.AV_NOPTS_VALUE) {
            throw new IllegalStateException("Encoder did not preserve timestamps");
        }

        if (packet.dts() == avutil.AV_NOPTS_VALUE) {
            packet.dts(packet.pts());
        }

        avcodec.av_packet_rescale_ts(packet, context.time_base(), CLOCK);
        var key = !sound && (packet.flags() & avcodec.AV_PKT_FLAG_KEY) != 0;
        var size = packet.size() + 256L;

        if (!key && (this.keys.isEmpty() || !sound && this.waitingForKey || sound && packet.pts() < this.keys.getFirst())) {
            return;
        }

        while (this.keys.size() > 1) {
            var first = this.keys.removeFirst();
            var next = this.keys.getFirst();

            if (next > packet.pts() - this.retention && this.liveBytes + size <= this.budget * 7 / 8 && BYTES.get() + size <= this.budget) {
                this.keys.addFirst(first);
                break;
            }

            this.evict(this.video, next);
            this.evict(this.audio, next);
        }

        if (BYTES.get() + size > this.budget) {
            if (!sound) {
                this.waitingForKey = true;
            }

            if (!key || size > this.budget) {
                return;
            }

            this.evict(this.video, packet.pts());
            this.evict(this.audio, packet.pts());
            this.keys.clear();

            if (BYTES.get() + size > this.budget) {
                return;
            }
        }

        if (key) {
            this.keys.addLast(packet.pts());
            this.waitingForKey = false;
        }

        var track = sound ? this.audio : this.video;
        track.addLast(new Sample(packet, sound, this.generation, key ? ReplayHistory.parameters(context) : null));
        this.liveBytes += size;

        if (!sound) {
            this.videoPackets++;
        }
    }

    boolean covers(long end, boolean sound) {
        return !this.video.isEmpty() && this.video.getLast().pts >= end
                && (!sound || !this.audio.isEmpty() && this.audio.getLast().pts >= end);
    }

    List<Snapshot> snapshot(long end, int duration, @Nullable ClipEncoder sound) {
        if (this.keys.isEmpty() || this.keys.getFirst() >= end) {
            return List.of();
        }

        var start = this.keys.getFirst();
        var requested = end - duration * 1_000_000L;

        for (var key : this.keys) {
            if (key > requested) {
                break;
            }

            start = key;
        }

        var parts = new ArrayList<Snapshot>();
        var samples = new ArrayList<Sample>();

        try {
            for (var sample : this.video) {
                if (sample.pts < start || sample.pts >= end) {
                    continue;
                }

                if (!samples.isEmpty() && samples.getFirst().generation != sample.generation) {
                    parts.add(this.part(samples, requested, sample.pts, sound));
                    samples = new ArrayList<>();
                }

                samples.add(sample);
            }

            if (!samples.isEmpty()) {
                parts.add(this.part(samples, requested, end, sound));
            }

            return parts;
        } catch (Throwable error) {
            parts.forEach(Snapshot::close);
            throw error;
        }
    }

    private Snapshot part(List<Sample> samples, long requested, long end, @Nullable ClipEncoder sound) {
        var first = samples.getFirst();
        var start = first.parameters.codec_id() == avcodec.AV_CODEC_ID_VP9 ? first.pts : Math.max(first.pts, requested);
        var count = samples.size();

        if (sound != null) {
            ReplayHistory.collect(this.audio, samples, start, end);
        }

        var audioParameters = sound != null && samples.size() > count ? ReplayHistory.parameters(sound.getContext()) : null;
        samples.forEach(sample -> sample.references.incrementAndGet());
        return new Snapshot(start, end, samples, first.parameters, audioParameters);
    }

    void clearAudio() {
        this.evict(this.audio, Long.MAX_VALUE);
    }

    @Override
    public void close() {
        this.evict(this.video, Long.MAX_VALUE);
        this.clearAudio();
        this.keys.clear();
    }

    private void evict(ArrayDeque<Sample> track, long before) {
        while (!track.isEmpty() && track.getFirst().pts < before) {
            var sample = track.removeFirst();
            this.liveBytes -= sample.bytes;
            sample.release();
        }
    }

    private static void collect(ArrayDeque<Sample> track, List<Sample> samples, long start, long end) {
        for (var sample : track) {
            if (sample.pts >= start && sample.pts < end) {
                samples.add(sample);
            }
        }
    }

    private static AVCodecParameters parameters(AVCodecContext context) {
        var parameters = avcodec.avcodec_parameters_alloc();
        var result = avcodec.avcodec_parameters_from_context(parameters, context);

        if (result < 0) {
            avcodec.avcodec_parameters_free(parameters);
            ClipEncoder.check(result);
        }

        return parameters;
    }

    static final class Sample {
        final AVPacket packet;
        final long pts;
        final long dts;
        final boolean audio;
        private final int generation;
        private final long bytes;
        private final @Nullable AVCodecParameters parameters;
        private final AtomicInteger references;

        private Sample(AVPacket packet, boolean audio, int generation, @Nullable AVCodecParameters parameters) {
            this.packet = avcodec.av_packet_clone(packet);
            this.pts = packet.pts();
            this.dts = packet.dts();
            this.audio = audio;
            this.generation = generation;
            this.parameters = parameters;
            this.references = new AtomicInteger(1);
            this.bytes = packet.size() + 256L;
            BYTES.addAndGet(this.bytes);
        }

        private void release() {
            if (this.references.decrementAndGet() == 0) {
                BYTES.addAndGet(-this.bytes);
                avcodec.av_packet_free(this.packet);

                if (this.parameters != null) {
                    avcodec.avcodec_parameters_free(this.parameters);
                }
            }
        }
    }

    record Snapshot(long start, long end, List<Sample> samples, AVCodecParameters video, @Nullable AVCodecParameters audio) implements AutoCloseable {
        void sort() {
            this.samples.sort(Comparator.comparingLong(sample -> sample.dts));
        }

        @Override
        public void close() {
            this.samples.forEach(Sample::release);

            if (this.audio != null) {
                avcodec.avcodec_parameters_free(this.audio);
            }
        }
    }
}
