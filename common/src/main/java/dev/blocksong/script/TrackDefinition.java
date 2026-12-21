package dev.blocksong.script;

import dev.blocksong.script.expr.Expression;

import java.util.List;

/**
 * One music rule loaded from {@code assets/<namespace>/blocksong/tracks/<name>.json}.
 *
 * @param id       {@code <namespace>:<name>}, from the file location
 * @param source   resource pack the file came from
 * @param priority when several tracks match, the highest priority plays
 * @param when     condition for playing this track
 * @param layers   audio files that play together, in sync
 * @param volume   overall volume of the track, 0..1
 * @param fadeIn   seconds to fade in when the track starts
 * @param fadeOut  seconds to fade out when another track takes over or the music stops
 */
public record TrackDefinition(String id, String source, int priority, Expression when, List<Layer> layers,
                              float volume, float fadeIn, float fadeOut) {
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

    /** True if both definitions play the same audio, so a reload can keep it playing. */
    public boolean sameAudioAs(TrackDefinition other) {
        return other != null && layers.equals(other.layers);
    }
}
