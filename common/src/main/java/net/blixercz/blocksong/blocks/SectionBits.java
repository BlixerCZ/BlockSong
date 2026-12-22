package net.blixercz.blocksong.blocks;

import java.util.Arrays;

/** Which of the 16×16×16 blocks of a chunk section match a pattern: one bit per block. No Minecraft classes. */
final class SectionBits {
    static final int SIZE = 16;
    static final int BLOCKS = SIZE * SIZE * SIZE;

    /** Rows along x of 16 bits each, ordered by y, then z. */
    private final long[] words = new long[BLOCKS / Long.SIZE];
    private int count;

    static SectionBits full() {
        SectionBits bits = new SectionBits();
        Arrays.fill(bits.words, -1L);
        bits.count = BLOCKS;
        return bits;
    }

    /** Returns true if this changed the bit. */
    boolean set(int x, int y, int z, boolean value) {
        int index = y << 8 | z << 4 | x;
        long mask = 1L << index; // shifts use the low 6 bits
        boolean old = (words[index >> 6] & mask) != 0;
        if (old == value) {
            return false;
        }
        words[index >> 6] ^= mask;
        count += value ? 1 : -1;
        return true;
    }

    int count() {
        return count;
    }

    /**
     * Counts the matching blocks within a ball.
     *
     * @param cx center of the ball, in blocks relative to the section's lowest corner
     */
    int countWithin(int cx, int cy, int cz, double radiusSqr) {
        if (count == 0 || nearestSqr(cx, cy, cz) > radiusSqr) {
            return 0;
        }
        if (farthestSqr(cx, cy, cz) <= radiusSqr) {
            return count;
        }
        int n = 0;
        for (int y = 0; y < SIZE; y++) {
            for (int z = 0; z < SIZE; z++) {
                long row = words[y << 2 | z >> 2] >>> ((z & 3) << 4) & 0xFFFF;
                double left = radiusSqr - sqr(y - cy) - sqr(z - cz);
                if (row == 0 || left < 0) {
                    continue;
                }
                int reach = (int) Math.sqrt(left);
                int from = Math.max(0, cx - reach);
                int to = Math.min(SIZE - 1, cx + reach);
                if (from <= to) {
                    n += Long.bitCount(row >>> from & (1L << (to - from + 1)) - 1);
                }
            }
        }
        return n;
    }

    /** Squared distance from a point to the nearest block of a section whose lowest corner is the origin. */
    static double nearestSqr(int cx, int cy, int cz) {
        return sqr(outside(cx)) + sqr(outside(cy)) + sqr(outside(cz));
    }

    private static double farthestSqr(int cx, int cy, int cz) {
        return sqr(farthest(cx)) + sqr(farthest(cy)) + sqr(farthest(cz));
    }

    private static int outside(int c) {
        return c < 0 ? -c : Math.max(0, c - (SIZE - 1));
    }

    private static int farthest(int c) {
        return Math.max(Math.abs(c), Math.abs(c - (SIZE - 1)));
    }

    private static double sqr(double d) {
        return d * d;
    }
}
