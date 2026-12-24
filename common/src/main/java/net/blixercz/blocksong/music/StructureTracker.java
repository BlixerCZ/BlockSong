package net.blixercz.blocksong.music;

import net.blixercz.blocksong.structures.StructuresPayload;
import net.minecraft.client.Minecraft;

import java.util.Set;

/**
 * Remembers which structures the player is inside. Only the server knows where structures are: BlockSong's
 * {@link net.blixercz.blocksong.structures.StructureSender} on the server, or in the game itself in singleplayer,
 * tells the client whenever that changes. On servers without BlockSong structure conditions are false.
 */
public final class StructureTracker {
    /**
     * @param available false when the server hasn't told anything about structures
     * @param ids       structures with a piece at the player's position, e.g. {@code minecraft:ancient_city}
     * @param tags      tags of those structures, without {@code #}
     */
    public record Snapshot(boolean available, Set<String> ids, Set<String> tags) {
        static final Snapshot UNAVAILABLE = new Snapshot(false, Set.of(), Set.of());
    }

    private volatile Snapshot snapshot = Snapshot.UNAVAILABLE;

    public Snapshot snapshot() {
        return snapshot;
    }

    /** Call when the server has sent something new. */
    public void receive(StructuresPayload payload) {
        snapshot = new Snapshot(true, Set.copyOf(payload.ids()), Set.copyOf(payload.tags()));
    }

    /** Call every tick. */
    void tick(Minecraft minecraft) {
        if (minecraft.level == null) {
            snapshot = Snapshot.UNAVAILABLE; // the next server may not have BlockSong
        }
    }
}
