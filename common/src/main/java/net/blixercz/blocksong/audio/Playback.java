package net.blixercz.blocksong.audio;

import net.blixercz.blocksong.BlockSong;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * One playing track: its layers as sample-aligned {@link Voice}s. It either loops its only song, or it is
 * cycling: then it goes on with the song given to {@link #queueNext} when the current one ends, after a silent
 * gap counted in frames.
 * Owned by the audio thread.
 */
final class Playback implements AutoCloseable {
    /** Voices that start together, the song's index within its track, and a name for display. */
    record Song(int index, List<Voice> voices, String name) {
        void close() {
            voices.forEach(Voice::close);
        }
    }

    private @Nullable LoopPoints loop; // null when cycling
    private final List<Voice> voices = new ArrayList<>();
    private float[][] levels;
    private int songIndex;
    private int songVoices; // streams the current song started with
    private String songName = "";
    private boolean stopping;
    private int cycle;
    private long silentFrames; // since the last song ended
    private @Nullable Song next;
    private long nextGap;

    /**
     * @param levels volumes by song and layer, see {@link #setLevels}
     * @param loop   the part of the song that repeats, or null for a cycling playback
     */
    Playback(Song first, float[][] levels, int fadeInFrames, @Nullable LoopPoints loop) {
        this.levels = levels;
        this.loop = loop;
        start(first, fadeInFrames);
    }

    private void start(Song song, int fadeInFrames) {
        songIndex = song.index();
        songVoices = song.voices().size();
        for (Voice voice : song.voices()) {
            voice.startAtLevel(levels[songIndex][voice.layer()]);
            voice.fadeTo(1f, fadeInFrames, false);
            voices.add(voice);
        }
        songName = song.name();
        silentFrames = 0;
        applyLoop();
    }

    /** Changes the part of the song that repeats, while it is playing. Does nothing to a cycling playback. */
    void setLoop(LoopPoints points) {
        if (loop != null && !stopping) {
            loop = points;
            applyLoop();
        }
    }

    /** All layers get the same points, also if only some of them are too short, so that they stay in sync. */
    private void applyLoop() {
        LoopPoints points = loop;
        if (points != null) {
            double songMs = voices.stream().mapToDouble(Voice::lengthMs).min().orElse(Double.POSITIVE_INFINITY);
            points = points.within(songMs);
            if (!points.equals(loop)) {
                BlockSong.LOGGER.warn("{} is only {} ms long, so {} is ignored", songName, (long) songMs,
                        points.startMs() == loop.startMs() ? "loop_end" : "loop_start with loop_end");
            }
        }
        for (Voice voice : voices) {
            voice.setLoop(points);
        }
    }

    /**
     * Changes the volumes of the layers, {@code levels[song][layer]}, while they keep playing in sync. The
     * full range 0..1 takes {@code frames}.
     */
    void setLevels(float[][] levels, int frames) {
        this.levels = levels;
        for (Voice v : voices) {
            v.setLevel(levels[songIndex][v.layer()], frames);
        }
    }

    /**
     * Turns this into the playback of another track that has the current song too, which simply plays on. In
     * the silence between two songs that only works if both tracks have the same songs.
     *
     * @param songs   the index in the other track for each song of this one, or -1; null if they have the same songs
     * @param levels  volumes of the other track, reached as in {@link #setLevels}
     * @param loop    the part of the current song that repeats from now on, or null for a cycling playback
     * @return the index of the current song in the other track, or -1 if it isn't there; then nothing changes
     */
    int continueAs(int @Nullable [] songs, float[][] levels, int frames, @Nullable LoopPoints loop) {
        boolean cycling = loop == null;
        int index = songs == null ? songIndex : songs[songIndex];
        boolean possible = voices.isEmpty()
                ? songs == null && cycling
                : cycling || voices.size() == songVoices; // a layer that has already ended can't join a loop
        if (stopping || index < 0 || !possible) {
            return -1;
        }
        if (songs != null || !cycling) {
            dropNext(); // chosen by the old track
        }
        songIndex = index;
        this.loop = loop;
        applyLoop();
        setLevels(levels, frames);
        return index;
    }

    /** Sets the song to play after the current one, {@code gapFrames} after it ends (at once if that has passed). */
    void queueNext(Song song, long gapFrames) {
        if (stopping || loop != null) {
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
        return voices.isEmpty() && (stopping || loop != null);
    }

    /** How many songs have started after the first one. */
    int cycle() {
        return cycle;
    }

    /** True if the current song ends within {@code frames} (or has ended) and nothing is queued after it. */
    boolean needsNext(long frames) {
        if (loop != null || stopping || next != null) {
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
