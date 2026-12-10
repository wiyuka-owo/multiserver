package com.wiyuka.multiserver.resource;

import com.mojang.blaze3d.systems.RenderSystem;
import com.wiyuka.multiserver.MultiServerClient;
import com.wiyuka.multiserver.mixin.FabricModelsAccessor;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.Font;
import net.minecraft.client.font.FontFilterType;
import net.minecraft.client.font.FontManager;
import net.minecraft.client.font.FontStorage;
import net.minecraft.client.font.GlyphAtlasTexture;
import net.minecraft.client.gl.CompiledShader;
import net.minecraft.client.gl.CompiledShaderPipeline;
import net.minecraft.client.gl.GlBackend;
import net.minecraft.client.gl.ShaderLoader;
import net.minecraft.client.gl.ShaderProgram;
import net.minecraft.client.render.SkyRendering;
import net.minecraft.client.resource.language.I18n;
import net.minecraft.client.resource.language.TranslationStorage;
import net.minecraft.client.resource.server.ReloadScheduler;
import net.minecraft.client.sound.SoundLoader;
import net.minecraft.client.texture.AbstractTexture;
import net.minecraft.client.texture.AtlasManager;
import net.minecraft.client.texture.MissingSprite;
import net.minecraft.client.texture.ReloadableTexture;
import net.minecraft.client.texture.SpriteAtlasTexture;
import net.minecraft.client.texture.TextureManager;
import net.minecraft.client.texture.TextureTickListener;
import net.minecraft.resource.LifecycledResourceManager;
import net.minecraft.resource.LifecycledResourceManagerImpl;
import net.minecraft.resource.ReloadableResourceManagerImpl;
import net.minecraft.resource.ResourcePackProvider;
import net.minecraft.resource.ResourceType;
import net.minecraft.util.Identifier;
import net.minecraft.util.Language;
import net.minecraft.world.biome.DryFoliageColors;
import net.minecraft.world.biome.FoliageColors;
import net.minecraft.world.biome.GrassColors;

public final class ResourceBankCache implements AutoCloseable {
    private final MinecraftClient client;
    private final Map<List<ReloadScheduler.PackInfo>, Bank> banks = new LinkedHashMap<>();

    private List<ReloadScheduler.PackInfo> preparingFrom;
    private ResourcePackProvider previousProvider;
    private boolean preparing;
    private boolean invalidationPending;
    private boolean holdingOutgoingFonts;
    private boolean skipNextCapture;
    private Set<FontFilterType> fontFilters;
    private AtlasManager preparedAtlas;

    private long reloadCount;

    ResourceBankCache(MinecraftClient client) {
        this.client = client;
    }

    public long reloadCount() {
        return reloadCount;
    }

    public int size() {
        return banks.size();
    }

    public boolean isPreparing() {
        return preparing;
    }

    void finishedReload() {
        preparing = false;
        holdingOutgoingFonts = false;
        preparedAtlas = null;
        if (invalidationPending) {
            invalidationPending = false;
            invalidate("font filters changed during reload");
        }
    }

    void finishedReload(List<ReloadScheduler.PackInfo> current) {
        finishedReload();
        Bank superseded = banks.remove(current);
        if (superseded != null) superseded.close();
    }

    public void observeFontFilters(Set<FontFilterType> active) {
        if (active.equals(fontFilters)) return;
        boolean hadBaseline = fontFilters != null;
        fontFilters = Set.copyOf(active);
        if (!hadBaseline && banks.isEmpty()) return;

        if (preparing) invalidationPending = true;
        else invalidate("font filters changed");
    }

    public boolean holdingOutgoingFonts() {
        return holdingOutgoingFonts;
    }

    private static String key(List<ReloadScheduler.PackInfo> stack) {
        // Correlate events (including equal UUIDs with distinct downloads) without logging paths, URLs or UUIDs.
        return stack.isEmpty() ? "base" : stack.size() + "@" + Integer.toUnsignedString(stack.hashCode(), 16);
    }

