package net.blixercz.blocksong.music;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class SongPickerTest {
    @Test
    void everySongPlaysOncePerRoundAndNeverTwiceInARow() {
        for (int seed = 0; seed < 50; seed++) {
            for (int songs = 2; songs <= 5; songs++) {
                SongPicker picker = new SongPicker(songs, new Random(seed));
                int last = -1;
                for (int round = 0; round < 20; round++) {
                    Set<Integer> played = new HashSet<>();
                    for (int i = 0; i < songs; i++) {
                        int song = picker.next();
                        assertNotEquals(last, song);
                        played.add(song);
                        last = song;
                    }
                    assertEquals(songs, played.size());
                }
            }
        }
    }

    @Test
    void anySongCanBeFirst() {
        Set<Integer> first = new HashSet<>();
        for (int seed = 0; seed < 100; seed++) {
            first.add(new SongPicker(3, new Random(seed)).next());
        }
        assertEquals(Set.of(0, 1, 2), first);
    }

    @Test
    void singleSongRepeats() {
        SongPicker picker = new SongPicker(1, new Random(0));
        for (int i = 0; i < 5; i++) {
            assertEquals(0, picker.next());
        }
    }

    @Test
    void songStartedElsewhereIsNotPickedNext() {
        for (int seed = 0; seed < 50; seed++) {
            for (int before = 0; before <= 4; before++) {
                SongPicker picker = new SongPicker(3, new Random(seed));
                for (int i = 0; i < before; i++) {
                    picker.next();
                }
                picker.playing(1);
                int last = 1;
                Set<Integer> played = new HashSet<>();
                for (int i = 0; i < 9; i++) {
                    int song = picker.next();
                    assertNotEquals(last, song);
                    last = song;
                    played.add(song);
                }
                assertEquals(3, played.size());
            }
        }
    }
}
