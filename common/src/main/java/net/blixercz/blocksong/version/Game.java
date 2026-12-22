package net.blixercz.blocksong.version;

import net.blixercz.blocksong.version.mixin.ClientLevelAccessor;
import net.blixercz.blocksong.version.mixin.LevelEventHandlerAccessor;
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
import net.minecraft.util.profiling.Profiler;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.structure.Structure;
import org.jspecify.annotations.Nullable;

import java.util.Collection;

/**
 * Everything in Minecraft that other supported versions do differently. This is the one for 26.2; every
 * other version has its own {@code net.blixercz.blocksong.version} package with the same methods, and shares all
 * other code.
 */
public final class Game {
    private Game() {
    }

    public static @Nullable Screen screen(Minecraft minecraft) {
        return minecraft.gui.screen();
    }

    public static BossHealthOverlay bossOverlay(Minecraft minecraft) {
        return minecraft.gui.hud.getBossOverlay();
    }

    public static ProfilerFiller profiler(Minecraft minecraft) {
        return Profiler.get();
    }

    /** Volume for a category that BlockSong has to apply to its own output, which bypasses the sound engine. */
    public static float outputVolume(Minecraft minecraft, SoundSource source) {
        return minecraft.options.getFinalSoundSourceVolume(source); // includes the master volume
    }

    /** Jukebox songs the client has started; they may have ended already. */
    public static Collection<SoundInstance> jukeboxSongs(Minecraft minecraft, ClientLevel level) {
        return ((LevelEventHandlerAccessor) ((ClientLevelAccessor) level).blocksong$getLevelEventHandler())
                .blocksong$getPlayingJukeboxSongs().values();
    }

    public static boolean isDay(Level level) {
        return level.isBrightOutside();
    }

    public static boolean isNight(Level level) {
        return level.isDarkOutside();
    }

    /** Ticks of the day cycle, not limited to one day. */
    public static long dayTime(Level level) {
        return level.getDefaultClockTime();
    }

    /** What falls from the sky at the position right now. */
    public static Biome.Precipitation precipitationAt(Level level, BlockPos pos) {
        return level.precipitationAt(pos);
    }

    public static Holder<EntityType<?>> typeOf(Entity entity) {
        return entity.typeHolder();
    }

    public static Registry<Structure> structures(ServerLevel level) {
        return level.registryAccess().lookupOrThrow(Registries.STRUCTURE);
    }

    public static int minSectionY(Level level) {
        return level.getMinSectionY();
    }

    /** The highest section, inclusive. */
    public static int maxSectionY(Level level) {
        return level.getMaxSectionY();
    }

    /** True if every block of the section is known to be in the same state. */
    public static boolean isUniform(LevelChunkSection section) {
        return section.getStates().bitsPerEntry() == 0;
    }
}
