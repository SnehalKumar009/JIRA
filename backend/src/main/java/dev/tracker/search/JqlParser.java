package dev.tracker.search;

import dev.tracker.search.internal.JqlTreeBuilder;

/** Parses JQL text into a syntax tree. */
public final class JqlParser {

    public static final int MAX_LENGTH = 4_000;

    private JqlParser() {}

    /** @throws JqlException with the position of the first syntax error */
    public static Jql.Query parse(String text) {
        if (text.length() > MAX_LENGTH) {
            throw new JqlException("The query is longer than " + MAX_LENGTH + " characters", new Jql.Position(1, 1));
        }
        return JqlTreeBuilder.parse(text);
    }
}
