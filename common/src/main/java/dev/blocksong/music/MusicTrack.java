package dev.blocksong.music;

import net.minecraft.resources.Identifier;

import java.util.List;

/**
 * A piece of music made of one or more layers (stems) that play in sync.
 * Today tracks are hardcoded in {@link BuiltinTracks}; later they come from user scripts.
 *
 * @param id     unique id of the track
 * @param layers the stems, all with the same length and tempo
 */
public record MusicTrack(Identifier id, List<Layer> layers) {
    /**
     * @param file   an Ogg Vorbis file in a resource pack, for example {@code blocksong:music/test_loop.ogg}
     *               (stored at {@code assets/blocksong/music/test_loop.ogg})
     * @param volume gain of the layer, 0..1
     */
    public record Layer(Identifier file, float volume) {
    }
}
