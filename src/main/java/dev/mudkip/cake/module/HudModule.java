package dev.mudkip.cake.module;

import net.minecraft.network.chat.Component;

import java.util.List;

public abstract class HudModule extends ClientModule {
    private String cachedText;
    private List<Component> cachedLines;

    protected HudModule(ModuleDefinition definition, ModuleContext context) {
        super(definition, context);
        this.cachedText = "";
        this.cachedLines = List.of();
    }

    public abstract String getText();

    public List<Component> getLines() {
        var text = this.getText();

        if (!text.equals(this.cachedText)) {
            this.cachedLines = text.lines().filter(line -> !line.isEmpty()).<Component>map(Component::literal).toList();
            this.cachedText = text;
        }

        return this.cachedLines;
    }
}
