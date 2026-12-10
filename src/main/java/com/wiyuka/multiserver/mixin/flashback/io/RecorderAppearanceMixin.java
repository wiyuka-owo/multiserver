package com.wiyuka.multiserver.mixin.flashback.io;

import com.moulberry.flashback.record.Recorder;
import com.wiyuka.multiserver.compat.flashback.io.SessionRecorder;
import java.util.List;
import net.minecraft.network.listener.ClientPlayPacketListener;
import net.minecraft.network.packet.Packet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(value = Recorder.class, remap = false)
abstract class RecorderAppearanceMixin {
    @ModifyArg(method = "writeLocalData", index = 1, at = @At(value = "INVOKE",
            target = "Lcom/moulberry/flashback/io/AsyncReplaySaver;writeGamePackets", remap = false), remap = false)
    private List<Packet<? super ClientPlayPacketListener>> multiserver$recordOwnerLayers(
            List<Packet<? super ClientPlayPacketListener>> packets) {
        if ((Object) this instanceof SessionRecorder managed) managed.appendAppearanceChange(packets);
        return packets;
    }
}
