package dev.mudkip.cake.module;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.mojang.blaze3d.platform.InputConstants;
import dev.mudkip.cake.KeybindController;
import dev.mudkip.cake.clip.ClipAudioSource;
import dev.mudkip.cake.clip.ClipCodec;
import dev.mudkip.cake.clip.ClipEncoderPreference;
import dev.mudkip.cake.clip.ClipFps;
import dev.mudkip.cake.clip.ClipRecorder;
import dev.mudkip.cake.clip.ClipResolution;
import dev.mudkip.cake.module.setting.BooleanSetting;
import dev.mudkip.cake.module.setting.EnumSetting;
import dev.mudkip.cake.module.setting.IntSetting;
import net.minecraft.client.KeyMapping;
import org.jspecify.annotations.Nullable;

import java.util.List;

public final class ReplayBufferModule extends ClientModule {
    private final List<Preset> presets;
    private final EnumSetting<ClipCodec> codec;
    private final EnumSetting<ClipFps> fps;
    private final EnumSetting<ClipResolution> resolution;
    private final IntSetting bitrate;
    private final EnumSetting<ClipEncoderPreference> encoder;
    private final EnumSetting<ClipAudioSource> audio;
    private final BooleanSetting microphone;
    private final BooleanSetting adaptive;
    private final IntSetting memory;
    private final ClipRecorder recorder;

    public ReplayBufferModule(ModuleContext context) {
        super(ModuleDefinition.of("replaybuffer", ModuleCategory.MISC), context);
        this.presets = List.of(this.preset("", 30), this.preset("_2", 15), this.preset("_3", 60), this.preset("_4", 180));
        this.audio = this.enumSetting("audio", ClipAudioSource.class, ClipAudioSource::getDisplayName, ClipAudioSource.MINECRAFT);
        this.microphone = this.booleanSetting("microphone", false);
        this.codec = this.enumSetting("codec", ClipCodec.class, ClipCodec::getDisplayName, ClipCodec.AUTO);
        this.encoder = this.enumSetting("encoder", ClipEncoderPreference.class, ClipEncoderPreference::getDisplayName, ClipEncoderPreference.AUTO);
        this.fps = this.enumSetting("fps", ClipFps.class, ClipFps::getDisplayName, ClipFps.FPS60);
        this.resolution = this.enumSetting("resolution", ClipResolution.class, ClipResolution::getDisplayName, ClipResolution.P1080);
        this.bitrate = this.intSetting("bitrate", 1, 100, 5, " Mbps");
        this.adaptive = this.booleanSetting("adaptive", true);
        this.memory = this.intSetting("memory", 64, 1024, 512, " MiB");
        this.recorder = new ClipRecorder(context.client());
    }

    public List<Preset> getPresets() {
        return this.presets;
    }

    public ClipRecorder.@Nullable Status getStatus() {
        return this.recorder.getStatus();
    }

    public void saveClip(Preset preset) {
        this.recorder.save(preset.duration().getValue());
    }

    @Override
    protected void fromJson(JsonObject json) {
        var settings = json.getAsJsonObject("settings");

        if (settings != null && settings.has("audio") && settings.get("audio").isJsonPrimitive()
                && settings.getAsJsonPrimitive("audio").isBoolean()) {
            settings.addProperty("audio", settings.get("audio").getAsBoolean() ? "MINECRAFT" : "OFF");
        }

        if (settings != null && !settings.has("bitrate") && settings.get("target_size") instanceof JsonPrimitive size
                && size.isNumber() && size.getAsInt() > 0) {
            settings.addProperty("bitrate", Math.round(size.getAsDouble() * 8 / 31 - 0.16D));
        }

        super.fromJson(json);
    }

    @Override
    protected void onDisable() {
        this.recorder.stop();
    }

    @Override
    protected void onTick() {
        var duration = 5;

        for (var preset : this.presets) {
            if (!preset.key().isUnbound()) {
                duration = Math.max(duration, preset.duration().getValue());
            }
        }

        var settings = new ClipRecorder.Settings(this.codec.getValue(), this.encoder.getValue(), this.resolution.getValue(),
                this.fps.getValue().getValue(), this.bitrate.getValue());
        this.recorder.tick(settings, duration, this.memory.getValue(), this.adaptive.getValue());
    }

    @Override
    protected void onShutdown() {
        this.recorder.stop();
    }

    @Override
    protected void notifyChanged() {
        super.notifyChanged();

        if (this.recorder != null) {
            this.recorder.audio(this.audio.getValue(), this.microphone.getValue());
        }
    }

    private Preset preset(String suffix, int seconds) {
        var key = new KeyMapping("key.cake.save_clip" + suffix, InputConstants.Type.KEYBOARD,
                suffix.isEmpty() ? InputConstants.KEY_F9 : InputConstants.UNKNOWN.getValue(), KeybindController.getCategory());
        return new Preset(key, this.intSetting("duration" + suffix, 5, 180, seconds, "s"));
    }

    public record Preset(KeyMapping key, IntSetting duration) {
    }
}
