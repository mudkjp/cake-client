package dev.mudkip.cake.profile;

import dev.mudkip.cake.module.ModuleManager;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

public final class PerformanceProfiler {
    private static final Logger LOGGER = LoggerFactory.getLogger(PerformanceProfiler.class);
    private static final long MAX_SECONDS = 300L;

    private final Minecraft client;
    private final ModuleManager modules;
    private @Nullable CompletableFuture<ProfileRecording> starting;
    private @Nullable ProfileRecording recording;
    private @Nullable CompletableFuture<Path> saving;
    private long startedAt;
    private long elapsedSeconds;
    private Component status;

    public PerformanceProfiler(Minecraft client, ModuleManager modules) {
        this.client = client;
        this.modules = modules;
        this.status = Component.empty();
    }

    public boolean isRecording() {
        return this.recording != null;
    }

    public Component getStatus() {
        return this.status;
    }

    public void toggle() {
        if (this.recording != null) {
            this.stop();
        } else if (this.starting == null && this.saving == null) {
            this.client.showDebugChat(Component.translatable("cake.profile.starting"));
            this.starting = CompletableFuture.supplyAsync(ProfileRecording::start);
        }
    }

    public void tick() {
        if (this.starting != null && this.starting.isDone()) {
            try {
                this.recording = this.starting.join();
                this.recording.beginFrames(this.client, this.modules);
                this.startedAt = System.nanoTime();
                this.elapsedSeconds = -1L;
                this.client.showDebugChat(Component.translatable("cake.profile.started", Component.keybind("key.cake.profile")));
            } catch (RuntimeException | LinkageError exception) {
                if (this.recording != null) {
                    FrameTimings.stop();
                    this.recording.close();
                    this.recording = null;
                }

                this.failed(exception);
            } finally {
                this.starting = null;
            }
        }

        if (this.recording != null) {
            var seconds = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - this.startedAt);

            if (this.client.level == null || seconds >= MAX_SECONDS) {
                this.stop();
            } else if (seconds != this.elapsedSeconds) {
                this.elapsedSeconds = seconds;
                this.status = Component.translatable("cake.profile.status", seconds);
            }
        }

        if (this.saving != null && this.saving.isDone()) {
            this.finishSave();
        }
    }

    public void shutdown() {
        if (this.starting != null) {
            this.starting.thenAccept(ProfileRecording::close).exceptionally(exception -> {
                LOGGER.error("Failed to start performance recording", exception);
                return null;
            }).join();
        }

        if (this.recording != null) {
            this.stop();
        }

        if (this.saving != null) {
            this.finishSave();
        }
    }

    private void stop() {
        var current = this.recording;
        this.recording = null;
        FrameTimings.stop();
        this.saving = CompletableFuture.supplyAsync(current::save);
        this.client.showDebugChat(Component.translatable("cake.profile.saving"));
    }

    private void finishSave() {
        try {
            var path = this.saving.join();
            var link = Component.literal(path.getFileName().toString()).withStyle(ChatFormatting.UNDERLINE)
                    .withStyle(style -> style.withClickEvent(new ClickEvent.OpenFile(path.getParent().toFile())));
            this.client.showDebugChat(Component.translatable("cake.profile.saved", link));
            LOGGER.info("Performance recording saved to {}", path);
        } catch (RuntimeException exception) {
            this.failed(exception);
        } finally {
            this.saving = null;
        }
    }

    private void failed(Throwable exception) {
        LOGGER.error("Performance recording failed", exception);
        this.client.showDebugChat(Component.translatable("cake.profile.failed"));
    }
}
