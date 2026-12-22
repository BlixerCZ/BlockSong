package net.blixercz.blocksong.config;

import net.blixercz.blocksong.BlockSong;
import net.blixercz.blocksong.platform.Services;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Holds the current settings and reads and writes their file. Client thread only. */
public final class ConfigManager {
    private static BlockSongConfig current = BlockSongConfig.DEFAULT;

    private ConfigManager() {
    }

    public static BlockSongConfig get() {
        return current;
    }

    private static Path file() {
        return Services.PLATFORM.getConfigDir().resolve(BlockSong.MOD_ID + ".json");
    }

    /** False until the game has started with BlockSong for the first time. */
    public static boolean exists() {
        return Files.exists(file());
    }

    /** Reads the file, or creates it with the defaults. An invalid file is reported and left as it is. */
    public static void load() {
        Path file = file();
        if (Files.notExists(file)) {
            set(BlockSongConfig.DEFAULT);
            return;
        }
        try {
            current = BlockSongConfig.parse(Files.readString(file));
        } catch (IOException | IllegalArgumentException e) {
            BlockSong.LOGGER.error("Cannot read {}, using default settings: {}", file, e.getMessage());
            current = BlockSongConfig.DEFAULT;
        }
    }

    /** Applies the settings and saves them. Returns false if they could not be saved. */
    public static boolean set(BlockSongConfig config) {
        current = config;
        Path file = file();
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, config.toJson());
            return true;
        } catch (IOException e) {
            BlockSong.LOGGER.error("Cannot save {}", file, e);
            return false;
        }
    }
}
