package dev.tracker.project;

import java.util.UUID;

/** Published inside the creating transaction, after the project's configuration exists. */
public record ProjectCreated(UUID projectId, String key, String type) {}
