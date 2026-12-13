package dev.mudkip.cake.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.gui.render.TextureSetup;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(TextureSetup.class)
public abstract class TextureSetupMixin {
    @Unique
    private static @Nullable TextureSetup cake$lastLightmappedTexture;

    @WrapOperation(method = "singleTextureWithLightmap", at = @At(value = "NEW", target = "net/minecraft/client/gui/render/TextureSetup"), require = 0)
    private static TextureSetup cake$reuseSetup(GpuTextureView first, @Nullable GpuTextureView second, GpuTextureView lightmap,
            GpuSampler sampler, @Nullable GpuSampler secondSampler, GpuSampler lightmapSampler, Operation<TextureSetup> original) {
        var cached = cake$lastLightmappedTexture;

        if (cached != null && cached.texure0() == first && cached.texure1() == second && cached.texure2() == lightmap
                && cached.sampler0() == sampler && cached.sampler1() == secondSampler && cached.sampler2() == lightmapSampler) {
            return cached;
        }

        var setup = original.call(first, second, lightmap, sampler, secondSampler, lightmapSampler);
        cake$lastLightmappedTexture = setup;
        return setup;
    }
}
