package dev.mudkip.cake.ui;

import com.mojang.blaze3d.platform.InputConstants;
import dev.mudkip.cake.clip.ClipRecorder;
import dev.mudkip.cake.module.ClientModule;
import dev.mudkip.cake.module.ModuleManager;
import dev.mudkip.cake.module.ReplayBufferModule;
import io.wispforest.owo.ui.component.ButtonComponent;
import io.wispforest.owo.ui.component.LabelComponent;
import io.wispforest.owo.ui.component.UIComponents;
import io.wispforest.owo.ui.container.FlowLayout;
import io.wispforest.owo.ui.container.ScrollContainer;
import io.wispforest.owo.ui.container.UIContainers;
import io.wispforest.owo.ui.core.Color;
import io.wispforest.owo.ui.core.HorizontalAlignment;
import io.wispforest.owo.ui.core.Insets;
import io.wispforest.owo.ui.core.Sizing;
import io.wispforest.owo.ui.core.Surface;
import io.wispforest.owo.ui.core.VerticalAlignment;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;

public final class ModuleDetailsScreen extends MenuOwoScreen {
    private static final int PANEL_MAX_WIDTH = 460;
    private static final int PANEL_MAX_HEIGHT = 420;

    private final ModuleManager modules;
    private final ClientModule module;
    private @Nullable ButtonComponent enabledButton;
    private final Map<KeyMapping, Binding> bindings;
    private @Nullable LabelComponent serverLabel;
    private @Nullable LabelComponent replayLabel;
    private ClipRecorder.@Nullable Status replayStatus;
    private @Nullable KeyMapping capturingKey;

    public ModuleDetailsScreen(ModuleManager modules, ClientModule module) {
        super(module.getName());
        this.modules = modules;
        this.module = module;
        this.bindings = new LinkedHashMap<>();
    }

    @Override
    protected void build(FlowLayout root) {
        root.surface(Surface.BLANK);
        root.alignment(HorizontalAlignment.CENTER, VerticalAlignment.CENTER);

        var width = Math.min(ModuleDetailsScreen.PANEL_MAX_WIDTH, Math.max(1, this.width - 32));
        var height = Math.min(ModuleDetailsScreen.PANEL_MAX_HEIGHT, Math.max(1, this.height - 32));

        var panel = UIContainers.verticalFlow(Sizing.fixed(width), Sizing.fixed(height))
                .gap(8);
        panel.padding(Insets.of(12));
        panel.surface(Surface.flat(MenuOwoScreen.PANEL_BACKGROUND).and(Surface.outline(MenuOwoScreen.PANEL_OUTLINE)));

        var back = UIComponents.button(Component.translatable("cake.menu.back"), button -> this.onClose());
        back.renderer(MenuOwoScreen.SECONDARY_BUTTON);
        back.textShadow(false);
        back.horizontalSizing(Sizing.fixed(56));

        var icon = UIComponents.texture(this.module.getIcon(), 0, 0, 128, 128, 128, 128);
        icon.horizontalSizing(Sizing.fixed(24));
        icon.verticalSizing(Sizing.fixed(24));
        icon.blend(true);

        var header = UIContainers.horizontalFlow(Sizing.fill(100), Sizing.content())
                .gap(8)
                .child(icon)
                .child(UIComponents.label(this.module.getName())
                        .shadow(true)
                        .horizontalSizing(Sizing.expand(100)))
                .child(back);
        header.verticalAlignment(VerticalAlignment.CENTER);

        panel.child(header);
        panel.child(UIComponents.label(this.module.getCategory().getDisplayName())
                .color(Color.ofArgb(this.module.getCategory().getColor())));

        if (this.module.getIntegration() != null) {
            this.serverLabel = UIComponents.label(Component.empty())
                    .color(Color.ofArgb(MenuOwoScreen.SERVER_ACCENT));
            this.serverLabel.horizontalSizing(Sizing.fill(100));
            panel.child(this.serverLabel);
        }

        var enabledButton = ModuleWidgets.createEnabledButton(this.module, () -> { });
        enabledButton.horizontalSizing(Sizing.fill(100));
        panel.child(enabledButton);
        this.enabledButton = enabledButton;

        panel.child(UIComponents.label(Component.translatable("cake.menu.keybind"))
                .color(Color.ofArgb(MenuOwoScreen.MUTED_TEXT)));

        this.bindings.clear();
        this.addBinding(panel, this.module.getKeyMapping());

        var settings = UIContainers.verticalFlow(Sizing.fill(100), Sizing.content()).gap(10);

        if (this.module instanceof ReplayBufferModule) {
            this.replayLabel = UIComponents.label(Component.empty()).color(Color.ofArgb(MenuOwoScreen.MUTED_TEXT));
            this.replayLabel.horizontalSizing(Sizing.fill(100));
            this.replayStatus = null;
            settings.child(this.replayLabel);
        }

        if (this.module.getSettings().isEmpty()) {
            settings.child(UIComponents.label(Component.translatable("cake.menu.no_settings"))
                    .color(Color.ofArgb(MenuOwoScreen.MUTED_TEXT)));
        } else {
            settings.child(UIComponents.label(Component.translatable("cake.menu.settings"))
                    .color(Color.ofArgb(MenuOwoScreen.MUTED_TEXT)));

            for (var setting : this.module.getSettings()) {
                settings.child(setting.createControl());

                if (this.module instanceof ReplayBufferModule replay) {
                    for (var preset : replay.getPresets()) {
                        if (preset.duration() == setting) {
                            this.addBinding(settings, preset.key());
                        }
                    }
                }
            }
        }

        var scroll = UIContainers.verticalScroll(Sizing.fill(100), Sizing.expand(100), settings)
                .scrollbar(ScrollContainer.Scrollbar.flat(Color.ofArgb(MenuOwoScreen.SCROLLBAR)))
                .scrollbarThiccness(4)
                .scrollStep(0);
        panel.child(scroll);
        root.child(panel);

        this.updateKeyButton();
        this.updateServerLabel();
    }

