package dev.tracker.project.internal;

import static dev.tracker.jooq.Tables.COMPONENT;
import static dev.tracker.jooq.Tables.PROJECT;
import static dev.tracker.jooq.Tables.PROJECT_KEY;

import dev.tracker.jooq.tables.records.ProjectRecord;
import dev.tracker.project.ProjectDirectory;
import dev.tracker.project.ProjectRef;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Component;

@Component
class JooqProjectDirectory implements ProjectDirectory {

    private final DSLContext dsl;

    JooqProjectDirectory(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    public Optional<ProjectRef> byKey(String key) {
        return dsl.select(PROJECT.fields())
                .from(PROJECT_KEY)
                .join(PROJECT).on(PROJECT.ID.eq(PROJECT_KEY.PROJECT_ID))
                .where(PROJECT_KEY.KEY.eq(key.toUpperCase(Locale.ROOT)))
                .fetchOptionalInto(ProjectRecord.class)
                .map(JooqProjectDirectory::ref);
    }

    @Override
    public Optional<ProjectRef> byId(UUID id) {
        return dsl.fetchOptional(PROJECT, PROJECT.ID.eq(id)).map(JooqProjectDirectory::ref);
    }

    @Override
    public Map<UUID, ProjectRef> byIds(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        return dsl.selectFrom(PROJECT).where(PROJECT.ID.in(ids)).fetchMap(PROJECT.ID, JooqProjectDirectory::ref);
    }

    @Override
    public List<UUID> allIds() {
        return dsl.select(PROJECT.ID).from(PROJECT).fetch(PROJECT.ID);
    }

    @Override
    public List<ComponentRef> components(UUID projectId) {
        return dsl.select(COMPONENT.ID, COMPONENT.NAME)
                .from(COMPONENT)
                .where(COMPONENT.PROJECT_ID.eq(projectId))
                .orderBy(DSL.lower(COMPONENT.NAME))
                .fetch(r -> new ComponentRef(r.value1(), r.value2()));
    }

    @Override
    public List<ComponentRef> componentsNamed(String name, Collection<UUID> projectIds) {
        if (projectIds.isEmpty()) {
            return List.of();
        }
        return dsl.select(COMPONENT.ID, COMPONENT.NAME)
                .from(COMPONENT)
                .where(COMPONENT.PROJECT_ID.in(projectIds))
                .and(DSL.lower(COMPONENT.NAME).eq(name.strip().toLowerCase(Locale.ROOT)))
                .fetch(r -> new ComponentRef(r.value1(), r.value2()));
    }

    private static ProjectRef ref(ProjectRecord p) {
        return new ProjectRef(p.getId(), p.getKey(), p.getName(), p.getType(), p.getArchivedAt() != null);
    }
}
