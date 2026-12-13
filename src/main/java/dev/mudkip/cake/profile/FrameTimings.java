package dev.mudkip.cake.profile;

import com.sun.management.ThreadMXBean;
import jdk.jfr.Category;
import jdk.jfr.Enabled;
import jdk.jfr.Event;
import jdk.jfr.Label;
import jdk.jfr.Name;
import jdk.jfr.StackTrace;
import net.minecraft.client.Minecraft;
import org.jspecify.annotations.Nullable;

import java.lang.management.ManagementFactory;

public final class FrameTimings {
    private static @Nullable FrameTimings active;

    private final Minecraft client;
    private final @Nullable ThreadMXBean cpu;
    private final @Nullable ThreadMXBean allocations;
    private @Nullable Frame frame;
    private long frameStart;
    private long cpuStart;
    private long allocationStart;
    private long phaseStart;
    private long tickStart;
    private long animationStart;
    private long surfaceStart;
    private long cakeStart;
    private long sidebarStart;
    private long screenshotStart;
    private int number;
    private boolean rendering;

    private FrameTimings(Minecraft client) {
        this.client = client;
        var threads = ManagementFactory.getPlatformMXBean(ThreadMXBean.class);
        this.cpu = threads != null && threads.isCurrentThreadCpuTimeSupported() && threads.isThreadCpuTimeEnabled() ? threads : null;
        this.allocations = threads != null && threads.isThreadAllocatedMemorySupported() && threads.isThreadAllocatedMemoryEnabled() ? threads : null;
    }

    public static boolean isRecording() {
        return active != null;
    }

    public static void nextFrame() {
        if (active != null) {
            active.advance();
        }
    }

    public static void mark(Phase phase) {
        if (active != null && active.frame != null) {
            active.markPhase(active.frame, phase);
        }
    }

    public static void recordGpuTime(long nanoseconds) {
        if (active != null && active.frame != null && active.rendering) {
            active.frame.gpuRollingAverageNs = nanoseconds;
        }
    }

    public static void recordHudText(boolean reused) {
        if (active != null && active.frame != null) {
            active.frame.hudTextLookups++;

            if (reused) {
                active.frame.hudTextHits++;
            }
        }
    }

    static void start(Minecraft client) {
        active = new FrameTimings(client);
    }

    static void stop() {
        active = null;
    }

    private void advance() {
        var next = new Frame();
        next.begin();
        var now = System.nanoTime();
        var cpuTime = this.cpu == null ? -1L : this.cpu.getCurrentThreadCpuTime();
        var allocated = this.allocations == null ? -1L : this.allocations.getCurrentThreadAllocatedBytes();

        if (this.frame != null) {
            this.frame.end();
            this.frame.frameNs = now - this.frameStart;
            this.frame.threadCpuNs = cpuTime < 0L ? -1L : cpuTime - this.cpuStart;
            this.frame.threadAllocatedBytes = allocated < 0L ? -1L : allocated - this.allocationStart;
            this.frame.commit();
        }

        this.frame = next;
        this.frame.number = ++this.number;
        this.frameStart = now;
        this.phaseStart = now;
        this.cpuStart = cpuTime;
        this.allocationStart = allocated;
        this.rendering = false;
    }

    private void markPhase(Frame frame, Phase phase) {
        var now = System.nanoTime();

        switch (phase) {
            case TICK_START -> this.tickStart = now;
            case TICK_END -> {
                frame.ticks++;
                frame.tickNs += now - this.tickStart;
            }
            case ANIMATION_START -> this.animationStart = now;
            case ANIMATION_DONE -> frame.animationTickNs += now - this.animationStart;
            case ACQUIRE_START, PRESENT_START -> this.surfaceStart = now;
            case ACQUIRE_DONE -> frame.acquireNs += now - this.surfaceStart;
            case PRESENT_DONE -> frame.presentNs += now - this.surfaceStart;
            case CAKE_START -> this.cakeStart = now;
            case CAKE_TICK_DONE -> frame.cakeTickNs += now - this.cakeStart;
            case CAKE_HUD_DONE -> frame.cakeHudNs += now - this.cakeStart;
            case CLIP_DONE -> frame.clipCaptureNs += now - this.cakeStart;
            case SIDEBAR_START -> this.sidebarStart = now;
            case SIDEBAR_DONE -> frame.scoreboardSidebarNs += now - this.sidebarStart;
            case SCREENSHOT_START -> this.screenshotStart = now;
            case SCREENSHOT_DONE -> frame.screenshotReadbackNs += now - this.screenshotStart;
            case TASKS_DONE -> frame.packetsAndTasksNs = now - this.frameStart;
            case RENDER_FRAME -> {
                this.rendering = true;
                this.phaseStart = now;
                frame.preRenderNs = now - this.frameStart;
            }
            default -> {
                if (this.rendering) {
                    this.markRenderPhase(frame, phase, now);
                }
            }
        }
    }

