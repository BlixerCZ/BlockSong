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

    /** Fades every voice of a group out and removes it once silent. */
    void fadeOutGroup(Object key, int frames) {
        List<Voice> voices = groups.get(key);
        if (voices != null) {
            for (Voice v : voices) {
                v.fadeTo(0f, frames, true);
            }
        }
    }

    void fadeOutAll(int frames) {
        for (Object key : groups.keySet()) {
            fadeOutGroup(key, frames);
        }
    }

    /** Music volume from the game options, applied with a short ramp to avoid clicks. */
    void setVolume(float v) {
        targetVolume = Math.max(0f, Math.min(1f, v));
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

        float volStep = 1f / msToFrames(50);
        float peak = 0f;
        for (int i = 0; i < frames; i++) {
            if (volume != targetVolume) {
                volume = volume < targetVolume
                        ? Math.min(targetVolume, volume + volStep)
                        : Math.max(targetVolume, volume - volStep);
            }
            float l = mix[2 * i] * volume;
            float r = mix[2 * i + 1] * volume;
            peak = Math.max(peak, Math.max(Math.abs(l), Math.abs(r)));
            out.put(toPcm(l));
            out.put(toPcm(r));
        }
        lastPeak = peak;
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
