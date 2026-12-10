package dev.tracker.project;

import java.util.UUID;

public record ProjectRef(UUID id, String key, String name, String type, boolean archived) {}
