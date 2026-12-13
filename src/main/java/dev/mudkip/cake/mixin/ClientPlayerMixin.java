package dev.mudkip.cake.mixin;

import dev.mudkip.cake.module.PlayerPrefixes;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(AbstractClientPlayer.class)
public abstract class ClientPlayerMixin implements PlayerPrefixes.NameTagCache {
    @Unique
    private @Nullable Component cake$nameTag;

    @Override
    public Component cake$reuseNameTag(Component name) {
        if (this.cake$nameTag == null || !this.cake$nameTag.equals(name)) {
            this.cake$nameTag = name;
        }

        return this.cake$nameTag;
    }
}
