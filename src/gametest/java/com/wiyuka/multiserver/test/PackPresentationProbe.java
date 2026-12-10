package com.wiyuka.multiserver.test;

import com.wiyuka.multiserver.MultiServerClient;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.screen.Overlay;
import net.minecraft.client.gui.screen.SplashOverlay;
import net.minecraft.server.integrated.IntegratedServer;

/** Passive observations are made on the client thread before Minecraft installs each real splash. */
public final class PackPresentationProbe {
    private static int splashes;

    private PackPresentationProbe() {}

    public static void installed(Overlay overlay) {
        if (overlay instanceof SplashOverlay) splashes++;
    }

    static int count(ClientGameTestContext ctx) { return ctx.computeOnClient(mc -> splashes); }

    static void expectSplashes(ClientGameTestContext ctx, int start, int minimum, String description) {
        int end = count(ctx);
        check(end - start >= minimum, description + " (" + start + " -> " + end + ")");
    }

    static void manual(ClientGameTestContext ctx) {
        ctx.runOnClient(mc -> {
            check(mc.getOverlay() == null, "Manual reload starts without another active overlay");
            mc.reloadResources(); // same entry point as F3+T
            check(mc.getOverlay() instanceof SplashOverlay,
                    "Explicit F3+T reload keeps the ordinary splash");
        });
    }

    /** Exercise the actual ReplayServer -> network -> Flashback replay listener -> vanilla global pack loader path. */
    static void replay(ClientGameTestContext ctx) {
        try (var packs = new TestResourcePacks()) {
            ctx.waitFor(mc -> mc.getNetworkHandler() != null && mc.getOverlay() == null, 8000);
            int start = count(ctx);
            String beforeMarker = ctx.computeOnClient(SessionFeaturesTest::marker);
            var pack = packs.overlay;
            var replay = ctx.computeOnClient(mc -> {
                check(mc.getServer() != null && mc.getServer().getClass().getName().equals("com.moulberry.flashback.playback.ReplayServer"),
                        "Pack fixture is pushed by the actual Flashback replay server");
                return mc.getServer();
            });
            // This is where ReplayGamePacketHandler delivers a resource-pack event from an actual archive.
            replayCall(ctx, replay, "pushRemotePack", new Class<?>[]{UUID.class, String.class, String.class}, pack.id(), pack.url(), pack.hash());
            ctx.waitFor(mc -> mc.getOverlay() == null && SessionFeaturesTest.marker(mc).equals("A-updated"), 8000);
            expectSplashes(ctx, start, 1, "Flashback's native replay pack applies with the vanilla loading screen");
            manual(ctx);
            ctx.waitFor(mc -> mc.getOverlay() == null && SessionFeaturesTest.marker(mc).equals("A-updated"), 8000);
            // Remove only our local HTTP fixture rather than changing any replay/server preferences.
            int beforePop = count(ctx);
            replayCall(ctx, replay, "popRemotePack", new Class<?>[]{UUID.class}, pack.id());
            ctx.waitFor(mc -> mc.getOverlay() == null && SessionFeaturesTest.marker(mc).equals(beforeMarker), 8000);
            expectSplashes(ctx, beforePop, 1, "Replay pack removal restores the original resources through the same native loader");
        } catch (Exception ex) { throw new AssertionError("Native replay pack presentation", ex); }
    }

    private static void replayCall(ClientGameTestContext ctx, IntegratedServer server, String method, Class<?>[] types, Object... args) {
        var work = server.submit(() -> {
            try { server.getClass().getMethod(method, types).invoke(server, args); }
            catch (ReflectiveOperationException ex) { throw new AssertionError(method, ex); }
        });
        ctx.waitFor(mc -> work.isDone(), 1200);
        work.join();
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
        MultiServerClient.LOGGER.info("PASS: {}", message);
    }
}
