package dev.blocksong.music;

import dev.blocksong.BlockSong;
import dev.blocksong.audio.MusicEngine;
import dev.blocksong.script.TrackDefinition;
import dev.blocksong.script.TrackLibrary;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.sounds.SoundSource;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Picks the track to play from the loaded scripts and tells the {@link MusicEngine}.
 *
 * <p>Every {@value #EVAL_INTERVAL_TICKS} ticks the tracks are tested from the highest priority down;
 * the first whose condition holds wins. A different winner must hold for {@value #SWITCH_DELAY_TICKS}
 * ticks before the music changes, so walking along a biome border doesn't flip the music back and
 * forth. When no track matches, BlockSong steps aside and vanilla music plays.
 */
public final class MusicDirector {
    public static final int EVAL_INTERVAL_TICKS = 5;
    public static final int SWITCH_DELAY_TICKS = 20;

    private static final MusicDirector INSTANCE = new MusicDirector();

    private final MusicEngine engine = new MusicEngine();
    private final StructureTracker structures = new StructureTracker();
    private final Set<String> reportedRuntimeErrors = new HashSet<>();

    private @Nullable TrackDefinition current;
    private @Nullable Object currentPlayback;
    private @Nullable TrackDefinition pending;
    private long pendingSince;
    private long ticks;
    private int seenGeneration = -1;
    private int reportedGeneration = -1;
    private float lastVolume = -1f;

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

    public @Nullable TrackDefinition currentTrack() {
        return current;
    }

    /** The track waiting out the switch delay, if any. */
    public @Nullable TrackDefinition pendingTrack() {
        return pending;
    }

    /** Called at the end of every client tick. */
    public void tick(Minecraft minecraft) {
        ticks++;
        float volume = minecraft.options.getFinalSoundSourceVolume(SoundSource.MUSIC);
        if (volume != lastVolume) {
            engine.setVolume(volume);
            lastVolume = volume;
        }
        structures.tick(minecraft);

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

        TrackDefinition best = select(library.tracks(), new GameEnvironment(minecraft, structures.snapshot()));
        if (sameTrack(best, current)) {
            current = best; // a reload may have changed e.g. the priority; keep the music going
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
        if (currentPlayback != null) {
            float fadeOut = current != null ? current.fadeOut() : 0f;
            engine.stop(currentPlayback, seconds(fadeOut));
            currentPlayback = null;
        }
        current = track;
        pending = null;
        if (track == null) {
            BlockSong.LOGGER.debug("No track matches, handing music back to vanilla");
            return;
        }
        if (!wasActive) {
            // Take over from vanilla: stop whatever MusicManager is playing (e.g. menu music).
            minecraft.getMusicManager().stopPlaying();
        }

        List<MusicEngine.Stream> streams = new ArrayList<>();
        for (TrackDefinition.Layer layer : track.layers()) {
            byte[] data = readSound(minecraft, layer);
            if (data != null) {
                streams.add(new MusicEngine.Stream(layer.sound(), data, layer.volume() * track.volume(), true));
            }
        }
        Object playback = new Object();
        engine.play(playback, streams, seconds(track.fadeIn()));
        currentPlayback = playback;
        BlockSong.LOGGER.info("Now playing {} (priority {}, from {})", track.id(), track.priority(), track.source());
    }

    private static int seconds(float s) {
        return Math.round(s * 1000f);
    }

    private static byte @Nullable [] readSound(Minecraft minecraft, TrackDefinition.Layer layer) {
        Identifier file = Identifier.fromNamespaceAndPath(layer.namespace(), layer.filePath());
        Optional<Resource> resource = minecraft.getResourceManager().getResource(file);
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
