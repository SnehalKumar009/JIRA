package dev.tracker.project.internal;

import static dev.tracker.jooq.Tables.PROJECT;
import static dev.tracker.jooq.Tables.PROJECT_KEY;

import dev.tracker.jooq.tables.records.ProjectRecord;
import dev.tracker.jooq.tables.records.ProjectKeyRecord;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;

@Repository
class ProjectRepository {

    private final DSLContext dsl;

    ProjectRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    /** By current or former key — old keys keep resolving after a rename (D1). */
    Optional<ProjectRecord> findByKey(String key) {
        return dsl.select(PROJECT.fields())
                .from(PROJECT_KEY)
                .join(PROJECT).on(PROJECT.ID.eq(PROJECT_KEY.PROJECT_ID))
                .where(PROJECT_KEY.KEY.eq(key))
                .fetchOptionalInto(ProjectRecord.class);
    }

    List<ProjectRecord> findByIds(Collection<UUID> ids, boolean includeArchived) {
        if (ids.isEmpty()) {
            return List.of();
        }
        Condition archived = includeArchived ? DSL.noCondition() : PROJECT.ARCHIVED_AT.isNull();
        return dsl.selectFrom(PROJECT)
                .where(PROJECT.ID.in(ids))
                .and(archived)
                .orderBy(DSL.lower(PROJECT.NAME), PROJECT.KEY)
                .fetch();
    }

    UUID insert(String key, String name, @Nullable String description, String type, UUID leadUserId) {
        try {
            UUID id = dsl.insertInto(PROJECT)
                    .set(PROJECT.KEY, key)
                    .set(PROJECT.NAME, name)
                    .set(PROJECT.DESCRIPTION, description)
                    .set(PROJECT.TYPE, type)
                    .set(PROJECT.LEAD_USER_ID, leadUserId)
                    .returningResult(PROJECT.ID)
                    .fetchSingle(PROJECT.ID);
            dsl.insertInto(PROJECT_KEY)
                    .set(PROJECT_KEY.KEY, key)
                    .set(PROJECT_KEY.PROJECT_ID, id)
                    .set(PROJECT_KEY.CURRENT, true)
                    .execute();
            return id;
        } catch (DuplicateKeyException e) {
            throw keyTaken(key);
        }
    }

    /**
     * Updates the editable fields if {@code version} is still current.
     *
     * @return false if someone else changed the project since it was read
     */
    boolean update(UUID id, int version, String name, @Nullable String description, UUID leadUserId) {
        return dsl.update(PROJECT)
                .set(PROJECT.NAME, name)
                .set(PROJECT.DESCRIPTION, description)
                .set(PROJECT.LEAD_USER_ID, leadUserId)
                .set(PROJECT.VERSION, PROJECT.VERSION.plus(1))
                .set(PROJECT.UPDATED_AT, DSL.currentOffsetDateTime())
                .where(PROJECT.ID.eq(id))
                .and(PROJECT.VERSION.eq(version))
                .execute() == 1;
    }

    /** Moves the current key; the old one stays reserved for this project. A project may take back its own old key. */
    void rename(UUID id, String newKey) {
        Optional<ProjectKeyRecord> existing = dsl.selectFrom(PROJECT_KEY)
                .where(PROJECT_KEY.KEY.eq(newKey))
                .forUpdate()
                .fetchOptional();
        if (existing.isPresent() && !existing.get().getProjectId().equals(id)) {
            throw keyTaken(newKey);
        }
        dsl.update(PROJECT_KEY)
                .set(PROJECT_KEY.CURRENT, false)
                .where(PROJECT_KEY.PROJECT_ID.eq(id))
                .and(PROJECT_KEY.CURRENT)
                .execute();
        try {
            if (existing.isPresent()) {
                dsl.update(PROJECT_KEY).set(PROJECT_KEY.CURRENT, true).where(PROJECT_KEY.KEY.eq(newKey)).execute();
            } else {
                dsl.insertInto(PROJECT_KEY)
                        .set(PROJECT_KEY.KEY, newKey)
                        .set(PROJECT_KEY.PROJECT_ID, id)
                        .set(PROJECT_KEY.CURRENT, true)
                        .execute();
            }
            dsl.update(PROJECT).set(PROJECT.KEY, newKey).where(PROJECT.ID.eq(id)).execute();
        } catch (DuplicateKeyException e) {
            throw keyTaken(newKey);
        }
    }

    List<String> formerKeys(UUID id) {
        return dsl.select(PROJECT_KEY.KEY)
                .from(PROJECT_KEY)
                .where(PROJECT_KEY.PROJECT_ID.eq(id))
                .and(PROJECT_KEY.CURRENT.isFalse())
                .orderBy(PROJECT_KEY.CREATED_AT)
                .fetch(PROJECT_KEY.KEY);
    }

    /** @return false if the project already was in that state */
    boolean setArchived(UUID id, boolean archived) {
        return dsl.update(PROJECT)
                .set(PROJECT.ARCHIVED_AT, archived ? DSL.currentOffsetDateTime() : DSL.inline(null, PROJECT.ARCHIVED_AT))
                .set(PROJECT.VERSION, PROJECT.VERSION.plus(1))
                .set(PROJECT.UPDATED_AT, DSL.currentOffsetDateTime())
                .where(PROJECT.ID.eq(id))
                .and(archived ? PROJECT.ARCHIVED_AT.isNull() : PROJECT.ARCHIVED_AT.isNotNull())
                .execute() == 1;
    }

    private static ResponseStatusException keyTaken(String key) {
        return new ResponseStatusException(HttpStatus.CONFLICT,
                "The key " + key + " is in use, or was used by another project; keys are never reused");
    }
}
