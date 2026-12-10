package com.wiyuka.multiserver.recording;

import com.wiyuka.multiserver.session.ServerSession;
import net.minecraft.network.listener.PacketListener;
import net.minecraft.network.packet.Packet;

/** The default implementation has no references to Flashback, nor any per-packet allocation. */
public interface SessionRecordings {
    SessionRecordings NONE = new SessionRecordings() {};
    default void joined(ServerSession session) {}
    default void leavingForeground(ServerSession session) {}
    default void closing(ServerSession session, boolean manual) {}
    default void tick() {}
    default void modeChanged() {}
    default void packet(Packet<?> packet, PacketListener listener) {}
    default void stop() {}
}
