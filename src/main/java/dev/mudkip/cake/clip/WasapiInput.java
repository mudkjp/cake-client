package dev.mudkip.cake.clip;

import com.sun.jna.Function;
import com.sun.jna.Memory;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.Guid;
import com.sun.jna.platform.win32.Ole32;
import com.sun.jna.platform.win32.COM.COMUtils;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;

import java.util.ArrayDeque;
import java.util.concurrent.locks.LockSupport;

final class WasapiInput {
    private static final int LOOPBACK = 0x00020000;
    private static final int AUTO_CONVERT_PCM = 0x80000000;

    private WasapiInput() {
    }

    static void capture(AudioInput input, boolean microphone) {
        var ole = Ole32.INSTANCE;
        COMUtils.checkRC(ole.CoInitializeEx(null, Ole32.COINIT_MULTITHREADED));
        var objects = new ArrayDeque<Pointer>();

        try (var format = new Memory(18L)) {
            var result = new PointerByReference();
            COMUtils.checkRC(ole.CoCreateInstance(new Guid.CLSID("{BCDE0395-E52F-467C-8E3D-C4579291692E}"), null, 1,
                    new Guid.IID("{A95664D2-9614-4F35-A746-DE8DB63617E6}"), result));
            objects.push(result.getValue());
            WasapiInput.invoke(4, objects.element(), microphone ? 1 : 0, 1, result);
            objects.push(result.getValue());
            WasapiInput.invoke(3, objects.element(), new Guid.IID("{1CB9AD4C-DBFA-4C32-B178-C2F568A703B2}"), 1, null, result);
            var client = result.getValue();
            objects.push(client);
            format.setShort(0L, (short) 1);
            format.setShort(2L, (short) 2);
            format.setInt(4L, 48000);
            format.setInt(8L, 192000);
            format.setShort(12L, (short) 4);
            format.setShort(14L, (short) 16);
            format.setShort(16L, (short) 0);
            var flags = AUTO_CONVERT_PCM | (microphone ? 0 : LOOPBACK);
            WasapiInput.invoke(3, client, 0, flags, 1_000_000L, 0L, format, null);
            WasapiInput.invoke(14, client, new Guid.IID("{C8ADBD64-E71E-48A0-A4DE-185C395CD317}"), result);
            var capture = result.getValue();
            objects.push(capture);
            WasapiInput.invoke(10, client);
            var frames = new IntByReference();
            var status = new IntByReference();
            var data = new PointerByReference();

            while (input.isRunning()) {
                WasapiInput.invoke(5, capture, frames);

                if (frames.getValue() == 0) {
                    LockSupport.parkNanos(4_000_000L);
                    continue;
                }

                WasapiInput.invoke(3, capture, data, frames, status, null, null);

                try {
                    if ((status.getValue() & 2) == 0 && frames.getValue() > 0) {
                        input.accept(data.getValue().getByteBuffer(0L, frames.getValue() * 4L), System.nanoTime());
                    }
                } finally {
                    WasapiInput.invoke(4, capture, frames.getValue());
                }
            }

            WasapiInput.invoke(11, client);
        } finally {
            objects.forEach(object -> WasapiInput.invoke(2, object));
            ole.CoUninitialize();
        }
    }

    private static void invoke(int method, Object... arguments) {
        var table = ((Pointer) arguments[0]).getPointer(0L);
        var function = Function.getFunction(table.getPointer(method * 8L), Function.ALT_CONVENTION);
        var result = function.invokeInt(arguments);

        if (result < 0) {
            throw new IllegalStateException("WASAPI error 0x" + Integer.toHexString(result));
        }
    }
}
