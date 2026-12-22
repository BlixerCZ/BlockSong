package net.blixercz.blocksong.perf;

import java.util.Arrays;

/** Durations of the last N samples, for average and maximum. Single-threaded. */
public final class TimingWindow {
    private final long[] samples;
    private int count;
    private int next;

    public TimingWindow(int size) {
        samples = new long[size];
    }

    public void add(long nanos) {
        samples[next] = nanos;
        next = (next + 1) % samples.length;
        count = Math.min(count + 1, samples.length);
    }

    public void clear() {
        Arrays.fill(samples, 0);
        count = 0;
        next = 0;
    }

    public Summary summary() {
        long sum = 0;
        long max = 0;
        for (int i = 0; i < count; i++) {
            sum += samples[i];
            max = Math.max(max, samples[i]);
        }
        return new Summary(count, count == 0 ? 0 : sum / 1000.0 / count, max / 1000.0);
    }

    /** Averages and maximum in microseconds. */
    public record Summary(int samples, double avgMicros, double maxMicros) {
    }
}
