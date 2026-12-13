package dev.mudkip.cake.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.gen.Invoker;

@Pseudo
@Mixin(targets = "net.caffeinemc.mods.lithium.common.block.BlockStateFlagHolder", remap = false)
public interface LithiumBlockStateAccessor {
    @Invoker("lithium$getAllFlags")
    int cake$getAllFlags();
}
