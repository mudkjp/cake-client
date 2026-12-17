package dev.mudkip.cake.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.resources.model.ModelGroupCollector;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ModelGroupCollector.class)
public abstract class ModelGroupCollectorMixin {
    @WrapOperation(
        method = "build",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/state/BlockState;getRenderShape()Lnet/minecraft/world/level/block/RenderShape;")
    )
    private static RenderShape cake$groupBarriersSeparatelyFromAir(BlockState state, Operation<RenderShape> original) {
        return state.is(Blocks.BARRIER) ? RenderShape.MODEL : original.call(state);
    }
}
