package dev.blocksong.script.expr;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * A compiled script expression, for example
 * {@code in_biome('#minecraft:is_ocean') && is_night && y > 50}.
 *
 * <p>Compilation checks syntax, names and types up front, so a script error is reported once when
 * the resource pack loads, never while playing. Evaluation is allocation-free closures.
 */
public final class Expression {
    /** Largest radius accepted by entity functions, to keep entity scans cheap. */
    public static final double MAX_ENTITY_RADIUS = 128;

    private final String source;
    private final Compiled compiled;

    private Expression(String source, Compiled compiled) {
        this.source = source;
        this.compiled = compiled;
    }

    /** Compiles an expression of any type. */
    public static Expression compile(String source) throws ExpressionException {
        Node node = Parser.parse(source);
        return new Expression(source, new Compiler(source).compile(node));
    }

    /** Compiles an expression that must be a boolean (a condition). */
    public static Expression compileCondition(String source) throws ExpressionException {
        Expression e = compile(source);
        if (e.type() != Type.BOOLEAN) {
            throw new ExpressionException("A condition must be true or false, but this is a " + e.type(), source, 0);
        }
        return e;
    }

    public String source() {
        return source;
    }

    public Type type() {
        return compiled.type();
    }

    /** Evaluates a boolean expression. */
    public boolean test(Environment env) {
        return compiled.bool().eval(env);
    }

    /** Evaluates to a Boolean, Double or String. */
    public Object evaluate(Environment env) {
        return switch (compiled.type()) {
            case BOOLEAN -> compiled.bool().eval(env);
            case NUMBER -> compiled.num().eval(env);
            case STRING -> compiled.str().eval(env);
        };
    }

    @Override
    public String toString() {
        return source;
    }

    // ---------------------------------------------------------------- functions

    /** One line per function, for documentation and the debug command. */
    public static List<String> functionSignatures() {
        return FUNCTIONS.values().stream().map(f -> f.signature() + "  " + f.description()).toList();
    }

    private record FunctionSpec(String signature, String description, FunctionCompiler compiler) {
        String name() {
            return signature.substring(0, signature.indexOf('('));
        }
    }

    @FunctionalInterface
    private interface FunctionCompiler {
        Compiled compile(Compiler c, Node.Call call) throws ExpressionException;
    }

    private static final Map<String, FunctionSpec> FUNCTIONS = new LinkedHashMap<>();

    private static void register(String signature, String description, FunctionCompiler compiler) {
        FunctionSpec spec = new FunctionSpec(signature, description, compiler);
        FUNCTIONS.put(spec.name(), spec);
    }

    static {
        register("in_biome(id, ...)", "the player is in one of these biomes; ids or #tags", (c, call) -> {
            List<IdPattern> ids = c.idArgs(call, true);
            return Compiled.bool(env -> env.inBiome(ids));
        });
        register("in_dimension(id, ...)", "the player is in one of these dimensions", (c, call) -> {
            List<IdPattern> ids = c.idArgs(call, false);
            return Compiled.bool(env -> env.inDimension(ids));
        });
        register("in_structure(id, ...)", "the player is inside one of these structures; ids or #tags (singleplayer)", (c, call) -> {
            List<IdPattern> ids = c.idArgs(call, true);
            return Compiled.bool(env -> env.inStructure(ids));
        });
        register("boss(id, ...)", "a boss bar of one of these entities is shown, e.g. boss('ender_dragon')", (c, call) -> {
            List<IdPattern> ids = c.idArgs(call, false);
            return Compiled.bool(env -> env.bossBar(ids));
        });
        register("entity_nearby(id, radius)", "an entity of this type or #tag is within radius blocks", (c, call) -> {
            c.arity(call, 2, 2);
            IdPattern type = c.idArg(call.args().get(0), true);
            double radius = c.radiusArg(call.args().get(1));
            return Compiled.bool(env -> env.entityCount(type, radius) > 0);
        });
        register("entity_count(id, radius)", "number of entities of this type or #tag within radius blocks", (c, call) -> {
            c.arity(call, 2, 2);
            IdPattern type = c.idArg(call.args().get(0), true);
            double radius = c.radiusArg(call.args().get(1));
            return Compiled.num(env -> env.entityCount(type, radius));
        });
        register("advancement(id)", "the player has completed this advancement, e.g. advancement('end/kill_dragon')", (c, call) -> {
            c.arity(call, 1, 1);
            IdPattern id = c.idArg(call.args().get(0), false);
            return Compiled.bool(env -> env.advancementDone(id));
        });
        register("between(value, min, max)", "min <= value <= max", (c, call) -> {
            NumFn[] a = c.numberArgs(call, 3, 3);
            return Compiled.bool(env -> {
                double v = a[0].eval(env);
                return v >= a[1].eval(env) && v <= a[2].eval(env);
            });
        });
        register("min(a, b, ...)", "smallest number", (c, call) -> {
            NumFn[] a = c.numberArgs(call, 2, Integer.MAX_VALUE);
            return Compiled.num(env -> {
                double m = a[0].eval(env);
                for (int i = 1; i < a.length; i++) {
                    m = Math.min(m, a[i].eval(env));
                }
                return m;
            });
        });
        register("max(a, b, ...)", "largest number", (c, call) -> {
            NumFn[] a = c.numberArgs(call, 2, Integer.MAX_VALUE);
            return Compiled.num(env -> {
                double m = a[0].eval(env);
                for (int i = 1; i < a.length; i++) {
                    m = Math.max(m, a[i].eval(env));
                }
                return m;
            });
        });
        register("clamp(value, min, max)", "value limited to the range min..max", (c, call) -> {
            NumFn[] a = c.numberArgs(call, 3, 3);
            return Compiled.num(env -> Math.max(a[1].eval(env), Math.min(a[2].eval(env), a[0].eval(env))));
        });
        register("abs(value)", "absolute value", (c, call) -> {
            NumFn[] a = c.numberArgs(call, 1, 1);
            return Compiled.num(env -> Math.abs(a[0].eval(env)));
        });
    }

