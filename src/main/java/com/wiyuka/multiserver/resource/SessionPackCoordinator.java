package com.wiyuka.multiserver.resource;

import com.wiyuka.multiserver.MultiServerClient;
import com.wiyuka.multiserver.mixin.ServerResourcePackLoaderAccessor;
import com.wiyuka.multiserver.session.SessionManager;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.resource.server.ReloadScheduler;

public final class SessionPackCoordinator {
    private final MinecraftClient client;
    private final SessionManager sessions;
    private final ResourceBankCache cache;

    private record Target(SessionResourcePacks owner, List<ReloadScheduler.PackInfo> packs,
                          ReloadScheduler.ReloadContext pending) {
        private static final Target BASE = new Target(null, List.of(), null);

        private static Target of(SessionResourcePacks owner) {
            return new Target(owner, owner.packs(), owner.pending());
        }

        private void applied() {
            if (pending != null) owner.applied(pending);
        }
    }

    private List<ReloadScheduler.PackInfo> loaded = List.of();
    private boolean reloading;

    public SessionPackCoordinator(MinecraftClient client, SessionManager sessions) {
        this.client = client;
        this.sessions = sessions;
        this.cache = new ResourceBankCache(client);
    }

    public ResourceBankCache cache() {
        return cache;
    }

    public void activate(SessionResourcePacks owner) {
        if (!isBusy() && !loaded.equals(owner.packs())) {
            restoreCached(Target.of(owner));
        }
    }

    public void tick() {
        if (isBusy()) {
            return;
        }

        cache.retain(collectLivePacks());

        var selected = sessions.selected();
        Target target = selected != null ? Target.of(selected.resourcePacks) : Target.BASE;

        if (loaded.equals(target.packs())) {
            target.applied();
        } else if (restoreCached(target)) {
            client.worldRenderer.reload();
        } else {
            startReload(target);
        }
    }

    private boolean restoreCached(Target target) {
        if (!cache.activate(loaded, target.packs())) return false;
        loaded = target.packs();
        target.applied();
        return true;
    }

    private boolean isBusy() {
        return reloading || client.getOverlay() != null;
    }

    private Set<List<ReloadScheduler.PackInfo>> collectLivePacks() {
        Set<List<ReloadScheduler.PackInfo>> live = new HashSet<>();
        live.add(List.of());
        for (var session : sessions.sessions()) {
            live.add(session.resourcePacks.packs());
        }
        return live;
    }

    private void startReload(Target target) {
        reloading = true;
        cache.prepareReload(loaded, target.packs());

        var loader = (ServerResourcePackLoaderAccessor) client.getServerResourcePackProvider();
        loader.multiserver$reload(createReloadContext(target));
    }

    private ReloadScheduler.ReloadContext createReloadContext(Target target) {
        SessionResourcePacks owner = target.owner();
        return new ReloadScheduler.ReloadContext() {
            private List<ReloadScheduler.PackInfo> applying = target.packs();

            @Override
            public List<ReloadScheduler.PackInfo> getPacks() {
                return applying;
            }

            @Override
            public void onSuccess() {
                cache.finishedReload(applying);
                loaded = applying;
                reloading = false;
                target.applied();
            }

            @Override
            public void onFailure(boolean force) {
                MultiServerClient.LOGGER.warn("Server resource pack reload failed; restoring the remaining pack stack");
                if (owner != null) {
                    owner.failed(target.pending(), force);
                }
                applying = (owner != null) ? owner.packs() : List.of();
                if (force) {
                    cache.finishedReload();
                    loaded = List.of();
                    reloading = false;
                }
            }
        };
    }
}
