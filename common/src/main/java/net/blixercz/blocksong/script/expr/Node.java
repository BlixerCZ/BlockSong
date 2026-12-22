package net.blixercz.blocksong.script.expr;

import java.util.List;

/** Syntax tree produced by {@link Parser}. Every node remembers its column for error messages. */
sealed interface Node {
    int position();

    record NumberLit(double value, int position) implements Node {
    }

    record StringLit(String value, int position) implements Node {
    }

    record BoolLit(boolean value, int position) implements Node {
    }

    record Variable(String name, int position) implements Node {
    }

    record Call(String name, List<Node> args, int position) implements Node {
    }

    record Unary(Token.Kind op, Node operand, int position) implements Node {
    }

    record Binary(Token.Kind op, Node left, Node right, int position) implements Node {
    }

    record Conditional(Node condition, Node ifTrue, Node ifFalse, int position) implements Node {
    }
}
