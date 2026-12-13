package dev.mudkip.cake.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.systems.RenderSystem;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.vertex.serializers.VertexSerializerRegistryImpl", remap = false)
public abstract class SodiumVertexSerializerMixin {
    @Unique
    private volatile int cake$registryRevision;
    @Unique
    private int cake$cachedRevision;
    @Unique
    private long cake$formatPair;
    @Unique
    private @Nullable Object cake$serializer;

    @Inject(method = "registerSerializer", at = @At("RETURN"), require = 0)
    private void cake$invalidateSerializer(CallbackInfo callback) {
        this.cake$registryRevision++;
    }

    @Coerce
    @WrapOperation(
            method = "get",
            at = @At(value = "INVOKE", target = "Lnet/caffeinemc/mods/sodium/client/render/vertex/serializers/VertexSerializerRegistryImpl;find(J)Lnet/caffeinemc/mods/sodium/api/vertex/serializer/VertexSerializer;"),
            require = 0
    )
    private @Nullable Object cake$reuseSerializer(@Coerce Object registry, long key, Operation<Object> original) {
        if (!RenderSystem.isOnRenderThread() || registry != this) {
            return original.call(registry, key);
        }

        var revision = this.cake$registryRevision;

        if (this.cake$serializer != null && this.cake$formatPair == key && this.cake$cachedRevision == revision) {
            return this.cake$serializer;
        }

        var serializer = original.call(registry, key);
        this.cake$formatPair = key;
        this.cake$cachedRevision = revision;
        this.cake$serializer = serializer;
        return serializer;
    }
}