    // ---------------------------------------------------------------- compiled form

    @FunctionalInterface
    interface BoolFn {
        boolean eval(Environment env);
    }

    @FunctionalInterface
    interface NumFn {
        double eval(Environment env);
    }

    @FunctionalInterface
    interface StrFn {
        String eval(Environment env);
    }

    private record Compiled(Type type, BoolFn bool, NumFn num, StrFn str) {
        static Compiled bool(BoolFn f) {
            return new Compiled(Type.BOOLEAN, f, null, null);
        }

        static Compiled num(NumFn f) {
            return new Compiled(Type.NUMBER, null, f, null);
        }

        static Compiled str(StrFn f) {
            return new Compiled(Type.STRING, null, null, f);
        }
    }

    // ---------------------------------------------------------------- compiler

    private static final class Compiler {
        private final String src;

        Compiler(String src) {
            this.src = src;
        }

        private ExpressionException error(String message, Node at) {
            return new ExpressionException(message, src, at.position());
        }

        Compiled compile(Node node) throws ExpressionException {
            return switch (node) {
                case Node.NumberLit n -> {
                    double v = n.value();
                    yield Compiled.num(env -> v);
                }
                case Node.StringLit s -> {
                    String v = s.value();
                    yield Compiled.str(env -> v);
                }
                case Node.BoolLit b -> {
                    boolean v = b.value();
                    yield Compiled.bool(env -> v);
                }
                case Node.Variable v -> variable(v);
                case Node.Call call -> call(call);
                case Node.Unary u -> unary(u);
                case Node.Binary b -> binary(b);
                case Node.Conditional c -> conditional(c);
            };
        }

        private Compiled variable(Node.Variable v) throws ExpressionException {
            Variable var = findVariable(v.name());
            if (var == null) {
                if (FUNCTIONS.containsKey(v.name())) {
                    throw error("'" + v.name() + "' is a function, call it like " + FUNCTIONS.get(v.name()).signature(), v);
                }
                throw error("Unknown variable '" + v.name() + "'" + suggestion(v.name()), v);
            }
            return switch (var.type()) {
                case BOOLEAN -> Compiled.bool(env -> env.flag(var));
                case NUMBER -> Compiled.num(env -> env.number(var));
                case STRING -> Compiled.str(env -> env.text(var));
            };
        }

        private Compiled call(Node.Call call) throws ExpressionException {
            FunctionSpec spec = FUNCTIONS.get(call.name());
            if (spec == null) {
                if (findVariable(call.name()) != null) {
                    throw error("'" + call.name() + "' is a variable, use it without parentheses", call);
                }
                throw error("Unknown function '" + call.name() + "'" + suggestion(call.name()), call);
            }
            return spec.compiler().compile(this, call);
        }

