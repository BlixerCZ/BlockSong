package net.blixercz.blocksong.structures;

import it.unimi.dsi.fastutil.longs.LongSet;
import net.blixercz.blocksong.platform.Services;
import net.blixercz.blocksong.version.ServerGame;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.SectionPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * The server's only job: tells players who have BlockSong which structures they are inside, whenever that
 * changes. Runs on dedicated servers and in singleplayer alike, on the server thread only.
 *
 * <p>Structures never change once a chunk has been generated, so they are looked up when a player enters another
 * chunk. Until the next one, a check only compares the position with the few structures found, mostly none.
 */
public final class StructureSender {
    /** Every player is checked this often, and at once after joining or respawning. */
    public static final int INTERVAL_TICKS = 20;

    /** What each client has been told. A connection outlives the player object, which respawning replaces. */
    private static final Map<ServerGamePacketListenerImpl, State> STATES = new WeakHashMap<>();

    private static final class State {
        private @Nullable ResourceKey<Level> dimension;
        private int chunkX;
        private int chunkZ;
        /** Structures that reach into this chunk. */
        private List<Candidate> candidates = List.of();
        private @Nullable BlockPos position;
        private @Nullable Set<String> sent;
    }

    private record Candidate(String id, List<String> tags, StructureStart start) {
    }

    private StructureSender() {
    }

    /** Call at the end of every server tick. */
    public static void tick(MinecraftServer server) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            // Counting from when the player joined spreads the checks over different ticks.
            if (player.tickCount % INTERVAL_TICKS == 0 && Services.PLATFORM.canSend(player, StructuresPayload.TYPE)) {
                update(player);
            }
        }
    }

    private static void update(ServerPlayer player) {
        State state = STATES.computeIfAbsent(player.connection, connection -> new State());
        ServerLevel level = (ServerLevel) player.level();
        BlockPos position = player.blockPosition();
        int chunkX = SectionPos.blockToSectionCoord(position.getX());
        int chunkZ = SectionPos.blockToSectionCoord(position.getZ());
        if (state.dimension != level.dimension() || state.chunkX != chunkX || state.chunkZ != chunkZ) {
            LevelChunk chunk = level.getChunkSource().getChunkNow(chunkX, chunkZ);
            if (chunk == null) {
                return; // still loading; the server must not wait for it
            }
            state.candidates = candidates(level, chunk);
            state.dimension = level.dimension();
            state.chunkX = chunkX;
            state.chunkZ = chunkZ;
        } else if (position.equals(state.position)) {
            return;
        }
        state.position = position;

        Set<String> ids = Set.of();
        Set<String> tags = Set.of();
        for (Candidate candidate : state.candidates) {
            StructureStart start = candidate.start();
            if (start.getBoundingBox().isInside(position) && level.structureManager().structureHasPieceAt(position, start)) {
                if (ids.isEmpty()) {
                    ids = new HashSet<>();
                    tags = new HashSet<>();
                }
                ids.add(candidate.id());
                tags.addAll(candidate.tags());
            }
        }
        if (!ids.equals(state.sent)) {
            state.sent = ids;
            Services.PLATFORM.send(player, new StructuresPayload(List.copyOf(ids), List.copyOf(tags)));
        }
    }

    private static List<Candidate> candidates(ServerLevel level, LevelChunk chunk) {
        Map<Structure, LongSet> references = chunk.getAllReferences();
        if (references.isEmpty()) {
            return List.of();
        }
        StructureManager structures = level.structureManager();
        Registry<Structure> registry = ServerGame.structures(level);
        List<Candidate> result = new ArrayList<>();
        references.forEach((structure, startChunks) -> {
            Holder<Structure> holder = registry.wrapAsHolder(structure);
            holder.unwrapKey().ifPresent(key -> {
                List<String> tags = holder.tags().map(tag -> tag.location().toString()).toList();
                structures.fillStartsForStructure(structure, startChunks,
                        start -> result.add(new Candidate(key.identifier().toString(), tags, start)));
            });
        });
        return List.copyOf(result);
    }
}
