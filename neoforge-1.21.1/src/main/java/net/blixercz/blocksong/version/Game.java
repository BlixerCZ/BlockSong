package net.blixercz.blocksong.version;

import net.blixercz.blocksong.version.mixin.LevelRendererAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.BossHealthOverlay;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.Structure;
import org.jspecify.annotations.Nullable;

import java.util.Collection;

/** Everything in Minecraft 1.21.1 that differs from 26.2, see the class of the same name in {@code common}. */
public final class Game {
    private Game() {
    }

    public static @Nullable Screen screen(Minecraft minecraft) {
        return minecraft.screen;
    }

    public static BossHealthOverlay bossOverlay(Minecraft minecraft) {
        return minecraft.gui.getBossOverlay();
    }

    public static ProfilerFiller profiler(Minecraft minecraft) {
        return minecraft.getProfiler();
    }

    /** Volume for a category that BlockSong has to apply to its own output, which bypasses the sound engine. */
    public static float outputVolume(Minecraft minecraft, SoundSource source) {
        // Without the master volume: this version applies it to the OpenAL listener, so to BlockSong's source too.
        return minecraft.options.getSoundSourceVolume(source);
    }

    /** Jukebox songs the client has started; they may have ended already. */
    public static Collection<SoundInstance> jukeboxSongs(Minecraft minecraft, ClientLevel level) {
        return ((LevelRendererAccessor) minecraft.levelRenderer).blocksong$getPlayingJukeboxSongs().values();
    }

    public static boolean isDay(Level level) {
        return !level.dimensionType().hasFixedTime() && skyDarken(level) < 4;
    }

    public static boolean isNight(Level level) {
        return !level.dimensionType().hasFixedTime() && skyDarken(level) >= 4;
    }

    /**
     * The same as Level.updateSkyBrightness. The client of this version only calls that when joining a world,
     * so its Level.isDay and isNight never change.
     */
    private static int skyDarken(Level level) {
        double rain = 1.0 - level.getRainLevel(1f) * 5.0 / 16.0;
        double thunder = 1.0 - level.getThunderLevel(1f) * 5.0 / 16.0;
        double sun = 0.5 + 2.0 * Mth.clamp(Mth.cos(level.getTimeOfDay(1f) * Mth.TWO_PI), -0.25, 0.25);
        return (int) ((1.0 - sun * rain * thunder) * 11.0);
    }

    /** Ticks of the day cycle, not limited to one day. */
    public static long dayTime(Level level) {
        return level.getDayTime();
    }

    /** What falls from the sky at the position right now. */
    public static Biome.Precipitation precipitationAt(Level level, BlockPos pos) {
        // Like Level.isRainingAt, which only knows rain.
        if (!level.isRaining() || !level.canSeeSky(pos) || level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING, pos).getY() > pos.getY()) {
            return Biome.Precipitation.NONE;
        }
        return level.getBiome(pos).value().getPrecipitationAt(pos);
    }

    @SuppressWarnings("deprecation") // the registry holder is what the replacement in later versions returns too
    public static Holder<EntityType<?>> typeOf(Entity entity) {
        return entity.getType().builtInRegistryHolder();
    }

    public static Registry<Structure> structures(ServerLevel level) {
        return level.registryAccess().registryOrThrow(Registries.STRUCTURE);
    }

    public static int minSectionY(Level level) {
        return level.getMinSection();
    }

    /** The highest section, inclusive. */
    public static int maxSectionY(Level level) {
        return level.getMaxSection() - 1;
    }

    /** True if every block of the section is known to be in the same state. */
    public static boolean isUniform(LevelChunkSection section) {
        // Such sections store no block data. Any others take at least 2048 bytes (4 bits per block).
        return section.getStates().getSerializedSize() < 64;
    }
}
