package dev.mudkip.cake.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.gui.font.TextRenderable;
import net.minecraft.client.gui.font.glyphs.BakedSheetGlyph;
import net.minecraft.client.renderer.state.gui.GlyphRenderState;
import org.joml.Matrix4f;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(GlyphRenderState.class)
public abstract class GlyphRenderStateMixin {
    @Unique
    private static final Matrix4f CAKE_GLYPH_MATRIX = new Matrix4f();
    @Unique
    private static @Nullable Class<?> cake$glyphType;

    @Shadow
    public abstract TextRenderable renderable();

    @WrapOperation(method = "buildVertices", at = @At(value = "NEW", target = "()Lorg/joml/Matrix4f;"), require = 0)
    private Matrix4f cake$reuseMatrix(Operation<Matrix4f> original) {
        var glyph = this.renderable();

        if (cake$glyphType == null && glyph instanceof TextRenderable.Styled && glyph.getClass().getNestHost() == BakedSheetGlyph.class) {
            cake$glyphType = glyph.getClass();
        }

        return glyph.getClass() == cake$glyphType && RenderSystem.isOnRenderThread() ? CAKE_GLYPH_MATRIX.identity() : original.call();
    }
}
