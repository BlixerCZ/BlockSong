package net.blixercz.blocksong.music;

import net.blixercz.blocksong.BlockSong;
import net.blixercz.blocksong.audio.MusicEngine;
import net.blixercz.blocksong.blocks.BlockScanner;
import net.blixercz.blocksong.config.ConfigManager;
import net.blixercz.blocksong.perf.TimingWindow;
import net.blixercz.blocksong.script.TrackDefinition;
import net.blixercz.blocksong.script.TrackLibrary;
import net.blixercz.blocksong.script.expr.Environment;
import net.blixercz.blocksong.version.Game;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.WinScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.profiling.ProfilerFiller;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Picks the track to play from the loaded scripts and tells the {@link MusicEngine}.
 *
 * <p>Every {@value #EVAL_INTERVAL_TICKS} ticks the tracks are tested from the highest priority down;
 * the first whose condition holds wins. A different winner must hold for {@value #SWITCH_DELAY_TICKS}
 * ticks before the music changes, so walking along a biome border doesn't flip the music back and
 * forth. When no track matches, BlockSong steps aside and vanilla music plays.
 *
 * <p>The menu and the credits have tracks of their own ({@link TrackDefinition.Context}); the music
 * changes at once when the player gets there or back.
 *
 * <p>Sound files are read and opened on a background thread; the old track keeps playing until the
 * new one is ready, then both crossfade on the same audio frame.
 *
 * <p>A track with several songs or a delay between them plays one song at a time; the next one is loaded
 * shortly before the current one ends.
 *
 * <p>Ambient tracks play over the music, see {@link AmbientDirector}. Volumes that are expressions are
 * evaluated together with the conditions; the audio thread glides to the new values.
 *
 * <p>While the player can hear a jukebox, the music is paused. Tracks are still chosen meanwhile, so
 * the right one comes back afterwards.
 */
public final class MusicDirector {
    public static final int EVAL_INTERVAL_TICKS = 5;
    public static final int SWITCH_DELAY_TICKS = 20;
    /**
     * The server sends the player's advancements shortly after joining, or not at all if there are none
     * yet. Conditions that ask for them, or for blocks still being searched, wait this long.
     */
    private static final int JOIN_GRACE_TICKS = 40;
    /** Timing statistics cover the last 10 seconds. */
    private static final int STATS_TICKS = 200;
    private static final int VOLUME_RAMP_MS = 50;
    private static final int FOCUS_RAMP_MS = 400;
    private static final int JUKEBOX_FADE_OUT_MS = 1000;
    private static final int JUKEBOX_FADE_IN_MS = 2000;
    private static final int GAME_PAUSE_FADE_MS = 200;

    private static final MusicDirector INSTANCE = new MusicDirector();

    private final MusicEngine engine = new MusicEngine();
    private final StructureTracker structures = new StructureTracker();
    private final JukeboxTracker jukeboxes = new JukeboxTracker();
    private final BlockScanner blocks = new BlockScanner();
    private final Set<String> reportedRuntimeErrors = new HashSet<>();
    private final SongLoader loader = new SongLoader();
    private final TrackPlayer music = new TrackPlayer(engine.music(), loader);
    private final AmbientDirector ambient = new AmbientDirector(engine.ambient(), loader);

    private @Nullable TrackDefinition pending;
    /** Tick when {@link #pending} (null = no music) started to win, or -1 when no change is pending. */
    private long pendingSince = -1;
    private long ticks;
    private int ticksInWorld;
    private TrackDefinition.@Nullable Context context;
    private int seenGeneration = -1;
    private int reportedGeneration = -1;
    private float lastVolume = -1f;
    private boolean lastFocused = true;
    private boolean musicPaused;
    private boolean ambientPaused;
    private float lastAmbientVolume = -1f;

    private final TimingWindow tickTimes = new TimingWindow(STATS_TICKS);
    private final TimingWindow evaluationTimes = new TimingWindow(STATS_TICKS / EVAL_INTERVAL_TICKS);

    /**
     * How the last song was loaded.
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

    public BlockScanner blocks() {
        return blocks;
    }

    /** True while BlockSong is in charge of the music, so vanilla music must stay silent. */
    public boolean isActive() {
        return music.track() != null;
    }

    /** True while the player can hear a jukebox, so BlockSong and vanilla music give way to it. */
    public boolean isJukeboxPlaying() {
        return jukeboxes.isPlaying();
    }

    /** The music track chosen by the scripts (may still be loading). */
    public @Nullable TrackDefinition currentTrack() {
        return music.track();
    }

    /** Volumes the layers of the current music track are at or moving to, by song and layer; empty if none plays. */
    public float[][] currentLevels() {
        return music.levels();
    }

    /** The ambient tracks playing now. */
    public List<TrackDefinition> ambientTracks() {
        return ambient.players().stream().map(TrackPlayer::track).toList();
    }

    /** The track waiting out the switch delay, if any. */
    public @Nullable TrackDefinition pendingTrack() {
        return pending;
    }

    /** True while the sound files of the current track are being loaded. */
    public boolean isLoading() {
        return music.isLoading();
    }

    public Performance performance() {
        return new Performance(tickTimes.summary(), evaluationTimes.summary(), loader.lastLoad());
    }

    /** Called at the end of every client tick. */
    public void tick(Minecraft minecraft) {
        long start = System.nanoTime();
        ProfilerFiller profiler = Game.profiler(minecraft);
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
        updatePauses(minecraft);
        profiler.push("structures");
        structures.tick(minecraft);
        profiler.popPush("blocks");
        blocks.tick(minecraft.level);
        profiler.pop();
        Supplier<@Nullable Environment> now = () -> contextOf(minecraft) == TrackDefinition.Context.WORLD
                ? new GameEnvironment(minecraft, structures.snapshot(), blocks, false, false) : null;
        music.tick(minecraft, now);
        ambient.tick(minecraft, now);

        TrackDefinition.Context here = contextOf(minecraft);
        if (minecraft.level == null || minecraft.player == null) {
            ticksInWorld = 0;
        } else {
            ticksInWorld++;
            reportLoadErrors(minecraft);
        }

        TrackLibrary.Snapshot library = TrackLibrary.get().snapshot();
        boolean reloaded = library.generation() != seenGeneration;
        boolean moved = here != context;
        if (!reloaded && !moved && ticks % EVAL_INTERVAL_TICKS != 0) {
            return;
        }

        profiler.push("evaluate");
        long evalStart = System.nanoTime();
        GameEnvironment env = here == TrackDefinition.Context.WORLD
                ? new GameEnvironment(minecraft, structures.snapshot(), blocks, false, ticksInWorld < JOIN_GRACE_TICKS) : null;
        TrackDefinition best = select(library.tracks(), here, env);
        boolean decided = env == null || !env.isIncomplete(); // otherwise wait until the server has told us enough
        if (decided) {
            chooseMusic(minecraft, best, reloaded || moved, env);
            music.updateLevels(env);
            List<TrackDefinition> wanted = selectAmbient(library.tracks(), here, env);
            if (env == null || !env.isIncomplete()) {
                ambient.update(minecraft, wanted, reloaded || moved, ticks, env);
            }
            seenGeneration = library.generation();
            context = here;
        }
        evaluationTimes.add(System.nanoTime() - evalStart);
        profiler.pop();
    }

    /** Plays the best matching track, after the switch delay unless {@code immediately}. */
    private void chooseMusic(Minecraft minecraft, @Nullable TrackDefinition best, boolean immediately, @Nullable GameEnvironment env) {
        TrackDefinition current = music.track();
        if (sameTrack(best, current)) {
            if (best != null) {
                music.refresh(best); // a reload may have changed e.g. the priority; keep the music going
            }
            pending = null;
            pendingSince = -1;
        } else if (current == null || immediately) {
            switchTo(minecraft, best, env);
        } else if (!sameTrack(best, pending) || pendingSince < 0) { // null may also be a pending choice
            pending = best;
            pendingSince = ticks;
        } else if (ticks - pendingSince >= SWITCH_DELAY_TICKS) {
            switchTo(minecraft, best, env);
        }
    }

    /** Follows the volume sliders, and the player's setting for when the game window is in the background. */
    private void updateVolume(Minecraft minecraft) {
        boolean focused = minecraft.isWindowActive();
        float background = focused ? 1f : ConfigManager.get().unfocusedVolume();
        int ramp = focused == lastFocused ? VOLUME_RAMP_MS : FOCUS_RAMP_MS;
        float volume = Game.outputVolume(minecraft, SoundSource.MUSIC) * background;
        if (volume != lastVolume) {
            engine.music().setVolume(volume, ramp);
            lastVolume = volume;
        }
        float ambientVolume = Game.outputVolume(minecraft, SoundSource.AMBIENT) * background;
        if (ambientVolume != lastAmbientVolume) {
            engine.ambient().setVolume(ambientVolume, ramp);
            lastAmbientVolume = ambientVolume;
        }
        lastFocused = focused;
    }

    /** Music gives way to jukeboxes. Ambient sounds stop with the world while the game is paused, like vanilla's. */
    private void updatePauses(Minecraft minecraft) {
        jukeboxes.tick(minecraft);
        if (jukeboxes.isPlaying() != musicPaused) {
            musicPaused = jukeboxes.isPlaying();
            engine.music().setPaused(musicPaused, musicPaused ? JUKEBOX_FADE_OUT_MS : JUKEBOX_FADE_IN_MS);
        }
        if (minecraft.isPaused() != ambientPaused) {
            ambientPaused = minecraft.isPaused();
            engine.ambient().setPaused(ambientPaused, GAME_PAUSE_FADE_MS);
        }
    }

    private static TrackDefinition.Context contextOf(Minecraft minecraft) {
        if (Game.screen(minecraft) instanceof WinScreen) {
            return TrackDefinition.Context.CREDITS;
        }
        return minecraft.level != null && minecraft.player != null ? TrackDefinition.Context.WORLD : TrackDefinition.Context.MENU;
    }

    /**
     * The highest-priority music track for the context whose condition holds, or null. Tracks must be sorted by
     * priority; {@code env} is only needed in a world.
     */
    private @Nullable TrackDefinition select(List<TrackDefinition> tracks, TrackDefinition.Context context, @Nullable GameEnvironment env) {
        for (TrackDefinition track : tracks) {
            if (track.type() == TrackDefinition.Type.MUSIC && track.context() == context && (env == null || test(track, env))) {
                return track;
            }
        }
        return null;
    }

    /** All ambient tracks for the context whose conditions hold, highest priority first, up to the limit. */
    private List<TrackDefinition> selectAmbient(List<TrackDefinition> tracks, TrackDefinition.Context context, @Nullable GameEnvironment env) {
        List<TrackDefinition> matching = new ArrayList<>();
        for (TrackDefinition track : tracks) {
            if (matching.size() < AmbientDirector.MAX_TRACKS && track.type() == TrackDefinition.Type.AMBIENT
                    && track.context() == context && (env == null || test(track, env))) {
                matching.add(track);
            }
        }
        return matching;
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
        return a == null ? b == null : a.sameTrack(b);
    }

    private void switchTo(Minecraft minecraft, @Nullable TrackDefinition track, @Nullable GameEnvironment env) {
        pending = null;
        pendingSince = -1;
        if (track == null) {
            music.stop();
            BlockSong.LOGGER.debug("No track matches, handing music back to vanilla");
            return;
        }
        if (!isActive()) {
            // Take over from vanilla: stop whatever MusicManager is playing (e.g. menu music).
            minecraft.getMusicManager().stopPlaying();
        }
        music.play(minecraft, track, env);
        BlockSong.LOGGER.info("Now playing {} (priority {}, from {})", track.id(), track.priority(), track.source());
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
