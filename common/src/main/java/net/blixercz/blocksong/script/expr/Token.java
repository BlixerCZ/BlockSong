package net.blixercz.blocksong.script.expr;

record Token(Kind kind, String text, int position) {
    enum Kind {
        NUMBER, STRING, IDENTIFIER,
        LPAREN, RPAREN, COMMA, QUESTION, COLON,
        NOT, AND, OR,
        EQ, NE, LT, LE, GT, GE,
        PLUS, MINUS, STAR, SLASH, PERCENT,
        END
    }

    String describe() {
        return kind == Kind.END ? "end of expression" : "'" + text + "'";
    }
}
