package net.blixercz.blocksong.music;

import net.blixercz.blocksong.BlockSong;
import net.blixercz.blocksong.audio.MusicEngine;
import net.blixercz.blocksong.script.TrackDefinition;
import net.blixercz.blocksong.script.Volume;
import net.blixercz.blocksong.script.expr.Environment;
import net.minecraft.client.Minecraft;
import org.jspecify.annotations.Nullable;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Plays one track at a time in a channel of the {@link MusicEngine}: loads its songs in the background,
 * crossfades from the previous track, goes on with the next song and keeps the volumes of its layers up to
 * date. Client thread only.
 */
final class TrackPlayer {
    private static final Set<String> REPORTED_ERRORS = new HashSet<>();

    private final MusicEngine.Channel channel;
    private final SongLoader loader;

    /** The track asked for (may still be loading). */
    private @Nullable TrackDefinition track;
    /** The track whose audio is actually playing, under {@link #playback}. */
    private @Nullable TrackDefinition playing;
    private @Nullable Object playback;
    private float[][] levels = {};
    private SongLoader.@Nullable Load loading;
    /** The song that follows in the current playback, while its files are being loaded. */
    private SongLoader.@Nullable Load loadingNext;
    /** The last song number requested for the current playback, see {@link MusicEngine.Channel#cycleNeedingNext}. */
    private int requestedCycle;

    TrackPlayer(MusicEngine.Channel channel, SongLoader loader) {
        this.channel = channel;
        this.loader = loader;
    }

    @Nullable TrackDefinition track() {
        return track;
    }

    boolean isLoading() {
        return loading != null;
    }

    /** Volumes the layers of the playing track are at or moving to, by song and layer. */
    float[][] levels() {
        return levels;
    }

    /** Replaces the current track. It keeps playing until the new one is loaded, then both crossfade. */
    void play(Minecraft minecraft, TrackDefinition newTrack) {
        cancelLoading();
        track = newTrack;
        loading = loader.load(minecraft, newTrack);
    }

    void stop() {
        cancelLoading();
        track = null;
        stopPlayback();
    }

    /** Takes over a new definition of the current track that plays the same audio, e.g. after a reload. */
    void refresh(TrackDefinition sameTrack) {
        if (loading == null && playing != null) {
            playing = sameTrack;
        }
        track = sameTrack;
    }

    /**
     * Call every tick.
     *
     * @param env the game state for volumes; supplies null outside of a world
     */
    void tick(Minecraft minecraft, Supplier<@Nullable Environment> env) {
        if (loading != null && loading.isDone()) {
            MusicEngine.Prepared song = loading.take();
            loading = null;
            if (song == null) {
                stopPlayback();
            } else {
                start(song, env);
            }
        }
        continuePlayback(minecraft);
    }

    private void start(MusicEngine.Prepared song, Supplier<@Nullable Environment> env) {
        cancelLoadingNext(); // belongs to the playback being replaced
        requestedCycle = -1;
        Object newPlayback = new Object();
        levels = computeLevels(track, track.hasDynamicVolume() ? env.get() : null);
        channel.play(newPlayback, song, levels, millis(track.fadeIn()), !track.isGaplessLoop(), playback, fadeOutMs());
        playback = newPlayback;
        playing = track;
        BlockSong.LOGGER.debug("Now playing {} (priority {}, from {})", playing.id(), playing.priority(), playing.source());
    }

    /** Keeps a track with several songs, or with a delay between them, going. */
    private void continuePlayback(Minecraft minecraft) {
        if (playback == null || playing == null) {
            return;
        }
        if (loadingNext != null) {
            if (loadingNext.isDone()) {
                MusicEngine.Prepared song = loadingNext.take();
                loadingNext = null;
                if (song != null) {
                    channel.queueNext(playback, song, millis(loader.pickDelay(playing)));
                }
            }
            return;
        }
        int cycle = channel.cycleNeedingNext(playback);
        if (cycle > requestedCycle && loading == null) { // not when another track is about to take over
            requestedCycle = cycle;
            loadingNext = loader.load(minecraft, playing);
        }
    }

    /** Lets the volumes of the layers follow the game. */
    void updateLevels(@Nullable Environment env) {
        if (playback == null || playing == null || (env == null && playing.hasDynamicVolume())) {
            return;
        }
        float[][] now = computeLevels(playing, env);
        if (!Arrays.deepEquals(now, levels)) {
            levels = now;
            channel.setLevels(playback, now, millis(playing.volumeFade()));
        }
    }

    private static float[][] computeLevels(TrackDefinition track, @Nullable Environment env) {
        float master = volume(track, track.volume(), env);
        List<TrackDefinition.Song> songs = track.songs();
        float[][] levels = new float[songs.size()][];
        for (int s = 0; s < levels.length; s++) {
            List<TrackDefinition.Layer> layers = songs.get(s).layers();
            levels[s] = new float[layers.size()];
            for (int i = 0; i < levels[s].length; i++) {
                levels[s][i] = master * volume(track, layers.get(i).volume(), env);
            }
        }
        return levels;
    }

    /** A volume that can't be evaluated counts as silence and is logged once. */
    private static float volume(TrackDefinition track, Volume volume, @Nullable Environment env) {
        if (volume.isDynamic() && env == null) {
            return 0f;
        }
        try {
            return volume.get(env);
        } catch (RuntimeException e) {
            if (REPORTED_ERRORS.add(track.id())) {
                BlockSong.LOGGER.error("Error evaluating a volume of track {}", track.id(), e);
            }
            return 0f;
        }
    }

    private void stopPlayback() {
        if (playback != null) {
            channel.stop(playback, fadeOutMs());
        }
        playback = null;
        playing = null;
        levels = new float[][]{};
        cancelLoadingNext();
    }

    private void cancelLoading() {
        if (loading != null) {
            loading.cancel();
            loading = null;
        }
    }

    private void cancelLoadingNext() {
        if (loadingNext != null) {
            loadingNext.cancel();
            loadingNext = null;
        }
    }

    private int fadeOutMs() {
        return playing != null ? millis(playing.fadeOut()) : 0;
    }

    private static int millis(float seconds) {
        return Math.round(seconds * 1000f);
    }
}
