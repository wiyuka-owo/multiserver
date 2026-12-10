package com.wiyuka.multiserver.ui;

import com.wiyuka.multiserver.MultiServerClient;
import com.wiyuka.multiserver.MultiServerConfig;
import com.wiyuka.multiserver.recording.RecordingMode;
import java.io.IOException;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.tooltip.Tooltip;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.screen.ScreenTexts;
import net.minecraft.text.Text;

public final class SessionSettingsScreen extends Screen {
    private final Screen parent;
    private String draft;
    private TextFieldWidget field;
    private ButtonWidget done;
    private boolean saveFailed;
    private RecordingMode mode;

    public SessionSettingsScreen(Screen parent) {
        super(Text.translatable("multiserver.settings.title"));
        this.parent = parent;
        this.draft = Integer.toString(MultiServerClient.manager().maxSessions());
        this.mode = MultiServerClient.manager().recordingMode();
    }

    @Override
    protected void init() {
        int x = width / 2, y = height / 2 - 50;
        field = new TextFieldWidget(textRenderer, x - 48, y, 96, 20, Text.translatable("multiserver.settings.limit"));
        field.setMaxLength(6);
        field.setTextPredicate(s -> s.chars().allMatch(c -> c >= '0' && c <= '9'));
        field.setText(draft);
        addDrawableChild(field);
        addDrawableChild(ButtonWidget.builder(Text.translatable("controls.reset"), b -> field.setText(Integer.toString(MultiServerConfig.DEFAULT)))
                .dimensions(x + 54, y, 50, 20).build());
        var recording = addDrawableChild(ButtonWidget.builder(modeLabel(), b -> {
            mode = mode.next();
            b.setMessage(modeLabel());
            b.setTooltip(Tooltip.of(modeHelp()));
        }).dimensions(x - 104, y + 51, 208, 20).build());
        recording.setTooltip(Tooltip.of(modeHelp()));
        done = addDrawableChild(ButtonWidget.builder(ScreenTexts.DONE, b -> save()).dimensions(x - 104, y + 128, 100, 20).build());
        addDrawableChild(ButtonWidget.builder(ScreenTexts.CANCEL, b -> close()).dimensions(x + 4, y + 128, 100, 20).build());
        done.active = MultiServerConfig.valid(value());
        field.setChangedListener(s -> {
            draft = s;
            saveFailed = false;
            done.active = MultiServerConfig.valid(value());
        });
        setInitialFocus(field);
    }

    private int value() {
        return draft.isEmpty() ? 0 : Integer.parseInt(draft);
    }

    private Text modeLabel() { return Text.translatable("multiserver.replay.mode", Text.translatable("multiserver.replay." + mode.id())); }
    private Text modeHelp() { return Text.translatable("multiserver.replay.help." + mode.id()); }

    private void save() {
        int limit = value();
        if (!MultiServerConfig.valid(limit)) return;
        try {
            MultiServerConfig.save(MultiServerConfig.file(), limit, mode);
            MultiServerClient.manager().setMaxSessions(limit);
            MultiServerClient.manager().setRecordingMode(mode);
            close();
        } catch (IOException ex) {
            saveFailed = true;
            MultiServerClient.LOGGER.warn("Could not save MultiServer settings", ex);
        }
    }

    @Override
    public void render(DrawContext draw, int mouseX, int mouseY, float delta) {
        super.render(draw, mouseX, mouseY, delta);
        int x = width / 2, y = height / 2 - 50;
        draw.drawCenteredTextWithShadow(textRenderer, title, x, y - 43, 0xFFFFFFFF);
        draw.drawCenteredTextWithShadow(textRenderer, Text.translatable("multiserver.settings.limit"), x, y - 15, 0xFFFFFFFF);
        draw.drawWrappedTextWithShadow(textRenderer, Text.translatable("multiserver.settings.help"), x - 104, y + 24, 208, 0xFFB0BBC4);
        draw.drawWrappedTextWithShadow(textRenderer, modeHelp(), x - 104, y + 76, 208, 0xFFB0BBC4);
        if (saveFailed || !done.active) {
            draw.drawWrappedTextWithShadow(textRenderer, Text.translatable(saveFailed ? "multiserver.settings.write_error" : "multiserver.settings.range"),
                    x - 104, y + 108, 208, 0xFFFFA591);
        }
    }

    @Override
    public void close() {
        client.setScreen(parent);
    }

    @Override
    public boolean shouldPause() {
        return false;
    }
}
