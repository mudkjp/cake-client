package dev.mudkip.cake.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.mudkip.cake.module.modules.VisibleBarriersModule;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Slice;

@Mixin(ClientLevel.class)
public abstract class ClientLevelMixin {
    @ModifyReturnValue(method = "getMarkerParticleTarget", at = @At("RETURN"))
    private @Nullable Block cake$hideDuplicateBarrierMarkers(@Nullable Block original) {
        return original == Blocks.BARRIER && VisibleBarriersModule.isVisible() ? null : original;
    }

    @ModifyExpressionValue(
            method = "doAnimateTick",
            at = @At(value = "FIELD", target = "Lnet/minecraft/client/multiplayer/ClientLevel;random:Lnet/minecraft/util/RandomSource;"),
            slice = @Slice(to = @At(value = "INVOKE", target = "Lnet/minecraft/core/BlockPos$MutableBlockPos;set(III)Lnet/minecraft/core/BlockPos$MutableBlockPos;")),
            require = 0
    )
    private RandomSource cake$sampleAnimationPosition(RandomSource original, @Local(argsOnly = true) RandomSource animationRandom) {
        return original.getClass() == LegacyRandomSource.class ? animationRandom : original;
    }
}
