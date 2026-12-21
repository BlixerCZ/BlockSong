package dev.blocksong;

import dev.blocksong.music.MusicDirector;
import dev.blocksong.platform.Services;
import net.minecraft.client.Minecraft;

/** Client-side entry points, called by each loader's glue code. */
public final class BlockSongClient {
    private BlockSongClient() {
    }

    public static void init() {
        BlockSong.LOGGER.info("{} starting on {}", BlockSong.MOD_NAME, Services.PLATFORM.getPlatformName());
    }

    /** Call at the end of every client tick. */
    public static void tick(Minecraft minecraft) {
        MusicDirector.get().tick(minecraft);
    }
}
