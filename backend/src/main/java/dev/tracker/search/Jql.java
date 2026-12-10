package dev.tracker.search;

import java.util.List;
import org.jspecify.annotations.Nullable;

/** The syntax tree of a JQL query. Every node knows where it is, for error messages. */
public final class Jql {

    private Jql() {}

    /** 1-based line and column in the query text. */
    public record Position(int line, int column) {}

    /** {@code where} is null for an empty query (everything you can see). */
    public record Query(@Nullable Clause where, List<Sort> orderBy) {}

    public sealed interface Clause permits And, Or, Compare, InList, Empty {
        Position position();
    }

    public record And(List<Clause> clauses, Position position) implements Clause {}

    public record Or(List<Clause> clauses, Position position) implements Clause {}

    /** {@code field = value} or {@code field != value}. */
    public record Compare(Field field, boolean negated, Operand value, Position position) implements Clause {}

    /** {@code field [NOT] IN (a, b)}. */
    public record InList(Field field, boolean negated, List<Operand> values, Position position) implements Clause {}

    /** {@code field IS [NOT] EMPTY}. */
    public record Empty(Field field, boolean negated, Position position) implements Clause {}

    public record Field(String name, Position position) {}

    public sealed interface Operand permits Value, Function {
        Position position();
    }

    /** A literal; {@code quoted} if it was written in quotes. */
    public record Value(String text, boolean quoted, Position position) implements Operand {}

    public record Function(String name, List<Operand> arguments, Position position) implements Operand {}

    public record Sort(Field field, boolean descending) {}
}
