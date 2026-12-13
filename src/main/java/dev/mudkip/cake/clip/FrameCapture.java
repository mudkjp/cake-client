package dev.mudkip.cake.clip;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
//? if >=26.4 {
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.RenderPassLayouts;
import net.minecraft.client.renderer.pipeline.RenderPipelines;
import net.minecraft.resources.Identifier;
//?} else {
import net.minecraft.client.renderer.RenderPipelines;
import java.util.Optional;
//?}
import org.jspecify.annotations.Nullable;
import org.slf4j.LoggerFactory;

import java.util.ArrayDeque;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;

final class FrameCapture implements AutoCloseable {
    //? if >=26.4 {
    private static final RenderPipeline NV12 = RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
            .withLocation(Identifier.fromNamespaceAndPath("cake", "pipeline/replay"))
            .withVertexShader("core/screentriangle")
            .withFragmentShader(Identifier.fromNamespaceAndPath("cake", "core/replay"))
            .withBindGroupLayout(BindGroupLayouts.IN_SAMPLER)
            .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
            .withColorTargetState(ColorTargetState.DEFAULT).build();
    //?}
    private final Thread consumer;
    private final GpuTexture texture;
    private final GpuTextureView view;
    private final ArrayDeque<GpuBuffer> free;
    private final ConcurrentLinkedQueue<Frame> returned;
    private final AtomicReference<Frame> pending;
    private final boolean packed;
    private final long interval;
    private long next;
    private long period;
    private long window;
    private int submitted;
    private int replaced;
    private boolean closed;
    private volatile @Nullable Throwable failure;

    FrameCapture(int width, int height, int fps, Thread consumer) {
        this.consumer = consumer;
        this.interval = 1_000_000_000L / fps;
        this.period = this.interval;
        this.pending = new AtomicReference<>();
        this.returned = new ConcurrentLinkedQueue<>();
        this.free = new ArrayDeque<>();
        var device = RenderSystem.getDevice();
        var useShader = false;
        //? if >=26.4 {
        try {
            useShader = RenderSystem.getCompiledPipelineNullable(NV12, RenderPassLayouts.COLOR_ONLY.subpass(0)) != null;
        } catch (RuntimeException error) {
            LoggerFactory.getLogger(FrameCapture.class).warn("Using scaled RGBA replay capture", error);
        }
        //?}
        this.packed = useShader;
        var columns = this.packed ? width / 4 : width;
        var rows = this.packed ? height * 3 / 2 : height;
        var usage = GpuTexture.USAGE_RENDER_ATTACHMENT | GpuTexture.USAGE_COPY_SRC;
        this.texture = device.createTexture("Cake replay", usage, GpuFormat.RGBA8_UNORM, columns, rows, 1, 1);
        this.view = device.createTextureView(this.texture);

        try {
            for (var index = 0; index < 3; index++) {
                this.free.add(device.createBuffer(() -> "Cake readback", GpuBuffer.USAGE_MAP_READ | GpuBuffer.USAGE_COPY_DST, columns * rows * 4L + 64L));
            }
        } catch (Throwable error) {
            this.close();
            throw error;
        }
    }

    void capture(RenderTarget target, boolean adaptive) {
        if (this.closed || this.failure != null) {
            return;
        }

        try {
            this.recycle();
            var now = System.nanoTime();

            if (now - this.window >= 1_000_000_000L) {
                if (adaptive && this.submitted > 5 && this.replaced * 5 > this.submitted) {
                    this.period = Math.min(66_666_667L, this.period * 5 / 4);
                } else if (!adaptive || this.replaced == 0) {
                    this.period = adaptive ? Math.max(this.interval, this.period * 9 / 10) : this.interval;
                }

                this.window = now;
                this.submitted = 0;
                this.replaced = 0;
            }

            if (now + this.period / 8 < this.next || this.free.isEmpty() || target.getColorTextureView() == null) {
                return;
            }

            this.next = this.next == 0L || now - this.next >= this.period ? now + this.period : this.next + this.period;
            var encoder = RenderSystem.getDevice().createCommandEncoder();
            var buffer = this.free.getFirst();
            //? if >=26.4 {
            try (var pass = encoder.createRenderPass(() -> "Cake replay", RenderPassLayouts.COLOR_ONLY, this.view)) {
                RenderSystem.bindDefaultUniforms(pass);
                pass.setPipeline(RenderSystem.getCompiledPipeline(this.packed ? NV12 : RenderPipelines.TRACY_BLIT, pass.activeSubpass()));
                pass.setUniform("InSampler", target.getColorTextureView(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
                pass.draw(3, 1, 0, 0);
            }

            encoder.copyTextureToBuffer(this.texture, buffer, 0L, 0);
            RenderSystem.queueFencedTask(() -> this.complete(buffer, now));
            //?} else {
            try (var pass = encoder.createRenderPass(() -> "Cake replay", this.view, Optional.empty())) {
                RenderSystem.bindDefaultUniforms(pass);
                pass.setPipeline(RenderSystem.getCompiledPipeline(RenderPipelines.TRACY_BLIT));
                pass.setUniform("InSampler", target.getColorTextureView(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
                pass.draw(3, 1, 0, 0);
            }

            encoder.copyTextureToBuffer(this.texture, buffer, 0L, () -> this.complete(buffer, now), 0);
            //?}
            this.free.removeFirst();
            this.submitted++;
        } catch (Throwable error) {
            this.failure = error;
        }
    }

    @Nullable Frame poll() {
        if (this.failure != null) {
            throw new IllegalStateException("GPU capture failed", this.failure);
        }

        return this.pending.getAndSet(null);
    }

    void release(Frame frame) {
        this.returned.add(frame);
    }

    @Override
    public void close() {
        this.closed = true;
        var frame = this.pending.getAndSet(null);

        if (frame != null) {
            this.release(frame);
        }

        this.recycle();
        this.free.forEach(GpuBuffer::close);
        this.free.clear();
        this.view.close();
        this.texture.close();
    }

    private void complete(GpuBuffer buffer, long timestamp) {
        if (this.closed) {
            buffer.close();
            return;
        }

        try {
            var frame = new Frame(buffer, buffer.map(true, false), timestamp, this.packed);
            var stale = this.pending.getAndSet(frame);

            if (stale != null) {
                this.release(stale);
                this.replaced++;
            }

            LockSupport.unpark(this.consumer);
        } catch (Throwable error) {
            this.free.add(buffer);
            this.failure = error;
        }
    }

    private void recycle() {
        Frame frame;

        while ((frame = this.returned.poll()) != null) {
            frame.view.close();
            this.free.add(frame.buffer);
        }
    }

    record Frame(GpuBuffer buffer, GpuBufferSlice.MappedView view, long timestamp, boolean packed) {
    }
}
