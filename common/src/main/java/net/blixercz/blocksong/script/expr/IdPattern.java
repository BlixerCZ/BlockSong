package net.blixercz.blocksong.script.expr;

/**
 * A resource id or tag written in a script: {@code minecraft:plains}, {@code plains} (namespace defaults
 * to {@code minecraft}) or {@code #minecraft:is_ocean}.
 */
public record IdPattern(boolean tag, String namespace, String path) {
    /** Parses a pattern, or returns null if it isn't a valid id. */
    public static IdPattern parse(String text) {
        boolean tag = text.startsWith("#");
        String id = tag ? text.substring(1) : text;
        int colon = id.indexOf(':');
        String ns = colon >= 0 ? id.substring(0, colon) : "minecraft";
        String path = colon >= 0 ? id.substring(colon + 1) : id;
        if (ns.isEmpty() || path.isEmpty() || !validNamespace(ns) || !validPath(path)) {
            return null;
        }
        return new IdPattern(tag, ns, path);
    }

    private static boolean validNamespace(String s) {
        return s.chars().allMatch(c -> (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_' || c == '-' || c == '.');
    }

    private static boolean validPath(String s) {
        return s.chars().allMatch(c -> (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_' || c == '-' || c == '.' || c == '/');
    }

    /** {@code namespace:path}, without the {@code #}. */
    public String id() {
        return namespace + ":" + path;
    }

    /** True if this is a plain id equal to {@code namespace:path}. */
    public boolean matchesId(String fullId) {
        return !tag && id().equals(fullId);
    }

    @Override
    public String toString() {
        return tag ? "#" + id() : id();
    }
}
