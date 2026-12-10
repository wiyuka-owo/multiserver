package com.wiyuka.multiserver.ui;

import com.wiyuka.multiserver.session.ServerSession;
import com.wiyuka.multiserver.session.SessionManager;
import java.util.List;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.gui.screen.multiplayer.MultiplayerScreen;
import net.minecraft.client.gui.screen.world.SelectWorldScreen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;

public final class SessionScreen extends Screen {

    private static final int COLUMNS = 2;
    private static final int CARD_HEIGHT = 64;
    private static final int GAP = 8;
    private static final int TOP = 46;

    private static final int COLOR_TITLE = 0xFFFFFFFF;
    private static final int COLOR_SHORTCUTS = 0xFFAABAC8;
    private static final int COLOR_CARD_BG = 0xDD101B29;
    private static final int COLOR_ACCENT_ACTIVE = 0xFF65D6C5;
    private static final int COLOR_ACCENT_INACTIVE = 0xFF475769;
    private static final int COLOR_TEXT_PRIMARY = 0xFFFFFFFF;
    private static final int COLOR_TEXT_SECONDARY = 0xFF95A8BA;
    private static final int COLOR_TEXT_STATUS = 0xFF65D6C5;
    private static final int COLOR_NOTICE = 0xFFFFCC86;

    private final SessionManager manager;
    private List<ServerSession> displayed = List.of();
    private ServerSession displayedSelection;
    private int left;
    private int cardWidth;
    private int page = -1;
    private int pageSize;
    private int pageCount;
    private int displayedLimit;
    private int slotCount;

    public SessionScreen(SessionManager manager) {
        super(Text.translatable("multiserver.title"));
        this.manager = manager;
    }

    @Override
    protected void init() {
        this.displayed = manager.sessions();
        this.displayedSelection = manager.selected();
        this.displayedLimit = manager.maxSessions();
        this.slotCount = Math.max(displayedLimit, displayed.size());

        calculateLayout();
        if (pageCount > 1) initPageButtons();
        initSlotWidgets();
        initBottomWidgets();
    }

    private void calculateLayout() {
        this.cardWidth = (Math.min(600, width - 32) - GAP) / COLUMNS;
        this.left = (width - cardWidth * COLUMNS - GAP) / 2;
        int rows = Math.max(1, (height - 52 - TOP + GAP) / (CARD_HEIGHT + GAP));
        pageSize = rows * COLUMNS;
        pageCount = (slotCount + pageSize - 1) / pageSize;
        if (page < 0) page = displayedSelection == null ? 0 : Math.max(0, displayed.indexOf(displayedSelection)) / pageSize;
        page = Math.min(page, pageCount - 1);
    }

    private void initPageButtons() {
        addDrawableChild(ButtonWidget.builder(Text.literal("◀"), button -> changePage(-1))
                .dimensions(left, 6, 30, 18).build()).active = page > 0;
        addDrawableChild(ButtonWidget.builder(Text.literal("▶"), button -> changePage(1))
                .dimensions(width - left - 30, 6, 30, 18).build()).active = page + 1 < pageCount;
    }

    private void changePage(int direction) {
        page += direction;
        clearAndInit();
    }

    private int pageEnd() {
        return Math.min((page + 1) * pageSize, slotCount);
    }

    private void initSlotWidgets() {
        for (int i = page * pageSize; i < pageEnd(); i++) {
            int x = cardX(i);
            int y = cardY(i);

            if (i < displayed.size()) {
                initOccupiedSlotWidgets(displayed.get(i), x, y);
            } else {
                initEmptySlotWidget(x, y);
            }
        }
    }

    private void initOccupiedSlotWidgets(ServerSession session, int x, int y) {
        int buttonWidth = (cardWidth - 20) / 2;
        int buttonY = y + 43;
        boolean isSelected = (session == manager.selected());

        Text switchText = Text.translatable(isSelected ? "multiserver.current" : "multiserver.switch");
        ButtonWidget selectButton = ButtonWidget.builder(switchText, button -> {
            int direction = displayed.indexOf(session) > displayed.indexOf(manager.selected()) ? 1 : -1;
            manager.requestSwitch(session, direction);
        }).dimensions(x + 8, buttonY, buttonWidth, 18).build();
        selectButton.active = !isSelected && session.canSwitchTo();
        addDrawableChild(selectButton);

        int disconnectX = x + cardWidth - 8 - buttonWidth;
        addDrawableChild(ButtonWidget.builder(Text.translatable("multiserver.disconnect"), button -> {
            manager.disconnect(session);
            client.setScreen(new SessionScreen(manager));
        }).dimensions(disconnectX, buttonY, buttonWidth, 18).build());
    }

