package dev.tracker.access.internal;

/** Role membership changed inside this module; cached permissions are stale once it commits. */
record PermissionsChanged() {}
