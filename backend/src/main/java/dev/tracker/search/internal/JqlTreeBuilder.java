package dev.tracker.search.internal;

import dev.tracker.search.Jql;
import dev.tracker.search.JqlException;
import java.util.ArrayList;
import java.util.List;
import org.antlr.v4.runtime.BaseErrorListener;
import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.CommonTokenStream;
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.RecognitionException;
import org.antlr.v4.runtime.Recognizer;
import org.antlr.v4.runtime.Token;
import org.antlr.v4.runtime.tree.TerminalNode;
import org.jspecify.annotations.Nullable;

/** Runs the ANTLR parser and turns its parse tree into our own syntax tree, so nothing else sees ANTLR types. */
public final class JqlTreeBuilder extends JqlBaseVisitor<Object> {

    private JqlTreeBuilder() {}

    public static Jql.Query parse(String text) {
        JqlLexer lexer = new JqlLexer(CharStreams.fromString(text));
        JqlParser parser = new JqlParser(new CommonTokenStream(lexer));
        FirstError errors = new FirstError();
        lexer.removeErrorListeners();
        parser.removeErrorListeners();
        lexer.addErrorListener(errors);
        parser.addErrorListener(errors);
        JqlParser.QueryContext query = parser.query();
        if (errors.error != null) {
            throw errors.error;
        }
        return (Jql.Query) new JqlTreeBuilder().visit(query);
    }

    /** Keeps only the first error: later ones are usually consequences of it. */
    private static final class FirstError extends BaseErrorListener {

        @Nullable JqlException error;

        @Override
        public void syntaxError(Recognizer<?, ?> recognizer, @Nullable Object offendingSymbol, int line, int column,
                String msg, @Nullable RecognitionException e) {
            if (error != null) {
                return;
            }
            Jql.Position position = new Jql.Position(line, column + 1);
            String near = offendingSymbol instanceof Token token
                    ? token.getType() == Token.EOF ? "the end of the query" : "'" + token.getText() + "'"
                    : "'" + msg.replaceFirst("^token recognition error at: ", "") + "'";
            error = new JqlException("Unexpected " + near + " at line " + line + ", column " + (column + 1)
                    + hint(near), position);
        }

        private static String hint(String near) {
            return near.equals("the end of the query") ? " — the query is incomplete" : "";
        }
    }

    @Override
    public Jql.Query visitQuery(JqlParser.QueryContext ctx) {
        Jql.Clause where = ctx.clause() == null ? null : clause(ctx.clause());
        List<Jql.Sort> orderBy = new ArrayList<>();
        if (ctx.orderBy() != null) {
            for (JqlParser.SortItemContext item : ctx.orderBy().sortItem()) {
                orderBy.add(new Jql.Sort(field(item.field()), item.direction != null && item.direction.getType() == JqlLexer.DESC));
            }
        }
        return new Jql.Query(where, orderBy);
    }

    private Jql.Clause clause(JqlParser.ClauseContext ctx) {
        return switch (ctx) {
            case JqlParser.GroupContext g -> clause(g.clause());
            case JqlParser.AndContext a -> new Jql.And(flatten(a, JqlParser.AndContext.class), position(a));
            case JqlParser.OrContext o -> new Jql.Or(flatten(o, JqlParser.OrContext.class), position(o));
            case JqlParser.CompareContext c -> new Jql.Compare(field(c.field()), c.op.getType() == JqlLexer.NEQ,
                    operand(c.operand()), position(c));
            case JqlParser.InListContext in -> new Jql.InList(field(in.field()), in.NOT() != null,
                    in.operand().stream().map(this::operand).toList(), position(in));
            case JqlParser.EmptyContext e -> new Jql.Empty(field(e.field()), e.NOT() != null, position(e));
            default -> throw new IllegalStateException("Unknown clause " + ctx.getClass());
        };
    }

    /** a AND b AND c parses as ((a AND b) AND c); flatten to one AND of three. */
    private List<Jql.Clause> flatten(JqlParser.ClauseContext ctx, Class<? extends JqlParser.ClauseContext> kind) {
        List<Jql.Clause> clauses = new ArrayList<>();
        for (JqlParser.ClauseContext child : ctx.getRuleContexts(JqlParser.ClauseContext.class)) {
            if (kind.isInstance(child)) {
                clauses.addAll(flatten(child, kind));
            } else {
                clauses.add(clause(child));
            }
        }
        return clauses;
    }

    private Jql.Operand operand(JqlParser.OperandContext ctx) {
        return switch (ctx) {
            case JqlParser.FunctionContext f -> new Jql.Function(f.WORD().getText(),
                    f.operand().stream().map(this::operand).toList(), position(f));
            case JqlParser.ValueContext v -> v.STRING() != null
                    ? new Jql.Value(unquote(v.STRING()), true, position(v))
                    : new Jql.Value(v.WORD().getText(), false, position(v));
            default -> throw new IllegalStateException("Unknown operand " + ctx.getClass());
        };
    }

    private Jql.Field field(JqlParser.FieldContext ctx) {
        String name = ctx.STRING() != null ? unquote(ctx.STRING()) : ctx.WORD().getText();
        return new Jql.Field(name, position(ctx));
    }

    private static Jql.Position position(ParserRuleContext ctx) {
        return new Jql.Position(ctx.getStart().getLine(), ctx.getStart().getCharPositionInLine() + 1);
    }

    private static String unquote(TerminalNode string) {
        String text = string.getText();
        return text.substring(1, text.length() - 1).replaceAll("\\\\(.)", "$1");
    }
}
