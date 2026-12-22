package net.blixercz.blocksong.audio;

import org.junit.jupiter.api.Test;

import java.nio.ShortBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Songs following each other in a playback, checked frame by frame with synthetic audio. */
class MixerTest {
    private static final int RATE = 1000;
    private static final int BUFFER = 64; // not a divisor of the song lengths, so changes fall inside buffers
    /** Interpolation spreads the edges of a song over a few frames. */
    private static final int EDGE = 4;

    private final Mixer output = new Mixer(RATE);
    private final Bus music = output.music;
    private final List<Tone> tones = new ArrayList<>();

    /** A constant level, so the output shows which song is playing. */
    private static final class Tone implements PcmSource {
        final float level;
        final int length;
        int position;
        boolean closed;

        Tone(float level, int length) {
            this.level = level;
            this.length = length;
        }

        @Override
        public int sampleRate() {
            return RATE;
        }

        @Override
        public long lengthFrames() {
            return length;
        }

        @Override
        public int read(float[] out, int frames) {
            int n = Math.min(frames, length - position);
            for (int i = 0; i < 2 * n; i++) {
                out[i] = level;
            }
            position += n;
            return n;
        }

        @Override
        public void rewind() {
            position = 0;
        }

        @Override
        public void close() {
            assertTrue(!closed, "closed twice");
            closed = true;
        }
    }

    private static final float[][] FULL = {{1f}};

    private Playback.Song song(float level, int length) {
        Tone tone = new Tone(level, length);
        tones.add(tone);
        return new Playback.Song(0, List.of(new Voice(tone, false, RATE, 0)), "song" + level);
    }

    /** Renders at least {@code frames} frames and returns the left channel as levels. */
    private List<Float> render(int frames) {
        List<Float> out = new ArrayList<>();
        ShortBuffer pcm = ShortBuffer.allocate(BUFFER * 2);
        while (out.size() < frames) {
            pcm.clear();
            output.render(pcm, BUFFER);
            for (int i = 0; i < BUFFER; i++) {
                out.add(pcm.get(2 * i) / 32767f);
            }
        }
        return out;
    }

    /** A level as it comes out of {@link #render}. */
    private static float pcm(float level) {
        return (short) (level * 32767f) / 32767f;
    }

    private static long count(List<Float> levels, float level) {
        return levels.stream().filter(l -> Math.abs(l - level) < 0.01f).count();
    }

    private static void assertNear(long expected, long actual) {
        assertTrue(Math.abs(expected - actual) <= EDGE, "expected about " + expected + ", got " + actual);
    }

    @Test
    void nextSongFollowsWithoutAGap() {
        music.play("a", new Playback(song(0.25f, 500), FULL, 0, true));
        music.queueNext("a", song(0.5f, 400), 0);
        List<Float> out = render(960);
        assertNear(500, count(out, 0.25f));
        assertNear(400, count(out, 0.5f));
        assertTrue(count(out.subList(1, 890), 0f) <= EDGE, "no silence between the songs");
        assertTrue(tones.get(0).closed, "the first song must be freed");
    }

    @Test
    void gapIsExact() {
        music.play("a", new Playback(song(0.25f, 300), FULL, 0, true));
        music.queueNext("a", song(0.5f, 5000), 777);
        List<Float> out = render(2000);
        int end = out.lastIndexOf(pcm(0.25f));
        int start = out.indexOf(pcm(0.5f));
        assertNear(777, start - end);
        assertEquals("song0.5", music.active().songName());
    }

    @Test
    void gapCountsFromTheEndOfTheSongEvenIfTheNextOneComesLate() {
        music.play("a", new Playback(song(0.25f, 100), FULL, 0, true));
        List<Float> out = render(300);
        assertEquals("", music.active().songName());
        assertEquals(1, music.needingNext(0).size());
        music.queueNext("a", song(0.5f, 5000), 500);
        assertTrue(music.active().gapLeft() > 0 && music.active().gapLeft() < 300, "already waited: " + music.active().gapLeft());
        out.addAll(render(1000));
        assertNear(600, out.indexOf(pcm(0.5f)));
    }

    @Test
    void asksForTheNextSongOncePerCycleShortlyBeforeTheEnd() {
        music.play("a", new Playback(song(0.25f, 1000), FULL, 0, true));
        assertEquals(Map.of(), music.needingNext(200));
        render(850);
        assertEquals(Map.of("a", 0), music.needingNext(200));
        music.queueNext("a", song(0.5f, 1000), 0);
        assertEquals(Map.of(), music.needingNext(200));
        render(1100);
        assertEquals(Map.of("a", 1), music.needingNext(200));
    }

