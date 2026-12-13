package dev.mudkip.cake.profile;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.mudkip.cake.module.ModuleManager;
import jdk.jfr.FlightRecorder;
import jdk.jfr.Recording;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import org.lwjgl.sdl.SDLVideo;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;

final class ProfileRecording implements AutoCloseable {
    static final Set<String> IO_EVENTS = Set.of("jdk.FileRead", "jdk.FileWrite", "jdk.FileForce", "jdk.SocketRead", "jdk.SocketWrite");

    private final Recording recording;
    private final JsonObject details;

    private ProfileRecording(Recording recording) {
        this.recording = recording;
        this.details = new JsonObject();
    }

    static ProfileRecording start() {
        var recording = new Recording();

        try {
            FlightRecorder.register(FrameTimings.Frame.class);
            recording.setName("Cake Client");
            recording.setMaxSize(256L * 1024L * 1024L);
            recording.enable(FrameTimings.Frame.class).withoutStackTrace().withoutThreshold();
            recording.enable("jdk.ExecutionSample").withPeriod(Duration.ofMillis(5));
            recording.enable("jdk.NativeMethodSample").withPeriod(Duration.ofMillis(10));
            recording.enable("jdk.CPUTimeSample").with("throttle", "300/s");
            recording.enable("jdk.ObjectAllocationSample").with("throttle", "300/s").withStackTrace();

            for (var event : IO_EVENTS) {
                recording.enable(event).withThreshold(Duration.ofMillis(2)).withoutStackTrace();
            }

            for (var event : List.of("CPULoad", "GCHeapMemoryUsage")) {
                recording.enable("jdk." + event).withPeriod(Duration.ofMillis(250));
            }

            for (var event : List.of("ThreadCPULoad", "ThreadAllocationStatistics", "JavaThreadStatistics",
                    "ThreadContextSwitchRate", "DirectBufferStatistics", "PhysicalMemory", "NativeMemoryUsage",
                    "GCHeapMemoryPoolUsage", "NetworkUtilization", "ClassLoadingStatistics", "CompilerStatistics",
                    "CodeCacheStatistics", "ExceptionStatistics", "JavaMonitorStatistics", "ContainerCPUThrottling")) {
                recording.enable("jdk." + event).withPeriod(Duration.ofSeconds(1));
            }

            for (var event : List.of("JavaMonitorEnter", "JavaMonitorWait", "ThreadPark", "ThreadSleep",
                    "Compilation", "ExecuteVMOperation", "ClassLoad")) {
                recording.enable("jdk." + event).withThreshold(Duration.ofMillis(1)).withStackTrace();
            }

            for (var event : List.of("CPUInformation", "GCConfiguration", "GCHeapConfiguration", "GarbageCollection",
                    "YoungGarbageCollection", "OldGarbageCollection", "GCCPUTime", "GCHeapSummary", "GCPhasePause",
                    "GCPhasePauseLevel1", "GCPhaseConcurrent", "G1HeapSummary", "MetaspaceSummary", "SystemGC",
                    "SafepointBegin", "SafepointEnd", "SafepointStateSynchronization", "Deoptimization", "CodeCacheFull",
                    "ThreadStart", "ThreadEnd", "DataLoss", "CPUTimeSamplesLost")) {
                recording.enable("jdk." + event);
            }

            recording.start();
            return new ProfileRecording(recording);
        } catch (RuntimeException | LinkageError exception) {
            recording.close();
            throw exception;
        }
    }

    @Override
    public void close() {
        this.recording.close();
    }

    void beginFrames(Minecraft client, ModuleManager modules) {
        var device = RenderSystem.getDevice().getDeviceInfo();
        var window = client.getWindow();
        var options = client.options;
        this.details.addProperty("java", System.getProperty("java.runtime.version"));
        this.details.addProperty("vm", System.getProperty("java.vm.name"));
        this.details.addProperty("os", System.getProperty("os.name") + " " + System.getProperty("os.version") + " " + System.getProperty("os.arch"));
        this.details.addProperty("processors", Runtime.getRuntime().availableProcessors());
        this.details.addProperty("maxHeapBytes", Runtime.getRuntime().maxMemory());
        this.details.addProperty("committedHeapBytes", Runtime.getRuntime().totalMemory());
        this.details.addProperty("gpu", device.name());
        this.details.addProperty("backend", device.backendName());
        this.details.addProperty("driver", device.driverInfo());
        this.details.addProperty("windowSystem", SDLVideo.SDL_GetCurrentVideoDriver());
        this.details.addProperty("fullscreen", options.fullscreen().get());
        client.windowSurface().currentConfiguration().ifPresent(configuration ->
                this.details.addProperty("presentMode", configuration.presentMode().name()));
        var presentModes = new JsonArray();

        for (var presentMode : client.windowSurface().supportedPresentModes()) {
            presentModes.add(presentMode.name());
        }

        this.details.add("supportedPresentModes", presentModes);
        var mode = window.getActiveVideoMode();

        if (mode != null) {
            this.details.addProperty("refreshHz", mode.getRefreshRate());
        }

        this.details.addProperty("width", window.getWidth());
        this.details.addProperty("height", window.getHeight());
        this.details.addProperty("guiScale", window.getGuiScale());
        this.details.addProperty("singleplayer", client.hasSingleplayerServer());
        this.details.addProperty("vsync", options.enableVsync().get());
        this.details.addProperty("fpsLimit", options.framerateLimit().get());
        this.details.addProperty("fov", options.fov().get());
        this.details.addProperty("renderDistance", options.renderDistance().get());
        this.details.addProperty("effectiveRenderDistance", options.getEffectiveRenderDistance());
        this.details.addProperty("simulationDistance", options.simulationDistance().get());
        this.details.addProperty("entityDistanceScale", options.entityDistanceScaling().get());
        this.details.addProperty("entityShadows", options.entityShadows().get());
        this.details.addProperty("graphics", options.graphicsPreset().get().name());
        this.details.addProperty("clouds", options.cloudStatus().get().name());
        this.details.addProperty("particles", options.particles().get().name());
        this.details.addProperty("mipmaps", options.mipmapLevels().get());
        this.details.addProperty("textureFiltering", options.textureFiltering().get().name());
        this.details.addProperty("biomeBlendRadius", options.biomeBlendRadius().get());
        this.details.addProperty("ambientOcclusion", options.ambientOcclusion().get());
        var enabled = new JsonArray();

        for (var module : modules.getModules()) {
            if (module.isEnabled()) {
                enabled.add(module.getId());
            }
        }

        this.details.add("enabledModules", enabled);
        FrameTimings.start(client);
    }

    Path save() {
        try (this) {
            this.recording.stop();
            var mods = new JsonObject();

            for (var mod : FabricLoader.getInstance().getAllMods()) {
                var metadata = mod.getMetadata();
                mods.addProperty(metadata.getId(), metadata.getVersion().getFriendlyString());
            }

            this.details.add("mods", mods);
            return new ProfileArchive().write(this.recording, this.details);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }
}
