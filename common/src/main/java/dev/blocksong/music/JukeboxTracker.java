package dev.blocksong.music;

import dev.blocksong.mixin.ClientLevelAccessor;
import dev.blocksong.mixin.LevelEventHandlerAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundSource;

import java.util.Map;

/**
 * Knows whether the player can hear a jukebox. Uses the sounds this client is really playing, so it
 * also works on servers. Client thread only.
 */
public final class JukeboxTracker {
    /**
     * Jukeboxes get quieter with distance and fall silent at their range (64 blocks in vanilla). One
     * counts from this fraction of its range, where it is clearly audible, and then until the player
     * leaves the range; the gap keeps the music from flipping at the edge.
     */
    private static final double START_FRACTION = 0.75;

    private boolean playing;

    public boolean isPlaying() {
        return playing;
    }

    void tick(Minecraft minecraft) {
        playing = isAudible(minecraft, playing ? 1.0 : START_FRACTION);
    }

    private static boolean isAudible(Minecraft minecraft, double rangeFraction) {
        if (minecraft.level == null || minecraft.player == null
                || minecraft.options.getFinalSoundSourceVolume(SoundSource.RECORDS) <= 0f) {
            return false;
        }
        Map<BlockPos, SoundInstance> songs = ((LevelEventHandlerAccessor) ((ClientLevelAccessor) minecraft.level)
                .blocksong$getLevelEventHandler()).blocksong$getPlayingJukeboxSongs();
        // Songs stay in the map after they end, until the server says so: ask the sound engine.
        for (SoundInstance song : songs.values()) {
            Sound sound = song.getSound();
            if (sound == null || !minecraft.getSoundManager().isActive(song)) {
                continue;
            }
            double range = Math.max(song.getVolume(), 1f) * sound.getAttenuationDistance() * rangeFraction;
            if (minecraft.player.distanceToSqr(song.getX(), song.getY(), song.getZ()) <= range * range) {
                return true;
            }
        }
        return false;
    }
}
