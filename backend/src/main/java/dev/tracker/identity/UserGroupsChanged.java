package dev.tracker.identity;

import java.util.UUID;

/** Published when a user's group memberships changed at sign-in; permissions derived from groups are stale. */
public record UserGroupsChanged(UUID userId) {}
