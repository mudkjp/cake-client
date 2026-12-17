package dev.mudkip.cake.module.modules;

import com.mojang.blaze3d.platform.InputConstants;
import dev.mudkip.cake.MinecraftClientAccess;
import dev.mudkip.cake.module.ClientModule;
import dev.mudkip.cake.module.ModuleCategory;
import dev.mudkip.cake.module.ModuleContext;
import dev.mudkip.cake.module.ModuleDefinition;
import net.fabricmc.fabric.api.client.model.loading.v1.ModelLoadingPlugin;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.dispatch.SingleVariant;
import net.minecraft.client.renderer.block.dispatch.Variant;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;

public final class VisibleBarriersModule extends ClientModule {
    private static final Identifier MODEL = Identifier.fromNamespaceAndPath("cake", "block/visible_barrier");

    public VisibleBarriersModule(ModuleContext context) {
        super(ModuleDefinition.of("visiblebarriers", ModuleCategory.RENDER)
            .withKey(InputConstants.Type.KEYBOARD, InputConstants.KEY_B), context);
        ModelLoadingPlugin.register(plugin -> {
            var barrier = new SingleVariant.Unbaked(new Variant(MODEL)).asRoot();
            plugin.modifyBlockModelOnLoad().register((model, load) -> load.state().is(Blocks.BARRIER) ? barrier : model);
        });
    }

    public static boolean isVisible() {
        var client = (MinecraftClientAccess) Minecraft.getInstance();
        return client != null && client.cake$getActiveModule(VisibleBarriersModule.class) != null;
    }

    @Override
    protected void onEnable() {
        this.refreshBarriers();
    }

    @Override
    protected void onDisable() {
        this.refreshBarriers();
    }

    private void refreshBarriers() {
        var level = this.client.level;

        if (level == null) {
            return;
        }

        var center = ChunkPos.containing(this.client.gameRenderer.mainCamera().blockPosition());
        var radius = this.client.options.getEffectiveRenderDistance();
        ChunkPos.rangeClosed(center, radius).forEach(position -> {
            var chunk = level.getChunkSource().getChunkNow(position.x(), position.z());

            if (chunk == null) {
                return;
            }

            var sections = chunk.getSections();

            for (var index = 0; index < sections.length; index++) {
                var section = sections[index];

                if (!section.hasOnlyAir() && section.maybeHas(state -> state.is(Blocks.BARRIER))) {
                    this.client.levelExtractor.setSectionDirty(position.x(), chunk.getSectionYFromSectionIndex(index), position.z());
                }
            }
        });
    }
}
