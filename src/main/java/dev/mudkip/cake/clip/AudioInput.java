package dev.mudkip.cake.clip;

import com.sun.jna.Platform;
import org.lwjgl.openal.AL10;
import org.lwjgl.openal.ALC11;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;

final class AudioInput implements AutoCloseable {
    private final Thread thread;
    private final PcmBuffer sink;
    private final ByteBuffer chunk;
    private volatile boolean closed;

    AudioInput(boolean microphone, PcmBuffer sink, Consumer<String> failure) {
        this.sink = sink;
        this.chunk = ByteBuffer.allocateDirect(PcmBuffer.CHUNK_BYTES).order(ByteOrder.nativeOrder());
        var name = microphone ? "Microphone" : "Desktop playback";
        this.thread = Thread.ofPlatform().daemon().name("Cake " + name).start(() -> {
            try {
                if (Platform.isLinux()) {
                    PulseInput.capture(this, microphone);
                } else if (Platform.isWindows()) {
                    WasapiInput.capture(this, microphone);
                } else if (microphone) {
                    this.microphone();
                } else {
                    throw new UnsupportedOperationException("Desktop recording requires Linux PulseAudio/PipeWire or Windows WASAPI");
                }
            } catch (Throwable error) {
                if (!this.closed) {
                    LoggerFactory.getLogger(AudioInput.class).warn("{} unavailable", name, error);
                    failure.accept(name + ": " + error.getMessage());
                }
            }
        });
    }

    boolean isRunning() {
        return !this.closed;
    }

    void accept(ByteBuffer bytes, long end) {
        while (bytes.hasRemaining() && !this.closed) {
            var count = Math.min(this.chunk.remaining(), bytes.remaining());
            this.chunk.put(this.chunk.position(), bytes, bytes.position(), count);
            this.chunk.position(this.chunk.position() + count);
            bytes.position(bytes.position() + count);

            if (!this.chunk.hasRemaining()) {
                this.chunk.flip();
                this.sink.add(end - bytes.remaining() * 1_000_000_000L / 192000L - PcmBuffer.CHUNK_NANOS, this.chunk);
                this.chunk.clear();
            }
        }
    }

    @Override
    public void close() {
        this.closed = true;
        LockSupport.unpark(this.thread);
    }

    private void microphone() {
        var device = ALC11.alcCaptureOpenDevice((ByteBuffer) null, 48000, AL10.AL_FORMAT_MONO16, 4800);

        if (device == 0L) {
            throw new IllegalStateException("No default recording input");
        }

        try {
            var mono = ByteBuffer.allocateDirect(PcmBuffer.FRAMES * 2).order(ByteOrder.nativeOrder());
            ALC11.alcCaptureStart(device);

            while (!this.closed) {
                var available = ALC11.alcGetInteger(device, ALC11.ALC_CAPTURE_SAMPLES);

                if (available < PcmBuffer.FRAMES) {
                    LockSupport.parkNanos(3_000_000L);
                    continue;
                }

                ALC11.alcCaptureSamples(device, mono, PcmBuffer.FRAMES);

                for (var index = 0; index < PcmBuffer.FRAMES; index++) {
                    var sample = mono.getShort(index * 2);
                    this.chunk.putShort(index * 4, sample).putShort(index * 4 + 2, sample);
                }

                this.sink.add(System.nanoTime() - available * 1_000_000_000L / 48000L, this.chunk);
            }
        } finally {
            ALC11.alcCaptureStop(device);
            ALC11.alcCaptureCloseDevice(device);
        }
    }
}
