package dev.tracker.identity;

import java.util.UUID;

/** A user as other modules see them: never the email or IdP subject. */
public record UserRef(UUID id, String username, String displayName, boolean active) {}
