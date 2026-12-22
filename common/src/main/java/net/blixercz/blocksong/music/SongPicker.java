package net.blixercz.blocksong.music;

import java.util.random.RandomGenerator;

/**
 * Picks among a track's alternative songs in shuffled rounds: every song plays once before any
 * repeats, and never the same one twice in a row.
 */
final class SongPicker {
    private final int[] order;
    private final RandomGenerator random;
    private int position;
    private boolean started;

    SongPicker(int songs, RandomGenerator random) {
        if (songs < 1) {
            throw new IllegalArgumentException("No songs");
        }
        this.random = random;
        order = new int[songs];
        for (int i = 0; i < songs; i++) {
            order[i] = i;
        }
        position = songs; // shuffle on the first pick
    }

    int next() {
        if (position == order.length) {
            int last = order[order.length - 1];
            shuffle();
            if (started && order.length > 1 && order[0] == last) {
                swap(0, 1 + random.nextInt(order.length - 1));
            }
            started = true;
            position = 0;
        }
        return order[position++];
    }

    private void shuffle() {
        for (int i = order.length - 1; i > 0; i--) {
            swap(i, random.nextInt(i + 1));
        }
    }

    private void swap(int a, int b) {
        int t = order[a];
        order[a] = order[b];
        order[b] = t;
    }
}
