package dev.mudkip.cake.clip;

import com.sun.jna.Library;
import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.LongByReference;
import com.sun.jna.ptr.PointerByReference;

import java.util.concurrent.locks.LockSupport;

interface PulseInput extends Library {
    int DONT_MOVE = 0x0200;
    int ADJUST_LATENCY = 0x2000;

    static void capture(AudioInput input, boolean microphone) {
        var pulse = Native.load("pulse", PulseInput.class);
        var loop = pulse.pa_mainloop_new();
        var context = pulse.pa_context_new(pulse.pa_mainloop_get_api(loop), "Cake Client");
        Pointer stream = null;

        try (var format = new Memory(12L); var attributes = new Memory(20L)) {
            format.setInt(0L, 3);
            format.setInt(4L, 48000);
            format.setByte(8L, (byte) 2);
            attributes.setMemory(0L, 20L, (byte) -1);
            attributes.setInt(16L, PcmBuffer.CHUNK_BYTES);
            var address = new PointerByReference();
            var length = new LongByReference();
            var latency = new LongByReference();
            var deadline = System.nanoTime() + 5_000_000_000L;

            if (pulse.pa_context_connect(context, null, 1, null) < 0) {
                throw new IllegalStateException("Cannot connect to PulseAudio");
            }

            while (input.isRunning()) {
                var events = pulse.pa_mainloop_iterate(loop, 0, null);
                var state = pulse.pa_context_get_state(context);

                if (events < 0 || state >= 5 || stream != null && pulse.pa_stream_get_state(stream) >= 3) {
                    throw new IllegalStateException("PulseAudio source unavailable");
                }

                if (state == 4 && stream == null) {
                    stream = pulse.pa_stream_new(context, microphone ? "Microphone" : "Playback", format, null);
                    var device = microphone ? "@DEFAULT_SOURCE@" : "@DEFAULT_MONITOR@";

                    if (stream == null || pulse.pa_stream_connect_record(stream, device, attributes, DONT_MOVE | ADJUST_LATENCY) < 0) {
                        throw new IllegalStateException("Cannot open " + device);
                    }
                }

                if (stream != null && pulse.pa_stream_get_state(stream) == 2) {
                    var source = pulse.pa_stream_get_device_name(stream);

                    if (source == null || source.endsWith(".monitor") == microphone) {
                        throw new IllegalStateException("Cannot verify the requested PulseAudio source");
                    }

                    if (pulse.pa_stream_peek(stream, address, length) < 0) {
                        throw new IllegalStateException("Cannot read PulseAudio source");
                    }

                    if (length.getValue() > 0L) {
                        if (address.getValue() != null) {
                            var end = System.nanoTime();

                            if (pulse.pa_stream_get_latency(stream, latency, null) >= 0) {
                                end -= Math.max(0L, latency.getValue() * 1000L - length.getValue() * 1_000_000_000L / 192000L);
                            }

                            input.accept(address.getValue().getByteBuffer(0L, length.getValue()), end);
                        }

                        pulse.pa_stream_drop(stream);
                        continue;
                    }
                } else if (System.nanoTime() > deadline) {
                    throw new IllegalStateException("PulseAudio connection timed out");
                }

                if (events == 0) {
                    LockSupport.parkNanos(4_000_000L);
                }
            }
        } finally {
            if (stream != null) {
                pulse.pa_stream_disconnect(stream);
                pulse.pa_stream_unref(stream);
            }

            pulse.pa_context_disconnect(context);
            pulse.pa_context_unref(context);
            pulse.pa_mainloop_free(loop);
        }
    }

    Pointer pa_mainloop_new();
    Pointer pa_mainloop_get_api(Pointer loop);
    int pa_mainloop_iterate(Pointer loop, int block, Pointer result);
    void pa_mainloop_free(Pointer loop);
    Pointer pa_context_new(Pointer api, String name);
    int pa_context_connect(Pointer context, String server, int flags, Pointer spawn);
    int pa_context_get_state(Pointer context);
    void pa_context_disconnect(Pointer context);
    void pa_context_unref(Pointer context);
    Pointer pa_stream_new(Pointer context, String name, Pointer format, Pointer map);
    int pa_stream_connect_record(Pointer stream, String device, Pointer attributes, int flags);
    int pa_stream_get_state(Pointer stream);
    String pa_stream_get_device_name(Pointer stream);
    int pa_stream_get_latency(Pointer stream, LongByReference latency, Pointer negative);
    int pa_stream_peek(Pointer stream, PointerByReference data, LongByReference length);
    int pa_stream_drop(Pointer stream);
    int pa_stream_disconnect(Pointer stream);
    void pa_stream_unref(Pointer stream);
}
