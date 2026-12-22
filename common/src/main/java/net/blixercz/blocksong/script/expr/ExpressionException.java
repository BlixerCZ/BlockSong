package net.blixercz.blocksong.script.expr;

/** A syntax or type error in an expression, with the column where it was found. */
public final class ExpressionException extends Exception {
    private final String source;
    private final int position;

    public ExpressionException(String message, String source, int position) {
        super(message);
        this.source = source;
        this.position = position;
    }

    public int position() {
        return position;
    }

    public String source() {
        return source;
    }

    /** The message followed by the expression and a caret under the error position. */
    public String describe() {
        int caret = Math.max(0, Math.min(position, source.length()));
        return getMessage() + " (column " + (caret + 1) + ")\n  " + source + "\n  " + " ".repeat(caret) + "^";
    }
}
