package net.blixercz.blocksong.script.expr;

import java.util.List;

/** The game state an expression is evaluated against. */
public interface Environment {
    boolean flag(Variable variable);

    double number(Variable variable);

    String text(Variable variable);

    boolean inBiome(List<IdPattern> biomes);

    boolean inDimension(List<IdPattern> dimensions);

    boolean inStructure(List<IdPattern> structures);

    /** Number of entities matching {@code type} within {@code radius} blocks of the player, the player excluded. */
    int entityCount(IdPattern type, double radius);

    /** True if a boss bar of one of these entities (or events, e.g. {@code minecraft:raid}) is shown. */
    boolean bossBar(List<IdPattern> bosses);

    /** Number of blocks matching {@code type} within {@code radius} blocks of the player. */
    int blockCount(IdPattern type, double radius);

    /** True if the player stands on one of these blocks. */
    boolean standingOn(List<IdPattern> blocks);

    /** True if the player has completed this advancement. */
    boolean advancementDone(IdPattern advancement);
}
