package net.blixercz.blocksong.config;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

/**
 * The player's settings, stored in {@code config/blocksong.json}. No Minecraft classes.
 *
 * @param unfocusedVolume music volume while the game window is in the background, relative to the
 *                        normal volume: 1 = unchanged, 0 = muted
 */
public record BlockSongConfig(float unfocusedVolume) {
    public static final BlockSongConfig DEFAULT = new BlockSongConfig(1f);
    private static final String UNFOCUSED_VOLUME = "unfocused_volume";

    public BlockSongConfig {
        if (!(unfocusedVolume >= 0f && unfocusedVolume <= 1f)) {
            throw new IllegalArgumentException("\"" + UNFOCUSED_VOLUME + "\" must be a number from 0 to 1");
        }
    }

    /**
     * Missing settings get their default.
     *
     * @throws IllegalArgumentException with a readable message when the file is not valid
     */
    public static BlockSongConfig parse(String json) {
        JsonElement root;
        try {
            root = JsonParser.parseString(json);
        } catch (JsonParseException e) {
            throw new IllegalArgumentException("Not valid JSON: " + e.getMessage(), e);
        }
        if (!root.isJsonObject()) {
            throw new IllegalArgumentException("Expected a JSON object { ... }");
        }
        JsonElement volume = root.getAsJsonObject().get(UNFOCUSED_VOLUME);
        if (volume == null) {
            return DEFAULT;
        }
        if (!volume.isJsonPrimitive() || !volume.getAsJsonPrimitive().isNumber()) {
            throw new IllegalArgumentException("\"" + UNFOCUSED_VOLUME + "\" must be a number from 0 to 1");
        }
        return new BlockSongConfig(volume.getAsFloat());
    }

    public String toJson() {
        JsonObject obj = new JsonObject();
        obj.addProperty(UNFOCUSED_VOLUME, unfocusedVolume);
        return new GsonBuilder().setPrettyPrinting().create().toJson(obj) + "\n";
    }
}
