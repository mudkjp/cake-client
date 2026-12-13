package dev.mudkip.cake.clip;

import net.minecraft.network.chat.Component;

public enum ClipCodec {
    AUTO("auto"),
    H264("h264"),
    HEVC("hevc"),
    AV1("av1"),
    VP9("vp9");

    private final String id;

    ClipCodec(String id) {
        this.id = id;
    }

    public String getId() {
        return this.id;
    }

    public Component getDisplayName() {
        return Component.translatable("cake.setting.replaybuffer.codec." + this.id);
    }
}
