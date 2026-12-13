package dev.mudkip.cake.mixin;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.mudkip.cake.MinecraftClientAccess;
import dev.mudkip.cake.ScoreboardAccess;
import dev.mudkip.cake.module.CleanScoreboardModule;
import dev.mudkip.cake.profile.FrameTimings;
import dev.mudkip.cake.profile.FrameTimings.Phase;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.numbers.NumberFormat;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.PlayerScoreEntry;
import net.minecraft.world.scores.Scoreboard;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Collection;

@Mixin(Hud.class)
public abstract class CleanScoreboardMixin {
    @Unique
    private static final String CAKE_TEXT = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;text(Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/Component;IIIZ)V";
    @Unique
    private static final MutableComponent CAKE_EMPTY_SCORE = Component.empty();

    @Unique
    private @Nullable Component @Nullable [] cake$sidebar;
    @Unique
    private int cake$textIndex;
    @Unique
    private boolean cake$hideScores;
    @Unique
    private @Nullable Objective cake$objective;
    @Unique
    private @Nullable Collection<PlayerScoreEntry> cake$scores;
    @Unique
    private long cake$scoreRevision;

    @Inject(method = {"onDisconnected", "clearCache"}, at = @At("HEAD"))
    private void cake$clearSidebar(CallbackInfo callback) {
        this.cake$sidebar = null;
        this.cake$objective = null;
        this.cake$scores = null;
    }

    @Inject(method = "tick(Z)V", at = @At("HEAD"))
    private void cake$expireScores(CallbackInfo callback) {
        this.cake$objective = null;
        this.cake$scores = null;
    }

    @WrapOperation(
            method = "displayScoreboardSidebar",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/scores/Scoreboard;listPlayerScores(Lnet/minecraft/world/scores/Objective;)Ljava/util/Collection;"),
            require = 0
    )
    private Collection<PlayerScoreEntry> cake$reuseScores(Scoreboard scoreboard, Objective objective, Operation<Collection<PlayerScoreEntry>> original) {
        if (scoreboard.getClass() != Scoreboard.class) {
            return original.call(scoreboard, objective);
        }

        var revision = ((ScoreboardAccess) scoreboard).cake$getScoreRevision();

        if (this.cake$scores == null || this.cake$objective != objective || this.cake$scoreRevision != revision) {
            this.cake$scores = original.call(scoreboard, objective);
            this.cake$objective = objective;
            this.cake$scoreRevision = revision;
        }

        return this.cake$scores;
    }

    @Inject(method = "displayScoreboardSidebar", at = @At("HEAD"))
    private void cake$beginSidebar(CallbackInfo callback) {
        FrameTimings.mark(Phase.SIDEBAR_START);
        this.cake$hideScores = ((MinecraftClientAccess) Minecraft.getInstance()).cake$getActiveModule(CleanScoreboardModule.class) != null;
        this.cake$textIndex = 0;

        if (this.cake$sidebar == null) {
            this.cake$sidebar = new Component[1 + 15 * 2];
        }
    }

    @Inject(method = "displayScoreboardSidebar", at = @At("RETURN"))
    private void cake$endSidebar(CallbackInfo callback) {
        FrameTimings.mark(Phase.SIDEBAR_DONE);
    }

    @WrapOperation(
            method = "lambda$displayScoreboardSidebar$1",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/scores/PlayerScoreEntry;formatValue(Lnet/minecraft/network/chat/numbers/NumberFormat;)Lnet/minecraft/network/chat/MutableComponent;")
    )
    private MutableComponent cake$formatScore(PlayerScoreEntry entry, NumberFormat format, Operation<MutableComponent> original) {
        return this.cake$hideScores ? CAKE_EMPTY_SCORE : original.call(entry, format);
    }

    @ModifyArg(method = "displayScoreboardSidebar", at = @At(value = "INVOKE", target = CAKE_TEXT), index = 1, require = 0)
    private Component cake$reuseSidebarText(Component text) {
        var index = this.cake$textIndex++;

        if (this.cake$sidebar == null || index >= this.cake$sidebar.length || text == CAKE_EMPTY_SCORE) {
            return text;
        }

        var cached = this.cake$sidebar[index];

        if (cached != null && cached.equals(text)) {
            return cached;
        }

        this.cake$sidebar[index] = text;
        return text;
    }

    @WrapWithCondition(method = "displayScoreboardSidebar", at = @At(value = "INVOKE", target = CAKE_TEXT, ordinal = 2), require = 0)
    private boolean cake$shouldDrawScore(GuiGraphicsExtractor graphics, Font font, Component score, int x, int y, int color, boolean shadow) {
        return score != CAKE_EMPTY_SCORE;
    }
}
