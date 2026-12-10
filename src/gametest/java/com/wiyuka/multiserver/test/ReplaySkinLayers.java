package com.wiyuka.multiserver.test;

import com.wiyuka.multiserver.MultiServerClient;
import com.wiyuka.multiserver.session.ServerSession;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.render.entity.state.PlayerEntityRenderState;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.Entity;
import net.minecraft.entity.PlayerLikeEntity;
import net.minecraft.entity.data.DataTracker;
import net.minecraft.entity.data.TrackedData;
import net.minecraft.entity.player.PlayerModelPart;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.packet.PlayPackets;
import net.minecraft.network.packet.s2c.play.EntitySpawnS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityTrackerUpdateS2CPacket;
import net.minecraft.network.packet.s2c.play.PlayerListS2CPacket;
import net.minecraft.network.state.PlayStateFactories;
import net.minecraft.registry.DynamicRegistryManager;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

/** Vanilla protocol, entity tracker and renderer oracles; independent of MultiServer's recording implementation. */
final class ReplaySkinLayers {
    static final int ALPHA = mask(PlayerModelPart.HAT, PlayerModelPart.LEFT_SLEEVE, PlayerModelPart.RIGHT_PANTS_LEG);
    static final int BRAVO = mask(PlayerModelPart.JACKET, PlayerModelPart.RIGHT_SLEEVE, PlayerModelPart.CAPE);
    static final int PEER = mask(PlayerModelPart.LEFT_PANTS_LEG, PlayerModelPart.JACKET);
    static final UUID PEER_UUID = UUID.fromString("a811f890-21fe-4bf2-af9d-7cba99da45d0");
    static final int PEER_ID = 48123;

    // Obtain the native registered tracker (including its ID), not a version-dependent hardcoded slot.
    private static final class TrackerKey extends PlayerLikeEntity {
        private TrackerKey(World world) { super(EntityType.PLAYER, world); }
        static TrackedData<Byte> key() { return PLAYER_MODE_CUSTOMIZATION_ID; }
    }

    private static int mask(PlayerModelPart... parts) {
        int result = 0;
        for (var part : parts) result |= part.getBitFlag();
        return result;
    }

    static void options(MinecraftClient client, int mask) {
        for (var part : PlayerModelPart.values()) client.options.setPlayerModelPart(part, (mask & part.getBitFlag()) != 0);
        client.options.sendClientSettings();
    }

    static int tracked(PlayerLikeEntity player) { return Byte.toUnsignedInt(player.getDataTracker().get(TrackerKey.key())); }

    static String describe(MinecraftClient mc, Entity entity) {
        if (!(entity instanceof PlayerLikeEntity player)) return entity == null ? "absent" : entity.getType().toString();
        return tracked(player) + (mc != null && player instanceof AbstractClientPlayerEntity visible ? "/" + rendered(mc, visible) : "");
    }

    static void serverMask(MinecraftClient mc, ServerSession owner, int id, int value) {
        mc.getPacketApplyBatcher().add(owner.state.player.networkHandler, new EntityTrackerUpdateS2CPacket(id,
                List.of(DataTracker.SerializedEntry.of(TrackerKey.key(), (byte) value))));
    }

    static int rendered(MinecraftClient mc, AbstractClientPlayerEntity player) {
        var renderer = mc.getEntityRenderDispatcher().getPlayerRenderer(player);
        PlayerEntityRenderState state = renderer.createRenderState();
        renderer.updateRenderState(player, state, 1.0f);
        return (state.hatVisible ? PlayerModelPart.HAT.getBitFlag() : 0)
                | (state.jacketVisible ? PlayerModelPart.JACKET.getBitFlag() : 0)
                | (state.capeVisible ? PlayerModelPart.CAPE.getBitFlag() : 0)
                | (state.leftSleeveVisible ? PlayerModelPart.LEFT_SLEEVE.getBitFlag() : 0)
                | (state.rightSleeveVisible ? PlayerModelPart.RIGHT_SLEEVE.getBitFlag() : 0)
                | (state.leftPantsLegVisible ? PlayerModelPart.LEFT_PANTS_LEG.getBitFlag() : 0)
                | (state.rightPantsLegVisible ? PlayerModelPart.RIGHT_PANTS_LEG.getBitFlag() : 0);
    }

