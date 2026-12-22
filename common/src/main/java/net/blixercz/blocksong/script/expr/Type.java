package net.blixercz.blocksong.script.expr;

/** Value types of the expression language. */
public enum Type {
    BOOLEAN("boolean"),
    NUMBER("number"),
    STRING("string");

    private final String displayName;

    Type(String displayName) {
        this.displayName = displayName;
    }

    @Override
    public String toString() {
        return displayName;
    }
}
