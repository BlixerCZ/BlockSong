package net.blixercz.blocksong.config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class BlockSongConfigTest {
    @Test
    void roundTrips() {
        BlockSongConfig config = new BlockSongConfig(0.25f);
        assertEquals(config, BlockSongConfig.parse(config.toJson()));
    }

    @Test
    void missingSettingsUseDefaults() {
        assertEquals(BlockSongConfig.DEFAULT, BlockSongConfig.parse("{}"));
    }

    @Test
    void invalidFilesAreRejected() {
        for (String json : new String[]{"", "[]", "{", "{\"unfocused_volume\": 1.5}", "{\"unfocused_volume\": -1}", "{\"unfocused_volume\": \"loud\"}"}) {
            assertThrows(IllegalArgumentException.class, () -> BlockSongConfig.parse(json), json);
        }
    }
}
