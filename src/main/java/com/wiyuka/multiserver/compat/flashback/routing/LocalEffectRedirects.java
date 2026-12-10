package com.wiyuka.multiserver.compat.flashback.routing;

import java.util.Set;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.slf4j.LoggerFactory;

/**
 * Flashback 0.39.10 injects local (not network) sound/event/predicted-block hooks into Minecraft
 * classes. The callbacks' generated method names vary with the Mixin runtime. Keep their exact
 * logic; change only the read of the recorder in the specified upstream mixin's own callbacks.
 * No native connection, async writer, other mod's callback, or recording/playback control is patched.
 */
public final class LocalEffectRedirects {
    private static final Set<String> OWNERS = Set.of(
            "com.moulberry.flashback.mixin.record.MixinClientLevel",
            "com.moulberry.flashback.mixin.record.MixinLocalPlayer",
            "com.moulberry.flashback.mixin.record.MixinMultiPlayerGameMode");
    private static final String RECORDER = "Lcom/moulberry/flashback/record/Recorder;";
    private static final String ROUTES = "com/wiyuka/multiserver/compat/flashback/routing/FlashbackRoutes";

    private LocalEffectRedirects() {}

    public static void apply(ClassNode target) {
        int changes = 0;
        for (MethodNode method : target.methods) {
            if ((method.access & Opcodes.ACC_STATIC) != 0 || !isRecordingHook(method)) continue;
            for (AbstractInsnNode insn : method.instructions.toArray()) {
                if (!(insn instanceof FieldInsnNode field) || field.getOpcode() != Opcodes.GETSTATIC
                        || !field.owner.equals("com/moulberry/flashback/Flashback")
                        || !field.name.equals("RECORDER") || !field.desc.equals(RECORDER)) continue;
                method.instructions.insertBefore(insn, new VarInsnNode(Opcodes.ALOAD, 0));
                method.instructions.set(insn, new MethodInsnNode(Opcodes.INVOKESTATIC, ROUTES, "local", "(Ljava/lang/Object;)" + RECORDER, false));
                changes++;
            }
        }
        var log = LoggerFactory.getLogger("MultiServer/Flashback");
        if (changes == 0) {
            // Safe degradation: the unmodified hooks see a null global, never another world's recorder.
            log.warn("No local effect recorder reads matched {}. Server packets remain isolated.", target.name);
        } else {
            log.debug("Routed {} Flashback local effect reads in {}", changes, target.name);
        }
    }

    private static boolean isRecordingHook(MethodNode method) {
        if (method.visibleAnnotations == null) return false;
        for (AnnotationNode a : method.visibleAnnotations) {
            if (!a.desc.equals("Lorg/spongepowered/asm/mixin/transformer/meta/MixinMerged;") || a.values == null) continue;
            for (int i = 0; i + 1 < a.values.size(); i += 2) {
                if ("mixin".equals(a.values.get(i)) && OWNERS.contains(a.values.get(i + 1))) return true;
            }
        }
        return false;
    }
}
