package dev.tracker.issue.internal;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** PROJ-123: a project key (current or former) and the issue's number in that project. */
record IssueKey(String projectKey, long number) {

    private static final Pattern FORMAT = Pattern.compile("([A-Za-z][A-Za-z0-9_]{1,9})-([1-9][0-9]{0,17})");

    static IssueKey parse(String key) {
        Matcher m = FORMAT.matcher(key.strip());
        if (!m.matches()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No such issue");
        }
        return new IssueKey(m.group(1).toUpperCase(Locale.ROOT), Long.parseLong(m.group(2)));
    }

    static String format(String projectKey, long number) {
        return projectKey + "-" + number;
    }
}
