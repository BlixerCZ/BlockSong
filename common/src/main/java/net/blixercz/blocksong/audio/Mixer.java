package net.blixercz.blocksong.audio;

import java.nio.ShortBuffer;
import java.util.Arrays;

/** Sums the buses into one stream of 16-bit stereo PCM. Owned by the audio thread. */
final class Mixer implements AutoCloseable {
    /** Frames over which the limiter lowers the volume. */
    private static final int LIMITER_ATTACK = 64;
    /** How much of the lowered volume the limiter gives back per second. */
    private static final float LIMITER_RELEASE = 0.5f;

    final Bus music = new Bus();
    final Bus ambient = new Bus();

    private final int rate;
    private float[] mix = new float[0];
    private float limiter = 1f;
    private double load;

    Mixer(int rate) {
        this.rate = rate;
    }

    int msToFrames(int ms) {
        return (int) ((long) ms * rate / 1000);
    }

    /** Renders {@code frames} frames into {@code out}. */
    void render(ShortBuffer out, int frames) {
        long start = System.nanoTime();
        int samples = frames * 2;
        if (mix.length < samples) {
            mix = new float[samples];
        }
        Arrays.fill(mix, 0, samples, 0f);
        music.mixInto(mix, frames);
        ambient.mixInto(mix, frames);
        limit(samples);
        for (int i = 0; i < samples; i++) {
            out.put((short) (Math.max(-1f, Math.min(1f, mix[i])) * 32767f));
        }
        double seconds = (System.nanoTime() - start) / 1e9;
        load += 0.05 * (seconds * rate / frames - load);
    }

    /**
     * Many sounds together can be louder than the output allows. Instead of cutting the waves off, which
     * crackles, this turns the volume down for the moment. Sound within the limits passes unchanged.
     */
    private void limit(int samples) {
        float peak = 0f;
        for (int i = 0; i < samples; i++) {
            peak = Math.max(peak, Math.abs(mix[i]));
        }
        float target = Math.min(1f, limiter + LIMITER_RELEASE * samples / 2 / rate);
        if (peak * target > 1f) {
            target = 1f / peak;
        }
        if (limiter == 1f && target == 1f) {
            return;
        }
        int ramp = target < limiter ? LIMITER_ATTACK : samples / 2;
        for (int i = 0; i < samples; i++) {
            float t = Math.min(1f, (float) (i / 2 + 1) / ramp);
            mix[i] *= limiter + (target - limiter) * t;
        }
        limiter = target;
    }

    /** Share of real time spent on decoding and mixing, 0..1, smoothed over about 2 seconds. */
    double load() {
        return load;
    }

    @Override
    public void close() {
        music.close();
        ambient.close();
    }
}
