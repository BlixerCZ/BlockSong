package net.blixercz.blocksong.script;

import net.blixercz.blocksong.script.expr.Environment;
import net.blixercz.blocksong.script.expr.Expression;
import org.jspecify.annotations.Nullable;

/**
 * A volume in a track file: a fixed number, or an expression that follows the game.
 *
 * @param constant   the volume when there is no expression
 * @param expression a number (limited to 0..1) or a condition (true = 1, false = 0)
 */
public record Volume(float constant, @Nullable Expression expression) {
    public static final Volume FULL = of(1f);

    public static Volume of(float constant) {
        return new Volume(constant, null);
    }

    public boolean isDynamic() {
        return expression != null;
    }

    /** @param env may be null only for a fixed volume */
    public float get(@Nullable Environment env) {
        if (expression == null) {
            return constant;
        }
        double value = switch (expression.evaluate(env)) {
            case Double d -> d;
            case Boolean b -> b ? 1 : 0;
            default -> 0;
        };
        return value >= 0 ? (float) Math.min(1, value) : 0f; // also turns NaN into 0
    }
}