    @Override
    public void tick() {
        super.tick();
        this.updateServerLabel();

        if (this.module instanceof ReplayBufferModule replay && this.replayLabel != null) {
            var status = replay.getStatus();

            if (status != this.replayStatus) {
                this.replayStatus = status;
                this.replayLabel.text(status == null ? Component.empty() : Component.translatable("cake.clip.status",
                        status.encoder(), status.fps(), status.seconds(), status.memory()));
            }
        }

        if (this.enabledButton != null) {
            ModuleWidgets.updateEnabledButton(this.enabledButton, this.module);
        }
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (this.capturingKey != null) {
            if (event.key() == InputConstants.KEY_ESCAPE) {
                this.capturingKey = null;
                this.updateKeyButton();
                return true;
            }

            this.assign(this.capturingKey, InputConstants.getKey(event));
            return true;
        }

        return super.keyPressed(event);
    }

    @Override
    public void onClose() {
        this.modules.saveIfDirty();
        this.minecraft.gui.setScreen(new ModMenuScreen(this.modules));
    }

    private void addBinding(FlowLayout parent, KeyMapping mapping) {
        var key = UIComponents.button(Component.empty(), button -> {
            this.capturingKey = mapping;
            this.updateKeyButton();
        });
        key.renderer(MenuOwoScreen.SECONDARY_BUTTON);
        key.textShadow(false);
        key.horizontalSizing(Sizing.expand(100));
        var clear = UIComponents.button(Component.translatable("cake.menu.clear"), button -> this.assign(mapping, InputConstants.UNKNOWN));
        clear.renderer(MenuOwoScreen.SECONDARY_BUTTON);
        clear.textShadow(false);
        clear.horizontalSizing(Sizing.fixed(56));
        var row = UIContainers.horizontalFlow(Sizing.fill(100), Sizing.content()).gap(6).child(key).child(clear);
        row.verticalAlignment(VerticalAlignment.CENTER);
        var conflict = UIComponents.label(Component.empty()).color(Color.ofArgb(0xFFFF8080));
        parent.child(row).child(conflict);
        this.bindings.put(mapping, new Binding(key, conflict));
    }

    private void assign(KeyMapping mapping, InputConstants.Key key) {
        this.capturingKey = null;
        mapping.setKey(key);
        KeyMapping.resetMapping();
        this.minecraft.options.save();
        this.updateKeyButton();
    }

    private void updateKeyButton() {
        this.bindings.forEach((mapping, binding) -> {
            var label = mapping.isUnbound() ? Component.translatable("cake.menu.unbound") : mapping.getTranslatedKeyMessage();
            binding.button.setMessage(this.capturingKey == mapping ? Component.translatable("cake.menu.press_key") : label);
            var conflict = this.findConflict(mapping);
            binding.conflict.text(conflict == null ? Component.empty()
                    : Component.translatable("cake.menu.key_conflict", Component.translatable(conflict.getName())));
        });
    }

    private void updateServerLabel() {
        var integration = this.module.getIntegration();

        if (integration == null || this.serverLabel == null) {
            return;
        }

        var available = this.module.isAvailable();
        this.serverLabel.text(Component.translatable(
                available ? "cake.menu.server_only" : "cake.menu.server_unavailable",
                integration.name()
        ));
        this.serverLabel.color(Color.ofArgb(available ? MenuOwoScreen.SERVER_ACCENT : MenuOwoScreen.MUTED_TEXT));
    }

    private @Nullable KeyMapping findConflict(KeyMapping keyMapping) {
        if (keyMapping.isUnbound()) {
            return null;
        }

        var key = keyMapping.saveString();

        for (var mapping : this.minecraft.options.keyMappings) {
            if (mapping != keyMapping && !mapping.isUnbound() && mapping.saveString().equals(key)) {
                return mapping;
            }
        }

        return null;
    }

    private record Binding(ButtonComponent button, LabelComponent conflict) {
    }
}