    @Test
    void pauseFreezesTheSongAndTheGap() {
        music.play("a", new Playback(song(0.25f, 300), FULL, 0, true));
        music.queueNext("a", song(0.5f, 5000), 1000);
        render(640);
        music.setPaused(true, 1);
        render(BUFFER);
        long left = music.active().gapLeft();
        assertTrue(left > 500, "in the gap: " + left);
        assertEquals(0, count(render(3000), 0.5f));
        assertEquals(left, music.active().gapLeft());
        music.setPaused(false, 1);
        assertTrue(count(render(1500), 0.5f) > 500, "the next song must play after the pause");
    }

    @Test
    void stoppingFreesEverything() {
        music.play("fading", new Playback(song(0.25f, 5000), FULL, 0, true));
        music.queueNext("fading", song(0.5f, 5000), 0);
        music.play("in gap", new Playback(song(0.1f, 10), FULL, 0, true));
        music.queueNext("in gap", song(0.1f, 5000), 5000);
        render(200);
        music.stop("fading", 100);
        music.stop("in gap", 100);
        music.queueNext("fading", song(0.5f, 5000), 0);
        render(300);
        music.queueNext("fading", song(0.5f, 5000), 0); // too late, the playback is gone
        assertEquals(0, music.voiceCount());
        assertTrue(tones.stream().allMatch(t -> t.closed), "every source must be closed");
        assertEquals(0f, music.lastPeak());
    }

    private Playback layers(float[][] levels, float... tones) {
        List<Voice> voices = new ArrayList<>();
        for (int i = 0; i < tones.length; i++) {
            voices.add(new Voice(new Tone(tones[i], 1_000_000), false, RATE, i));
        }
        return new Playback(new Playback.Song(0, voices, "layers"), levels, 0, false);
    }

    private static float last(List<Float> levels) {
        return levels.get(levels.size() - 1);
    }

    @Test
    void layerVolumesChangeSmoothlyWhilePlaying() {
        music.play("a", layers(new float[][]{{1f, 0f}}, 0.2f, 0.4f));
        assertEquals(0.2f, last(render(100)), 0.001f);
        music.setLevels("a", new float[][]{{0.5f, 1f}}, 1000);
        List<Float> out = render(500);
        for (int i = 1; i < out.size(); i++) {
            assertTrue(Math.abs(out.get(i) - out.get(i - 1)) < 0.001f, "no jumps");
        }
        assertEquals(0.1f + 0.4f * out.size() / 1000, last(out), 0.005f); // half of the way for the second layer
        assertEquals(0.5f, last(render(700)), 0.001f);
    }

    @Test
    void everySongHasItsOwnLayerVolumes() {
        Playback.Song second = new Playback.Song(1, List.of(new Voice(new Tone(0.4f, 5000), false, RATE, 0)), "second");
        music.play("a", new Playback(song(0.4f, 200), new float[][]{{1f}, {0.5f}}, 0, true));
        music.queueNext("a", second, 0);
        assertEquals(0.4f, last(render(128)), 0.001f);
        assertEquals(0.2f, last(render(200)), 0.001f);
        music.setLevels("a", new float[][]{{1f}, {0.25f}}, 1);
        assertEquals(0.1f, last(render(100)), 0.001f);
    }

    @Test
    void busesAreIndependent() {
        music.play("a", layers(FULL, 0.2f));
        output.ambient.play("a", layers(FULL, 0.4f));
        assertEquals(0.6f, last(render(100)), 0.001f);
        output.ambient.setVolume(0.5f, 1);
        assertEquals(0.4f, last(render(100)), 0.001f);
        music.setPaused(true, 1);
        assertEquals(0.2f, last(render(100)), 0.001f);
        output.ambient.stop("a", 1);
        assertEquals(0f, last(render(100)));
        assertEquals(1, music.voiceCount());
        assertEquals(0, output.ambient.voiceCount());
    }

    @Test
    void limiterAvoidsClippingAndRecovers() {
        music.play("a", layers(FULL, 0.9f));
        assertEquals(0.9f, last(render(100)), 0.001f); // untouched
        output.ambient.play("b", layers(FULL, 0.9f));
        List<Float> loud = render(1000);
        assertEquals(1f, last(loud), 0.001f);
        output.ambient.stop("b", 1);
        render(3000);
        assertEquals(0.9f, last(render(100)), 0.001f);
    }

    @Test
    void loopingVoiceNeverNeedsANextSong() {
        Tone tone = new Tone(0.25f, 100);
        music.play("a", new Playback(new Playback.Song(0, List.of(new Voice(tone, true, RATE, 0)), "loop"), FULL, 0, false));
        List<Float> out = render(2000);
        assertTrue(count(out, 0.25f) >= out.size() - EDGE, "the loop must be gapless");
        assertEquals(Map.of(), music.needingNext(1_000_000));
    }

