package dev.blocksong.script;

import dev.blocksong.script.expr.Expression;

import java.util.List;
import java.util.Locale;

/**
 * One music rule loaded from {@code assets/<namespace>/blocksong/tracks/<name>.json}.
 *
 * @param id        {@code <namespace>:<name>}, from the file location
 * @param source    resource pack the file came from
 * @param context   where the track may play
 * @param priority  when several tracks match, the highest priority plays
 * @param when      condition for playing this track; always true outside of {@link Context#WORLD}
 * @param songs     alternatives, one of which plays at a time; at least one
 * @param loopDelay silence between two songs, or between repeats of the only one
 * @param volume    overall volume of the track, 0..1
 * @param fadeIn    seconds to fade in when the track starts; later songs of the track start at full volume
 * @param fadeOut   seconds to fade out when another track takes over or the music stops
 */
public record TrackDefinition(String id, String source, Context context, int priority, Expression when, List<Song> songs,
                              Delay loopDelay, float volume, float fadeIn, float fadeOut) {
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
     * @param volume volume of this layer, 0..1
     */
    public record Layer(String sound, float volume) {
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

    /** True if both definitions play the same audio, so a reload can keep it playing. */
    public boolean sameAudioAs(TrackDefinition other) {
        return other != null && songs.equals(other.songs) && isGaplessLoop() == other.isGaplessLoop();
    }
}
