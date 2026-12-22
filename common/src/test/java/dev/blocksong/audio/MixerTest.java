package dev.blocksong.audio;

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

    private final Mixer mixer = new Mixer(RATE);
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

    private Playback.Song song(float level, int length) {
        Tone tone = new Tone(level, length);
        tones.add(tone);
        return new Playback.Song(List.of(new Voice(tone, false, RATE)), new float[]{1f}, "song" + level);
    }

    /** Renders at least {@code frames} frames and returns the left channel as levels. */
    private List<Float> render(int frames) {
        List<Float> out = new ArrayList<>();
        ShortBuffer pcm = ShortBuffer.allocate(BUFFER * 2);
        while (out.size() < frames) {
            pcm.clear();
            mixer.render(pcm, BUFFER);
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
        mixer.play("a", new Playback(song(0.25f, 500), 0, true));
        mixer.queueNext("a", song(0.5f, 400), 0);
        List<Float> out = render(960);
        assertNear(500, count(out, 0.25f));
        assertNear(400, count(out, 0.5f));
        assertTrue(count(out.subList(1, 890), 0f) <= EDGE, "no silence between the songs");
        assertTrue(tones.get(0).closed, "the first song must be freed");
    }

    @Test
    void gapIsExact() {
        mixer.play("a", new Playback(song(0.25f, 300), 0, true));
        mixer.queueNext("a", song(0.5f, 5000), 777);
        List<Float> out = render(2000);
        int end = out.lastIndexOf(pcm(0.25f));
        int start = out.indexOf(pcm(0.5f));
        assertNear(777, start - end);
        assertEquals("song0.5", mixer.active().songName());
    }

    @Test
    void gapCountsFromTheEndOfTheSongEvenIfTheNextOneComesLate() {
        mixer.play("a", new Playback(song(0.25f, 100), 0, true));
        List<Float> out = render(300);
        assertEquals("", mixer.active().songName());
        assertEquals(1, mixer.needingNext(0).size());
        mixer.queueNext("a", song(0.5f, 5000), 500);
        assertTrue(mixer.active().gapLeft() > 0 && mixer.active().gapLeft() < 300, "already waited: " + mixer.active().gapLeft());
        out.addAll(render(1000));
        assertNear(600, out.indexOf(pcm(0.5f)));
    }

    @Test
    void asksForTheNextSongOncePerCycleShortlyBeforeTheEnd() {
        mixer.play("a", new Playback(song(0.25f, 1000), 0, true));
        assertEquals(Map.of(), mixer.needingNext(200));
        render(850);
        assertEquals(Map.of("a", 0), mixer.needingNext(200));
        mixer.queueNext("a", song(0.5f, 1000), 0);
        assertEquals(Map.of(), mixer.needingNext(200));
        render(1100);
        assertEquals(Map.of("a", 1), mixer.needingNext(200));
    }

    @Test
    void pauseFreezesTheSongAndTheGap() {
        mixer.play("a", new Playback(song(0.25f, 300), 0, true));
        mixer.queueNext("a", song(0.5f, 5000), 1000);
        render(640);
        mixer.setPaused(true, 1);
        render(BUFFER);
        long left = mixer.active().gapLeft();
        assertTrue(left > 500, "in the gap: " + left);
        assertEquals(0, count(render(3000), 0.5f));
        assertEquals(left, mixer.active().gapLeft());
        mixer.setPaused(false, 1);
        assertTrue(count(render(1500), 0.5f) > 500, "the next song must play after the pause");
    }

    @Test
    void stoppingFreesEverything() {
        mixer.play("fading", new Playback(song(0.25f, 5000), 0, true));
        mixer.queueNext("fading", song(0.5f, 5000), 0);
        mixer.play("in gap", new Playback(song(0.1f, 10), 0, true));
        mixer.queueNext("in gap", song(0.1f, 5000), 5000);
        render(200);
        mixer.stop("fading", 100);
        mixer.stop("in gap", 100);
        mixer.queueNext("fading", song(0.5f, 5000), 0);
        render(300);
        mixer.queueNext("fading", song(0.5f, 5000), 0); // too late, the playback is gone
        assertEquals(0, mixer.voiceCount());
        assertTrue(tones.stream().allMatch(t -> t.closed), "every source must be closed");
        assertEquals(0f, mixer.lastPeak());
    }

    @Test
    void loopingVoiceNeverNeedsANextSong() {
        Tone tone = new Tone(0.25f, 100);
        mixer.play("a", new Playback(new Playback.Song(List.of(new Voice(tone, true, RATE)), new float[]{1f}, "loop"), 0, false));
        List<Float> out = render(2000);
        assertTrue(count(out, 0.25f) >= out.size() - EDGE, "the loop must be gapless");
        assertEquals(Map.of(), mixer.needingNext(1_000_000));
    }
}
