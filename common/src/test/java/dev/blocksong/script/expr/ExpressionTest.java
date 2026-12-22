package dev.blocksong.script.expr;

import org.junit.jupiter.api.Test;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExpressionTest {
    /** A configurable fake game state. */
    static final class FakeEnv implements Environment {
        final Map<Variable, Object> vars = new EnumMap<>(Variable.class);
        String biome = "minecraft:plains";
        Set<String> biomeTags = Set.of("minecraft:is_overworld");
        String dimension = "minecraft:overworld";
        Map<String, Integer> entities = Map.of();
        int entityQueries;
        Set<String> advancements = Set.of();

        FakeEnv set(Variable v, Object value) {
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
        public boolean advancementDone(IdPattern id) {
            return advancements.contains(id.id());
        }
    }

    private static boolean eval(String src, Environment env) throws ExpressionException {
        return Expression.compileCondition(src).test(env);
    }

    private static String errorOf(String src) {
        return assertThrows(ExpressionException.class, () -> Expression.compileCondition(src)).getMessage();
    }

    @Test
    void literalsAndLogic() throws Exception {
        FakeEnv env = new FakeEnv();
        assertTrue(eval("true", env));
        assertFalse(eval("!true", env));
        assertTrue(eval("true && !false || false", env));
        assertTrue(eval("not false and (true or false)", env));
        assertFalse(eval("false || false", env));
    }

    @Test
    void precedenceAndArithmetic() throws Exception {
        FakeEnv env = new FakeEnv();
        assertTrue(eval("1 + 2 * 3 == 7", env));
        assertTrue(eval("(1 + 2) * 3 == 9", env));
        assertTrue(eval("-2 * -3 == 6", env));
        assertTrue(eval("10 % 4 == 2 && 7 / 2 == 3.5", env));
        assertTrue(eval("1 < 2 == true", env));
        assertTrue(eval("(true ? 5 : 1) > 3", env));
        assertTrue(eval("false ? false : true", env));
    }

    @Test
    void variables() throws Exception {
        FakeEnv env = new FakeEnv().set(Variable.Y, -20).set(Variable.IS_NIGHT, true);
        assertTrue(eval("y < 0 && is_night", env));
        assertTrue(eval("between(y, -64, 0)", env));
        assertFalse(eval("is_day", env));
        assertTrue(eval("clamp(y, -10, 10) == -10 && abs(y) == 20 && min(y, 5, 3) == -20 && max(y, 1) == 1", env));
    }

    @Test
    void idsAreNormalized() throws Exception {
        FakeEnv env = new FakeEnv();
        assertTrue(eval("biome == 'plains'", env));
        assertTrue(eval("'minecraft:plains' == biome", env));
        assertTrue(eval("dimension != 'the_nether'", env));
        assertTrue(eval("in_biome('desert', 'plains')", env));
        assertTrue(eval("in_biome('#minecraft:is_overworld')", env));
        assertFalse(eval("in_biome('#is_ocean')", env));
        assertTrue(eval("in_dimension('overworld')", env));
    }

    @Test
    void entities() throws Exception {
        FakeEnv env = new FakeEnv();
        env.entities = Map.of("minecraft:warden", 1, "#minecraft:raiders", 4);
        assertTrue(eval("entity_nearby('warden', 32)", env));
        assertTrue(eval("entity_count('#raiders', 48) >= 3", env));
        assertFalse(eval("entity_nearby('minecraft:zombie', 16)", env));
    }

    @Test
    void advancements() throws Exception {
        FakeEnv env = new FakeEnv();
        env.advancements = Set.of("minecraft:end/kill_dragon", "mypack:secret");
        assertTrue(eval("advancement('end/kill_dragon') && advancement('mypack:secret')", env));
        assertTrue(eval("!advancement('story/enter_the_end')", env));
        assertTrue(errorOf("advancement('#end')").contains("Tags"));
        assertTrue(errorOf("advancement('a', 'b')").contains("takes 1 argument"));
    }

    @Test
    void shortCircuitSkipsEntityScans() throws Exception {
        FakeEnv env = new FakeEnv();
        eval("false && entity_nearby('warden', 32)", env);
        eval("true || entity_nearby('warden', 32)", env);
        assertEquals(0, env.entityQueries);
    }

    @Test
    void evaluateReturnsTypedValues() throws Exception {
        FakeEnv env = new FakeEnv().set(Variable.TIME, 13000);
        assertEquals(13000.0, Expression.compile("time").evaluate(env));
        assertEquals("minecraft:plains", Expression.compile("biome").evaluate(env));
        assertEquals(Boolean.TRUE, Expression.compile("time > 12000").evaluate(env));
    }

    @Test
    void helpfulErrors() {
        assertTrue(errorOf("is_dya").contains("did you mean 'is_day'"), errorOf("is_dya"));
        assertTrue(errorOf("in_biom('plains')").contains("did you mean 'in_biome'"));
        assertTrue(errorOf("y").contains("must be true or false"));
        assertTrue(errorOf("y = 5").contains("use '=='"));
        assertTrue(errorOf("is_day && y").contains("needs a boolean"));
        assertTrue(errorOf("biome == 5").contains("Cannot compare"));
        assertTrue(errorOf("in_biome(biome)").contains("id in quotes"));
        assertTrue(errorOf("in_biome('Plains!')").contains("not a valid id"));
        assertTrue(errorOf("in_dimension('#foo')").contains("Tags"));
        assertTrue(errorOf("entity_nearby('warden', 500)").contains("between 1 and 128"));
        assertTrue(errorOf("entity_nearby('warden')").contains("takes 2 arguments"));
        assertTrue(errorOf("biome == '#is_ocean'").contains("in_biome"));
        assertTrue(errorOf("(is_day").contains("Expected ')'"));
        assertTrue(errorOf("is_day is_night").contains("Unexpected 'is_night'"));
        assertTrue(errorOf("'unterminated").contains("Unterminated"));
        assertTrue(errorOf("").contains("Empty"));
        assertTrue(errorOf("is_day()").contains("is a variable"));
        assertTrue(errorOf("in_biome").contains("is a function"));
    }

    @Test
    void errorPointsAtColumn() {
        ExpressionException e = assertThrows(ExpressionException.class, () -> Expression.compileCondition("is_day && foo"));
        assertEquals(10, e.position());
        assertTrue(e.describe().endsWith("\n            ^"), e.describe());
    }
}
