package dev.blocksong.audio;

import java.nio.ShortBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Sums all voices into one stereo stream. Owned by the audio thread; other threads talk to it
 * through {@link MusicEngine}'s command queue.
 */
final class Mixer implements AutoCloseable {
    private final int rate;
    private final Map<Object, List<Voice>> groups = new HashMap<>();
    private float[] mix = new float[0];

    private float volume = 1f;
    private float targetVolume = 1f;
    private float volumeStep; // per frame

    /** Extra gain on top of the volume that ramps to 0 while pausing and back to 1 on resume. */
    private float pauseGain = 1f;
    private boolean paused;
    private float pauseStep; // per frame
    private float lastPeak;

    Mixer(int rate) {
        this.rate = rate;
    }

    int rate() {
        return rate;
    }

    int msToFrames(int ms) {
        return (int) ((long) ms * rate / 1000);
    }

    /** Adds voices that start together on the same frame (all layers of one track). */
    void addGroup(Object key, List<Voice> voices) {
        groups.computeIfAbsent(key, k -> new ArrayList<>()).addAll(voices);
    }

    /** Fades every voice of a group out and removes it once silent; at once when paused, as nothing is heard. */
    void fadeOutGroup(Object key, int frames) {
        if (isFrozen()) {
            List<Voice> silent = groups.remove(key);
            if (silent != null) {
                silent.forEach(Voice::close);
            }
            return;
        }
        List<Voice> voices = groups.get(key);
        if (voices != null) {
            for (Voice v : voices) {
                v.fadeTo(0f, frames, true);
            }
        }
    }

    void fadeOutAll(int frames) {
        for (Object key : List.copyOf(groups.keySet())) {
            fadeOutGroup(key, frames);
        }
    }

    /** Overall music volume. A change over the full 0..1 range takes {@code frames}, smaller ones less. */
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

    /** Frees voices that were fading out when the music froze, so their tail isn't heard on resume. */
    private void dropStoppingVoices() {
        groups.values().removeIf(voices -> {
            voices.removeIf(v -> {
                if (v.isStopping()) {
                    v.close();
                    return true;
                }
                return false;
            });
            return voices.isEmpty();
        });
    }

    int voiceCount() {
        int n = 0;
        for (List<Voice> voices : groups.values()) {
            n += voices.size();
        }
        return n;
    }

    /** Peak absolute sample value of the last rendered buffer, after volume. */
    float lastPeak() {
        return lastPeak;
    }

    /** Renders {@code frames} frames of 16-bit stereo PCM into {@code out}. */
    void render(ShortBuffer out, int frames) {
        int samples = frames * 2;
        if (mix.length < samples) {
            mix = new float[samples];
        }
        Arrays.fill(mix, 0, samples, 0f);

        if (!isFrozen()) {
            mixVoices(frames);
        }

        float peak = 0f;
        for (int i = 0; i < frames; i++) {
            volume = approach(volume, targetVolume, volumeStep);
            pauseGain = approach(pauseGain, paused ? 0f : 1f, pauseStep);
            float gain = volume * pauseGain;
            float l = mix[2 * i] * gain;
            float r = mix[2 * i + 1] * gain;
            peak = Math.max(peak, Math.max(Math.abs(l), Math.abs(r)));
            out.put(toPcm(l));
            out.put(toPcm(r));
        }
        lastPeak = peak;
        if (isFrozen()) {
            dropStoppingVoices();
        }
    }

    private void mixVoices(int frames) {
        for (Iterator<List<Voice>> groupIt = groups.values().iterator(); groupIt.hasNext(); ) {
            List<Voice> voices = groupIt.next();
            for (Iterator<Voice> it = voices.iterator(); it.hasNext(); ) {
                Voice v = it.next();
                v.mixInto(mix, frames);
                if (v.isFinished()) {
                    v.close();
                    it.remove();
                }
            }
            if (voices.isEmpty()) {
                groupIt.remove();
            }
        }
    }

    private static short toPcm(float s) {
        if (s > 1f) {
            s = 1f;
        } else if (s < -1f) {
            s = -1f;
        }
        return (short) (s * 32767f);
    }

    @Override
    public void close() {
        for (List<Voice> voices : groups.values()) {
            voices.forEach(Voice::close);
        }
        groups.clear();
    }
}
