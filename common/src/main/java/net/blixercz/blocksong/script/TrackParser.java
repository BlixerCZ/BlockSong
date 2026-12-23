package net.blixercz.blocksong.script;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import net.blixercz.blocksong.audio.LoopPoints;
import net.blixercz.blocksong.script.expr.Expression;
import net.blixercz.blocksong.script.expr.ExpressionException;
import net.blixercz.blocksong.script.expr.IdPattern;
import net.blixercz.blocksong.script.expr.Type;

import java.io.Reader;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Reads track files. Format:
 *
 * <pre>{@code
 * {
 *   "priority": 10,
 *   "when": "in_dimension('overworld') && is_night",    // or a list, all must be true
 *   "type": "ambient",                                   // plays over the music; default "music"
 *   "context": "menu",                                   // instead of "when", for "menu" and "credits" music
 *   "music": "blocksong:example/night",                  // or a list of alternatives: ["a:x", "a:y"]
 *                                                        // or "layers": [{"sound": "...", "volume": 0.8}]
 *   "loop_delay": [30, 90],                              // optional; seconds between songs, or a single number
 *   "loop_start": 12500, "loop_end": 96000,              // optional; milliseconds, the part of the song that repeats
 *   "volume": 1.0, "fade_in": 2, "fade_out": 2,          // optional; volumes may be expressions: "is_night ? 1 : 0.2"
 *   "volume_fade": 2,                                    // optional; how slowly such volumes change
 *   "restart": true,                                     // optional; don't go on with a song that is already playing
 *   "enabled": true                                      // false hides a track from a lower resource pack
 * }
 * }</pre>
 */
public final class TrackParser {
    public static final float DEFAULT_FADE_SECONDS = 2f;
    private static final float MAX_FADE_SECONDS = 60f;
    private static final float MAX_DELAY_SECONDS = 3600f;
    private static final Set<String> FIELDS = Set.of("type", "context", "priority", "when", "music", "layers", "loop_delay", "loop_start", "loop_end", "volume", "volume_fade", "fade_in", "fade_out", "restart", "enabled");
    private static final Set<String> LAYER_FIELDS = Set.of("sound", "volume");

    private TrackParser() {
    }

    /**
     * @return the track, or null if the file sets {@code "enabled": false}
     */
    public static TrackDefinition parse(String id, String source, Reader json) throws TrackParseException {
        JsonElement root;
        try {
            root = JsonParser.parseReader(json);
        } catch (JsonParseException e) {
            throw new TrackParseException("Invalid JSON: " + rootCause(e));
        }
        if (!root.isJsonObject()) {
            throw new TrackParseException("The file must contain a JSON object { ... }");
        }
        JsonObject obj = root.getAsJsonObject();
        checkFields(obj, FIELDS, "");

        if (obj.has("enabled") && !bool(obj, "enabled")) {
            return null;
        }
        int priority = obj.has("priority") ? integer(obj, "priority") : 0;
        TrackDefinition.Type type = type(obj);
        TrackDefinition.Context context = context(obj);
        Expression when = condition(obj, context);
        List<TrackDefinition.Song> songs = songs(obj, context);
        TrackDefinition.Delay loopDelay = loopDelay(obj);
        LoopPoints loopPoints = loopPoints(obj);
        Volume volume = volume(obj, "volume", context);
        float volumeFade = obj.has("volume_fade") ? range(obj, "volume_fade", 0, MAX_FADE_SECONDS) : DEFAULT_FADE_SECONDS;
        float fadeIn = obj.has("fade_in") ? range(obj, "fade_in", 0, MAX_FADE_SECONDS) : DEFAULT_FADE_SECONDS;
        float fadeOut = obj.has("fade_out") ? range(obj, "fade_out", 0, MAX_FADE_SECONDS) : DEFAULT_FADE_SECONDS;
        boolean restart = obj.has("restart") && bool(obj, "restart");
        if (restart && type != TrackDefinition.Type.MUSIC) {
            throw new TrackParseException("\"restart\" only works for music: ambient tracks always start from the beginning");
        }
        TrackDefinition track = new TrackDefinition(id, source, type, context, priority, when, songs, loopDelay, loopPoints, volume,
                volumeFade, fadeIn, fadeOut, restart);
        if (!loopPoints.equals(LoopPoints.WHOLE_SONG) && !track.isGaplessLoop()) {
            throw new TrackParseException("\"loop_start\" and \"loop_end\" only work if the track repeats one song without a pause: "
                    + "use a single song (or \"layers\") and no \"loop_delay\"");
        }
        return track;
    }

