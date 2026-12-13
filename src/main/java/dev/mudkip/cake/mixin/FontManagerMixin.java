package dev.mudkip.cake.mixin;

import dev.mudkip.cake.ui.HudTextCache;
import net.minecraft.client.gui.font.FontManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(FontManager.class)
public abstract class FontManagerMixin {
    @Inject(method = {"apply", "updateOptions", "close"}, at = @At("HEAD"))
    private void cake$clearTextCache(CallbackInfo callback) {
        HudTextCache.clear();
    }
}
