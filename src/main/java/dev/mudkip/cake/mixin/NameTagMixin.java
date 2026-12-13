package dev.mudkip.cake.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.mudkip.cake.module.PlayerPrefixes;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(EntityRenderer.class)
public abstract class NameTagMixin {
    @ModifyReturnValue(method = "getNameTag", at = @At("RETURN"))
    private @Nullable Component cake$decorateNameTag(@Nullable Component original, Entity entity) {
        if (original == null || !(entity instanceof Player player)) {
            return original;
        }

        var name = PlayerPrefixes.decorate(original, player.getGameProfile(), false);
        return player instanceof PlayerPrefixes.NameTagCache cache ? cache.cake$reuseNameTag(name) : name;
    }
}
