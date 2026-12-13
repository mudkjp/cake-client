package dev.mudkip.cake.clip;

import java.nio.ByteBuffer;
import java.util.Arrays;

final class PcmBuffer {
    static final int SAMPLE_RATE = 48000;
    static final int FRAMES = 480;
    static final int CHUNK_BYTES = FRAMES * 4;
    static final long CHUNK_NANOS = 10_000_000L;
    private final long epoch;
    private final short[] samples;
    private long end;

    PcmBuffer(long epoch) {
        this.epoch = epoch;
        this.samples = new short[SAMPLE_RATE * 4];
    }

    static long position(long nanos) {
        return Math.round(nanos * (SAMPLE_RATE / 1_000_000_000.0D));
    }

    synchronized void add(long timestamp, ByteBuffer pcm) {
        var position = PcmBuffer.position(timestamp - this.epoch);
        var difference = position - this.end;

        if (this.end == 0L || difference > SAMPLE_RATE / 20) {
            if (difference >= this.samples.length / 2) {
                Arrays.fill(this.samples, (short) 0);
            } else {
                for (var missing = this.end; missing < position; missing++) {
                    var offset = (int) (missing % (this.samples.length / 2)) * 2;
                    this.samples[offset] = 0;
                    this.samples[offset + 1] = 0;
                }
            }

            this.end = Math.max(0L, position);
            difference = 0L;
        } else if (difference < -SAMPLE_RATE / 20) {
            return;
        }

        var frames = FRAMES + (Math.abs(difference) > 96L && Math.abs(difference) < 2400L ? Long.signum(difference) : 0);

        for (var index = 0; index < frames; index++) {
            var offset = (int) (this.end++ % (this.samples.length / 2)) * 2;
            var input = Math.min(index, FRAMES - 1) * 4;
            this.samples[offset] = pcm.getShort(input);
            this.samples[offset + 1] = pcm.getShort(input + 2);
        }
    }

    synchronized void mix(long start, float[] left, float[] right, float gain) {
        var first = Math.max(start, this.end - this.samples.length / 2);
        var last = Math.min(start + left.length, this.end);

        for (var position = first; position < last; position++) {
            var offset = (int) (position % (this.samples.length / 2)) * 2;
            var index = (int) (position - start);
            left[index] += this.samples[offset] * gain / 32768.0F;
            right[index] += this.samples[offset + 1] * gain / 32768.0F;
        }
    }
}