    private static TrackDefinition.Type type(JsonObject obj) throws TrackParseException {
        if (!obj.has("type")) {
            return TrackDefinition.Type.MUSIC;
        }
        List<String> names = new ArrayList<>();
        for (TrackDefinition.Type type : TrackDefinition.Type.values()) {
            if (isString(obj.get("type")) && obj.get("type").getAsString().equals(type.scriptName())) {
                return type;
            }
            names.add("\"" + type.scriptName() + "\"");
        }
        throw new TrackParseException("\"type\" must be one of " + String.join(", ", names));
    }

    private static TrackDefinition.Context context(JsonObject obj) throws TrackParseException {
        if (!obj.has("context")) {
            return TrackDefinition.Context.WORLD;
        }
        List<String> names = new ArrayList<>();
        for (TrackDefinition.Context context : TrackDefinition.Context.values()) {
            if (isString(obj.get("context")) && obj.get("context").getAsString().equals(context.scriptName())) {
                return context;
            }
            names.add("\"" + context.scriptName() + "\"");
        }
        throw new TrackParseException("\"context\" must be one of " + String.join(", ", names));
    }

    private static Expression condition(JsonObject obj, TrackDefinition.Context context) throws TrackParseException {
        JsonElement el = obj.get("when");
        if (context != TrackDefinition.Context.WORLD) {
            if (el != null) {
                throw new TrackParseException("\"when\" can't be used with \"context\": \"" + context.scriptName()
                        + "\": conditions describe the world, and there is none");
            }
            el = new JsonPrimitive("true");
        }
        if (el == null) {
            throw new TrackParseException("Missing \"when\": the condition for playing this track (use \"true\" to always play)");
        }
        List<String> parts = new ArrayList<>();
        if (el.isJsonArray()) {
            for (JsonElement part : el.getAsJsonArray()) {
                if (!isString(part)) {
                    throw new TrackParseException("\"when\" must be a string or a list of strings");
                }
                parts.add(part.getAsString());
            }
            if (parts.isEmpty()) {
                throw new TrackParseException("\"when\" must not be an empty list");
            }
        } else if (isString(el)) {
            parts.add(el.getAsString());
        } else {
            throw new TrackParseException("\"when\" must be a string or a list of strings");
        }
        // Compile each part on its own first, so error columns refer to what the author wrote.
        for (String part : parts) {
            try {
                Expression.compileCondition(part);
            } catch (ExpressionException e) {
                throw new TrackParseException("Error in \"when\": " + e.describe());
            }
        }
        String joined = parts.size() == 1 ? parts.get(0) : "(" + String.join(") && (", parts) + ")";
        try {
            return Expression.compileCondition(joined);
        } catch (ExpressionException e) {
            throw new TrackParseException("Error in \"when\": " + e.describe());
        }
    }

    private static List<TrackDefinition.Song> songs(JsonObject obj, TrackDefinition.Context context) throws TrackParseException {
        boolean hasMusic = obj.has("music");
        boolean hasLayers = obj.has("layers");
        if (hasMusic == hasLayers) {
            throw new TrackParseException(hasMusic
                    ? "Use either \"music\" or \"layers\", not both"
                    : "Missing \"music\": the sound to play, e.g. \"blocksong:example/day\" for assets/blocksong/sounds/example/day.ogg");
        }
        if (hasLayers) {
            return List.of(new TrackDefinition.Song(sounds(obj.get("layers"), "layers", context)));
        }
        JsonElement music = obj.get("music");
        if (isString(music)) {
            return List.of(new TrackDefinition.Song(List.of(sound(music, "\"music\"", context))));
        }
        if (!music.isJsonArray()) {
            throw new TrackParseException("\"music\" must be a sound id string or a list of alternatives");
        }
        return sounds(music, "music", context).stream().map(layer -> new TrackDefinition.Song(List.of(layer))).toList();
    }

