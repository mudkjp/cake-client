package dev.mudkip.cake.clip;

import org.jspecify.annotations.Nullable;

import java.util.Arrays;
import java.util.function.Consumer;

final class AudioMix implements AutoCloseable {
    private final ClipAudioTap tap;
    private final PcmBuffer playback;
    private final PcmBuffer microphone;
    private final float[] left;
    private final float[] right;
    private final long epoch;
    private long cursor;
    private volatile @Nullable AudioInput desktop;
    private volatile @Nullable AudioInput input;
    private @Nullable ClipEncoder encoder;
    private volatile boolean game;
    private boolean reported;

    AudioMix(ClipAudioTap tap, long epoch) {
        this.tap = tap;
        this.epoch = epoch;
        this.playback = new PcmBuffer(epoch);
        this.microphone = new PcmBuffer(epoch);
        this.encoder = ClipEncoder.audio();
        this.left = new float[this.encoder.getContext().frame_size()];
        this.right = new float[this.left.length];
        this.cursor = PcmBuffer.position(System.nanoTime() - epoch);
    }

    void start(ClipAudioSource source, boolean microphone, Consumer<String> failure) {
        if (source == ClipAudioSource.MINECRAFT) {
            this.game = true;
            this.tap.route(this.playback);
        } else if (source == ClipAudioSource.DESKTOP) {
            this.desktop = new AudioInput(false, this.playback, failure);
        }

        if (microphone) {
            this.input = new AudioInput(true, this.microphone, failure);
        }
    }

    @Nullable ClipEncoder getEncoder() {
        return this.encoder;
    }

    boolean failed() {
        if (!this.reported && this.game && this.tap.hasFailed()) {
            this.reported = true;
            return true;
        }

        return false;
    }

    void pump(ReplayHistory history) {
        var until = PcmBuffer.position(System.nanoTime() - this.epoch - 80_000_000L);
        this.cursor = Math.max(this.cursor, until - PcmBuffer.SAMPLE_RATE * 2L);
        var gain = this.input != null && (this.game || this.desktop != null) ? 0.65F : 1.0F;

        for (var count = 0; count < 8 && this.cursor + this.left.length <= until; count++) {
            Arrays.fill(this.left, 0.0F);
            Arrays.fill(this.right, 0.0F);
            this.playback.mix(this.cursor, this.left, this.right, gain);

            if (this.input != null) {
                this.microphone.mix(this.cursor, this.left, this.right, gain);
            }

            this.encoder.audio(this.left, this.right, this.cursor, history);
            this.cursor += this.left.length;
        }
    }

    void disconnect() {
        if (this.game) {
            this.tap.detach(this.playback);
        }

        if (this.desktop != null) {
            this.desktop.close();
        }

        if (this.input != null) {
            this.input.close();
        }
    }

    @Override
    public void close() {
        this.disconnect();

        if (this.encoder != null) {
            this.encoder.close();
            this.encoder = null;
        }
    }
}
