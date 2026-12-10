package com.wiyuka.multiserver.ui;

import java.util.function.Consumer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;

public final class ReplaySaveScreen extends Screen {
    private final Consumer<Boolean> decide;
    public ReplaySaveScreen(String owner, Consumer<Boolean> decide) {
        super(Text.translatable("multiserver.replay.ask", owner));
        this.decide = decide;
    }
    @Override protected void init() {
        int y = height / 2 + 14;
        addDrawableChild(ButtonWidget.builder(Text.translatable("multiserver.replay.save"), b -> decide.accept(true))
                .dimensions(width / 2 - 105, y, 100, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.translatable("multiserver.replay.discard"), b -> decide.accept(false))
                .dimensions(width / 2 + 5, y, 100, 20).build());
    }
    @Override public void render(DrawContext draw, int x, int y, float delta) {
        super.render(draw, x, y, delta);
        draw.drawCenteredTextWithShadow(textRenderer, textRenderer.trimToWidth(title.getString(), width - 16), width / 2, height / 2 - 22, -1);
        draw.drawCenteredTextWithShadow(textRenderer, Text.translatable("multiserver.replay.esc_save"), width / 2, height / 2 - 5, 0xFFBBC4CD);
    }
    @Override public void close() { decide.accept(true); }
    @Override public boolean shouldPause() { return false; }
}
