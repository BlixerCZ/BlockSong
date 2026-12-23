package net.blixercz.blocksong.script;

import net.blixercz.blocksong.audio.LoopPoints;
import net.blixercz.blocksong.script.expr.Expression;

import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Locale;

/**
 * One music rule loaded from {@code assets/<namespace>/blocksong/tracks/<name>.json}.
 *
 * @param id         {@code <namespace>:<name>}, from the file location
 * @param source     resource pack the file came from
 * @param type       what it plays as
 * @param context    where the track may play
 * @param priority   when several tracks match, the highest priority plays
 * @param when       condition for playing this track; always true outside of {@link Context#WORLD}
 * @param songs      alternatives, one of which plays at a time; at least one
 * @param loopDelay  silence between two songs, or between repeats of the only one
 * @param loopPoints the part of the song that repeats; only used by a {@link #isGaplessLoop gapless loop}
 * @param volume     overall volume of the track
 * @param volumeFade seconds the volumes of the track and its layers take for a change from 0 to 1
 * @param fadeIn     seconds to fade in when the track starts; later songs of the track start at full volume
 * @param fadeOut    seconds to fade out when another track takes over or the music stops
 * @param restart    true to start from the beginning even if the song playing before is one of this track's too
 */
public record TrackDefinition(String id, String source, Type type, Context context, int priority, Expression when, List<Song> songs,
                              Delay loopDelay, LoopPoints loopPoints, Volume volume, float volumeFade, float fadeIn, float fadeOut, boolean restart) {
    /** What a track plays as. */
    public enum Type {
        /** Only the matching track with the highest priority plays. */
        MUSIC,
        /** Plays over the music, together with other ambient tracks. */
        AMBIENT;

        /** The name used in track files, e.g. {@code ambient}. */
        public String scriptName() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** The part of the game a track belongs to. Only tracks of the current one are considered. */
    public enum Context {
        /** Playing in a world. */
        WORLD,
        /** The title screen and everything else outside of a world. */
        MENU,
        /** The end poem and the credits. */
        CREDITS;

        /** The name used in track files, e.g. {@code menu}. */
        public String scriptName() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** One song: audio files that play together, in sync. */
    public record Song(List<Layer> layers) {
    }

    /** A time in seconds, picked at random from {@code min} to {@code max} every time. */
    public record Delay(float min, float max) {
        public static final Delay NONE = new Delay(0f, 0f);
    }

    /**
     * @param sound  sound id like vanilla's sounds.json: {@code blocksong:example/day} is the file
     *               {@code assets/blocksong/sounds/example/day.ogg}
     * @param volume volume of this layer; changes while the layers keep playing in sync
     */
    public record Layer(String sound, Volume volume) {
        /** Path of the .ogg file inside the namespace, e.g. {@code sounds/example/day.ogg}. */
        public String filePath() {
            int colon = sound.indexOf(':');
            return "sounds/" + sound.substring(colon + 1) + ".ogg";
        }

        public String namespace() {
            return sound.substring(0, sound.indexOf(':'));
        }
    }

    /** True if the track is a single song that repeats without a gap, so its audio can simply loop. */
    public boolean isGaplessLoop() {
        return songs.size() == 1 && loopDelay.max() <= 0f;
    }

    /** The part of the only song that repeats, or null if the track goes from song to song or has a delay. */
    public @Nullable LoopPoints loop() {
        return isGaplessLoop() ? loopPoints : null;
    }

    /** Sound ids by song and layer. */
    public List<List<String>> sounds() {
        return songs.stream().map(song -> song.layers().stream().map(Layer::sound).toList()).toList();
    }

    /**
     * For each song of this track, the index of the same song (the same sounds, volumes aside) in the other
     * track, or -1 if it has none.
     */
    public int[] songsIn(TrackDefinition other) {
        List<List<String>> theirs = other.sounds();
        return sounds().stream().mapToInt(theirs::indexOf).toArray();
    }

    /** True if a volume follows the game. */
    public boolean hasDynamicVolume() {
        return volume.isDynamic() || songs.stream().anyMatch(song -> song.layers().stream().anyMatch(layer -> layer.volume().isDynamic()));
    }

    /** True if both definitions play the same audio, volumes and loop points aside, so a reload can keep it playing. */
    public boolean sameAudioAs(TrackDefinition other) {
        return other != null && sounds().equals(other.sounds()) && isGaplessLoop() == other.isGaplessLoop();
    }

    /** True if {@code other} is this track, possibly loaded again with other settings but the same audio. */
    public boolean sameTrack(@Nullable TrackDefinition other) {
        return other == this || (other != null && id.equals(other.id()) && type == other.type() && sameAudioAs(other));
    }
}
