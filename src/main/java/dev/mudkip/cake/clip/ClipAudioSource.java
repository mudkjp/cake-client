package dev.mudkip.cake.clip;

import net.minecraft.network.chat.Component;

import java.util.Locale;

public enum ClipAudioSource {
    MINECRAFT, OFF, DESKTOP;

    public Component getDisplayName() {
        return Component.translatable("cake.setting.replaybuffer.audio." + this.name().toLowerCase(Locale.ROOT));
    }
}
