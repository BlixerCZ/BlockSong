package net.blixercz.blocksong.audio;

import org.jspecify.annotations.Nullable;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A group of playbacks with a common volume that can be paused together, such as all music. Owned by the
 * audio thread; other threads talk to it through {@link MusicEngine}'s command queue.
 */
final class Bus implements AutoCloseable {
    private final Map<Object, Playback> playbacks = new HashMap<>();
    private float[] mix = new float[0];

    private float volume = 1f;
    private float targetVolume = 1f;
    private float volumeStep; // per frame

    /** Extra gain on top of the volume that ramps to 0 while pausing and back to 1 on resume. */
    private float pauseGain = 1f;
    private boolean paused;
    private float pauseStep; // per frame
    private float lastPeak;

    void play(Object key, Playback playback) {
        playbacks.put(key, playback);
    }

    /** Queues the song that follows the current one of a cycling playback; closes it if that has stopped. */
    void queueNext(Object key, Playback.Song song, long gapFrames) {
        Playback playback = playbacks.get(key);
        if (playback != null) {
            playback.queueNext(song, gapFrames);
        } else {
            song.close();
        }
    }

    /** Fades a playback out and removes it once silent; at once when paused, as nothing is heard. */
    void stop(Object key, int fadeOutFrames) {
        Playback playback = playbacks.get(key);
        if (playback == null) {
            return;
        }
        if (isFrozen()) {
            playbacks.remove(key);
            playback.close();
        } else {
            playback.stop(fadeOutFrames);
        }
    }

    void stopAll(int fadeOutFrames) {
        for (Object key : List.copyOf(playbacks.keySet())) {
            stop(key, fadeOutFrames);
        }
    }

    /** Cycling playbacks that need their next song within {@code frames}, with their cycle number. */
    Map<Object, Integer> needingNext(long frames) {
        Map<Object, Integer> result = Map.of();
        for (Map.Entry<Object, Playback> e : playbacks.entrySet()) {
            if (e.getValue().needsNext(frames)) {
                if (result.isEmpty()) {
                    result = new HashMap<>();
                }
                result.put(e.getKey(), e.getValue().cycle());
            }
        }
        return result;
    }

    /** The playback that is not fading out, if any. */
    @Nullable Playback active() {
        for (Playback p : playbacks.values()) {
            if (!p.isStopping()) {
                return p;
            }
        }
        return null;
    }

    /** Volume of the whole bus. A change over the full 0..1 range takes {@code frames}, smaller ones less. */
    void setVolume(float v, int frames) {
        targetVolume = Math.max(0f, Math.min(1f, v));
        volumeStep = 1f / Math.max(1, frames);
    }

    /**
     * Fades everything out over {@code frames} and then freezes it, or fades back in from where the
     * music froze.
     */
    void setPaused(boolean paused, int frames) {
        this.paused = paused;
        pauseStep = 1f / Math.max(1, frames);
    }

    /** True once the fade of a pause has finished: voices don't advance and nothing is heard. */
    boolean isFrozen() {
        return paused && pauseGain <= 0f;
    }

    /** Moves {@code value} towards {@code target} by at most {@code step}. */
    private static float approach(float value, float target, float step) {
        return value < target ? Math.min(target, value + step) : Math.max(target, value - step);
    }

    /** Sets the volumes of a playback's layers, see {@link Playback#setLevels}. */
    void setLevels(Object key, float[][] levels, int frames) {
        Playback playback = playbacks.get(key);
        if (playback != null) {
            playback.setLevels(levels, frames);
        }
    }

    /** See {@link Playback#continueAs}. */
    int continueAs(Object key, int @Nullable [] songs, float[][] levels, int frames, @Nullable LoopPoints loop) {
        Playback playback = playbacks.get(key);
        return playback != null ? playback.continueAs(songs, levels, frames, loop) : -1;
    }

    /** See {@link Playback#setLoop}. */
    void setLoop(Object key, LoopPoints points) {
        Playback playback = playbacks.get(key);
        if (playback != null) {
            playback.setLoop(points);
        }
    }

    /** Frees playbacks that were fading out when the music froze, so their tail isn't heard on resume. */
    private void dropStopping() {
        playbacks.values().removeIf(p -> {
            if (p.isStopping()) {
                p.close();
                return true;
            }
            return false;
        });
    }

    int voiceCount() {
        int n = 0;
        for (Playback p : playbacks.values()) {
            n += p.voiceCount();
        }
        return n;
    }

    /** Peak absolute sample value of the last rendered buffer, after the volume. */
    float lastPeak() {
        return lastPeak;
    }

    /** Adds {@code frames} stereo frames into {@code out}. */
    void mixInto(float[] out, int frames) {
        int samples = frames * 2;
        if (mix.length < samples) {
            mix = new float[samples];
        }
        lastPeak = 0f;
        if (playbacks.isEmpty() || isFrozen()) {
            volume = targetVolume;
            pauseGain = paused ? 0f : 1f;
            dropStopping();
            return;
        }
        Arrays.fill(mix, 0, samples, 0f);
        for (Playback p : playbacks.values()) {
            p.mixInto(mix, frames);
        }
        playbacks.values().removeIf(Playback::isFinished);

        float peak = 0f;
        for (int i = 0; i < frames; i++) {
            volume = approach(volume, targetVolume, volumeStep);
            pauseGain = approach(pauseGain, paused ? 0f : 1f, pauseStep);
            float gain = volume * pauseGain;
            float l = mix[2 * i] * gain;
            float r = mix[2 * i + 1] * gain;
            peak = Math.max(peak, Math.max(Math.abs(l), Math.abs(r)));
            out[2 * i] += l;
            out[2 * i + 1] += r;
        }
        lastPeak = peak;
        if (isFrozen()) {
            dropStopping();
        }
    }

    @Override
    public void close() {
        playbacks.values().forEach(Playback::close);
        playbacks.clear();
    }
}