    void prepareReload(List<ReloadScheduler.PackInfo> current, List<ReloadScheduler.PackInfo> desired) {
        MultiServerClient.LOGGER.info("Resource bank miss: {} -> {} ({} inactive banks); starting full reload",
                key(current), key(desired), banks.size());
        preparingFrom = current;
        previousProvider = client.getServerResourcePackProvider().packProvider;
    }

    public void beforeReload() {
        reloadCount++;
        // 原版会重试失败的重载，此时保留的资源可能还在显示
        if (preparing) return;
        if (preparingFrom == null) {
            finishedReload();
            String caller = StackWalker.getInstance().walk(frames -> frames.skip(2).limit(6)
                    .map(f -> f.getClassName() + "#" + f.getMethodName()).collect(Collectors.joining(" <- ")));
            MultiServerClient.LOGGER.info("External client resource reload (evicting {} inactive banks): {}", banks.size(), caller);
            close();
            return;
        }

        List<ReloadScheduler.PackInfo> previous = preparingFrom;
        preparingFrom = null;
        PackFontAtlas.State atlasState = PackFontAtlas.capture();
        if (skipNextCapture || atlasState == null) {
            skipNextCapture = false;
            previousProvider = null;
            invalidate("font atlas state unavailable or global settings changed");
            return;
        }

        ResourcePackProvider nextProvider = client.getServerResourcePackProvider().packProvider;
        client.getServerResourcePackProvider().packProvider = previousProvider;
        banks.put(previous, capture(atlasState));
        client.getServerResourcePackProvider().packProvider = nextProvider;
        previousProvider = null;

        preparing = true;
        holdingOutgoingFonts = true;
        MultiServerClient.LOGGER.debug("Retained outgoing resource bank {} ({} inactive banks)", key(previous), banks.size());
        resources().activeManager = new LifecycledResourceManagerImpl(ResourceType.CLIENT_RESOURCES, List.of());
    }

    boolean activate(List<ReloadScheduler.PackInfo> current, List<ReloadScheduler.PackInfo> desired) {
        Bank target = banks.get(desired);
        if (target == null) return false;

        var currentAtlas = PackFontAtlas.capture();
        // Capture with the outgoing pack's state before restoring the target's pack-local flag.
        // If that flag cannot safely be restored, keep the active resources live and use vanilla.
        Bank outgoing = currentAtlas != null ? capture(currentAtlas) : null;
        if (outgoing == null || !PackFontAtlas.restore(target.fontAtlas, currentAtlas)) {
            // Do not close outgoing: it is an unpublished view of the still-active resources.
            skipNextCapture = true;
            invalidate("global font atlas settings changed or state unavailable");
            return false;
        }
        banks.remove(desired);
        banks.put(current, outgoing);
        client.getSoundManager().stopAll();
        soundLoader().close();
        target.restore();

        client.getBlockRenderManager().reload(client.getResourceManager());
        ResourceCompatibility.restored();
        client.worldRenderer.getCloudRenderer().scheduleTerrainUpdate();
        if (client.world != null) {
            client.world.reloadColor();
        }

        MultiServerClient.LOGGER.info("Restored cached resources {} -> {} ({} inactive banks)", key(current), key(desired), banks.size());
        return true;
    }

    void retain(Set<List<ReloadScheduler.PackInfo>> live) {
        banks.entrySet().removeIf(entry -> {
            if (live.contains(entry.getKey())) {
                return false;
            }
            MultiServerClient.LOGGER.info("Evicting resource bank {}: pack stack no longer belongs to a live session", key(entry.getKey()));
            entry.getValue().close();
            return true;
        });
    }

    @Override
    public void close() {
        banks.values().forEach(Bank::close);
        banks.clear();
    }

