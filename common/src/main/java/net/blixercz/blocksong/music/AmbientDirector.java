package net.blixercz.blocksong.music;

import net.blixercz.blocksong.audio.MusicEngine;
import net.blixercz.blocksong.script.TrackDefinition;
import net.blixercz.blocksong.script.expr.Environment;
import net.minecraft.client.Minecraft;
import org.jspecify.annotations.Nullable;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Plays ambient tracks: all whose conditions hold, over the music and each other. A track starts right
 * away, but ends only after its condition has failed for a second, so it doesn't restart all the time at
 * the edge of its area.
 */
final class AmbientDirector {
    /** More at once would be noise, and every one costs processor time. The highest priorities win. */
    static final int MAX_TRACKS = 8;

    private final MusicEngine.Channel channel;
    private final SongLoader loader;
    private final Map<String, Entry> entries = new LinkedHashMap<>();

    private static final class Entry {
        final TrackPlayer player;
        long lastWanted;

        Entry(TrackPlayer player) {
            this.player = player;
        }
    }

    AmbientDirector(MusicEngine.Channel channel, SongLoader loader) {
        this.channel = channel;
        this.loader = loader;
    }

    /**
     * @param wanted      tracks whose conditions hold, highest priority first, at most {@link #MAX_TRACKS}
     * @param immediately end other tracks without waiting, after a reload or when leaving a world
     */
    void update(Minecraft minecraft, List<TrackDefinition> wanted, boolean immediately, long ticks, @Nullable Environment env) {
        for (TrackDefinition track : wanted) {
            Entry entry = entries.computeIfAbsent(track.id(), id -> new Entry(new TrackPlayer(channel, loader)));
            entry.lastWanted = ticks;
            if (track.sameTrack(entry.player.track())) {
                entry.player.refresh(track);
            } else {
                entry.player.play(minecraft, track, env);
            }
        }
        for (Iterator<Entry> it = entries.values().iterator(); it.hasNext(); ) {
            Entry entry = it.next();
            long unwanted = ticks - entry.lastWanted;
            if (unwanted > 0 && (immediately || unwanted >= MusicDirector.SWITCH_DELAY_TICKS || entries.size() > MAX_TRACKS)) {
                entry.player.stop();
                it.remove();
            } else {
                entry.player.updateLevels(env);
            }
        }
    }

    /** Call every tick. */
    void tick(Minecraft minecraft, Supplier<@Nullable Environment> env) {
        for (Entry entry : entries.values()) {
            entry.player.tick(minecraft, env);
        }
    }

    List<TrackPlayer> players() {
        return entries.values().stream().map(e -> e.player).toList();
    }
}
