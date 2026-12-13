package dev.mudkip.cake.ui;

import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.util.FormattedCharSequence;
import org.jspecify.annotations.Nullable;

import java.util.IdentityHashMap;

public final class HudTextCache {
    private static final int LIMIT = 128;
    private static final IdentityHashMap<FormattedCharSequence, Line> LINES = new IdentityHashMap<>(LIMIT);

    private HudTextCache() {
    }

    public static void clear() {
        LINES.clear();
    }

    public static Font.@Nullable PreparedText get(Font font, FormattedCharSequence text, float x, float y, int color, boolean shadow) {
        var line = LINES.get(text);

        if (line == null || line.font != font || line.x != x || line.y != y || line.color != color || line.shadow != shadow) {
            return null;
        }

        return line.prepared;
    }

    public static void put(Font font, FormattedCharSequence text, float x, float y, int color, boolean shadow, Font.PreparedText prepared) {
        if (LINES.size() >= LIMIT || text.getClass().getNestHost() != FormattedCharSequence.class) {
            return;
        }

        if (text.accept((index, style, codepoint) -> !style.isObfuscated() && style.getFont() == FontDescription.DEFAULT)) {
            LINES.put(text, new Line(font, x, y, color, shadow, prepared));
        }
    }

    private record Line(Font font, float x, float y, int color, boolean shadow, Font.PreparedText prepared) {
    }
}
