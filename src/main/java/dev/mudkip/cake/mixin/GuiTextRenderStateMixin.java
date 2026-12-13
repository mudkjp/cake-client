package dev.mudkip.cake.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.mudkip.cake.profile.FrameTimings;
import dev.mudkip.cake.ui.HudTextCache;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.state.gui.GuiTextRenderState;
import net.minecraft.util.FormattedCharSequence;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(GuiTextRenderState.class)
public abstract class GuiTextRenderStateMixin {
    @WrapOperation(
            method = "ensurePrepared",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/Font;prepareText(Lnet/minecraft/util/FormattedCharSequence;FFIZZI)Lnet/minecraft/client/gui/Font$PreparedText;"),
            require = 0
    )
    private Font.PreparedText cake$prepareText(Font font, FormattedCharSequence text, float x, float y, int color,
            boolean shadow, boolean includeEmpty, int background, Operation<Font.PreparedText> original) {
        var client = Minecraft.getInstance();
        var cacheable = !includeEmpty && background == 0 && RenderSystem.isOnRenderThread()
                && client.level != null && client.gui.screen() == null && font == client.font;

        if (cacheable) {
            var cached = HudTextCache.get(font, text, x, y, color, shadow);
            FrameTimings.recordHudText(cached != null);

            if (cached != null) {
                return cached;
            }
        }

        var prepared = original.call(font, text, x, y, color, shadow, includeEmpty, background);

        if (cacheable) {
            HudTextCache.put(font, text, x, y, color, shadow, prepared);
        }

        return prepared;
    }
}
