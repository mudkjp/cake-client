package dev.mudkip.cake;

import com.mojang.blaze3d.platform.InputConstants;
import dev.mudkip.cake.module.ModuleManager;
import dev.mudkip.cake.module.ReplayBufferModule;
import dev.mudkip.cake.profile.PerformanceProfiler;
import dev.mudkip.cake.ui.ModMenuScreen;
import dev.mudkip.cake.ui.ModuleDetailsScreen;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;

public final class KeybindController {
    private static final String LEGACY_LINE_PREFIX = "key_key.cakeclient.";
    private static final String LINE_PREFIX = "key_key.";
    private static final String LEGACY_KEY_NAMESPACE = "key.cakeclient.";
    private static final String KEY_NAMESPACE = "key.cake.";
    private static final Logger LOGGER = LoggerFactory.getLogger(KeybindController.class);
    private static final KeyMapping.Category CATEGORY = KeyMapping.Category.register(
            Identifier.fromNamespaceAndPath("cake", "main")
    );

    private final Minecraft client;
    private final ModuleManager modules;
    private final PerformanceProfiler profiler;
    private final KeyMapping openMenuKey;
    private final KeyMapping saveClipKey;
    private final KeyMapping profileKey;
    private final Map<String, InputConstants.Key> legacyKeybinds;
    private boolean legacyKeybindsMigrated;
    private boolean profileKeyHeld;

    public KeybindController(Minecraft client, ModuleManager modules, PerformanceProfiler profiler) {
        this.client = client;
        this.modules = modules;
        this.profiler = profiler;
        this.legacyKeybinds = new HashMap<>();
        this.openMenuKey = new KeyMapping(
                "key.cake.open_menu",
                InputConstants.Type.KEYBOARD,
                InputConstants.KEY_RSHIFT,
                KeybindController.CATEGORY
        );
        this.saveClipKey = new KeyMapping(
                "key.cake.save_clip",
                InputConstants.Type.KEYBOARD,
                InputConstants.KEY_F9,
                KeybindController.CATEGORY
        );
        this.profileKey = new KeyMapping(
                "key.cake.profile",
                InputConstants.Type.KEYBOARD,
                InputConstants.KEY_F8,
                KeybindController.CATEGORY
        );
        this.readLegacyKeybinds();
    }

    public static KeyMapping.Category getCategory() {
        return KeybindController.CATEGORY;
    }

    public void register() {
        KeyMappingHelper.registerKeyMapping(this.openMenuKey);
        KeyMappingHelper.registerKeyMapping(this.saveClipKey);
        KeyMappingHelper.registerKeyMapping(this.profileKey);

        for (var module : this.modules.getModules()) {
            KeyMappingHelper.registerKeyMapping(module.getKeyMapping());
        }
    }

    public void tick() {
        if (!this.legacyKeybindsMigrated) {
            this.migrateLegacyKeybinds();
            this.resolveProfileKey();
        }

        var toggleProfile = this.profileKey.consumeClick() && !this.profileKeyHeld;
        this.profileKeyHeld = this.profileKey.isDown();
        KeybindController.drainKey(this.profileKey);

        if (this.client.level == null) {
            KeybindController.drainKey(this.openMenuKey);
            KeybindController.drainKey(this.saveClipKey);

            for (var module : this.modules.getModules()) {
                KeybindController.drainKey(module.getKeyMapping());
            }

            return;
        }

        var openedMenu = this.client.gui.screen() == null && this.openMenuKey.consumeClick();

        if (openedMenu) {
            this.client.gui.setScreen(new ModMenuScreen(this.modules));
            return;
        }

        KeybindController.drainKey(this.openMenuKey);

        if (toggleProfile && this.canToggleFromScreen()) {
            if (this.hasProfileConflict()) {
                this.client.showDebugChat(Component.translatable("cake.profile.conflict"));
            } else {
                this.profiler.toggle();
            }
        }

        for (var module : this.modules.getModules()) {
            var keyMapping = module.getKeyMapping();

            if (keyMapping.isUnbound()) {
                KeybindController.drainKey(keyMapping);
                continue;
            }

            if (keyMapping.consumeClick()
                    && module.isAvailable()
                    && this.canToggleFromScreen()) {
                module.setEnabled(!module.isEnabled());
            }
        }

        if (this.saveClipKey.consumeClick() && this.canToggleFromScreen()) {
            var module = this.modules.getModule(ReplayBufferModule.class);

            if (module != null) {
                module.saveClip();
            }
        }
    }

    private void resolveProfileKey() {
        if (!this.profileKey.isDefault() || !this.hasProfileConflict()) {
            return;
        }

        for (var key : new int[] {InputConstants.KEY_F7, InputConstants.KEY_F10, InputConstants.KEY_F12, InputConstants.KEY_INSERT}) {
            this.profileKey.setKey(InputConstants.Type.KEYBOARD.getOrCreate(key));

            if (!this.hasProfileConflict()) {
                break;
            }
        }

        if (this.hasProfileConflict()) {
            this.profileKey.setKey(InputConstants.UNKNOWN);
        }

        KeyMapping.resetMapping();
        this.client.options.save();
        LOGGER.info("Performance profiler key set to {}", this.profileKey.saveString());
    }

    private boolean hasProfileConflict() {
        for (var mapping : this.client.options.keyMappings) {
            if (mapping != this.profileKey && mapping.same(this.profileKey)) {
                return true;
            }
        }

        return false;
    }

    private boolean canToggleFromScreen() {
        var screen = this.client.gui.screen();

        if (screen == null) {
            return true;
        }

        if (screen instanceof ModMenuScreen || screen instanceof ModuleDetailsScreen) {
            return false;
        }

        return !(screen.getFocused() instanceof EditBox);
    }

    private void readLegacyKeybinds() {
        var path = FabricLoader.getInstance().getGameDir().resolve("options.txt");

        if (!Files.exists(path)) {
            return;
        }

        try (var lines = Files.lines(path)) {
            lines.filter(line -> line.startsWith(KeybindController.LEGACY_LINE_PREFIX)).forEach(line -> {
                var separator = line.indexOf(':');

                if (separator < 0) {
                    return;
                }

                var oldName = line.substring(KeybindController.LINE_PREFIX.length(), separator);
                var newName = oldName.replace(KeybindController.LEGACY_KEY_NAMESPACE, KeybindController.KEY_NAMESPACE);

                try {
                    this.legacyKeybinds.put(newName, InputConstants.getKey(line.substring(separator + 1)));
                } catch (Exception exception) {
                    LOGGER.warn("Failed to read legacy keybind {}", line, exception);
                }
            });
        } catch (Exception exception) {
            LOGGER.warn("Failed to read legacy keybinds", exception);
        }
    }

    private void migrateLegacyKeybinds() {
        this.legacyKeybindsMigrated = true;

        if (this.legacyKeybinds.isEmpty()) {
            return;
        }

        var changed = false;

        for (var mapping : this.client.options.keyMappings) {
            var key = this.legacyKeybinds.get(mapping.getName());

            if (key != null) {
                mapping.setKey(key);
                changed = true;
            }
        }

        if (changed) {
            this.client.options.save();
        }

        this.legacyKeybinds.clear();
    }

    private static void drainKey(KeyMapping key) {
        while (key.consumeClick()) {
        }
    }
}
