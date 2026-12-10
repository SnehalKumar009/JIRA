package dev.tracker.issue.internal;

import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The fields JQL understands, each tied to a field-registry key (D6), with its aliases and what
 * it supports. Text fields have no operators yet: text search (~) is out of P0 scope (M5 decision).
 */
enum JqlField {
    PROJECT("project", true, false, true),
    KEY("key", true, false, true, "issuekey", "id"),
    ISSUE_TYPE("issuetype", true, false, true, "type"),
    STATUS("status", true, false, true),
    STATUS_CATEGORY("statuscategory", true, false, false),
    PRIORITY("priority", true, false, true),
    RESOLUTION("resolution", true, true, true),
    ASSIGNEE("assignee", true, true, true),
    REPORTER("reporter", true, false, true),
    LABELS("labels", true, true, false, "label"),
    COMPONENTS("components", true, true, false, "component"),
    PARENT("parent", true, true, false),
    SUMMARY("summary", false, false, true),
    CREATED("created", false, false, true, "createddate"),
    UPDATED("updated", false, false, true, "updateddate"),
    RESOLVED("resolved", false, true, true, "resolutiondate"),
    DUE_DATE("duedate", false, true, true, "due"),
    STORY_POINTS("storypoints", false, true, true, "story points", "story_points");

    /** The field-registry key; statuscategory is derived from status, so it has none. */
    final String key;
    final boolean comparable;
    final boolean emptiable;
    final boolean sortable;
    private final String[] aliases;

    JqlField(String key, boolean comparable, boolean emptiable, boolean sortable, String... aliases) {
        this.key = key;
        this.comparable = comparable;
        this.emptiable = emptiable;
        this.sortable = sortable;
        this.aliases = aliases;
    }

    private static final Map<String, JqlField> BY_NAME = Arrays.stream(values())
            .flatMap(f -> Stream.concat(Stream.of(f.key), Arrays.stream(f.aliases)).map(name -> Map.entry(name, f)))
            .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));

    static Optional<JqlField> named(String name) {
        return Optional.ofNullable(BY_NAME.get(name.strip().toLowerCase(Locale.ROOT)));
    }
}
