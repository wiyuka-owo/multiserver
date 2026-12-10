package com.wiyuka.multiserver.resource;

import com.wiyuka.multiserver.MultiServerClient;
import java.lang.reflect.Field;
import net.fabricmc.loader.api.FabricLoader;

/** ImmediatelyFast chooses glyph atlas dimensions per pack stack, not only per user setting. */
final class PackFontAtlas {
    record State(Object config, Object runtime, boolean configuredResize, int size, boolean resize) {}

    private record Access(Field config, Field runtime, Field configuredResize, Field size, Field resize) {}
    private static final boolean INSTALLED = FabricLoader.getInstance().isModLoaded("immediatelyfast");
    private static final State ABSENT = new State(null, null, false, 0, false);
    private static boolean warned;
    private static final Access ACCESS = bind();

    private static Access bind() {
        if (!INSTALLED) return null;
        // Optional mod: no linkage, bundled jar, or writes to the user's settings file.
        try {
            Class<?> mod = Class.forName("net.raphimc.immediatelyfast.ImmediatelyFast", false,
                    PackFontAtlas.class.getClassLoader());
            Field config = mod.getField("config");
            Field runtime = mod.getField("runtimeConfig");
            return new Access(config, runtime, config.getType().getField("font_atlas_resizing"),
                    config.getType().getField("font_atlas_size"), runtime.getType().getField("font_atlas_resizing"));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            warn(e);
            return null;
        }
    }

    /** null means unsupported/uninitialized, so the caller must do a vanilla reload. */
    static State capture() {
        if (!INSTALLED) return ABSENT;
        if (ACCESS == null) return null;
        try {
            Object config = ACCESS.config.get(null);
            Object runtime = ACCESS.runtime.get(null);
            if (config == null || runtime == null) return null;
            return new State(config, runtime, ACCESS.configuredResize.getBoolean(config),
                    ACCESS.size.getInt(config), ACCESS.resize.getBoolean(runtime));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            warn(e);
            return null;
        }
    }

    static boolean restore(State target, State current) {
        // Never use an atlas baked under different global settings, or override new user settings.
        if (current == null || target == null || target.config != current.config || target.runtime != current.runtime
                || target.configuredResize != current.configuredResize || target.size != current.size) return false;
        if (current.resize == target.resize) return true;
        try {
            ACCESS.resize.setBoolean(current.runtime, target.resize);
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            warn(e);
            return false;
        }
    }

    private static void warn(Throwable error) {
        if (!warned) {
            warned = true;
            MultiServerClient.LOGGER.warn("Cannot snapshot ImmediatelyFast's pack-specific font atlas setting;"
                    + " falling back to a full resource reload ({})", error.getClass().getSimpleName());
        }
    }

    private PackFontAtlas() {}
}
