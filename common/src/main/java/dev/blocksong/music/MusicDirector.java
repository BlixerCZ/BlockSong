package dev.blocksong.music;

import dev.blocksong.BlockSong;
import dev.blocksong.audio.MusicEngine;
import dev.blocksong.config.ConfigManager;
import dev.blocksong.perf.TimingWindow;
import dev.blocksong.script.TrackDefinition;
import dev.blocksong.script.TrackLibrary;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.profiling.Profiler;
import net.minecraft.util.profiling.ProfilerFiller;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Picks the track to play from the loaded scripts and tells the {@link MusicEngine}.
 *
 * <p>Every {@value #EVAL_INTERVAL_TICKS} ticks the tracks are tested from the highest priority down;
 * the first whose condition holds wins. A different winner must hold for {@value #SWITCH_DELAY_TICKS}
 * ticks before the music changes, so walking along a biome border doesn't flip the music back and
 * forth. When no track matches, BlockSong steps aside and vanilla music plays.
 *
 * <p>Sound files are read and opened on a background thread; the old track keeps playing until the
 * new one is ready, then both crossfade on the same audio frame.
 *
 * <p>While the player can hear a jukebox, the music is paused. Tracks are still chosen meanwhile, so
 * the right one comes back afterwards.
 */
public final class MusicDirector {
    public static final int EVAL_INTERVAL_TICKS = 5;
    public static final int SWITCH_DELAY_TICKS = 20;
    /** Timing statistics cover the last 10 seconds. */
    private static final int STATS_TICKS = 200;
    private static final int VOLUME_RAMP_MS = 50;
    private static final int FOCUS_RAMP_MS = 400;
    private static final int JUKEBOX_FADE_OUT_MS = 1000;
    private static final int JUKEBOX_FADE_IN_MS = 2000;

    private static final MusicDirector INSTANCE = new MusicDirector();

    private final MusicEngine engine = new MusicEngine();
    private final StructureTracker structures = new StructureTracker();
    private final JukeboxTracker jukeboxes = new JukeboxTracker();
    private final Set<String> reportedRuntimeErrors = new HashSet<>();
    private final ExecutorService loader = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "BlockSong Loader");
        t.setDaemon(true);
        return t;
    });

    /** The track chosen by the scripts (may still be loading). */
    private @Nullable TrackDefinition current;
    /** The track whose audio is actually playing, under {@link #currentPlayback}. */
    private @Nullable TrackDefinition playing;
    private @Nullable Object currentPlayback;
    private @Nullable Load loading;
    private @Nullable TrackDefinition pending;
    private long pendingSince;
    private long ticks;
    private int seenGeneration = -1;
    private int reportedGeneration = -1;
    private float lastVolume = -1f;
    private boolean lastFocused = true;
    private boolean paused;

    private final TimingWindow tickTimes = new TimingWindow(STATS_TICKS);
    private final TimingWindow evaluationTimes = new TimingWindow(STATS_TICKS / EVAL_INTERVAL_TICKS);
    private volatile @Nullable LoadInfo lastLoad;

    private record Load(TrackDefinition track, CompletableFuture<LoadResult> result) {
    }

    private record LoadResult(MusicEngine.Prepared prepared, LoadInfo info) {
    }

    /**
     * How the last track was loaded.
     *
     * @param trackId track id
     * @param millis  time to read and open its sound files
     * @param bytes   size of the sound files
     * @param thread  thread that did the work
     */
    public record LoadInfo(String trackId, double millis, long bytes, String thread) {
    }

    /** Main-thread cost of BlockSong over the last 10 seconds, and the last track load. */
    public record Performance(TimingWindow.Summary tick, TimingWindow.Summary evaluation, @Nullable LoadInfo lastLoad) {
    }

    private MusicDirector() {
    }

    public static MusicDirector get() {
        return INSTANCE;
    }

    public MusicEngine engine() {
        return engine;
    }

    public StructureTracker structures() {
        return structures;
    }

    /** True while BlockSong is in charge of the music, so vanilla music must stay silent. */
    public boolean isActive() {
        return current != null;
    }

    /** True while the player can hear a jukebox, so BlockSong and vanilla music give way to it. */
    public boolean isJukeboxPlaying() {
        return jukeboxes.isPlaying();
    }

    public @Nullable TrackDefinition currentTrack() {
        return current;
    }

    /** The track waiting out the switch delay, if any. */
    public @Nullable TrackDefinition pendingTrack() {
        return pending;
    }

    /** True while the sound files of the current track are being loaded. */
    public boolean isLoading() {
        return loading != null;
    }

    public Performance performance() {
        return new Performance(tickTimes.summary(), evaluationTimes.summary(), lastLoad);
    }

    /** Called at the end of every client tick. */
    public void tick(Minecraft minecraft) {
        long start = System.nanoTime();
        ProfilerFiller profiler = Profiler.get();
        profiler.push("blocksong");
        try {
            tickInternal(minecraft, profiler);
        } finally {
            profiler.pop();
            tickTimes.add(System.nanoTime() - start);
        }
    }

    private void tickInternal(Minecraft minecraft, ProfilerFiller profiler) {
        ticks++;
        updateVolume(minecraft);
        updateJukeboxPause(minecraft);
        profiler.push("structures");
        structures.tick(minecraft);
        profiler.pop();
        finishLoading();

        if (minecraft.level == null || minecraft.player == null) {
            pending = null;
            if (current != null) {
                switchTo(minecraft, null);
            }
            return;
        }
        reportLoadErrors(minecraft);

        TrackLibrary.Snapshot library = TrackLibrary.get().snapshot();
        boolean reloaded = library.generation() != seenGeneration;
        if (!reloaded && ticks % EVAL_INTERVAL_TICKS != 0) {
            return;
        }
        seenGeneration = library.generation();

        profiler.push("evaluate");
        long evalStart = System.nanoTime();
        TrackDefinition best = select(library.tracks(), new GameEnvironment(minecraft, structures.snapshot()));
        evaluationTimes.add(System.nanoTime() - evalStart);
        profiler.pop();

        if (sameTrack(best, current)) {
            if (current == playing) {
                playing = best; // a reload may have changed e.g. the priority; keep the music going
            }
            current = best;
            pending = null;
            return;
        }
        if (current == null || reloaded) {
            switchTo(minecraft, best);
            return;
        }
        if (!sameTrack(best, pending)) {
            pending = best;
            pendingSince = ticks;
            return;
        }
        if (ticks - pendingSince >= SWITCH_DELAY_TICKS) {
            switchTo(minecraft, best);
        }
    }

    /** Follows the volume sliders, and the player's setting for when the game window is in the background. */
    private void updateVolume(Minecraft minecraft) {
        boolean focused = minecraft.isWindowActive();
        float volume = minecraft.options.getFinalSoundSourceVolume(SoundSource.MUSIC);
        if (!focused) {
            volume *= ConfigManager.get().unfocusedVolume();
        }
        if (volume != lastVolume) {
            engine.setVolume(volume, focused == lastFocused ? VOLUME_RAMP_MS : FOCUS_RAMP_MS);
            lastVolume = volume;
        }
        lastFocused = focused;
    }

    private void updateJukeboxPause(Minecraft minecraft) {
        jukeboxes.tick(minecraft);
        if (jukeboxes.isPlaying() != paused) {
            paused = jukeboxes.isPlaying();
            engine.setPaused(paused, paused ? JUKEBOX_FADE_OUT_MS : JUKEBOX_FADE_IN_MS);
        }
    }

    /** The highest-priority track whose condition holds, or null. Tracks must be sorted by priority. */
    public @Nullable TrackDefinition select(List<TrackDefinition> tracks, GameEnvironment env) {
        for (TrackDefinition track : tracks) {
            if (test(track, env)) {
                return track;
            }
        }
        return null;
    }

    /** Evaluates a track's condition; a runtime error counts as false and is logged once. */
    public boolean test(TrackDefinition track, GameEnvironment env) {
        try {
            return track.when().test(env);
        } catch (RuntimeException e) {
            if (reportedRuntimeErrors.add(track.id())) {
                BlockSong.LOGGER.error("Error evaluating the condition of track {}: {}", track.id(), track.when().source(), e);
            }
            return false;
        }
    }

    private static boolean sameTrack(@Nullable TrackDefinition a, @Nullable TrackDefinition b) {
        if (a == null || b == null) {
            return a == b;
        }
        return a.id().equals(b.id()) && a.sameAudioAs(b);
    }

    private void switchTo(Minecraft minecraft, @Nullable TrackDefinition track) {
        boolean wasActive = isActive();
        cancelLoading();
        current = track;
        pending = null;
        if (track == null) {
            if (currentPlayback != null) {
                engine.stop(currentPlayback, fadeOutMs());
                currentPlayback = null;
                playing = null;
            }
            BlockSong.LOGGER.debug("No track matches, handing music back to vanilla");
            return;
        }
        if (!wasActive) {
            // Take over from vanilla: stop whatever MusicManager is playing (e.g. menu music).
            minecraft.getMusicManager().stopPlaying();
        }
        ResourceManager resources = minecraft.getResourceManager();
        loading = new Load(track, CompletableFuture.supplyAsync(() -> load(resources, track), loader));
    }

    /** Starts the loaded track, crossfading from the one playing. Called every tick on the client thread. */
    private void finishLoading() {
        Load load = loading;
        if (load == null || !load.result().isDone()) {
            return;
        }
        loading = null;
        LoadResult result;
        try {
            result = load.result().join();
        } catch (CompletionException e) {
            BlockSong.LOGGER.error("Loading track {} failed", load.track().id(), e.getCause());
            result = null;
        }
        if (result == null || result.prepared().isEmpty()) {
            if (result != null) {
                result.prepared().close();
            }
            if (currentPlayback != null) {
                engine.stop(currentPlayback, fadeOutMs());
                currentPlayback = null;
                playing = null;
            }
            return;
        }
        lastLoad = result.info();
        Object playback = new Object();
        engine.play(playback, result.prepared(), seconds(load.track().fadeIn()), currentPlayback, fadeOutMs());
        currentPlayback = playback;
        playing = load.track();
        BlockSong.LOGGER.info("Now playing {} (priority {}, from {}; loaded in {} ms)", playing.id(), playing.priority(), playing.source(),
                String.format(java.util.Locale.ROOT, "%.1f", result.info().millis()));
    }

    /** Drops a load that is no longer wanted; its decoders are freed once it completes. */
    private void cancelLoading() {
        if (loading != null) {
            loading.result().thenAccept(result -> result.prepared().close());
            loading = null;
        }
    }

    private int fadeOutMs() {
        return playing != null ? seconds(playing.fadeOut()) : 0;
    }

    private static int seconds(float s) {
        return Math.round(s * 1000f);
    }

    /** Reads and opens a track's sound files. Runs on the loader thread. */
    private static LoadResult load(ResourceManager resources, TrackDefinition track) {
        long start = System.nanoTime();
        long bytes = 0;
        List<MusicEngine.Stream> streams = new ArrayList<>();
        for (TrackDefinition.Layer layer : track.layers()) {
            byte[] data = readSound(resources, layer);
            if (data != null) {
                bytes += data.length;
                streams.add(new MusicEngine.Stream(layer.sound(), data, layer.volume() * track.volume(), true));
            }
        }
        MusicEngine.Prepared prepared = MusicEngine.prepare(streams);
        LoadInfo info = new LoadInfo(track.id(), (System.nanoTime() - start) / 1e6, bytes, Thread.currentThread().getName());
        return new LoadResult(prepared, info);
    }

    private static byte @Nullable [] readSound(ResourceManager resources, TrackDefinition.Layer layer) {
        Identifier file = Identifier.fromNamespaceAndPath(layer.namespace(), layer.filePath());
        Optional<Resource> resource = resources.getResource(file);
        if (resource.isEmpty()) {
            BlockSong.LOGGER.error("Sound file {} not found in any resource pack", file);
            return null;
        }
        try (InputStream in = resource.get().open()) {
            return in.readAllBytes();
        } catch (IOException e) {
            BlockSong.LOGGER.error("Cannot read sound file {}", file, e);
            return null;
        }
    }

    /** Tells the player in chat once per reload if track files failed to load. */
    private void reportLoadErrors(Minecraft minecraft) {
        TrackLibrary.Snapshot library = TrackLibrary.get().snapshot();
        if (library.generation() == reportedGeneration || minecraft.player == null) {
            return;
        }
        reportedGeneration = library.generation();
        reportedRuntimeErrors.clear();
        int errors = library.errors().size();
        if (errors > 0) {
            minecraft.player.sendSystemMessage(Component.literal("[BlockSong] ").withStyle(ChatFormatting.GOLD)
                    .append(Component.literal(errors + " track file" + (errors == 1 ? "" : "s") + " failed to load. ")
                            .withStyle(ChatFormatting.RED))
                    .append(Component.literal("Run /blocksong status for details.").withStyle(ChatFormatting.GRAY)));
        }
    }
}
