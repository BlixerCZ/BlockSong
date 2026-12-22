package net.blixercz.blocksong.platform;

import net.blixercz.blocksong.BlockSong;

import java.util.ServiceLoader;

/** Looks up the loader-specific service implementations. */
public final class Services {
    public static final Platform PLATFORM = load(Platform.class);

    private Services() {
    }

    private static <T> T load(Class<T> type) {
        T service = ServiceLoader.load(type, Services.class.getClassLoader())
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No implementation of " + type.getName() + " for this loader"));
        BlockSong.LOGGER.debug("Loaded {} for service {}", service, type.getName());
        return service;
    }
}
