package net.blixercz.blocksong.script.expr;

import java.util.ArrayList;
import java.util.List;

/**
 * Recursive-descent parser. Precedence, lowest first:
 * {@code ?:}, {@code ||}, {@code &&}, {@code == !=}, {@code < <= > >=}, {@code + -}, {@code * / %}, unary {@code ! -}.
 */
final class Parser {
    private final String src;
    private final List<Token> tokens;
    private int index;

    private Parser(String src, List<Token> tokens) {
        this.src = src;
        this.tokens = tokens;
    }

    static Node parse(String src) throws ExpressionException {
        Parser parser = new Parser(src, Lexer.tokenize(src));
        if (parser.peek().kind() == Token.Kind.END) {
            throw new ExpressionException("Empty expression", src, 0);
        }
        Node node = parser.conditional();
        Token end = parser.peek();
        if (end.kind() != Token.Kind.END) {
            throw new ExpressionException("Unexpected " + end.describe() + ", expected an operator or end of expression", src, end.position());
        }
        return node;
    }

    private Node conditional() throws ExpressionException {
        Node condition = or();
        if (peek().kind() == Token.Kind.QUESTION) {
            Token q = advance();
            Node ifTrue = conditional();
            expect(Token.Kind.COLON, "':' of the '? :' operator");
            Node ifFalse = conditional();
            return new Node.Conditional(condition, ifTrue, ifFalse, q.position());
        }
        return condition;
    }

    private Node or() throws ExpressionException {
        Node left = and();
        while (peek().kind() == Token.Kind.OR) {
            Token op = advance();
            left = new Node.Binary(Token.Kind.OR, left, and(), op.position());
        }
        return left;
    }

    private Node and() throws ExpressionException {
        Node left = equality();
        while (peek().kind() == Token.Kind.AND) {
            Token op = advance();
            left = new Node.Binary(Token.Kind.AND, left, equality(), op.position());
        }
        return left;
    }

    private Node equality() throws ExpressionException {
        Node left = comparison();
        while (peek().kind() == Token.Kind.EQ || peek().kind() == Token.Kind.NE) {
            Token op = advance();
            left = new Node.Binary(op.kind(), left, comparison(), op.position());
        }
        return left;
    }

    private Node comparison() throws ExpressionException {
        Node left = additive();
        while (switch (peek().kind()) {
            case LT, LE, GT, GE -> true;
            default -> false;
        }) {
            Token op = advance();
            left = new Node.Binary(op.kind(), left, additive(), op.position());
        }
        return left;
    }

    private Node additive() throws ExpressionException {
        Node left = multiplicative();
        while (peek().kind() == Token.Kind.PLUS || peek().kind() == Token.Kind.MINUS) {
            Token op = advance();
            left = new Node.Binary(op.kind(), left, multiplicative(), op.position());
        }
        return left;
    }

    private Node multiplicative() throws ExpressionException {
        Node left = unary();
        while (peek().kind() == Token.Kind.STAR || peek().kind() == Token.Kind.SLASH || peek().kind() == Token.Kind.PERCENT) {
            Token op = advance();
            left = new Node.Binary(op.kind(), left, unary(), op.position());
        }
        return left;
    }

    private Node unary() throws ExpressionException {
        if (peek().kind() == Token.Kind.NOT || peek().kind() == Token.Kind.MINUS) {
            Token op = advance();
            return new Node.Unary(op.kind(), unary(), op.position());
        }
        return primary();
    }

    private Node primary() throws ExpressionException {
        Token t = advance();
        switch (t.kind()) {
            case NUMBER:
                return new Node.NumberLit(Double.parseDouble(t.text()), t.position());
            case STRING:
                return new Node.StringLit(t.text(), t.position());
            case LPAREN: {
                Node inner = conditional();
                expect(Token.Kind.RPAREN, "')'");
                return inner;
            }
            case IDENTIFIER: {
                if (t.text().equals("true") || t.text().equals("false")) {
                    return new Node.BoolLit(t.text().equals("true"), t.position());
                }
                if (peek().kind() != Token.Kind.LPAREN) {
                    return new Node.Variable(t.text(), t.position());
                }
                advance();
                List<Node> args = new ArrayList<>();
                if (peek().kind() != Token.Kind.RPAREN) {
                    do {
                        args.add(conditional());
                    } while (match(Token.Kind.COMMA));
                }
                expect(Token.Kind.RPAREN, "')' or ',' in the arguments of " + t.text() + "()");
                return new Node.Call(t.text(), args, t.position());
            }
            default:
                throw new ExpressionException("Unexpected " + t.describe() + ", expected a value", src, t.position());
        }
    }

    private Token peek() {
        return tokens.get(index);
    }

    private Token advance() {
        Token t = tokens.get(index);
        if (t.kind() != Token.Kind.END) {
            index++;
        }
        return t;
    }

    private boolean match(Token.Kind kind) {
        if (peek().kind() == kind) {
            advance();
            return true;
        }
        return false;
    }

    private void expect(Token.Kind kind, String what) throws ExpressionException {
        Token t = peek();
        if (t.kind() != kind) {
            throw new ExpressionException("Expected " + what + " but found " + t.describe(), src, t.position());
        }
        advance();
    }
}
