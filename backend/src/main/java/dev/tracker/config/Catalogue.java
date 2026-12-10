package dev.tracker.config;

import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Global catalogue entries. Retired entries keep working where used, but can't be newly chosen. */
public final class Catalogue {

    private Catalogue() {}

    public record Status(UUID id, String name, @Nullable String description, StatusCategory category, boolean retired) {}

    /** Level: 1 epic, 0 standard, -1 sub-task (D5). */
    public record IssueType(UUID id, String name, @Nullable String description, int level, boolean retired) {}

    public record Priority(UUID id, String name, @Nullable String description, String color, int position,
            boolean isDefault, boolean retired) {}

    public record Resolution(UUID id, String name, @Nullable String description, int position, boolean retired) {}

    /** An entry of the field registry (D6): system and custom fields behind one name space. */
    public record Field(String key, String name, String kind, String valueType, boolean settable,
            @Nullable String description) {}
}