    private void invalidate(String reason) {
        if (!banks.isEmpty()) MultiServerClient.LOGGER.info("Invalidating {} inactive resource banks: {}", banks.size(), reason);
        close();
    }

    public void prepareAtlases(Runnable prepare) {
        TextureManager temporary = new TextureManager(client.getResourceManager());
        preparedAtlas = new AtlasManager(temporary, client.options.getMipmapLevels().getValue());
        temporary.destroyTexture(MissingSprite.getMissingSpriteId());

        AtlasManager atlas = client.getAtlasManager();
        var textures = new HashMap<>(atlas.entriesByTextureId);
        var definitions = new HashMap<>(atlas.entriesByDefinitionId);

        replaceContents(atlas.entriesByTextureId, preparedAtlas.entriesByTextureId);
        replaceContents(atlas.entriesByDefinitionId, preparedAtlas.entriesByDefinitionId);
        try {
            prepare.run();
        } finally {
            replaceContents(atlas.entriesByTextureId, textures);
            replaceContents(atlas.entriesByDefinitionId, definitions);
        }
    }

    public void uploadAtlases() {
        if (preparedAtlas == null) {
            return;
        }
        preparedAtlas.acceptAtlasTextures((id, atlas) -> installTexture(atlas.getId(), atlas));
        replaceContents(client.getAtlasManager().entriesByTextureId, preparedAtlas.entriesByTextureId);
        replaceContents(client.getAtlasManager().entriesByDefinitionId, preparedAtlas.entriesByDefinitionId);
        preparedAtlas = null;
    }

    public void installTexture(Identifier id, AbstractTexture texture) {
        AbstractTexture old = textures().put(id, texture);
        tickers().remove(old);
        if (texture instanceof TextureTickListener ticker) {
            tickers().add(ticker);
        }
    }

    public void detachFonts() {
        holdingOutgoingFonts = false;
        fonts().fonts.clear();
        fonts().fontStorages.clear();
        fonts().spriteGlyphs.clear();
        textures().entrySet().removeIf(entry ->
                entry.getValue() instanceof GlyphAtlasTexture && bankTexture(entry.getKey(), entry.getValue()));
        clearFontLookup();
    }

    public void detachShaders() {
        ShaderLoader loader = client.getShaderLoader();
        loader.cache = loader.new Cache(ShaderLoader.Definitions.EMPTY);
        backend().pipelineCompileCache.clear();
        backend().shaderCompileCache.clear();
    }

    public void detachSky() {
        client.worldRenderer.skyRendering = null;
    }

    private Bank capture(PackFontAtlas.State atlasState) {
        Bank bank = new Bank(atlasState);
        captureCoreAndAtlases(bank);
        captureModelsAndRenderers(bank);
        captureLanguagesAndColors(bank);
        captureShadersAndWorld(bank);
        return bank;
    }

    private void captureCoreAndAtlases(Bank bank) {
        var resources = resources();
        var packs = client.getServerResourcePackProvider();
        bank.ref(resources.activeManager, saved -> resources.activeManager = saved);
        bank.ref(packs.packProvider, saved -> packs.packProvider = saved);

        var atlas = client.getAtlasManager();
        bank.contents(atlas.entriesByTextureId);
        bank.contents(atlas.entriesByDefinitionId);
        bank.ref(atlas.sprites, saved -> atlas.sprites = saved);

        bank.contents(fonts().fonts);
        bank.contents(fonts().fontStorages);
        bank.contents(fonts().spriteGlyphs);
    }

