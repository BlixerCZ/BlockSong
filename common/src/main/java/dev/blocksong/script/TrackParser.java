package dev.blocksong.script;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import dev.blocksong.script.expr.Expression;
import dev.blocksong.script.expr.ExpressionException;
import dev.blocksong.script.expr.IdPattern;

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
 *   "music": "blocksong:example/night",                  // or "layers": [{"sound": "...", "volume": 0.8}]
 *   "volume": 1.0, "fade_in": 2, "fade_out": 2,          // optional
 *   "enabled": true                                      // false hides a track from a lower resource pack
 * }
 * }</pre>
 */
public final class TrackParser {
    public static final float DEFAULT_FADE_SECONDS = 2f;
    private static final float MAX_FADE_SECONDS = 60f;
    private static final Set<String> FIELDS = Set.of("priority", "when", "music", "layers", "volume", "fade_in", "fade_out", "enabled");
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
        Expression when = condition(obj);
        List<TrackDefinition.Layer> layers = layers(obj);
        float volume = obj.has("volume") ? range(obj, "volume", 0, 1) : 1f;
        float fadeIn = obj.has("fade_in") ? range(obj, "fade_in", 0, MAX_FADE_SECONDS) : DEFAULT_FADE_SECONDS;
        float fadeOut = obj.has("fade_out") ? range(obj, "fade_out", 0, MAX_FADE_SECONDS) : DEFAULT_FADE_SECONDS;
        return new TrackDefinition(id, source, priority, when, layers, volume, fadeIn, fadeOut);
    }

    private static Expression condition(JsonObject obj) throws TrackParseException {
        JsonElement el = obj.get("when");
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

    private static List<TrackDefinition.Layer> layers(JsonObject obj) throws TrackParseException {
        boolean hasMusic = obj.has("music");
        boolean hasLayers = obj.has("layers");
        if (hasMusic == hasLayers) {
            throw new TrackParseException(hasMusic
                    ? "Use either \"music\" or \"layers\", not both"
                    : "Missing \"music\": the sound to play, e.g. \"blocksong:example/day\" for assets/blocksong/sounds/example/day.ogg");
        }
        if (hasMusic) {
            if (!isString(obj.get("music"))) {
                throw new TrackParseException("\"music\" must be a sound id string");
            }
            return List.of(new TrackDefinition.Layer(soundId(obj.get("music").getAsString(), "\"music\""), 1f));
        }
        JsonElement el = obj.get("layers");
        if (!el.isJsonArray() || el.getAsJsonArray().isEmpty()) {
            throw new TrackParseException("\"layers\" must be a non-empty list");
        }
        JsonArray array = el.getAsJsonArray();
        List<TrackDefinition.Layer> layers = new ArrayList<>();
        for (int i = 0; i < array.size(); i++) {
            String where = "layers[" + i + "]";
            JsonElement layerEl = array.get(i);
            if (isString(layerEl)) {
                layers.add(new TrackDefinition.Layer(soundId(layerEl.getAsString(), where), 1f));
                continue;
            }
            if (!layerEl.isJsonObject()) {
                throw new TrackParseException(where + " must be a sound id or an object {\"sound\": ..., \"volume\": ...}");
            }
            JsonObject layer = layerEl.getAsJsonObject();
            checkFields(layer, LAYER_FIELDS, where + ".");
            if (!layer.has("sound") || !isString(layer.get("sound"))) {
                throw new TrackParseException(where + " needs \"sound\": a sound id string");
            }
            float volume = layer.has("volume") ? range(layer, "volume", 0, 1, where + ".volume") : 1f;
            layers.add(new TrackDefinition.Layer(soundId(layer.get("sound").getAsString(), where + ".sound"), volume));
        }
        return List.copyOf(layers);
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
