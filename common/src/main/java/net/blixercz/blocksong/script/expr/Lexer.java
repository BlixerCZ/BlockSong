package net.blixercz.blocksong.script.expr;

import java.util.ArrayList;
import java.util.List;

/** Splits an expression into tokens. {@code and}, {@code or} and {@code not} are aliases of {@code &&}, {@code ||} and {@code !}. */
final class Lexer {
    private final String src;
    private int pos;

    private Lexer(String src) {
        this.src = src;
    }

    static List<Token> tokenize(String src) throws ExpressionException {
        return new Lexer(src).run();
    }

    private List<Token> run() throws ExpressionException {
        List<Token> tokens = new ArrayList<>();
        while (true) {
            while (pos < src.length() && Character.isWhitespace(src.charAt(pos))) {
                pos++;
            }
            if (pos >= src.length()) {
                tokens.add(new Token(Token.Kind.END, "", pos));
                return tokens;
            }
            tokens.add(next());
        }
    }

    private Token next() throws ExpressionException {
        int start = pos;
        char c = src.charAt(pos);
        if (Character.isDigit(c) || (c == '.' && pos + 1 < src.length() && Character.isDigit(src.charAt(pos + 1)))) {
            while (pos < src.length() && (Character.isDigit(src.charAt(pos)) || src.charAt(pos) == '.')) {
                pos++;
            }
            String text = src.substring(start, pos);
            if (text.indexOf('.') != text.lastIndexOf('.')) {
                throw new ExpressionException("Invalid number '" + text + "'", src, start);
            }
            return new Token(Token.Kind.NUMBER, text, start);
        }
        if (Character.isLetter(c) || c == '_') {
            while (pos < src.length() && (Character.isLetterOrDigit(src.charAt(pos)) || src.charAt(pos) == '_')) {
                pos++;
            }
            String word = src.substring(start, pos);
            return switch (word) {
                case "and" -> new Token(Token.Kind.AND, word, start);
                case "or" -> new Token(Token.Kind.OR, word, start);
                case "not" -> new Token(Token.Kind.NOT, word, start);
                default -> new Token(Token.Kind.IDENTIFIER, word, start);
            };
        }
        if (c == '\'' || c == '"') {
            pos++;
            StringBuilder sb = new StringBuilder();
            while (pos < src.length() && src.charAt(pos) != c) {
                char ch = src.charAt(pos++);
                if (ch == '\\' && pos < src.length()) {
                    ch = src.charAt(pos++);
                }
                sb.append(ch);
            }
            if (pos >= src.length()) {
                throw new ExpressionException("Unterminated string", src, start);
            }
            pos++;
            return new Token(Token.Kind.STRING, sb.toString(), start);
        }
        pos++;
        String two = pos < src.length() ? "" + c + src.charAt(pos) : "";
        switch (two) {
            case "&&" -> { pos++; return new Token(Token.Kind.AND, two, start); }
            case "||" -> { pos++; return new Token(Token.Kind.OR, two, start); }
            case "==" -> { pos++; return new Token(Token.Kind.EQ, two, start); }
            case "!=" -> { pos++; return new Token(Token.Kind.NE, two, start); }
            case "<=" -> { pos++; return new Token(Token.Kind.LE, two, start); }
            case ">=" -> { pos++; return new Token(Token.Kind.GE, two, start); }
            default -> { }
        }
        Token.Kind kind = switch (c) {
            case '(' -> Token.Kind.LPAREN;
            case ')' -> Token.Kind.RPAREN;
            case ',' -> Token.Kind.COMMA;
            case '?' -> Token.Kind.QUESTION;
            case ':' -> Token.Kind.COLON;
            case '!' -> Token.Kind.NOT;
            case '<' -> Token.Kind.LT;
            case '>' -> Token.Kind.GT;
            case '+' -> Token.Kind.PLUS;
            case '-' -> Token.Kind.MINUS;
            case '*' -> Token.Kind.STAR;
            case '/' -> Token.Kind.SLASH;
            case '%' -> Token.Kind.PERCENT;
            case '=' -> throw new ExpressionException("Unexpected '=', use '==' to compare", src, start);
            case '&' -> throw new ExpressionException("Unexpected '&', use '&&' (or 'and')", src, start);
            case '|' -> throw new ExpressionException("Unexpected '|', use '||' (or 'or')", src, start);
            default -> throw new ExpressionException("Unexpected character '" + c + "'", src, start);
        };
        return new Token(kind, String.valueOf(c), start);
    }
}
