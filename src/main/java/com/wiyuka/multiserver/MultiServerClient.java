package com.wiyuka.multiserver;

import com.wiyuka.multiserver.session.SessionManager;
import com.wiyuka.multiserver.ui.SessionScreen;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.GameMenuScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.option.KeybindsScreen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.input.KeyInput;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class MultiServerClient implements ClientModInitializer {
    public static final String MOD_ID = "multiserver";
    public static final Logger LOGGER = LoggerFactory.getLogger("MultiServer");
    private static SessionManager manager;
    private static KeyBinding openSessions;

    @Override
    public void onInitializeClient() {
        int limit = MultiServerConfig.loadMaxSessions(MultiServerConfig.file());
        manager = new SessionManager(MinecraftClient.getInstance(), limit);
        manager.initializeRecordings(MultiServerConfig.loadRecordingMode(MultiServerConfig.file()));
        registerKeyBindings();
        registerLifecycleEvents();
        registerRendering();
    }

    private void registerKeyBindings() {
        openSessions = KeyBindingHelper.registerKeyBinding(new KeyBinding("key.multiserver.sessions", GLFW.GLFW_KEY_F6,
                KeyBinding.Category.create(id("controls"))));
    }

    private void registerLifecycleEvents() {
        ClientTickEvents.END_CLIENT_TICK.register(client -> manager.tick());
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> manager.stop());
    }

    private void registerRendering() {
        HudElementRegistry.addLast(id("transition"), (draw, counter) -> {
            if (MinecraftClient.getInstance().currentScreen == null) {
                manager.animation().render(draw);
            }
        });
        ScreenEvents.AFTER_INIT.register(this::initializeScreen);
    }

    private void initializeScreen(MinecraftClient client, Screen screen, int width, int height) {
        ScreenEvents.afterRender(screen).register((current, draw, x, y, delta) -> manager.animation().render(draw));
        if (screen instanceof GameMenuScreen) {
            Screens.getButtons(screen).add(ButtonWidget.builder(Text.translatable("multiserver.title"),
                    button -> manager.openScreen()).dimensions(width - 108, 8, 100, 20).build());
        }
    }

    public static Identifier id(String path) { return Identifier.of(MOD_ID, path); }
    public static SessionManager manager() { return manager; }
    public static boolean inBackground() { return manager.isBackground(); }

    public static boolean handleKey(long window, int action, KeyInput key) {
        if (action == GLFW.GLFW_RELEASE) return false;
        MinecraftClient client = MinecraftClient.getInstance();
        if (window != client.getWindow().getHandle() || client.getOverlay() != null || client.currentScreen instanceof KeybindsScreen) return false;
        if ((key.modifiers() & GLFW.GLFW_MOD_ALT) != 0 && (key.key() == GLFW.GLFW_KEY_LEFT || key.key() == GLFW.GLFW_KEY_RIGHT)) {
            if (action == GLFW.GLFW_PRESS) manager.cycle(key.key() == GLFW.GLFW_KEY_LEFT ? -1 : 1);
            return true;
        }
        if (openSessions.matchesKey(key)) {
            if (action == GLFW.GLFW_PRESS) {
                toggleSessionScreen(client);
            }
            return true;
        }
        return false;
    }

    private static void toggleSessionScreen(MinecraftClient client) {
        if (client.currentScreen instanceof SessionScreen screen) {
            screen.close();
        } else {
            manager.openScreen();
        }
    }
}
