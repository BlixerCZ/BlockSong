package dev.blocksong.script;

import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TrackParserTest {
    private static TrackDefinition parse(String json) throws TrackParseException {
        return TrackParser.parse("test:track", "test_pack", new StringReader(json));
    }

    private static String errorOf(String json) {
        return assertThrows(TrackParseException.class, () -> parse(json)).getMessage();
    }

    @Test
    void minimalTrack() throws Exception {
        TrackDefinition t = parse("{\"when\": \"is_night\", \"music\": \"blocksong:example/night\"}");
        assertEquals("test:track", t.id());
        assertEquals(0, t.priority());
        assertEquals(List.of(new TrackDefinition.Layer("blocksong:example/night", 1f)), t.layers());
        assertEquals("sounds/example/night.ogg", t.layers().get(0).filePath());
        assertEquals(TrackParser.DEFAULT_FADE_SECONDS, t.fadeIn());
        assertEquals(1f, t.volume());
    }

    @Test
    void fullTrack() throws Exception {
        TrackDefinition t = parse("""
                {
                  "priority": 50,
                  "when": ["in_dimension('overworld')", "y < 0"],
                  "layers": ["music/game/calm1", {"sound": "blocksong:pulse.ogg", "volume": 0.5}],
                  "volume": 0.8, "fade_in": 0.5, "fade_out": 4
                }""");
        assertEquals(50, t.priority());
        assertEquals("(in_dimension('overworld')) && (y < 0)", t.when().source());
        assertEquals(List.of(new TrackDefinition.Layer("minecraft:music/game/calm1", 1f),
                new TrackDefinition.Layer("blocksong:pulse", 0.5f)), t.layers());
        assertEquals(0.8f, t.volume());
        assertEquals(0.5f, t.fadeIn());
        assertEquals(4f, t.fadeOut());
    }

    @Test
    void disabledTrack() throws Exception {
        assertNull(parse("{\"enabled\": false}"));
    }

    @Test
    void errors() {
        assertTrue(errorOf("{").contains("Invalid JSON"));
        assertTrue(errorOf("[]").contains("JSON object"));
        assertTrue(errorOf("{\"music\": \"a:b\"}").contains("Missing \"when\""));
        assertTrue(errorOf("{\"when\": \"true\"}").contains("Missing \"music\""));
        assertTrue(errorOf("{\"when\": \"true\", \"music\": \"a:b\", \"layers\": [\"a:c\"]}").contains("not both"));
        assertTrue(errorOf("{\"when\": \"true\", \"music\": \"a:b\", \"pirority\": 1}").contains("Unknown field \"pirority\""));
        assertTrue(errorOf("{\"when\": \"is_dya\", \"music\": \"a:b\"}").contains("did you mean 'is_day'"));
        assertTrue(errorOf("{\"when\": \"y\", \"music\": \"a:b\"}").contains("true or false"));
        assertTrue(errorOf("{\"when\": \"true\", \"music\": \"Bad Id\"}").contains("not a valid sound id"));
        assertTrue(errorOf("{\"when\": \"true\", \"music\": \"a:b\", \"volume\": 2}").contains("from 0 to 1"));
        assertTrue(errorOf("{\"when\": \"true\", \"music\": \"a:b\", \"priority\": 1.5}").contains("whole number"));
        assertTrue(errorOf("{\"when\": \"true\", \"layers\": []}").contains("non-empty"));
        assertTrue(errorOf("{\"when\": \"true\", \"layers\": [{\"volume\": 1}]}").contains("layers[0] needs \"sound\""));
    }
}