    /** A song whose level rises from 0 to 1, so the output shows the position in it. */
    private static Playback.Song ramp(int length, boolean loop) {
        PcmSource source = new PcmSource() {
            private int position;

            @Override
            public int sampleRate() {
                return RATE;
            }

            @Override
            public long lengthFrames() {
                return length;
            }

            @Override
            public int read(float[] out, int frames) {
                int n = Math.min(frames, length - position);
                for (int i = 0; i < n; i++, position++) {
                    out[2 * i] = out[2 * i + 1] = (float) position / length;
                }
                return n;
            }

            @Override
            public void rewind() {
                position = 0;
            }

            @Override
            public void close() {
            }
        };
        return new Playback.Song(0, List.of(new Voice(source, loop, RATE, 0)), "ramp");
    }

    @Test
    void songPlaysOnWhenAnotherTrackHasItToo() {
        music.play("a", new Playback(ramp(5000, false), new float[][]{{1f}, {1f}}, 0, true));
        music.queueNext("a", song(0.9f, 5000), 0);
        List<Float> out = render(1000);
        // The song is number 2 of the other track, where it is half as loud.
        assertEquals(2, music.continueAs("a", new int[]{2, -1}, new float[][]{{1f}, {1f}, {0.5f}}, 200, true));
        assertTrue(tones.get(0).closed, "the next song of the old track must be dropped");
        out.addAll(render(1000));
        for (int i = 1; i < out.size(); i++) {
            assertTrue(Math.abs(out.get(i) - out.get(i - 1)) < 0.005f, "no jump at " + i);
        }
        assertEquals(0.5f * out.size() / 5000, last(out), 0.005f);
        assertEquals(1, music.voiceCount());
        render(2900);
        assertEquals(Map.of("a", 0), music.needingNext(200)); // the other track now chooses what follows
    }

    @Test
    void sameSongsKeepTheQueueAndTheGap() {
        music.play("a", new Playback(song(0.25f, 300), FULL, 0, true));
        music.queueNext("a", song(0.5f, 5000), 500);
        List<Float> out = render(200);
        assertEquals(0, music.continueAs("a", null, FULL, 1, true));
        out.addAll(render(300));
        assertEquals("", music.active().songName());
        assertEquals(0, music.continueAs("a", null, FULL, 1, true), "also during the silence");
        out.addAll(render(1000));
        assertNear(800, out.indexOf(pcm(0.5f)));
    }

    @Test
    void loopAndListTurnIntoEachOther() {
        music.play("a", new Playback(ramp(1000, true), FULL, 0, false));
        render(1500);
        assertEquals(1, music.continueAs("a", new int[]{1}, new float[][]{{1f}, {1f}}, 1, true));
        assertEquals(Map.of("a", 0), music.needingNext(600));
        assertEquals(0, music.continueAs("a", new int[]{-1, 0}, FULL, 1, false));
        assertEquals(Map.of(), music.needingNext(1_000_000));
        List<Float> out = render(3000);
        assertTrue(count(out, 0f) < 60 && last(out) > 0f, "must loop from now on"); // only the quiet start of the ramp
        assertEquals(0, music.continueAs("a", null, FULL, 1, true));
        render(1200);
        assertEquals("", music.active().songName(), "must end after the current round");
    }

    @Test
    void loopStartedInTheLastMomentStillLoops() {
        for (int frames = 1; frames < 8 * BUFFER; frames++) {
            Voice voice = new Voice(new Tone(0.5f, 200), false, RATE, 0);
            Playback playback = new Playback(new Playback.Song(0, List.of(voice), "x"), FULL, 0, true);
            playback.mixInto(new float[2 * frames], frames);
            boolean playing = !playback.songName().isEmpty();
            assertEquals(playing ? 0 : -1, playback.continueAs(null, FULL, 1, false), "after " + frames);
            if (playing) {
                float[] rest = new float[2 * 1000];
                playback.mixInto(rest, 1000);
                assertEquals(0.5f, rest[2 * 999], 0.001f, "after " + frames);
            }
            playback.close();
        }
    }

    @Test
    void continuingIsRefusedWithoutChangingAnything() {
        assertEquals(-1, music.continueAs("nothing", null, FULL, 1, true));
        music.play("a", new Playback(song(0.25f, 300), FULL, 0, true));
        music.queueNext("a", song(0.5f, 5000), 500);
        List<Float> out = render(100);
        assertEquals(-1, music.continueAs("a", new int[]{-1}, new float[][]{{0f}}, 1, true), "a song the other track doesn't have");
        out.addAll(render(300));
        assertEquals(-1, music.continueAs("a", new int[]{0}, new float[][]{{0f}}, 1, true), "no song is playing");
        assertEquals(-1, music.continueAs("a", null, new float[][]{{0f}}, 1, false), "nothing to loop");
        out.addAll(render(1000));
        assertNear(300, count(out, 0.25f));
        assertNear(800, out.indexOf(pcm(0.5f)));
        music.stop("a", 1000);
        assertEquals(-1, music.continueAs("a", null, FULL, 1, true), "already fading out");
    }
}
