package dev.blocksong.music;

import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Finds out which structures the player is inside. Only the server knows where structures are, so
 * this works in singleplayer (asking the integrated server, once a second, on the server thread).
 * On multiplayer servers structure conditions are false until BlockSong gets a server-side part.
 */
public final class StructureTracker {
    private static final int INTERVAL_TICKS = 20;

    /**
     * @param available false when structure data can't be known (multiplayer)
     * @param ids       structures with a piece at the player's position, e.g. {@code minecraft:ancient_city}
     * @param tags      tags of those structures, without {@code #}
     */
    public record Snapshot(boolean available, Set<String> ids, Set<String> tags) {
        static final Snapshot UNAVAILABLE = new Snapshot(false, Set.of(), Set.of());
    }

    private final AtomicBoolean queryPending = new AtomicBoolean();
    private volatile Snapshot snapshot = Snapshot.UNAVAILABLE;
    private int ticks;

    public Snapshot snapshot() {
        return snapshot;
    }

    public void tick(Minecraft minecraft) {
        IntegratedServer server = minecraft.getSingleplayerServer();
        if (server == null || minecraft.level == null || minecraft.player == null) {
            snapshot = Snapshot.UNAVAILABLE;
            return;
        }
        if (++ticks % INTERVAL_TICKS != 0 || !queryPending.compareAndSet(false, true)) {
            return;
        }
        ResourceKey<Level> dimension = minecraft.level.dimension();
        BlockPos pos = minecraft.player.blockPosition();
        server.execute(() -> {
            try {
                snapshot = query(server.getLevel(dimension), pos);
            } finally {
                queryPending.set(false);
            }
        });
    }

    private static Snapshot query(ServerLevel level, BlockPos pos) {
        if (level == null) {
            return new Snapshot(true, Set.of(), Set.of());
        }
        StructureManager structures = level.structureManager();
        Registry<Structure> registry = level.registryAccess().lookupOrThrow(Registries.STRUCTURE);
        Set<String> ids = new HashSet<>();
        Set<String> tags = new HashSet<>();
        for (Structure structure : structures.getAllStructuresAt(pos).keySet()) {
            StructureStart start = structures.getStructureAt(pos, structure);
            if (start.isValid() && structures.structureHasPieceAt(pos, start)) {
                Holder<Structure> holder = registry.wrapAsHolder(structure);
                holder.unwrapKey().ifPresent(key -> ids.add(key.identifier().toString()));
                holder.tags().forEach(tag -> tags.add(tag.location().toString()));
            }
        }
        return new Snapshot(true, Set.copyOf(ids), Set.copyOf(tags));
    }
}
