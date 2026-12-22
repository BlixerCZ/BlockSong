package net.blixercz.blocksong.blocks;

import net.blixercz.blocksong.script.expr.Expression;
import net.blixercz.blocksong.script.expr.IdPattern;
import net.blixercz.blocksong.version.Game;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Answers which blocks are near the player without searching the world every time.
 *
 * <p>For every block or tag that scripts ask about, it remembers where the matching blocks are, one
 * {@link SectionBits} per chunk section around the player. A section is read once: most can be ruled out
 * by their palette (the list of block states they use), and the rest is spread over ticks within
 * {@link #BUDGET_NANOS}. From then on the game reports changed blocks and newly loaded chunks.
 *
 * <p>Works from the client's own chunks, so also on servers. Client thread only.
 */
public final class BlockScanner {
    /** Time per tick for reading sections. At least one is read, so there is always progress. */
    private static final long BUDGET_NANOS = 250_000;
    /** Section distance (per axis) that covers the largest radius. */
    private static final int REACH = (int) Math.ceil(Expression.MAX_BLOCK_RADIUS / SectionBits.SIZE);
    /** Sections farther than this are forgotten; one more than needed, so walking back and forth is free. */
    private static final int KEEP = REACH + 1;
    private static final int CLEANUP_TICKS = 100;
    /** Blocks no script has asked about for this long are forgotten. */
    private static final int UNUSED_TICKS = 600;
    /** Sections around the player's, nearest first. */
    private static final List<int[]> OFFSETS = offsets();

    private final Map<IdPattern, Index> indexes = new HashMap<>();
    private @Nullable ClientLevel level;
    private long center = SectionPos.asLong(0, 0, 0);
    private long ticks;

    /** What is remembered about one block or tag. */
    private static final class Index {
        final Predicate<BlockState> matches;
        final Long2ObjectOpenHashMap<SectionBits> sections = new Long2ObjectOpenHashMap<>();
        final LongLinkedOpenHashSet waiting = new LongLinkedOpenHashSet();
        final Map<Double, Answer> answers = new HashMap<>();
        /** Changes whenever an earlier answer may have become wrong. */
        int revision;
        long lastUsed;

        Index(Predicate<BlockState> matches) {
            this.matches = matches;
        }

        /** Reads a section now. */
        void read(long key, LevelChunkSection section) {
            SectionBits bits = scan(section, matches);
            sections.put(key, bits);
            if (bits.count() > 0) {
                revision++;
            }
        }
    }

    private record Answer(BlockPos center, int revision, int count) {
    }

    /** For {@code /blocksong status}. */
    public record Stats(int patterns, int sections, int waiting) {
    }

    /**
     * Number of matching blocks within {@code radius} blocks of {@code from}. Sections that have not been
     * read yet count as empty and are queued, see {@link #isWaiting}.
     *
     * @param now read missing sections right away, whatever it takes
     */
    public int count(ClientLevel level, IdPattern pattern, BlockPos from, double radius, boolean now) {
        enter(level);
        center = SectionPos.asLong(from);
        Index index = indexes.computeIfAbsent(pattern, p -> new Index(matcher(p)));
        index.lastUsed = ticks;
        if (now) {
            readWaiting(index, Long.MAX_VALUE);
        }
        Answer answer = index.answers.get(radius);
        if (answer != null && answer.revision() == index.revision && answer.center().equals(from)) {
            return answer.count();
        }
        int count = compute(index, from, radius, now);
        index.answers.put(radius, new Answer(from.immutable(), index.revision, count));
        return count;
    }

    /** True if parts of the world around the player still have to be read for this block or tag. */
    public boolean isWaiting(IdPattern pattern) {
        Index index = indexes.get(pattern);
        return index != null && !index.waiting.isEmpty();
    }

    public Stats stats() {
        int sections = 0;
        int waiting = 0;
        for (Index index : indexes.values()) {
            sections += index.sections.size();
            waiting += index.waiting.size();
        }
        return new Stats(indexes.size(), sections, waiting);
    }

    private int compute(Index index, BlockPos from, double radius, boolean now) {
        int sx = SectionPos.blockToSectionCoord(from.getX());
        int sy = SectionPos.blockToSectionCoord(from.getY());
        int sz = SectionPos.blockToSectionCoord(from.getZ());
        double radiusSqr = radius * radius;
        int count = 0;
        for (int[] offset : OFFSETS) {
            int x = sx + offset[0];
            int y = sy + offset[1];
            int z = sz + offset[2];
            int cx = from.getX() - SectionPos.sectionToBlockCoord(x);
            int cy = from.getY() - SectionPos.sectionToBlockCoord(y);
            int cz = from.getZ() - SectionPos.sectionToBlockCoord(z);
            if (SectionBits.nearestSqr(cx, cy, cz) > radiusSqr) {
                continue;
            }
            long key = SectionPos.asLong(x, y, z);
            SectionBits bits = index.sections.get(key);
            if (bits == null) {
                LevelChunkSection section = section(key);
                if (section == null) {
                    continue; // not loaded, or above or below the world
                }
                if (!now) {
                    index.waiting.add(key);
                    continue;
                }
                index.read(key, section);
                bits = index.sections.get(key);
            }
            count += bits.countWithin(cx, cy, cz, radiusSqr);
        }
        return count;
    }

    /** Call every tick: reads some of the waiting sections. */
    public void tick(@Nullable ClientLevel level) {
        ticks++;
        enter(level);
        if (indexes.isEmpty()) {
            return;
        }
        long deadline = System.nanoTime() + BUDGET_NANOS;
        for (Index index : indexes.values()) {
            if (!readWaiting(index, deadline)) {
                break;
            }
        }
        if (ticks % CLEANUP_TICKS == 0) {
            indexes.values().removeIf(index -> ticks - index.lastUsed > UNUSED_TICKS);
            for (Index index : indexes.values()) {
                index.sections.keySet().removeIf(key -> !isNear(key));
                index.answers.clear();
            }
        }
    }

    /** Returns false if the time ran out. */
    private boolean readWaiting(Index index, long deadline) {
        while (!index.waiting.isEmpty()) {
            long key = index.waiting.removeFirstLong();
            LevelChunkSection section = isNear(key) && !index.sections.containsKey(key) ? section(key) : null;
            if (section != null) {
                index.read(key, section);
                if (System.nanoTime() > deadline) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Forgets everything when the player has changed worlds. */
    private void enter(@Nullable ClientLevel level) {
        if (level != this.level) {
            this.level = level;
            indexes.clear();
        }
    }

    // ------------------------------------------------------------ news from the game

    /** A block has changed in a chunk. */
    public void onBlockChanged(ClientLevel level, BlockPos pos, BlockState state) {
        if (level != this.level) {
            return;
        }
        for (Index index : indexes.values()) {
            SectionBits bits = index.sections.get(SectionPos.asLong(pos));
            if (bits != null && bits.set(pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15, index.matches.test(state))) {
                index.revision++;
            }
        }
    }

    /** A chunk has arrived, replaced its content, or gone. */
    public void onChunkChanged(ClientLevel level, int chunkX, int chunkZ) {
        if (level != this.level || indexes.isEmpty()
                || Math.abs(chunkX - SectionPos.x(center)) > KEEP || Math.abs(chunkZ - SectionPos.z(center)) > KEEP) {
            return;
        }
        for (Index index : indexes.values()) {
            for (int y = Game.minSectionY(level); y <= Game.maxSectionY(level); y++) {
                index.sections.remove(SectionPos.asLong(chunkX, y, chunkZ));
            }
            index.revision++;
        }
    }

    // ------------------------------------------------------------ helpers

    private boolean isNear(long key) {
        return Math.abs(SectionPos.x(key) - SectionPos.x(center)) <= KEEP
                && Math.abs(SectionPos.y(key) - SectionPos.y(center)) <= KEEP
                && Math.abs(SectionPos.z(key) - SectionPos.z(center)) <= KEEP;
    }

    private @Nullable LevelChunkSection section(long key) {
        int y = SectionPos.y(key);
        if (level == null || y < Game.minSectionY(level) || y > Game.maxSectionY(level)) {
            return null;
        }
        LevelChunk chunk = level.getChunkSource().getChunk(SectionPos.x(key), SectionPos.z(key), ChunkStatus.FULL, false);
        return chunk == null ? null : chunk.getSection(level.getSectionIndexFromSectionY(y));
    }

    private static SectionBits scan(LevelChunkSection section, Predicate<BlockState> matches) {
        if (!section.maybeHas(matches)) {
            return new SectionBits();
        }
        if (Game.isUniform(section)) {
            return SectionBits.full();
        }
        SectionBits bits = new SectionBits();
        BlockState last = null;
        boolean lastMatches = false;
        for (int y = 0; y < SectionBits.SIZE; y++) {
            for (int z = 0; z < SectionBits.SIZE; z++) {
                for (int x = 0; x < SectionBits.SIZE; x++) {
                    BlockState state = section.getBlockState(x, y, z);
                    if (state != last) {
                        last = state;
                        lastMatches = matches.test(state);
                    }
                    if (lastMatches) {
                        bits.set(x, y, z, true);
                    }
                }
            }
        }
        return bits;
    }

    /** Tests block states against an id or a tag. An unknown id matches nothing. */
    public static Predicate<BlockState> matcher(IdPattern pattern) {
        Identifier id = Identifier.fromNamespaceAndPath(pattern.namespace(), pattern.path());
        if (pattern.tag()) {
            TagKey<Block> tag = TagKey.create(Registries.BLOCK, id);
            return state -> state.is(tag);
        }
        Block block = BuiltInRegistries.BLOCK.getOptional(id).orElse(null);
        return state -> state.getBlock() == block;
    }

    private static List<int[]> offsets() {
        List<int[]> offsets = new ArrayList<>();
        for (int x = -REACH; x <= REACH; x++) {
            for (int y = -REACH; y <= REACH; y++) {
                for (int z = -REACH; z <= REACH; z++) {
                    offsets.add(new int[]{x, y, z});
                }
            }
        }
        offsets.sort(Comparator.comparingInt(o -> o[0] * o[0] + o[1] * o[1] + o[2] * o[2]));
        return List.copyOf(offsets);
    }
}
