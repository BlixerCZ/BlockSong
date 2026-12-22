package net.blixercz.blocksong.blocks;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SectionBitsTest {
    @Test
    void setAndCount() {
        SectionBits bits = new SectionBits();
        assertTrue(bits.set(15, 15, 15, true));
        assertTrue(bits.set(0, 0, 0, true));
        assertFalse(bits.set(0, 0, 0, true));
        assertEquals(2, bits.count());
        assertTrue(bits.set(15, 15, 15, false));
        assertEquals(1, bits.count());
        assertEquals(SectionBits.BLOCKS, SectionBits.full().count());
    }

    @Test
    void countWithinMatchesBruteForce() {
        Random random = new Random(1);
        for (int round = 0; round < 400; round++) {
            boolean[][][] blocks = new boolean[16][16][16];
            SectionBits bits = round % 10 == 0 ? SectionBits.full() : new SectionBits();
            double density = random.nextDouble();
            for (int x = 0; x < 16; x++) {
                for (int y = 0; y < 16; y++) {
                    for (int z = 0; z < 16; z++) {
                        blocks[x][y][z] = round % 10 == 0 || random.nextDouble() < density;
                        bits.set(x, y, z, blocks[x][y][z]);
                    }
                }
            }
            int cx = random.nextInt(60) - 22;
            int cy = random.nextInt(60) - 22;
            int cz = random.nextInt(60) - 22;
            double radiusSqr = Math.pow(random.nextInt(64) / 2.0, 2);
            int expected = 0;
            for (int x = 0; x < 16; x++) {
                for (int y = 0; y < 16; y++) {
                    for (int z = 0; z < 16; z++) {
                        int d = (x - cx) * (x - cx) + (y - cy) * (y - cy) + (z - cz) * (z - cz);
                        if (blocks[x][y][z] && d <= radiusSqr) {
                            expected++;
                        }
                    }
                }
            }
            assertEquals(expected, bits.countWithin(cx, cy, cz, radiusSqr), "round " + round);
        }
    }
}
