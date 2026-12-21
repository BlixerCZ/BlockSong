package dev.blocksong.music;

import dev.blocksong.BlockSong;
import net.minecraft.resources.Identifier;

import java.util.List;

/** Hardcoded tracks used until the script system exists. */
public final class BuiltinTracks {
    /** A synthesized 4-bar loop (Am - F - C - G, 90 BPM) for testing the engine. */
    public static final MusicTrack TEST_LOOP = new MusicTrack(
            Identifier.fromNamespaceAndPath(BlockSong.MOD_ID, "test_loop"),
            List.of(new MusicTrack.Layer(Identifier.fromNamespaceAndPath(BlockSong.MOD_ID, "music/test_loop.ogg"), 1f)));

    private BuiltinTracks() {
    }
}