    private static List<TrackDefinition.Layer> sounds(JsonElement el, String field, TrackDefinition.Context context) throws TrackParseException {
        if (!el.isJsonArray() || el.getAsJsonArray().isEmpty()) {
            throw new TrackParseException("\"" + field + "\" must be a non-empty list");
        }
        JsonArray array = el.getAsJsonArray();
        List<TrackDefinition.Layer> sounds = new ArrayList<>();
        for (int i = 0; i < array.size(); i++) {
            sounds.add(sound(array.get(i), field + "[" + i + "]", context));
        }
        return List.copyOf(sounds);
    }

    /** A sound id, or an object with the sound and its volume. */
    private static TrackDefinition.Layer sound(JsonElement el, String where, TrackDefinition.Context context) throws TrackParseException {
        if (isString(el)) {
            return new TrackDefinition.Layer(soundId(el.getAsString(), where), Volume.FULL);
        }
        if (!el.isJsonObject()) {
            throw new TrackParseException(where + " must be a sound id or an object {\"sound\": ..., \"volume\": ...}");
        }
        JsonObject obj = el.getAsJsonObject();
        checkFields(obj, LAYER_FIELDS, where + ".");
        if (!obj.has("sound") || !isString(obj.get("sound"))) {
            throw new TrackParseException(where + " needs \"sound\": a sound id string");
        }
        Volume volume = volume(obj, where + ".volume", context);
        return new TrackDefinition.Layer(soundId(obj.get("sound").getAsString(), where + ".sound"), volume);
    }

    /** The object's "volume": a number or an expression. */
    private static Volume volume(JsonObject obj, String name, TrackDefinition.Context context) throws TrackParseException {
        JsonElement el = obj.get("volume");
        if (el == null) {
            return Volume.FULL;
        }
        if (!isString(el)) {
            if (!(el instanceof JsonPrimitive p && p.isNumber())) {
                throw new TrackParseException("\"" + name + "\" must be a number from 0 to 1, or an expression like \"is_night ? 1 : 0.2\"");
            }
            return Volume.of(range(obj, "volume", 0, 1, name));
        }
        if (context != TrackDefinition.Context.WORLD) {
            throw new TrackParseException("\"" + name + "\" can't be an expression with \"context\": \"" + context.scriptName()
                    + "\": expressions describe the world, and there is none");
        }
        try {
            Expression expression = Expression.compile(el.getAsString());
            if (expression.type() == Type.STRING) {
                throw new TrackParseException("\"" + name + "\" must be a number or a condition, but this is a " + Type.STRING);
            }
            return new Volume(1f, expression);
        } catch (ExpressionException e) {
            throw new TrackParseException("Error in \"" + name + "\": " + e.describe());
        }
    }

    private static TrackDefinition.Delay loopDelay(JsonObject obj) throws TrackParseException {
        JsonElement el = obj.get("loop_delay");
        if (el == null) {
            return TrackDefinition.Delay.NONE;
        }
        if (!el.isJsonArray()) {
            float seconds = delaySeconds(el);
            return new TrackDefinition.Delay(seconds, seconds);
        }
        JsonArray range = el.getAsJsonArray();
        if (range.size() != 2) {
            throw invalidDelay();
        }
        float min = delaySeconds(range.get(0));
        float max = delaySeconds(range.get(1));
        if (min > max) {
            throw new TrackParseException("\"loop_delay\": the shortest delay must come first, e.g. [30, 90]");
        }
        return new TrackDefinition.Delay(min, max);
    }

