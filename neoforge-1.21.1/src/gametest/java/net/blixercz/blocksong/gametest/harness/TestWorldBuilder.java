package net.blixercz.blocksong.gametest.harness;

import net.minecraft.core.registries.Registries;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;

/** Creates a superflat world without structures, mobs, weather or a day cycle. */
public final class TestWorldBuilder {
    private static final String NAME = "blocksong-test";

    private final ClientGameTestContext context;

    TestWorldBuilder(ClientGameTestContext context) {
        this.context = context;
    }

    public TestSingleplayerContext create() {
        context.runOnClient(m -> {
            GameRules rules = new GameRules();
            rules.getRule(GameRules.RULE_DAYLIGHT).set(false, null);
            rules.getRule(GameRules.RULE_WEATHER_CYCLE).set(false, null);
            rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
            LevelSettings settings = new LevelSettings(NAME, GameType.CREATIVE, false, Difficulty.PEACEFUL, true, rules, WorldDataConfiguration.DEFAULT);
            m.createWorldOpenFlows().createFreshLevel(NAME, settings, new WorldOptions(1, false, false),
                    registries -> registries.registryOrThrow(Registries.WORLD_PRESET).getHolderOrThrow(WorldPresets.FLAT).value().createWorldDimensions(),
                    null);
        });
        return new TestSingleplayerContext(context, new TestWorldSave(context, NAME));
    }
}
