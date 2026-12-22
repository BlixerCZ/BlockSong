package net.blixercz.blocksong.script.expr;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** A configurable fake game state. */
public final class FakeEnv implements Environment {
    final Map<Variable, Object> vars = new EnumMap<>(Variable.class);
    String biome = "minecraft:plains";
    Set<String> biomeTags = Set.of("minecraft:is_overworld");
    String dimension = "minecraft:overworld";
    Map<String, Integer> entities = Map.of();
    int entityQueries;
    Set<String> advancements = Set.of();
    Map<String, Integer> blocks = Map.of();
    int blockQueries;

    public FakeEnv set(Variable v, Object value) {
        vars.put(v, value);
        return this;
    }

    @Override
    public boolean flag(Variable v) {
        return (Boolean) vars.getOrDefault(v, false);
    }

    @Override
    public double number(Variable v) {
        return ((Number) vars.getOrDefault(v, 0)).doubleValue();
    }

    @Override
    public String text(Variable v) {
        return switch (v) {
            case BIOME -> biome;
            case DIMENSION -> dimension;
            default -> "";
        };
    }

    @Override
    public boolean inBiome(List<IdPattern> ids) {
        return ids.stream().anyMatch(p -> p.tag() ? biomeTags.contains(p.id()) : p.matchesId(biome));
    }

    @Override
    public boolean inDimension(List<IdPattern> ids) {
        return ids.stream().anyMatch(p -> p.matchesId(dimension));
    }

    @Override
    public boolean inStructure(List<IdPattern> ids) {
        return false;
    }

    @Override
    public int entityCount(IdPattern type, double radius) {
        entityQueries++;
        return entities.getOrDefault(type.toString(), 0);
    }

    @Override
    public boolean bossBar(List<IdPattern> ids) {
        return false;
    }

    @Override
    public int blockCount(IdPattern type, double radius) {
        blockQueries++;
        return blocks.getOrDefault(type.toString(), 0);
    }

    @Override
    public boolean standingOn(List<IdPattern> ids) {
        return ids.stream().anyMatch(p -> p.toString().equals("minecraft:grass_block"));
    }

    @Override
    public boolean advancementDone(IdPattern id) {
        return advancements.contains(id.id());
    }
}