    private void captureModelsAndRenderers(Bank bank) {
        var models = client.getBakedModelManager();
        bank.ref(models.bakedItemModels, saved -> models.bakedItemModels = saved);
        bank.ref(models.itemProperties, saved -> models.itemProperties = saved);
        bank.ref(models.entityModels, saved -> models.entityModels = saved);
        bank.ref(models.blockEntityModels, saved -> models.blockEntityModels = saved);
        bank.ref(models.missingModels, saved -> models.missingModels = saved);
        bank.ref(models.modelGroups, saved -> models.modelGroups = saved);

        var fabricModels = (FabricModelsAccessor) models;
        bank.ref(fabricModels.multiserver$getExtraModels(), fabricModels::multiserver$setExtraModels);

        var blocks = models.getBlockModels();
        bank.ref(blocks.models, saved -> blocks.models = saved);

        var blockRenderer = client.getBlockRenderManager();
        bank.ref(blockRenderer.fluidRenderer, saved -> blockRenderer.fluidRenderer = saved);

        var entities = client.getEntityRenderDispatcher();
        bank.ref(entities.renderers, saved -> entities.renderers = saved);
        bank.ref(entities.playerRenderers, saved -> entities.playerRenderers = saved);
        bank.ref(entities.mannequinRenderers, saved -> entities.mannequinRenderers = saved);

        var blockEntities = client.getBlockEntityRenderDispatcher();
        bank.ref(blockEntities.renderers, saved -> blockEntities.renderers = saved);

        var equipment = entities.equipmentModelLoader;
        bank.ref(equipment.models, saved -> equipment.models = saved);

        client.particleSpriteManager.spriteAwareParticleFactories.values()
                .forEach(provider -> bank.ref(provider.sprites, saved -> provider.sprites = saved));
    }

    private void captureLanguagesAndColors(Bank bank) {
        var languages = client.getLanguageManager();
        bank.ref(languages.languageDefs, saved -> languages.languageDefs = saved);
        bank.ref(I18n.language, saved -> I18n.language = saved);

        bank.ref(GrassColors.colorMap, saved -> GrassColors.colorMap = saved);
        bank.ref(FoliageColors.colorMap, saved -> FoliageColors.colorMap = saved);
        bank.ref(DryFoliageColors.colorMap, saved -> DryFoliageColors.colorMap = saved);

        bank.contents(client.getSoundManager().sounds);
        bank.contents(client.getSoundManager().soundResources);
    }

    private void captureShadersAndWorld(Bank bank) {
        var shaders = client.getShaderLoader();
        bank.ref(shaders.cache, saved -> shaders.cache = saved);
        bank.contents(backend().pipelineCompileCache);
        bank.contents(backend().shaderCompileCache);

        bank.ref(client.worldRenderer.skyRendering, saved -> client.worldRenderer.skyRendering = saved);

        var clouds = client.worldRenderer.getCloudRenderer();
        bank.ref(clouds.cells, saved -> clouds.cells = saved);

        var waypoints = client.getWaypointStyleAssetManager();
        bank.ref(waypoints.registry, saved -> waypoints.registry = saved);

        var splashes = client.getSplashTextLoader();
        bank.ref(splashes.splashTexts, saved -> splashes.splashTexts = saved);
    }

    private static boolean bankTexture(Identifier id, AbstractTexture texture) {
        // 缺失字形、皮肤、地图、光照贴图等动态纹理不入库，保持共享
        return texture instanceof ReloadableTexture
                || texture instanceof SpriteAtlasTexture
                || (texture instanceof GlyphAtlasTexture && !id.getPath().startsWith("missing/"));
    }

    private Map<Identifier, AbstractTexture> captureTextures() {
        Map<Identifier, AbstractTexture> saved = new HashMap<>();
        textures().forEach((id, texture) -> {
            if (bankTexture(id, texture)) {
                saved.put(id, texture);
            }
        });
        return saved;
    }

    private void installTextures(Map<Identifier, AbstractTexture> saved) {
        textures().entrySet().removeIf(entry -> bankTexture(entry.getKey(), entry.getValue()));
        textures().putAll(saved);
        tickers().clear();
        textures().values().forEach(texture -> {
            if (texture instanceof TextureTickListener ticker) {
                tickers().add(ticker);
            }
        });
    }

    private void clearFontLookup() {
        fonts().anyFonts.clear();
        fonts().advanceValidatedFonts.clear();
    }