    private static LoopPoints loopPoints(JsonObject obj) throws TrackParseException {
        double start = obj.has("loop_start") ? milliseconds(obj, "loop_start") : LoopPoints.WHOLE_SONG.startMs();
        double end = obj.has("loop_end") ? milliseconds(obj, "loop_end") : LoopPoints.WHOLE_SONG.endMs();
        if (end - start < LoopPoints.MIN_LENGTH_MS) {
            throw new TrackParseException("\"loop_end\" must be at least " + (int) LoopPoints.MIN_LENGTH_MS + " ms after "
                    + (obj.has("loop_start") ? "\"loop_start\"" : "the beginning of the song"));
        }
        return new LoopPoints(start, end);
    }

    private static double milliseconds(JsonObject obj, String key) throws TrackParseException {
        if (obj.get(key) instanceof JsonPrimitive p && p.isNumber()) {
            double d = p.getAsDouble();
            if (d >= 0 && Double.isFinite(d)) {
                return d;
            }
        }
        throw new TrackParseException("\"" + key + "\" must be a number of milliseconds from the beginning of the song, 0 or more");
    }

    private static float delaySeconds(JsonElement el) throws TrackParseException {
        if (el instanceof JsonPrimitive p && p.isNumber()) {
            float f = p.getAsFloat();
            if (f >= 0 && f <= MAX_DELAY_SECONDS) {
                return f;
            }
        }
        throw invalidDelay();
    }

    private static TrackParseException invalidDelay() {
        return new TrackParseException("\"loop_delay\" must be a number of seconds from 0 to " + fmt(MAX_DELAY_SECONDS)
                + ", or a range like [30, 90]");
    }

    private static String soundId(String text, String where) throws TrackParseException {
        String trimmed = text.endsWith(".ogg") ? text.substring(0, text.length() - 4) : text;
        IdPattern id = trimmed.startsWith("#") ? null : IdPattern.parse(trimmed);
        if (id == null) {
            throw new TrackParseException(where + ": '" + text + "' is not a valid sound id (e.g. \"blocksong:example/day\")");
        }
        return id.id();
    }

    private static void checkFields(JsonObject obj, Set<String> allowed, String prefix) throws TrackParseException {
        for (String key : obj.keySet()) {
            if (!allowed.contains(key)) {
                throw new TrackParseException("Unknown field \"" + prefix + key + "\"; allowed fields: " + String.join(", ", allowed.stream().sorted().toList()));
            }
        }
    }

    private static boolean isString(JsonElement el) {
        return el instanceof JsonPrimitive p && p.isString();
    }

    private static boolean bool(JsonObject obj, String key) throws TrackParseException {
        if (obj.get(key) instanceof JsonPrimitive p && p.isBoolean()) {
            return p.getAsBoolean();
        }
        throw new TrackParseException("\"" + key + "\" must be true or false");
    }

    private static int integer(JsonObject obj, String key) throws TrackParseException {
        if (obj.get(key) instanceof JsonPrimitive p && p.isNumber()) {
            double d = p.getAsDouble();
            if (d == Math.rint(d) && Math.abs(d) <= 1_000_000) {
                return (int) d;
            }
        }
        throw new TrackParseException("\"" + key + "\" must be a whole number");
    }

    private static float range(JsonObject obj, String key, float min, float max) throws TrackParseException {
        return range(obj, key, min, max, key);
    }

    private static float range(JsonObject obj, String key, float min, float max, String name) throws TrackParseException {
        if (obj.get(key) instanceof JsonPrimitive p && p.isNumber()) {
            float f = p.getAsFloat();
            if (f >= min && f <= max) {
                return f;
            }
        }
        throw new TrackParseException("\"" + name + "\" must be a number from " + fmt(min) + " to " + fmt(max));
    }

    private static String fmt(float f) {
        return f == (int) f ? String.valueOf((int) f) : String.valueOf(f);
    }

    private static String rootCause(Throwable t) {
        while (t.getCause() != null) {
            t = t.getCause();
        }
        return t.getMessage();
    }
}
