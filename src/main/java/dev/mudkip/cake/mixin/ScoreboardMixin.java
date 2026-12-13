package dev.mudkip.cake.mixin;

import dev.mudkip.cake.ScoreboardAccess;
import net.minecraft.world.scores.ScoreAccess;
import net.minecraft.world.scores.Scoreboard;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Scoreboard.class)
public abstract class ScoreboardMixin implements ScoreboardAccess {
    @Unique
    private long cake$scoreRevision;

    @Override
    public long cake$getScoreRevision() {
        return this.cake$scoreRevision;
    }

    @Inject(method = "getOrCreatePlayerScore(Lnet/minecraft/world/scores/ScoreHolder;Lnet/minecraft/world/scores/Objective;Z)Lnet/minecraft/world/scores/ScoreAccess;", at = @At("RETURN"))
    private void cake$scoreCreated(CallbackInfoReturnable<ScoreAccess> callback) {
        this.cake$scoreRevision++;
    }

    @Inject(method = {"onScoreChanged", "onPlayerRemoved", "onPlayerScoreRemoved", "onObjectiveRemoved", "loadPlayerScore"}, at = @At("HEAD"))
    private void cake$scoresChanged(CallbackInfo callback) {
        this.cake$scoreRevision++;
    }
}
