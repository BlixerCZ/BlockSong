package net.blixercz.blocksong.script;

import net.blixercz.blocksong.audio.LoopPoints;
import net.blixercz.blocksong.script.expr.FakeEnv;
import net.blixercz.blocksong.script.expr.Variable;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
        TrackDefinition.Layer sound = new TrackDefinition.Layer("blocksong:example/night", Volume.FULL);
        assertEquals(List.of(new TrackDefinition.Song(List.of(sound))), t.songs());
        assertEquals("sounds/example/night.ogg", sound.filePath());
        assertEquals(TrackDefinition.Delay.NONE, t.loopDelay());
        assertTrue(t.isGaplessLoop());
        assertEquals(TrackParser.DEFAULT_FADE_SECONDS, t.fadeIn());
        assertEquals(Volume.FULL, t.volume());
        assertEquals(TrackDefinition.Type.MUSIC, t.type());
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
        assertEquals(List.of(new TrackDefinition.Song(List.of(new TrackDefinition.Layer("minecraft:music/game/calm1", Volume.FULL),
                new TrackDefinition.Layer("blocksong:pulse", Volume.of(0.5f))))), t.songs());
        assertEquals(Volume.of(0.8f), t.volume());
        assertEquals(0.5f, t.fadeIn());
        assertEquals(4f, t.fadeOut());
    }

    @Test
    void alternativesAndDelay() throws Exception {
        TrackDefinition t = parse("""
                {
                  "when": "true",
                  "music": ["a:x", {"sound": "a:y", "volume": 0.5}],
                  "loop_delay": [30, 90]
                }""");
        assertEquals(List.of(new TrackDefinition.Song(List.of(new TrackDefinition.Layer("a:x", Volume.FULL))),
                new TrackDefinition.Song(List.of(new TrackDefinition.Layer("a:y", Volume.of(0.5f))))), t.songs());
        assertEquals(new TrackDefinition.Delay(30, 90), t.loopDelay());
        assertFalse(t.isGaplessLoop());

        TrackDefinition single = parse("{\"when\": \"true\", \"music\": \"a:x\", \"loop_delay\": 12.5}");
        assertEquals(new TrackDefinition.Delay(12.5f, 12.5f), single.loopDelay());
        assertFalse(single.isGaplessLoop());
        assertFalse(single.sameAudioAs(parse("{\"when\": \"true\", \"music\": \"a:x\"}")), "a loop can't turn into songs with gaps");
        assertTrue(single.sameAudioAs(parse("{\"when\": \"true\", \"music\": \"a:x\", \"loop_delay\": 60}")));
        assertTrue(parse("{\"when\": \"true\", \"music\": [\"a:x\"], \"loop_delay\": 0}").isGaplessLoop());
    }

    @Test
    void context() throws Exception {
        assertEquals(TrackDefinition.Context.WORLD, parse("{\"when\": \"true\", \"music\": \"a:x\"}").context());
        assertEquals(TrackDefinition.Context.WORLD, parse("{\"context\": \"world\", \"when\": \"true\", \"music\": \"a:x\"}").context());
        assertEquals(TrackDefinition.Context.MENU, parse("{\"context\": \"menu\", \"music\": \"a:x\"}").context());
        assertEquals(TrackDefinition.Context.CREDITS, parse("{\"context\": \"credits\", \"music\": [\"a:x\", \"a:y\"], \"loop_delay\": 5}").context());
        assertTrue(errorOf("{\"context\": \"title\", \"music\": \"a:x\"}").contains("\"world\", \"menu\", \"credits\""));
        assertTrue(errorOf("{\"context\": 1, \"music\": \"a:x\"}").contains("must be one of"));
        assertTrue(errorOf("{\"context\": \"menu\", \"when\": \"is_day\", \"music\": \"a:x\"}").contains("can't be used with"));
        assertTrue(errorOf("{\"context\": \"world\", \"music\": \"a:x\"}").contains("Missing \"when\""));
    }

    @Test
    void ambientType() throws Exception {
        assertEquals(TrackDefinition.Type.AMBIENT, parse("{\"type\": \"ambient\", \"when\": \"true\", \"music\": \"a:x\"}").type());
        assertTrue(errorOf("{\"type\": \"sfx\", \"when\": \"true\", \"music\": \"a:x\"}").contains("\"music\", \"ambient\""));
    }

    @Test
    void volumesMayBeExpressions() throws Exception {
        TrackDefinition t = parse("""
                {
                  "when": "true",
                  "layers": ["a:x", {"sound": "a:y", "volume": "is_night"}, {"sound": "a:z", "volume": "y / 100"}],
                  "volume": 0.5, "volume_fade": 4
                }""");
        assertTrue(t.hasDynamicVolume());
        assertEquals(4f, t.volumeFade());
        List<TrackDefinition.Layer> layers = t.songs().get(0).layers();
        FakeEnv env = new FakeEnv().set(Variable.Y, 50);
        assertEquals(1f, layers.get(0).volume().get(env));
        assertEquals(0f, layers.get(1).volume().get(env));
        assertEquals(0.5f, layers.get(2).volume().get(env));
        env.set(Variable.IS_NIGHT, true).set(Variable.Y, 300);
        assertEquals(1f, layers.get(1).volume().get(env));
        assertEquals(1f, layers.get(2).volume().get(env), "limited to 1");
        env.set(Variable.Y, -5);
        assertEquals(0f, layers.get(2).volume().get(env), "limited to 0");
        env.set(Variable.Y, Double.NaN);
        assertEquals(0f, layers.get(2).volume().get(env));

        assertTrue(errorOf("{\"when\": \"true\", \"music\": \"a:x\", \"volume\": \"is_dya\"}").contains("Error in \"volume\""));
        assertTrue(errorOf("{\"when\": \"true\", \"music\": \"a:x\", \"volume\": \"biome\"}").contains("must be a number or a condition"));
        assertTrue(errorOf("{\"when\": \"true\", \"layers\": [{\"sound\": \"a:x\", \"volume\": true}]}").contains("layers[0].volume"));
        assertTrue(errorOf("{\"context\": \"menu\", \"music\": \"a:x\", \"volume\": \"is_day\"}").contains("can't be an expression"));
        assertEquals(Volume.of(0.3f), parse("{\"context\": \"menu\", \"music\": \"a:x\", \"volume\": 0.3}").volume());
    }

    @Test
    void reloadingWithOtherVolumesKeepsTheAudio() throws Exception {
        String json = "{\"when\": \"true\", \"music\": \"a:x\", \"volume\": \"%s\"}";
        TrackDefinition a = parse(json.formatted("is_day"));
        assertTrue(a.sameTrack(parse(json.formatted("is_night ? 1 : 0.5"))));
        assertFalse(a.sameTrack(parse("{\"when\": \"true\", \"music\": \"a:y\"}")));
        assertFalse(a.sameTrack(parse("{\"type\": \"ambient\", \"when\": \"true\", \"music\": \"a:x\"}")));
        assertFalse(a.sameTrack(null));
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
        assertTrue(errorOf("{\"when\": \"true\", \"music\": []}").contains("\"music\" must be a non-empty list"));
        assertTrue(errorOf("{\"when\": \"true\", \"music\": 5}").contains("list of alternatives"));
        assertTrue(errorOf("{\"when\": \"true\", \"music\": [\"a:b\", \"Bad Id\"]}").contains("music[1]"));
        for (String delay : List.of("-1", "4000", "\"5\"", "[1]", "[1, 2, 3]", "[1, \"x\"]")) {
            assertTrue(errorOf("{\"when\": \"true\", \"music\": \"a:b\", \"loop_delay\": " + delay + "}").contains("0 to 3600"), delay);
        }
        assertTrue(errorOf("{\"when\": \"true\", \"music\": \"a:b\", \"loop_delay\": [90, 30]}").contains("shortest delay must come first"));
    }

    @Test
    void restart() throws Exception {
        assertFalse(parse("{\"when\": \"true\", \"music\": \"a:x\"}").restart());
        assertTrue(parse("{\"when\": \"true\", \"music\": \"a:x\", \"restart\": true}").restart());
        assertTrue(errorOf("{\"when\": \"true\", \"music\": \"a:x\", \"restart\": 1}").contains("true or false"));
        assertTrue(errorOf("{\"type\": \"ambient\", \"when\": \"true\", \"music\": \"a:x\", \"restart\": true}").contains("only works for music"));
    }

    @Test
    void loopPoints() throws Exception {
        String json = "{\"when\": \"true\", \"music\": \"a:x\"%s}";
        TrackDefinition whole = parse(json.formatted(""));
        assertEquals(LoopPoints.WHOLE_SONG, whole.loop());
        TrackDefinition points = parse(json.formatted(", \"loop_start\": 12500, \"loop_end\": 96000.5"));
        assertEquals(new LoopPoints(12500, 96000.5), points.loop());
        assertEquals(new LoopPoints(300, Double.POSITIVE_INFINITY), parse(json.formatted(", \"loop_start\": 300")).loop());
        assertEquals(new LoopPoints(0, 300), parse(json.formatted(", \"loop_end\": 300")).loop());
        assertEquals(new LoopPoints(300, 400), parse("{\"when\": \"true\", \"layers\": [\"a:x\", \"a:y\"], \"loop_start\": 300, \"loop_end\": 400}").loop());
        assertTrue(whole.sameTrack(points), "a reload with other loop points keeps the music playing");
        assertNull(parse(json.formatted(", \"loop_delay\": 5")).loop());

        for (String value : List.of("-1", "\"5\"", "true", "[1, 2]", "1e999")) {
            assertTrue(errorOf(json.formatted(", \"loop_start\": " + value)).contains("\"loop_start\" must be a number of milliseconds"), value);
        }
        assertTrue(errorOf(json.formatted(", \"loop_start\": 5000, \"loop_end\": 5050")).contains("at least 100 ms after \"loop_start\""));
        assertTrue(errorOf(json.formatted(", \"loop_end\": 0")).contains("after the beginning of the song"));
        assertTrue(errorOf(json.formatted(", \"loop_start\": 5, \"loop_delay\": 5")).contains("no \"loop_delay\""));
        assertTrue(errorOf("{\"when\": \"true\", \"music\": [\"a:x\", \"a:y\"], \"loop_end\": 5000}").contains("a single song"));
    }

    @Test
    void songsSharedWithAnotherTrack() throws Exception {
        TrackDefinition day = parse("{\"when\": \"is_day\", \"music\": [\"a:x\", \"a:y\"]}");
        TrackDefinition night = parse("{\"when\": \"is_night\", \"music\": [{\"sound\": \"a:y\", \"volume\": 0.5}, \"a:z\"]}");
        assertArrayEquals(new int[]{-1, 0}, day.songsIn(night));
        assertArrayEquals(new int[]{1, -1}, night.songsIn(day));
        TrackDefinition layers = parse("{\"when\": \"true\", \"layers\": [\"a:x\", \"a:y\"]}");
        assertArrayEquals(new int[]{-1, -1}, day.songsIn(layers), "layers are one song and only the same as all of them");
        assertArrayEquals(new int[]{0}, layers.songsIn(layers));
    }
}