    private void markRenderPhase(Frame frame, Phase phase, long now) {
        var elapsed = now - this.phaseStart;

        switch (phase) {
            case WINDOW_DONE -> frame.windowAndAcquireNs = elapsed;
            case EXTRACT -> frame.updateNs = elapsed;
            case RENDER -> {
                frame.extractAndPendingTasksNs = elapsed;
                this.captureScene(frame);
            }
            case RENDER_DONE -> frame.renderNs = elapsed;
            case SUBMITTED -> frame.blitAndSubmitNs = elapsed;
            case END_FRAME -> frame.presentAndCleanupNs = elapsed;
            case LIMITED -> frame.limiterNs = elapsed;
        }

        this.phaseStart = now;
    }

    private void captureScene(Frame frame) {
        var game = this.client.gameRenderer.gameRenderState();
        var level = this.client.level;
        frame.fpsLimit = game.framerateLimit;
        frame.focused = this.client.isWindowActive();
        frame.paused = this.client.isPaused();
        frame.screenOpen = this.client.gui.screen() != null;
        frame.loadedChunks = level == null ? 0 : level.getChunkSource().getLoadedChunksCount();
        frame.entities = level == null ? 0 : level.getEntityCount();
        frame.renderedEntities = game.levelRenderState.entityRenderStates.size();
        frame.renderedBlockEntities = game.levelRenderState.blockEntityRenderStates.size();
        frame.sectionUpdates = game.levelRenderState.sectionUpdateRenderStates.size();
        frame.visibleSections = this.client.levelRenderer.visibleSections().size();
        var dispatcher = this.client.levelRenderer.sectionRenderDispatcher();
        frame.pendingCompiles = dispatcher == null ? 0 : dispatcher.getCompileQueueSize();
        var server = this.client.getSingleplayerServer();
        frame.integratedServerAverageTickNs = server == null ? -1L : server.getAverageTickTimeNanos();
        var listener = this.client.getConnection();

        if (listener != null) {
            var connection = listener.getConnection();
            frame.receivedPacketsPerSecond = connection.getAverageReceivedPackets();
            frame.sentPacketsPerSecond = connection.getAverageSentPackets();
        }
    }

    public enum Phase {
        TASKS_DONE, TICK_START, TICK_END, RENDER_FRAME, WINDOW_DONE, EXTRACT, RENDER, RENDER_DONE, SUBMITTED, END_FRAME, LIMITED,
        ANIMATION_START, ANIMATION_DONE, ACQUIRE_START, ACQUIRE_DONE, PRESENT_START, PRESENT_DONE,
        CAKE_START, CAKE_TICK_DONE, CAKE_HUD_DONE, CLIP_DONE, SIDEBAR_START, SIDEBAR_DONE, SCREENSHOT_START, SCREENSHOT_DONE
    }

    @Name("cake.Frame")
    @Category("Cake Client")
    @Label("Client Frame")
    @StackTrace(false)
    @Enabled(false)
    static final class Frame extends Event {
        int number;
        long frameNs;
        long threadCpuNs;
        long threadAllocatedBytes;
        long preRenderNs;
        long packetsAndTasksNs;
        int ticks;
        long tickNs;
        long animationTickNs;
        long cakeTickNs;
        long cakeHudNs;
        int hudTextLookups;
        int hudTextHits;
        long clipCaptureNs;
        long scoreboardSidebarNs;
        long screenshotReadbackNs;
        long windowAndAcquireNs;
        long acquireNs;
        long updateNs;
        long extractAndPendingTasksNs;
        long renderNs;
        long blitAndSubmitNs;
        long presentAndCleanupNs;
        long presentNs;
        long limiterNs;
        long gpuRollingAverageNs;
        int fpsLimit;
        boolean focused;
        boolean paused;
        boolean screenOpen;
        int loadedChunks;
        int entities;
        int renderedEntities;
        int renderedBlockEntities;
        int sectionUpdates;
        int visibleSections;
        int pendingCompiles;
        long integratedServerAverageTickNs;
        float receivedPacketsPerSecond;
        float sentPacketsPerSecond;
    }
}
