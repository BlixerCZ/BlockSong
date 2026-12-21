package dev.blocksong.music;

import dev.blocksong.BlockSong;
import dev.blocksong.audio.MusicEngine;
import net.minecraft.client.Minecraft;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.sounds.SoundSource;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Decides every client tick which track should play and tells the {@link MusicEngine}.
 * While BlockSong plays something, vanilla's {@code MusicManager} is muted (see MusicManagerMixin).
 */
public final class MusicDirector {
    private static final int CROSSFADE_MS = 3000;
    private static final int FADE_OUT_MS = 2000;

    private static final MusicDirector INSTANCE = new MusicDirector();

    private final MusicEngine engine = new MusicEngine();
    private @Nullable MusicTrack currentTrack;
    /** Identifies the current playback in the engine; a new one for every start. */
    private @Nullable Object currentPlayback;
    private float lastVolume = -1f;

    private MusicDirector() {
    }

    public static MusicDirector get() {
        return INSTANCE;
    }

    public MusicEngine engine() {
        return engine;
    }

    /** True while BlockSong is in charge of the music, so vanilla music must stay silent. */
    public boolean isActive() {
        return currentTrack != null;
    }

    /** Called at the end of every client tick. */
    public void tick(Minecraft minecraft) {
        float volume = minecraft.options.getFinalSoundSourceVolume(SoundSource.MUSIC);
        if (volume != lastVolume) {
            engine.setVolume(volume);
            lastVolume = volume;
        }

        MusicTrack wanted = chooseTrack(minecraft);
        if (wanted != currentTrack) {
            switchTo(minecraft, wanted);
        }
    }

    /** The music selection. For now: the test loop whenever the player is in a world. */
    private @Nullable MusicTrack chooseTrack(Minecraft minecraft) {
        if (minecraft.level == null || minecraft.player == null) {
            return null;
        }
        return BuiltinTracks.TEST_LOOP;
    }

    private void switchTo(Minecraft minecraft, @Nullable MusicTrack track) {
        boolean wasActive = isActive();
        if (currentPlayback != null) {
            engine.stop(currentPlayback, track == null ? FADE_OUT_MS : CROSSFADE_MS);
            currentPlayback = null;
        }
        currentTrack = track;
        if (track == null) {
            BlockSong.LOGGER.debug("Music stopped");
            return;
        }
        if (!wasActive) {
            // Take over from vanilla: stop whatever MusicManager is playing (e.g. menu music).
            minecraft.getMusicManager().stopPlaying();
        }

        List<MusicEngine.Stream> streams = new ArrayList<>();
        for (MusicTrack.Layer layer : track.layers()) {
            byte[] data = readResource(minecraft, layer);
            if (data != null) {
                streams.add(new MusicEngine.Stream(layer.file().toString(), data, layer.volume(), true));
            }
        }
        Object playback = new Object();
        engine.play(playback, streams, wasActive ? CROSSFADE_MS : 0);
        currentPlayback = playback;
        BlockSong.LOGGER.info("Now playing {}", track.id());
    }

    private static byte @Nullable [] readResource(Minecraft minecraft, MusicTrack.Layer layer) {
        Optional<Resource> resource = minecraft.getResourceManager().getResource(layer.file());
        if (resource.isEmpty()) {
            BlockSong.LOGGER.error("Music file {} not found in any resource pack", layer.file());
            return null;
        }
        try (InputStream in = resource.get().open()) {
            return in.readAllBytes();
        } catch (IOException e) {
            BlockSong.LOGGER.error("Cannot read music file {}", layer.file(), e);
            return null;
        }
    }
}
