package dev.tracker.project;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Project lookups for other modules. No permission checks: callers ask the access module. */
public interface ProjectDirectory {

    /** By current or former key (D1). */
    Optional<ProjectRef> byKey(String key);

    Optional<ProjectRef> byId(UUID id);

    Map<UUID, ProjectRef> byIds(Collection<UUID> ids);

    List<UUID> allIds();

    List<ComponentRef> components(UUID projectId);

    /** Components with this name (ignoring case) in any of the given projects. */
    List<ComponentRef> componentsNamed(String name, Collection<UUID> projectIds);

    record ComponentRef(UUID id, String name) {}
}