    private static <K, V> void replaceContents(Map<K, V> target, Map<K, V> saved) {
        target.clear();
        target.putAll(saved);
    }

    private ReloadableResourceManagerImpl resources() {
        return (ReloadableResourceManagerImpl) client.getResourceManager();
    }

    private GlBackend backend() {
        return (GlBackend) RenderSystem.getDevice();
    }

    private FontManager fonts() {
        return client.fontManager;
    }

    private Map<Identifier, AbstractTexture> textures() {
        return client.getTextureManager().textures;
    }

    private Set<TextureTickListener> tickers() {
        return client.getTextureManager().tickListeners;
    }

    private SoundLoader soundLoader() {
        return client.getSoundManager().soundSystem.soundLoader;
    }

    private static void closeResource(AutoCloseable resource) {
        try {
            resource.close();
        } catch (Exception exception) {
            MultiServerClient.LOGGER.warn("Could not release cached resource {}", resource, exception);
        }
    }

    private final class Bank implements AutoCloseable {
        private final PackFontAtlas.State fontAtlas;
        private final List<Runnable> restoreActions = new ArrayList<>();
        private final Map<Identifier, AbstractTexture> textureState = captureTextures();
        private final List<FontStorage> storages = new ArrayList<>(fonts().fontStorages.values());
        private final List<Font> providers = new ArrayList<>(fonts().fonts);
        private final LifecycledResourceManager resources = resources().activeManager;
        private final ShaderLoader.Cache shaderCache = client.getShaderLoader().cache;
        private final Set<CompiledShaderPipeline> pipelines = new HashSet<>(backend().pipelineCompileCache.values());
        private final Set<CompiledShader> shaders = new HashSet<>(backend().shaderCompileCache.values());
        private final SkyRendering sky = client.worldRenderer.skyRendering;
        private final Language language = Language.getInstance();

        private Bank(PackFontAtlas.State fontAtlas) {
            this.fontAtlas = fontAtlas;
        }

        <T> void ref(T value, Consumer<T> setter) {
            restoreActions.add(() -> setter.accept(value));
        }

        <K, V> void contents(Map<K, V> map) {
            Map<K, V> copy = new HashMap<>(map);
            restoreActions.add(() -> replaceContents(map, copy));
        }

        <T> void contents(Collection<T> collection) {
            List<T> copy = new ArrayList<>(collection);
            restoreActions.add(() -> {
                collection.clear();
                collection.addAll(copy);
            });
        }

        void restore() {
            restoreActions.forEach(Runnable::run);
            installTextures(textureState);
            clearFontLookup();
            Language.setInstance(language);
            client.getLanguageManager().reloadCallback.accept((TranslationStorage) language);
        }

        @Override
        public void close() {
            // GlyphBaker 按 id 经 TextureManager 释放
            Map<Identifier, AbstractTexture> active = captureTextures();
            installTextures(textureState);
            try {
                storages.forEach(ResourceBankCache::closeResource);
                providers.forEach(ResourceBankCache::closeResource);

                for (AbstractTexture texture : new HashSet<>(textureState.values())) {
                    if (texture instanceof GlyphAtlasTexture) {
                        continue; // 由 FontStorage 关闭
                    }
                    closeResource(texture);
                    if (texture instanceof SpriteAtlasTexture atlas) {
                        closeResource(atlas::clear);
                    }
                }

                closeResource(shaderCache);

                for (CompiledShaderPipeline pipeline : pipelines) {
                    if (pipeline.program() != ShaderProgram.INVALID) {
                        closeResource(pipeline.program());
                    }
                }

                for (CompiledShader shader : shaders) {
                    if (shader != CompiledShader.INVALID_SHADER) {
                        closeResource(shader);
                    }
                }

                if (sky != null) {
                    closeResource(sky);
                }

                closeResource(resources);
            } finally {
                installTextures(active);
            }
        }
    }
}
