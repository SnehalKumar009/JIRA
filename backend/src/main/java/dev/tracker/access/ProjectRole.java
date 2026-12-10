package dev.tracker.access;

import java.util.UUID;

/** A global role definition, filled per project. The three P0 roles have fixed IDs (V6 migration). */
public record ProjectRole(UUID id, String name, String description) {

    public static final UUID ADMINISTRATOR = UUID.fromString("00000000-0000-0000-0000-00000000a001");
    public static final UUID MEMBER = UUID.fromString("00000000-0000-0000-0000-00000000a002");
    public static final UUID VIEWER = UUID.fromString("00000000-0000-0000-0000-00000000a003");
}
