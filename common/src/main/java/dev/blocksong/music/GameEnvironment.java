package dev.blocksong.music;

import dev.blocksong.mixin.BossHealthOverlayAccessor;
import dev.blocksong.script.expr.Environment;
import dev.blocksong.script.expr.IdPattern;
import dev.blocksong.script.expr.Variable;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.LerpingBossEvent;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.phys.AABB;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Script environment backed by the client's current world. Create a new one for every evaluation:
 * it caches lookups (biome, entity scans) only for its own lifetime.
 */
public final class GameEnvironment implements Environment {
    private static final Map<IdPattern, TagKey<Biome>> BIOME_TAGS = new ConcurrentHashMap<>();
    private static final Map<IdPattern, TagKey<EntityType<?>>> ENTITY_TAGS = new ConcurrentHashMap<>();
    private static final Map<IdPattern, Identifier> IDS = new ConcurrentHashMap<>();

    private final Minecraft minecraft;
    private final ClientLevel level;
    private final LocalPlayer player;
    private final StructureTracker.Snapshot structures;
    private final BlockPos feet;
    private final BlockPos eyes;
    private Holder<Biome> biome;
    private final Map<String, Integer> entityCounts = new HashMap<>();

    /** Requires {@code minecraft.level} and {@code minecraft.player} to be non-null. */
    public GameEnvironment(Minecraft minecraft, StructureTracker.Snapshot structures) {
        this.minecraft = minecraft;
        this.level = minecraft.level;
        this.player = minecraft.player;
        this.structures = structures;
        this.feet = player.blockPosition();
        this.eyes = BlockPos.containing(player.getEyePosition());
    }

    @Override
    public boolean flag(Variable v) {
        return switch (v) {
            case IS_DAY -> level.isBrightOutside();
            case IS_NIGHT -> level.isDarkOutside();
            case RAINING -> level.isRaining();
            case THUNDERING -> level.isThundering();
            case RAIN_HERE -> level.precipitationAt(feet) == Biome.Precipitation.RAIN;
            case SNOW_HERE -> level.precipitationAt(feet) == Biome.Precipitation.SNOW;
            case SKY_VISIBLE -> level.canSeeSky(eyes);
            case UNDERWATER -> player.isUnderWater();
            case IN_LAVA -> player.isInLava();
            case BOSS_ACTIVE -> !bossEvents().isEmpty();
            case BOSS_MUSIC -> bossEvents().stream().anyMatch(LerpingBossEvent::shouldPlayBossMusic);
            case STRUCTURES_KNOWN -> structures.available();
            default -> throw new IllegalArgumentException(v + " is not a boolean");
        };
    }

    @Override
    public double number(Variable v) {
        return switch (v) {
            case X -> player.getX();
            case Y -> player.getY();
            case Z -> player.getZ();
            case TIME -> Math.floorMod(level.getDefaultClockTime(), 24000L);
            case SKY_LIGHT -> level.getBrightness(LightLayer.SKY, eyes);
            case BLOCK_LIGHT -> level.getBrightness(LightLayer.BLOCK, eyes);
            default -> throw new IllegalArgumentException(v + " is not a number");
        };
    }

    @Override
    public String text(Variable v) {
        return switch (v) {
            case DIMENSION -> level.dimension().identifier().toString();
            case BIOME -> biome().unwrapKey().map(key -> key.identifier().toString()).orElse("");
            default -> throw new IllegalArgumentException(v + " is not a string");
        };
    }

    @Override
    public boolean inBiome(List<IdPattern> biomes) {
        Holder<Biome> holder = biome();
        for (IdPattern p : biomes) {
            if (p.tag() ? holder.is(BIOME_TAGS.computeIfAbsent(p, k -> TagKey.create(Registries.BIOME, id(k)))) : holder.is(id(p))) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean inDimension(List<IdPattern> dimensions) {
        String current = level.dimension().identifier().toString();
        return dimensions.stream().anyMatch(p -> p.matchesId(current));
    }

    @Override
    public boolean inStructure(List<IdPattern> wanted) {
        for (IdPattern p : wanted) {
            if (p.tag() ? structures.tags().contains(p.id()) : structures.ids().contains(p.id())) {
                return true;
            }
        }
        return false;
    }

    @Override
    public int entityCount(IdPattern type, double radius) {
        return entityCounts.computeIfAbsent(type + "@" + radius, key -> countEntities(type, radius));
    }

    private int countEntities(IdPattern type, double radius) {
        double x = player.getX();
        double y = player.getY();
        double z = player.getZ();
        AABB box = new AABB(x - radius, y - radius, z - radius, x + radius, y + radius, z + radius);
        double radiusSqr = radius * radius;
        if (type.tag()) {
            TagKey<EntityType<?>> tag = ENTITY_TAGS.computeIfAbsent(type, k -> TagKey.create(Registries.ENTITY_TYPE, id(k)));
            return level.getEntities(player, box, e -> e.isAlive() && e.typeHolder().is(tag)
                    && e.distanceToSqr(player) <= radiusSqr).size();
        }
        Identifier id = id(type);
        return level.getEntities(player, box, e -> e.isAlive() && e.typeHolder().is(id)
                && e.distanceToSqr(player) <= radiusSqr).size();
    }

    @Override
    public boolean bossBar(List<IdPattern> bosses) {
        for (LerpingBossEvent event : bossEvents()) {
            if (event.getName().getContents() instanceof TranslatableContents translatable) {
                String key = translatable.getKey();
                for (IdPattern p : bosses) {
                    String suffix = p.namespace() + "." + p.path().replace('/', '.');
                    if (key.equals("entity." + suffix) || key.equals("event." + suffix)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private Holder<Biome> biome() {
        if (biome == null) {
            biome = level.getBiome(feet);
        }
        return biome;
    }

    private Collection<LerpingBossEvent> bossEvents() {
        return ((BossHealthOverlayAccessor) minecraft.gui.hud.getBossOverlay()).blocksong$getEvents().values();
    }

    private static Identifier id(IdPattern p) {
        return IDS.computeIfAbsent(p, k -> Identifier.fromNamespaceAndPath(k.namespace(), k.path()));
    }
}
