package dev.mudkip.cake.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.mudkip.cake.profile.FrameTimings;
import dev.mudkip.cake.profile.FrameTimings.Phase;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
public abstract class FrameTimingsMixin {
    @Inject(method = "runTick", at = @At("HEAD"))
    private void cake$nextFrame(CallbackInfo callback) {
        FrameTimings.nextFrame();
    }

    @Inject(method = "runTick", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;runAllTasks()V", shift = At.Shift.AFTER))
    private void cake$tasksDone(CallbackInfo callback) {
        FrameTimings.mark(Phase.TASKS_DONE);
    }

    @Inject(method = "runTick", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;tick()V"))
    private void cake$tickStart(CallbackInfo callback) {
        FrameTimings.mark(Phase.TICK_START);
    }

    @Inject(method = "runTick", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;tick()V", shift = At.Shift.AFTER))
    private void cake$tickEnd(CallbackInfo callback) {
        FrameTimings.mark(Phase.TICK_END);
    }

    @Inject(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/ClientLevel;animateTick(III)V"), require = 0)
    private void cake$animationStart(CallbackInfo callback) {
        FrameTimings.mark(Phase.ANIMATION_START);
    }

    @Inject(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/ClientLevel;animateTick(III)V", shift = At.Shift.AFTER), require = 0)
    private void cake$animationDone(CallbackInfo callback) {
        FrameTimings.mark(Phase.ANIMATION_DONE);
    }

    @Inject(method = "runTick", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;renderFrame(Z)V"))
    private void cake$renderFrame(CallbackInfo callback) {
        FrameTimings.mark(Phase.RENDER_FRAME);
    }

    @Inject(method = "renderFrame", at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/api/device/GpuSurface;acquireNextTexture()V"))
    private void cake$acquireStart(CallbackInfo callback) {
        FrameTimings.mark(Phase.ACQUIRE_START);
    }

    @Inject(method = "renderFrame", at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/api/device/GpuSurface;acquireNextTexture()V", shift = At.Shift.AFTER))
    private void cake$acquireDone(CallbackInfo callback) {
        FrameTimings.mark(Phase.ACQUIRE_DONE);
    }

    @Inject(method = "renderFrame", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/DeltaTracker$Timer;advanceRealTime(J)V"))
    private void cake$windowDone(CallbackInfo callback) {
        FrameTimings.mark(Phase.WINDOW_DONE);
    }

    @ModifyExpressionValue(method = "renderFrame", at = @At(value = "INVOKE", target = "Lnet/minecraft/util/profiling/metrics/profiling/MetricsRecorder;isRecording()Z"))
    private boolean cake$enableGpuTiming(boolean recording) {
        return recording || FrameTimings.isRecording();
    }

    @Inject(method = "renderFrame", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;extract(Lnet/minecraft/client/DeltaTracker;Z)V"))
    private void cake$extract(CallbackInfo callback) {
        FrameTimings.mark(Phase.EXTRACT);
    }

    @Inject(method = "renderFrame", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;render()V"))
    private void cake$render(CallbackInfo callback) {
        FrameTimings.mark(Phase.RENDER);
    }

    @Inject(method = "renderFrame", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;render()V", shift = At.Shift.AFTER))
    private void cake$renderDone(CallbackInfo callback) {
        FrameTimings.mark(Phase.RENDER_DONE);
    }

    @Inject(method = "renderFrame", at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/api/commands/CommandEncoder;submit()V", shift = At.Shift.AFTER))
    private void cake$submitted(CallbackInfo callback) {
        FrameTimings.mark(Phase.SUBMITTED);
    }

    @Inject(method = "renderFrame", at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/api/device/GpuSurface;present()V"))
    private void cake$presentStart(CallbackInfo callback) {
        FrameTimings.mark(Phase.PRESENT_START);
    }

    @Inject(method = "renderFrame", at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/api/device/GpuSurface;present()V", shift = At.Shift.AFTER))
    private void cake$presentDone(CallbackInfo callback) {
        FrameTimings.mark(Phase.PRESENT_DONE);
    }

    @Inject(method = "renderFrame", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/LevelRenderer;endFrame()V", shift = At.Shift.AFTER))
    private void cake$endFrame(CallbackInfo callback) {
        FrameTimings.mark(Phase.END_FRAME);
    }

    @Inject(method = "renderFrame", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/FramerateLimiter;limitDisplayFPS(I)V", shift = At.Shift.AFTER))
    private void cake$limited(CallbackInfo callback) {
        FrameTimings.mark(Phase.LIMITED);
    }

    @ModifyExpressionValue(method = "renderFrame", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/systems/TimerQuery;get()J"))
    private long cake$gpuTime(long nanoseconds) {
        FrameTimings.recordGpuTime(nanoseconds);
        return nanoseconds;
    }
}
