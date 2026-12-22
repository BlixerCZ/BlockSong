package net.blixercz.blocksong.platform;

import java.nio.file.Path;

/**
 * The few things common code needs from the mod loader. Every loader project provides one
 * implementation, registered in {@code META-INF/services/net.blixercz.blocksong.platform.Platform}.
 */
public interface Platform {
    /** For example "Fabric" or "NeoForge". */
    String getPlatformName();

    boolean isDevelopmentEnvironment();

    /** The game's config directory. */
    Path getConfigDir();
}