        private Compiled unary(Node.Unary u) throws ExpressionException {
            Compiled operand = compile(u.operand());
            if (u.op() == Token.Kind.NOT) {
                BoolFn f = expect(operand, Type.BOOLEAN, u.operand(), "'!' (not)").bool();
                return Compiled.bool(env -> !f.eval(env));
            }
            NumFn f = expect(operand, Type.NUMBER, u.operand(), "'-'").num();
            return Compiled.num(env -> -f.eval(env));
        }

        private Compiled binary(Node.Binary b) throws ExpressionException {
            Token.Kind op = b.op();
            if (op == Token.Kind.EQ || op == Token.Kind.NE) {
                return equality(b);
            }
            Compiled l = compile(b.left());
            Compiled r = compile(b.right());
            String name = "'" + symbol(op) + "'";
            switch (op) {
                case AND, OR -> {
                    BoolFn lf = expect(l, Type.BOOLEAN, b.left(), name).bool();
                    BoolFn rf = expect(r, Type.BOOLEAN, b.right(), name).bool();
                    return op == Token.Kind.AND
                            ? Compiled.bool(env -> lf.eval(env) && rf.eval(env))
                            : Compiled.bool(env -> lf.eval(env) || rf.eval(env));
                }
                default -> {
                }
            }
            NumFn lf = expect(l, Type.NUMBER, b.left(), name).num();
            NumFn rf = expect(r, Type.NUMBER, b.right(), name).num();
            return switch (op) {
                case LT -> Compiled.bool(env -> lf.eval(env) < rf.eval(env));
                case LE -> Compiled.bool(env -> lf.eval(env) <= rf.eval(env));
                case GT -> Compiled.bool(env -> lf.eval(env) > rf.eval(env));
                case GE -> Compiled.bool(env -> lf.eval(env) >= rf.eval(env));
                case PLUS -> Compiled.num(env -> lf.eval(env) + rf.eval(env));
                case MINUS -> Compiled.num(env -> lf.eval(env) - rf.eval(env));
                case STAR -> Compiled.num(env -> lf.eval(env) * rf.eval(env));
                case SLASH -> Compiled.num(env -> lf.eval(env) / rf.eval(env));
                case PERCENT -> Compiled.num(env -> lf.eval(env) % rf.eval(env));
                default -> throw error("Unsupported operator " + name, b);
            };
        }

        private Compiled equality(Node.Binary b) throws ExpressionException {
            Node leftNode = normalizeIdLiteral(b.left(), b.right());
            Node rightNode = normalizeIdLiteral(b.right(), b.left());
            Compiled l = compile(leftNode);
            Compiled r = compile(rightNode);
            if (l.type() != r.type()) {
                throw error("Cannot compare a " + l.type() + " with a " + r.type(), b);
            }
            boolean equal = b.op() == Token.Kind.EQ;
            return switch (l.type()) {
                case BOOLEAN -> {
                    BoolFn lf = l.bool();
                    BoolFn rf = r.bool();
                    yield Compiled.bool(env -> (lf.eval(env) == rf.eval(env)) == equal);
                }
                case NUMBER -> {
                    NumFn lf = l.num();
                    NumFn rf = r.num();
                    yield Compiled.bool(env -> (lf.eval(env) == rf.eval(env)) == equal);
                }
                case STRING -> {
                    StrFn lf = l.str();
                    StrFn rf = r.str();
                    yield Compiled.bool(env -> lf.eval(env).equals(rf.eval(env)) == equal);
                }
            };
        }

        /** In {@code biome == 'plains'} the literal becomes {@code 'minecraft:plains'}. */
        private Node normalizeIdLiteral(Node node, Node other) throws ExpressionException {
            if (node instanceof Node.StringLit lit && other instanceof Node.Variable v) {
                Variable var = findVariable(v.name());
                if (var != null && var.isId()) {
                    if (lit.value().startsWith("#")) {
                        throw error("Tags can't be compared with '=='; use in_" + var.scriptName() + "('" + lit.value() + "')", lit);
                    }
                    IdPattern id = IdPattern.parse(lit.value());
                    if (id == null) {
                        throw error("'" + lit.value() + "' is not a valid id", lit);
                    }
                    return new Node.StringLit(id.id(), lit.position());
                }
            }
            return node;
        }

