package com.wiyuka.multiserver.test;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipFile;

/** Reads the 0.39.10 ReplayReader header and action framing independently of the recording integration. */
final class FlashbackReplayProbe {
    private static final int MAGIC = -679417724;
    private static final int MAX_CHUNK = 192 * 1024 * 1024;
    final Path path;
    final Set<String> packetMarkers = new HashSet<>();
    final Set<String> liveMarkers = new HashSet<>();
    final String name;
    int ticks;
    int snapshots;
    private final ReplaySkinLayers.Packets layers;

    FlashbackReplayProbe(Path file, List<String> markers) throws IOException {
        this(file, markers, null);
    }

    FlashbackReplayProbe(Path file, List<String> markers, ReplaySkinLayers.Packets layers) throws IOException {
        path = file;
        this.layers = layers;
        try (var zip = new ZipFile(file.toFile())) {
            var metadata = zip.getEntry("metadata.json");
            require(metadata != null, "missing metadata.json");
            JsonObject meta;
            try (var reader = new InputStreamReader(zip.getInputStream(metadata), StandardCharsets.UTF_8)) {
                meta = JsonParser.parseReader(reader).getAsJsonObject();
            }
            name = meta.get("name").getAsString();
            JsonObject chunks = meta.getAsJsonObject("chunks");
            require(chunks != null && !chunks.isEmpty(), "no chunks");
            int duration = 0;
            for (var item : chunks.entrySet()) {
                var entry = zip.getEntry(item.getKey());
                require(entry != null && entry.getSize() > 0 && entry.getSize() <= MAX_CHUNK, "bad chunk " + item.getKey());
                duration += item.getValue().getAsJsonObject().get("duration").getAsInt();
                try (var in = zip.getInputStream(entry)) {
                    readChunk(in.readNBytes(Math.toIntExact(entry.getSize())), markers);
                }
            }
            require(meta.get("total_ticks").getAsInt() == duration && duration > 0, "meta/chunk duration mismatch");
            require(ticks > 0 && snapshots > 0, "no active ticks or keyframe");
        }
    }

    private void readChunk(byte[] bytes, List<String> markers) throws IOException {
        var in = new DataInputStream(new ByteArrayInputStream(bytes));
        require(in.readInt() == MAGIC, "bad chunk magic");
        int count = varInt(in);
        require(count > 0 && count < 2048, "invalid action count");
        List<String> actions = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int size = varInt(in);
            require(size > 0 && size < 512, "invalid action identifier length");
            actions.add(new String(in.readNBytes(size), StandardCharsets.UTF_8));
        }
        int snapshotSize = in.readInt();
        require(snapshotSize >= 0 && snapshotSize <= in.available(), "truncated snapshot");
        if (snapshotSize > 0) snapshots++;
        readActions(in, in.available() - snapshotSize, actions, markers, true);
        readActions(in, 0, actions, markers, false);
    }

    private void readActions(DataInputStream in, int remaining, List<String> actions, List<String> markers, boolean snapshot) throws IOException {
        while (in.available() > remaining) {
            int index = varInt(in);
            require(index >= 0 && index < actions.size(), "invalid action ID");
            String action = actions.get(index);
            int length = in.readInt();
            require(length >= 0 && length <= in.available() - remaining, "action crossed snapshot/chunk boundary");
            if (action.equals("flashback:action/game_packet") && (!markers.isEmpty() || layers != null) && length < 64 * 1024) {
                byte[] packet = in.readNBytes(length);
                if (layers != null) layers.accept(packet, snapshots, snapshot);
                String payload = new String(packet, StandardCharsets.ISO_8859_1);
                for (String marker : markers) if (payload.contains(marker)) {
                    packetMarkers.add(marker);
                    if (!snapshot) liveMarkers.add(marker);
                }
            } else {
                if (!snapshot && action.equals("flashback:action/next_tick")) ticks++;
                in.skipNBytes(length);
            }
        }
        require(in.available() == remaining, "action stream length mismatch");
    }

    private static int varInt(DataInputStream in) throws IOException {
        int value = 0;
        for (int i = 0; i < 5; i++) {
            int b = in.read();
            if (b < 0) throw new EOFException();
            value |= (b & 127) << (7 * i);
            if ((b & 128) == 0) return value;
        }
        throw new IOException("varint overflow");
    }

    private void require(boolean ok, String text) throws IOException {
        if (!ok) throw new IOException(path + ": " + text);
    }
}
