package dev.tracker.search;

/** A query that can't be run, with where the problem is. */
public class JqlException extends RuntimeException {

    private final Jql.Position position;

    public JqlException(String message, Jql.Position position) {
        super(message);
        this.position = position;
    }

    public Jql.Position position() {
        return position;
    }
}
