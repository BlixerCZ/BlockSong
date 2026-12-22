package net.blixercz.blocksong.script;

import net.blixercz.blocksong.BlockSong;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;

import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Loads all track files from the resource packs: {@code assets/<namespace>/blocksong/tracks/**.json}.
 * A file in a higher resource pack replaces the file with the same path in a lower one.
 * Reloads with the resource packs (F3+T, changing packs).
 */
public final class TrackLibrary implements ResourceManagerReloadListener {
    public static final String DIRECTORY = "blocksong/tracks";
    public static final Identifier RELOAD_LISTENER_ID = Identifier.fromNamespaceAndPath(BlockSong.MOD_ID, "tracks");

    private static final TrackLibrary INSTANCE = new TrackLibrary();

    /** A track file that could not be used. */
    public record LoadError(String file, String pack, String message) {
    }

    /**
     * Everything loaded by one reload.
     *
     * @param tracks     enabled tracks, highest priority first, then by id
     * @param errors     files that failed to load
     * @param disabled   ids of tracks switched off with {@code "enabled": false}
     * @param generation increases with every reload
     */
    public record Snapshot(List<TrackDefinition> tracks, List<LoadError> errors, List<String> disabled, int generation) {
        static final Snapshot EMPTY = new Snapshot(List.of(), List.of(), List.of(), 0);
    }

    private volatile Snapshot snapshot = Snapshot.EMPTY;

    private TrackLibrary() {
    }

    public static TrackLibrary get() {
        return INSTANCE;
    }

    public Snapshot snapshot() {
        return snapshot;
    }

    @Override
    public void onResourceManagerReload(ResourceManager manager) {
        List<TrackDefinition> tracks = new ArrayList<>();
        List<LoadError> errors = new ArrayList<>();
        List<String> disabled = new ArrayList<>();
        Map<Identifier, Resource> files = new TreeMap<>(manager.listResources(DIRECTORY, id -> id.getPath().endsWith(".json")));

        for (Map.Entry<Identifier, Resource> entry : files.entrySet()) {
            Identifier file = entry.getKey();
            String path = file.getPath();
            String trackId = file.getNamespace() + ":" + path.substring(DIRECTORY.length() + 1, path.length() - ".json".length());
            String pack = entry.getValue().sourcePackId();
            String fileName = "assets/" + file.getNamespace() + "/" + path;
            try (Reader reader = entry.getValue().openAsReader()) {
                TrackDefinition track = TrackParser.parse(trackId, pack, reader);
                if (track == null) {
                    disabled.add(trackId);
                    continue;
                }
                for (TrackDefinition.Song song : track.songs()) {
                    for (TrackDefinition.Layer layer : song.layers()) {
                        Identifier sound = Identifier.fromNamespaceAndPath(layer.namespace(), layer.filePath());
                        if (manager.getResource(sound).isEmpty()) {
                            throw new TrackParseException("Sound '" + layer.sound() + "' not found: no resource pack has assets/"
                                    + layer.namespace() + "/" + layer.filePath());
                        }
                    }
                }
                tracks.add(track);
            } catch (TrackParseException e) {
                errors.add(new LoadError(fileName, pack, e.getMessage()));
            } catch (IOException e) {
                errors.add(new LoadError(fileName, pack, "Cannot read file: " + e.getMessage()));
            }
        }

        tracks.sort(Comparator.comparingInt(TrackDefinition::priority).reversed().thenComparing(TrackDefinition::id));
        snapshot = new Snapshot(List.copyOf(tracks), List.copyOf(errors), List.copyOf(disabled), snapshot.generation() + 1);

        BlockSong.LOGGER.info("Loaded {} music track(s), {} disabled, {} with errors", tracks.size(), disabled.size(), errors.size());
        for (LoadError error : errors) {
            BlockSong.LOGGER.error("Track file {} (pack '{}'): {}", error.file(), error.pack(), error.message());
        }
    }
}