    /** A deterministic second player, not an armor stand/mannequin. Pass ordinary S2C packets
     * through the same queued apply/record/playback path as the real fixture servers. */
    static void addPeer(MinecraftClient mc, ServerSession owner) {
        var listener = owner.state.player.networkHandler;
        var buf = new RegistryByteBuf(Unpooled.buffer(), listener.getRegistryManager());
        PlayerListS2CPacket list;
        try {
            buf.writeEnumSet(EnumSet.of(PlayerListS2CPacket.Action.ADD_PLAYER), PlayerListS2CPacket.Action.class);
            buf.writeVarInt(1);
            buf.writeUuid(PEER_UUID);
            buf.writeString("LayerWitness");
            buf.writeVarInt(0); // ordinary offline profile, no custom texture properties
            list = PlayerListS2CPacket.CODEC.decode(buf);
        } finally { buf.release(); }
        var batcher = mc.getPacketApplyBatcher();
        batcher.add(listener, list);
        batcher.add(listener, new EntitySpawnS2CPacket(PEER_ID, PEER_UUID, 3, -56, 3, 0, 0, EntityType.PLAYER, 0, Vec3d.ZERO, 0));
        serverMask(mc, owner, PEER_ID, PEER);
    }

    /** Inspect only the controlled test players' SET_ENTITY_DATA and never guess from viewer options. */
    static final class Packets {
        final Map<Integer, List<Integer>> keyframes = new HashMap<>();
        final List<Integer> live = new ArrayList<>();
        final List<Integer> peer = new ArrayList<>();
        final DynamicRegistryManager registries;
        private int login = -1, data = -1, owner = -1;

        Packets(DynamicRegistryManager registries) {
            this.registries = registries;
            PlayStateFactories.S2C.buildUnbound().forEachPacketType((type, id) -> {
                if (type.equals(PlayPackets.LOGIN)) login = id;
                if (type.equals(PlayPackets.SET_ENTITY_DATA)) data = id;
            });
            if (login < 0 || data < 0) throw new AssertionError("Missing vanilla packet ids");
        }

        void accept(byte[] bytes, int frame, boolean snapshot) {
            var buf = new RegistryByteBuf(Unpooled.wrappedBuffer(bytes), registries);
            try {
                int packet = buf.readVarInt();
                if (packet == login) { owner = buf.readInt(); return; }
                if (packet != data) return;
                int start = buf.readerIndex(), id = buf.readVarInt();
                if (id != owner && id != PEER_ID) return;
                buf.readerIndex(start);
                for (var v : EntityTrackerUpdateS2CPacket.CODEC.decode(buf).trackedValues()) {
                    if (v.id() != TrackerKey.key().id()) continue;
                    int bits = Byte.toUnsignedInt((byte) v.value());
                    if (id == PEER_ID) peer.add(bits);
                    else if (snapshot) keyframes.computeIfAbsent(frame, n -> new ArrayList<>()).add(bits);
                    else live.add(bits);
                }
            } finally { buf.release(); }
        }
    }

    /** Use Flashback's native per-UUID editor visibility override, exactly as the Model Parts UI does.
     * No raw player data changes and no settings/skin are requested from an account or launcher. */
    @SuppressWarnings("unchecked")
    static void nativeOverride(MinecraftClient mc, AbstractClientPlayerEntity pov, AbstractClientPlayerEntity peer) {
        try {
            var editor = Class.forName("com.moulberry.flashback.state.EditorStateManager").getMethod("getCurrent").invoke(null);
            var hidden = (Map<UUID, EnumSet<PlayerModelPart>>) editor.getClass().getField("hiddenModelParts").get(editor);
            var previous = hidden.put(pov.getUuid(), EnumSet.complementOf(EnumSet.of(PlayerModelPart.HAT)));
            try {
                int other = peer == null ? -1 : rendered(mc, peer);
                if (rendered(mc, pov) != PlayerModelPart.HAT.getBitFlag() || (peer != null && other != PEER))
                    throw new AssertionError("Flashback Model Parts override was not scoped to the selected UUID; peer=" + other);
                MultiServerClient.LOGGER.info("PASS: Native Model Parts override restored just the selected player's hat");
            } finally {
                if (previous != null) hidden.put(pov.getUuid(), previous); else hidden.remove(pov.getUuid());
            }
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    private ReplaySkinLayers() {}
}
