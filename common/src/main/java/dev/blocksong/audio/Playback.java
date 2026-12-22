package dev.blocksong.audio;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * One playing track: its layers as sample-aligned {@link Voice}s. A cycling playback goes on with the
 * song given to {@link #queueNext} when the current one ends, after a silent gap counted in frames.
 * Owned by the audio thread.
 */
final class Playback implements AutoCloseable {
    /** Voices that start together, their gains, and a name for display. */
    record Song(List<Voice> voices, float[] gains, String name) {
        void close() {
            voices.forEach(Voice::close);
        }
    }

    private final boolean cycling;
    private final List<Voice> voices = new ArrayList<>();
    private String songName = "";
    private boolean stopping;
    private int cycle;
    private long silentFrames; // since the last song ended
    private @Nullable Song next;
    private long nextGap;

    Playback(Song first, int fadeInFrames, boolean cycling) {
        this.cycling = cycling;
        start(first, fadeInFrames);
    }

    private void start(Song song, int fadeInFrames) {
        for (int i = 0; i < song.voices().size(); i++) {
            Voice voice = song.voices().get(i);
            voice.fadeTo(song.gains()[i], fadeInFrames, false);
            voices.add(voice);
        }
        songName = song.name();
        silentFrames = 0;
    }

    /** Sets the song to play after the current one, {@code gapFrames} after it ends (at once if that has passed). */
    void queueNext(Song song, long gapFrames) {
        if (stopping || !cycling) {
            song.close();
            return;
        }
        if (next != null) {
            next.close();
        }
        next = song;
        nextGap = gapFrames;
    }

    /** Fades out for good; a queued song is dropped. */
    void stop(int fadeOutFrames) {
        stopping = true;
        dropNext();
        for (Voice v : voices) {
            v.fadeTo(0f, fadeOutFrames, true);
        }
    }

    boolean isStopping() {
        return stopping;
    }

    boolean isFinished() {
        return voices.isEmpty() && (stopping || !cycling);
    }

    /** How many songs have started after the first one. */
    int cycle() {
        return cycle;
    }

    /** True if the current song ends within {@code frames} (or has ended) and nothing is queued after it. */
    boolean needsNext(long frames) {
        if (!cycling || stopping || next != null) {
            return false;
        }
        for (Voice v : voices) {
            if (v.remainingFrames() > frames) {
                return false;
            }
        }
        return true;
    }

    /** The song being heard, or an empty string in the gap between two songs. */
    String songName() {
        return voices.isEmpty() ? "" : songName;
    }

    /** Frames of silence left before the next song, or -1 when not in a gap or nothing is queued yet. */
    long gapLeft() {
        return voices.isEmpty() && next != null ? Math.max(0, nextGap - silentFrames) : -1;
    }

    /** Streams held, including a queued song. */
    int voiceCount() {
        return voices.size() + (next != null ? next.voices().size() : 0);
    }

    /** Adds {@code frames} stereo frames into {@code mix}, moving on to the next song on the exact frame. */
    void mixInto(float[] mix, int frames) {
        int pos = 0;
        while (true) {
            if (!voices.isEmpty()) {
                int end = pos;
                for (Iterator<Voice> it = voices.iterator(); it.hasNext(); ) {
                    Voice v = it.next();
                    end = Math.max(end, v.mixInto(mix, pos, frames));
                    if (v.isFinished()) {
                        v.close();
                        it.remove();
                    }
                }
                if (!voices.isEmpty()) {
                    return;
                }
                pos = end;
            }
            if (isFinished()) {
                return;
            }
            int left = frames - pos;
            long wait = next != null ? Math.max(0, nextGap - silentFrames) : Long.MAX_VALUE;
            if (wait >= left) {
                silentFrames += left;
                return;
            }
            pos += (int) wait;
            Song song = next;
            next = null;
            cycle++;
            start(song, 0);
        }
    }

    private void dropNext() {
        if (next != null) {
            next.close();
            next = null;
        }
    }

    @Override
    public void close() {
        voices.forEach(Voice::close);
        voices.clear();
        dropNext();
    }
}
