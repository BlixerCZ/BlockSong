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
    private int last = -1;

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
            shuffle();
            if (order.length > 1 && order[0] == last) {
                swap(0, 1 + random.nextInt(order.length - 1));
            }
            position = 0;
        }
        last = order[position++];
        return last;
    }

    /** Counts a song that is playing without having been picked here, so that it isn't picked next. */
    void playing(int song) {
        last = song;
        for (int i = position; i < order.length; i++) {
            if (order[i] == song) {
                swap(position++, i);
                return;
            }
        }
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
