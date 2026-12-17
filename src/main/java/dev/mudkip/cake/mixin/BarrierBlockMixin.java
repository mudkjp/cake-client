package dev.mudkip.cake.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.mudkip.cake.module.modules.VisibleBarriersModule;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.BarrierBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(BarrierBlock.class)
public abstract class BarrierBlockMixin extends Block {
    protected BarrierBlockMixin(Properties properties) {
        super(properties);
    }

    @ModifyReturnValue(method = "getRenderShape", at = @At("RETURN"))
    private RenderShape cake$showBarrier(RenderShape original) {
        return VisibleBarriersModule.isVisible() ? RenderShape.MODEL : original;
    }

    @Override
    protected boolean skipRendering(BlockState state, BlockState neighborState, Direction direction) {
        return neighborState.is(this) || super.skipRendering(state, neighborState, direction);
    }
}
