package dev.mudkip.cake.clip;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.locks.LockSupport;

public final class ClipRecorder {
    private static final Logger LOGGER = LoggerFactory.getLogger(ClipRecorder.class);
    private static final ExecutorService RECORDING = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().name("Cake replay").factory());
    private static final ExecutorService SAVES = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().name("Cake clip saves").factory());
    private static final Semaphore SAVE_SLOTS = new Semaphore(8);
    private static volatile @Nullable Session active;
    private final Minecraft client;
    private final ClipAudioTap tap;
    private volatile @Nullable Session session;
    private volatile Selection selection;
    private volatile int duration;
    private volatile int memory;
    private volatile boolean adaptive;
    private @Nullable Settings desired;
    private long changeTime;
    private boolean failed;

    public ClipRecorder(Minecraft client) {
        this.client = client;
        this.tap = new ClipAudioTap();
        this.selection = new Selection(ClipAudioSource.MINECRAFT, false);
    }

    public static void onRenderEnd() {
        var current = ClipRecorder.active;

        if (current != null) {
            current.capture();
        }
    }

    public @Nullable Status getStatus() {
        var current = this.session;
        return current == null ? null : current.status;
    }

    public void tick(Settings settings, int duration, int memory, boolean adaptive) {
        this.duration = duration;
        this.memory = memory;
        this.adaptive = adaptive;

        if (this.client.level == null) {
            if (this.client.getConnection() == null) {
                this.stop();
            }

            return;
        }

        if (!settings.equals(this.desired)) {
            this.desired = settings;
            this.changeTime = System.nanoTime();
            this.failed = false;
        }

        if (this.session != null && !settings.equals(this.session.settings) && System.nanoTime() - this.changeTime > 500_000_000L) {
            this.stop();
        }

        if (this.session == null && !this.failed) {
            var target = this.client.gameRenderer.mainRenderTarget();

            if (target.width <= 0 || target.height <= 0) {
                return;
            }

            var height = Math.max(2, settings.resolution.limit(target.height) & ~1);
            var width = Math.max(4, (int) Math.round(target.width * (double) height / target.height / 4.0D) * 4);
            var created = new Session(settings, width, height);
            this.session = created;
            RECORDING.execute(created::run);
        }
    }

    public void audio(ClipAudioSource source, boolean microphone) {
        if (this.selection.source == source && this.selection.microphone == microphone) {
            return;
        }

        var current = this.session;
        var mix = current == null ? null : current.mix;
        this.selection = new Selection(source, microphone);

        if (mix != null) {
            mix.disconnect();
        }
    }

    public void save(int duration) {
        var current = this.session;

        if (current == null || current != ClipRecorder.active) {
            this.message(Component.translatable("cake.clip.not_running"));
        } else if (!SAVE_SLOTS.tryAcquire()) {
            this.message(Component.translatable("cake.clip.busy"));
        } else {
            current.requests.add(new Request(System.nanoTime(), duration, this.selection));
        }
    }

    public void stop() {
        var current = this.session;
        this.session = null;
        ClipRecorder.active = null;
        this.failed = false;

        if (current != null) {
            current.disconnect();
        }
    }

    private void message(Component message) {
        this.client.execute(() -> this.client.showDebugChat(message));
    }

    private void write(List<ReplayHistory.Snapshot> clips) {
        try {
            for (var clip : clips) {
                var path = ClipMuxer.save(clip);
                var link = Component.literal(path.getFileName().toString()).withStyle(ChatFormatting.UNDERLINE)
                        .withStyle(style -> style.withClickEvent(new ClickEvent.OpenFile(path.toAbsolutePath().toFile())));
                var details = String.format(Locale.ROOT, " (%.1fs, %.2f MiB)", (clip.end() - clip.start()) / 1_000_000.0D, Files.size(path) / 1048576.0D);
                this.message(Component.translatable("cake.clip.success", link).append(Component.literal(details).withStyle(ChatFormatting.GRAY)));
            }
        } catch (Throwable error) {
            LOGGER.warn("Could not mux replay", error);
            this.message(Component.translatable("cake.clip.failure", String.valueOf(error.getMessage())));
        } finally {
            clips.forEach(ReplayHistory.Snapshot::close);
            SAVE_SLOTS.release();
        }
    }

    private final class Session {
        private final Settings settings;
        private final int width;
        private final int height;
        private final ArrayBlockingQueue<Request> requests;
        private volatile @Nullable FrameCapture frames;
        private volatile @Nullable Throwable captureError;
        private volatile @Nullable AudioMix mix;
        private volatile @Nullable Status status;
        private @Nullable Selection routed;
        private long epoch;

        private Session(Settings settings, int width, int height) {
            this.settings = settings;
            this.width = width;
            this.height = height;
            this.requests = new ArrayBlockingQueue<>(8);
        }

        private void capture() {
            var capture = this.frames;

            if (capture != null && client.level != null) {
                capture.capture(client.gameRenderer.mainRenderTarget(), adaptive);
            }
        }

        private void disconnect() {
            var current = this.mix;

            if (current != null) {
                current.disconnect();
            }
        }

        private void attach(Thread worker) {
            if (session != this) {
                return;
            }

            try {
                this.frames = new FrameCapture(this.width, this.height, this.settings.fps, worker);
                ClipRecorder.active = this;
            } catch (Throwable error) {
                this.captureError = error;
            }
        }

        private void run() {
            if (session != this) {
                return;
            }

            try {
                MediaRuntime.load(() -> message(Component.translatable("cake.clip.downloading")));

                if (session == this) {
                    this.record();
                }
            } catch (Throwable error) {
                LOGGER.warn("Replay stopped", error);
                client.execute(() -> {
                    if (session == this) {
                        stop();
                        failed = true;
                        message(Component.translatable("cake.clip.encoder_failed", String.valueOf(error.getMessage())));
                    }
                });
            } finally {
                if (this.mix != null) {
                    this.mix.close();
                }

                client.execute(() -> {
                    if (this.frames != null) {
                        this.frames.close();
                    }

                    while (this.requests.poll() != null) {
                        SAVE_SLOTS.release();
                        message(Component.translatable("cake.clip.too_early"));
                    }
                });
            }
        }

        private void record() throws Exception {
            this.epoch = System.nanoTime();

            try (var history = new ReplayHistory()) {
                try {
                    this.encode(history);
                } finally {
                    this.save(history, true);
                }
            }
        }

        private void encode(ReplayHistory history) throws Exception {
            var rejected = new HashSet<String>();
            var worker = Thread.currentThread();

            while (session == this) {
                try (var video = ClipEncoder.video(this.settings, this.width, this.height, rejected)) {
                    if (session != this) {
                        return;
                    }

                    history.nextEncoder();
                    var sampled = System.nanoTime();
                    var fallback = video.getName().startsWith("lib") && this.settings.encoder != ClipEncoderPreference.SOFTWARE;
                    message(Component.translatable(fallback ? "cake.clip.software_fallback" : "cake.clip.started",
                            video.getName(), this.width, this.height, this.settings.fps));

                    if (this.frames == null) {
                        client.execute(() -> this.attach(worker));
                    }

                    while (session == this) {
                        if (this.captureError != null) {
                            throw new IllegalStateException("Cannot create GPU capture", this.captureError);
                        }

                        history.configure(duration, memory);
                        this.audio(history);
                        var capture = this.frames;
                        var frame = capture == null ? null : capture.poll();

                        if (frame != null) {
                            try {
                                try {
                                    video.copyVideo(frame);
                                } finally {
                                    capture.release(frame);
                                }

                                video.video(frame.timestamp() - this.epoch, history);
                            } catch (RuntimeException error) {
                                LOGGER.warn("Replay encoder {} failed", video.getName(), error);
                                rejected.add(video.getName());
                                message(Component.translatable("cake.clip.recovering", video.getName()));
                                break;
                            }
                        }

                        this.save(history, false);
                        var now = System.nanoTime();

                        if (now - sampled >= 1_000_000_000L) {
                            this.status = history.status(video.getName(), now - sampled);
                            sampled = now;
                        }

                        if (frame == null) {
                            LockSupport.parkNanos(8_000_000L);
                        }
                    }
                }
            }
        }

        private void audio(ReplayHistory history) {
            var requested = selection;

            try {
                if (this.routed != requested) {
                    this.routed = requested;
                    history.clearAudio();

                    if (this.mix != null) {
                        this.mix.close();
                        this.mix = null;
                    }

                    if (requested.source != ClipAudioSource.OFF || requested.microphone) {
                        var created = new AudioMix(tap, this.epoch);
                        this.mix = created;

                        if (requested == selection && session == this) {
                            created.start(requested.source, requested.microphone, reason -> {
                                if (requested == selection && session == this) {
                                    message(Component.translatable("cake.clip.source_failed", reason));
                                }
                            });

                            if (requested != selection || session != this) {
                                created.disconnect();
                            }
                        }
                    }
                }

                if (this.mix != null) {
                    this.mix.pump(history);

                    if (this.mix.failed()) {
                        message(Component.translatable("cake.clip.source_failed", "Minecraft OpenAL"));
                    }
                }
            } catch (RuntimeException | LinkageError error) {
                LOGGER.warn("Replay audio disabled", error);

                if (this.mix != null) {
                    this.mix.close();
                    this.mix = null;
                }

                history.clearAudio();
                message(Component.translatable("cake.clip.audio_failed"));
            }
        }

        private void save(ReplayHistory history, boolean immediate) {
            var request = this.requests.peek();

            while (request != null) {
                var end = (request.time - this.epoch) / 1000L;
                var sound = this.mix != null && request.selection == this.routed && this.routed == selection ? this.mix.getEncoder() : null;

                if (!immediate && !history.covers(end, sound != null) && System.nanoTime() - request.time < 350_000_000L) {
                    return;
                }

                this.requests.remove();

                try {
                    var clips = history.snapshot(end, request.duration, sound);

                    if (clips.isEmpty()) {
                        SAVE_SLOTS.release();
                        message(Component.translatable("cake.clip.too_early"));
                    } else {
                        SAVES.execute(() -> write(clips));
                    }
                } catch (RuntimeException error) {
                    SAVE_SLOTS.release();
                    message(Component.translatable("cake.clip.failure", String.valueOf(error.getMessage())));
                }

                request = this.requests.peek();
            }
        }
    }

    public record Settings(ClipCodec codec, ClipEncoderPreference encoder, ClipResolution resolution, int fps, int bitrate) {
    }

    public record Status(String encoder, long fps, long seconds, long memory) {
    }

    private record Selection(ClipAudioSource source, boolean microphone) {
    }

    private record Request(long time, int duration, Selection selection) {
    }
}