        private Compiled conditional(Node.Conditional c) throws ExpressionException {
            BoolFn cond = expect(compile(c.condition()), Type.BOOLEAN, c.condition(), "the condition of '? :'").bool();
            Compiled a = compile(c.ifTrue());
            Compiled b = compile(c.ifFalse());
            if (a.type() != b.type()) {
                throw error("Both branches of '? :' must have the same type, found " + a.type() + " and " + b.type(), c);
            }
            return switch (a.type()) {
                case BOOLEAN -> Compiled.bool(env -> cond.eval(env) ? a.bool().eval(env) : b.bool().eval(env));
                case NUMBER -> Compiled.num(env -> cond.eval(env) ? a.num().eval(env) : b.num().eval(env));
                case STRING -> Compiled.str(env -> cond.eval(env) ? a.str().eval(env) : b.str().eval(env));
            };
        }

        private Compiled expect(Compiled c, Type type, Node at, String context) throws ExpressionException {
            if (c.type() != type) {
                throw error(context + " needs a " + type + ", but this is a " + c.type(), at);
            }
            return c;
        }

        // ------------------------------------------------ argument helpers for functions

        void arity(Node.Call call, int min, int max) throws ExpressionException {
            int n = call.args().size();
            if (n < min || n > max) {
                String expected = min == max ? String.valueOf(min) : max == Integer.MAX_VALUE ? "at least " + min : min + " to " + max;
                throw error(call.name() + "() takes " + expected + " argument" + (min == 1 && max == 1 ? "" : "s") + ", got " + n
                        + "; usage: " + FUNCTIONS.get(call.name()).signature(), call);
            }
        }

        List<IdPattern> idArgs(Node.Call call, boolean allowTags) throws ExpressionException {
            arity(call, 1, Integer.MAX_VALUE);
            List<IdPattern> ids = new ArrayList<>();
            for (Node arg : call.args()) {
                ids.add(idArg(arg, allowTags));
            }
            return List.copyOf(ids);
        }

        IdPattern idArg(Node arg, boolean allowTags) throws ExpressionException {
            if (!(arg instanceof Node.StringLit lit)) {
                throw error("Expected an id in quotes, e.g. 'minecraft:plains'", arg);
            }
            IdPattern id = IdPattern.parse(lit.value());
            if (id == null) {
                throw error("'" + lit.value() + "' is not a valid id (lowercase letters, digits, _ - . / and one ':')", arg);
            }
            if (id.tag() && !allowTags) {
                throw error("Tags (#...) are not supported here", arg);
            }
            return id;
        }

        double radiusArg(Node arg) throws ExpressionException {
            double r;
            if (arg instanceof Node.NumberLit n) {
                r = n.value();
            } else {
                throw error("The radius must be a number like 32", arg);
            }
            if (r <= 0 || r > MAX_ENTITY_RADIUS) {
                throw error("The radius must be between 1 and " + (int) MAX_ENTITY_RADIUS, arg);
            }
            return r;
        }

        NumFn[] numberArgs(Node.Call call, int min, int max) throws ExpressionException {
            arity(call, min, max);
            NumFn[] fns = new NumFn[call.args().size()];
            for (int i = 0; i < fns.length; i++) {
                Node arg = call.args().get(i);
                fns[i] = expect(compile(arg), Type.NUMBER, arg, call.name() + "()").num();
            }
            return fns;
        }
    }

    // ---------------------------------------------------------------- names

    private static Variable findVariable(String name) {
        for (Variable v : Variable.values()) {
            if (v.scriptName().equals(name)) {
                return v;
            }
        }
        return null;
    }

    private static String suggestion(String name) {
        return Stream.concat(Arrays.stream(Variable.values()).map(Variable::scriptName), FUNCTIONS.keySet().stream())
                .filter(candidate -> distance(name, candidate) <= Math.max(1, name.length() / 3))
                .min(Comparator.comparingInt(candidate -> distance(name, candidate)))
                .map(candidate -> " (did you mean '" + candidate + "'?)")
                .orElse("");
    }

    private static int distance(String a, String b) {
        int[] prev = new int[b.length() + 1];
        int[] cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) {
            prev[j] = j;
        }
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] t = prev;
            prev = cur;
            cur = t;
        }
        return prev[b.length()];
    }

    private static String symbol(Token.Kind op) {
        return switch (op) {
            case AND -> "&&";
            case OR -> "||";
            case LT -> "<";
            case LE -> "<=";
            case GT -> ">";
            case GE -> ">=";
            case PLUS -> "+";
            case MINUS -> "-";
            case STAR -> "*";
            case SLASH -> "/";
            case PERCENT -> "%";
            case EQ -> "==";
            case NE -> "!=";
            default -> op.name();
        };
    }
}
