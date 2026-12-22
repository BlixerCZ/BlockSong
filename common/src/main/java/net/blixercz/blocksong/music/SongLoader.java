package net.blixercz.blocksong.music;

import net.blixercz.blocksong.BlockSong;
import net.blixercz.blocksong.audio.MusicEngine;
import net.blixercz.blocksong.script.TrackDefinition;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Picks the next song of a track and reads its sound files on a background thread. Used from the client thread. */
final class SongLoader {
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "BlockSong Loader");
        t.setDaemon(true);
        return t;
    });
    private final Random random = new Random();
    /** Remembered per track id, so coming back to a place starts with another song. */
    private final Map<String, Rotation> rotations = new HashMap<>();
    private MusicDirector.@Nullable LoadInfo lastLoad;

    private record Rotation(List<List<String>> sounds, SongPicker picker) {
    }

    private record Result(MusicEngine.Prepared prepared, MusicDirector.LoadInfo info) {
    }

    /** A song on its way. Either take its result or cancel it. */
    final class Load {
        private final TrackDefinition track;
        private final CompletableFuture<Result> result;

        private Load(TrackDefinition track, CompletableFuture<Result> result) {
            this.track = track;
            this.result = result;
        }

        boolean isDone() {
            return result.isDone();
        }

        /** The loaded song, or null if loading failed or nothing in it can be played. */
        MusicEngine.@Nullable Prepared take() {
            try {
                Result r = result.join();
                if (!r.prepared().isEmpty()) {
                    lastLoad = r.info();
                    return r.prepared();
                }
                r.prepared().close();
            } catch (CompletionException e) {
                BlockSong.LOGGER.error("Loading track {} failed", track.id(), e.getCause());
            }
            return null;
        }

        /** Drops the song; its decoders are freed once it has been loaded. */
        void cancel() {
            result.thenAccept(r -> r.prepared().close());
        }
    }

    /** Starts loading the track's next song. If none of its files can be played, tries the other songs. */
    Load load(Minecraft minecraft, TrackDefinition track) {
        int first = rotation(track).picker().next();
        ResourceManager resources = minecraft.getResourceManager();
        return new Load(track, CompletableFuture.supplyAsync(() -> read(resources, track, first), executor));
    }

    private Rotation rotation(TrackDefinition track) {
        List<List<String>> sounds = track.sounds();
        Rotation rotation = rotations.get(track.id());
        if (rotation == null || !rotation.sounds().equals(sounds)) {
            rotation = new Rotation(sounds, new SongPicker(sounds.size(), random));
            rotations.put(track.id(), rotation);
        }
        return rotation;
    }

    /** Lets {@code track} go on with its song number {@code song}, which {@code previous} has started. */
    void continueRotation(TrackDefinition previous, TrackDefinition track, int song) {
        if (previous.sounds().equals(track.sounds())) {
            rotations.put(track.id(), rotation(previous)); // the next song may have been picked already
        } else {
            rotation(track).picker().playing(song);
        }
    }

    /** A random silence for the track, in seconds. */
    float pickDelay(TrackDefinition track) {
        TrackDefinition.Delay delay = track.loopDelay();
        return delay.min() + random.nextFloat() * (delay.max() - delay.min());
    }

    MusicDirector.@Nullable LoadInfo lastLoad() {
        return lastLoad;
    }

    /** Reads and opens the sound files of the first song that can be played. Runs on the loader thread. */
    private static Result read(ResourceManager resources, TrackDefinition track, int first) {
        int songs = track.songs().size();
        Result result = readSong(resources, track, first);
        for (int i = 1; i < songs && result.prepared().isEmpty(); i++) {
            result = readSong(resources, track, (first + i) % songs);
        }
        return result;
    }

    private static Result readSong(ResourceManager resources, TrackDefinition track, int songIndex) {
        long start = System.nanoTime();
        long bytes = 0;
        List<TrackDefinition.Layer> layers = track.songs().get(songIndex).layers();
        List<MusicEngine.Stream> streams = new ArrayList<>();
        for (int i = 0; i < layers.size(); i++) {
            byte[] data = readSound(resources, layers.get(i));
            if (data != null) {
                bytes += data.length;
                streams.add(new MusicEngine.Stream(layers.get(i).sound(), data, i, track.isGaplessLoop()));
            }
        }
        MusicEngine.Prepared prepared = MusicEngine.prepare(songIndex, streams);
        return new Result(prepared, new MusicDirector.LoadInfo(track.id(), (System.nanoTime() - start) / 1e6, bytes, Thread.currentThread().getName()));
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
}