    private void initEmptySlotWidget(int x, int y) {
        int buttonY = y + 43;
        int buttonWidth = (cardWidth - 20) / 2;

        addDrawableChild(ButtonWidget.builder(Text.translatable("menu.singleplayer"),
                        button -> client.setScreen(new SelectWorldScreen(this)))
                .dimensions(x + 8, buttonY, buttonWidth, 18).build());
        addDrawableChild(ButtonWidget.builder(Text.translatable("multiserver.connect"),
                        button -> client.setScreen(new MultiplayerScreen(this)))
                .dimensions(x + cardWidth - 8 - buttonWidth, buttonY, buttonWidth, 18).build());
    }

    private void initBottomWidgets() {
        int bottomY = height - 30;

        addDrawableChild(ButtonWidget.builder(animationLabel(), button -> {
            manager.animation().cycleStyle();
            button.setMessage(animationLabel());
        }).dimensions(width / 2 - 144, bottomY, 140, 20).build());

        addDrawableChild(ButtonWidget.builder(Text.translatable("gui.back"), button -> close())
                .dimensions(width / 2 + 4, bottomY, 140, 20).build());
    }

    @Override
    public void render(DrawContext draw, int mouseX, int mouseY, float delta) {
        Text heading = pageCount == 1 ? title : title.copy().append("  " + (page + 1) + "/" + pageCount);
        draw.drawCenteredTextWithShadow(textRenderer, heading, width / 2, 12, COLOR_TITLE);
        draw.drawCenteredTextWithShadow(textRenderer, Text.translatable("multiserver.shortcuts"), width / 2, 28, COLOR_SHORTCUTS);

        for (int i = page * pageSize; i < pageEnd(); i++) {
            renderSlot(draw, i);
        }

        renderNotice(draw);

        super.render(draw, mouseX, mouseY, delta);
    }

    private void renderSlot(DrawContext draw, int index) {
        int x = cardX(index);
        int y = cardY(index);
        boolean isOccupied = index < displayed.size();
        boolean isActive = isOccupied && displayed.get(index) == manager.selected();

        draw.fill(x, y, x + cardWidth, y + CARD_HEIGHT, COLOR_CARD_BG);
        draw.fill(x, y, x + 3, y + CARD_HEIGHT, isActive ? COLOR_ACCENT_ACTIVE : COLOR_ACCENT_INACTIVE);

        int maxText = cardWidth - 20;
        int textX = x + 10;

        if (isOccupied) {
            ServerSession session = displayed.get(index);

            draw.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(session.server.name, maxText), textX, y + 7, COLOR_TEXT_PRIMARY);

            String address = session.localServer == null ? session.server.address : Text.translatable("menu.singleplayer").getString();
            draw.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(address, maxText), textX, y + 19, COLOR_TEXT_SECONDARY);

            String status = getStatusKey(session, isActive);
            draw.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(Text.translatable(status).getString(), maxText), textX, y + 31, COLOR_TEXT_STATUS);
        } else {
            draw.drawTextWithShadow(textRenderer, Text.translatable("multiserver.empty_slot", index + 1), textX, y + 19, COLOR_TEXT_SECONDARY);
        }
    }

    private String getStatusKey(ServerSession session, boolean isActive) {
        if (!session.joined) {
            return "multiserver.status.connecting";
        }
        return isActive ? "multiserver.status.active" : "multiserver.status.background";
    }

    private void renderNotice(DrawContext draw) {
        if (!manager.notice().getString().isEmpty()) {
            int noticeY = cardY(pageEnd() - 1) + CARD_HEIGHT + 4;
            int noticeWidth = cardWidth * COLUMNS + GAP;
            draw.drawWrappedTextWithShadow(textRenderer, manager.notice(), left, noticeY, noticeWidth, COLOR_NOTICE);
        }
    }

    private Text animationLabel() {
        return Text.translatable("multiserver.animation", Text.translatable(
                manager.animation().style() == SwitchAnimation.Style.GLITCH ? "multiserver.animation.glitch" : "multiserver.animation.fade"));
    }

    private int cardX(int index) {
        return left + index % COLUMNS * (cardWidth + GAP);
    }

    private int cardY(int index) {
        return TOP + (index % pageSize) / COLUMNS * (CARD_HEIGHT + GAP);
    }

    @Override
    public void tick() {
        if (!displayed.equals(manager.sessions()) || displayedSelection != manager.selected() || displayedLimit != manager.maxSessions()) {
            clearAndInit();
        }
    }

    @Override
    public void close() {
        client.setScreen(client.world == null ? new TitleScreen() : null);
    }

    @Override
    public boolean shouldPause() {
        return false;
    }
}
