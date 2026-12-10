package dev.tracker.config.internal;

import static dev.tracker.jooq.Tables.FIELD_DEFINITION;
import static dev.tracker.jooq.Tables.ISSUE_TYPE;
import static dev.tracker.jooq.Tables.PRIORITY;
import static dev.tracker.jooq.Tables.RESOLUTION;
import static dev.tracker.jooq.Tables.STATUS;

import dev.tracker.audit.AuditLog;
import dev.tracker.audit.AuditRecord;
import dev.tracker.config.Catalogue;
import dev.tracker.config.StatusCategory;
import dev.tracker.identity.CurrentUser;
import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * The global catalogues. Names are unique ignoring case. Entries are retired, never deleted: a
 * retired entry keeps working where it is already used but can't be newly chosen (D10).
 */
@Service
class CatalogueService {

    private final DSLContext dsl;
    private final AuditLog audit;

    CatalogueService(DSLContext dsl, AuditLog audit) {
        this.dsl = dsl;
        this.audit = audit;
    }

    // ---- Statuses ----------------------------------------------------------------------------------

    List<Catalogue.Status> statuses(boolean includeRetired) {
        return dsl.selectFrom(STATUS)
                .where(includeRetired ? DSL.noCondition() : STATUS.RETIRED_AT.isNull())
                .orderBy(DSL.field("CASE {0} WHEN 'TODO' THEN 1 WHEN 'IN_PROGRESS' THEN 2 ELSE 3 END", Integer.class, STATUS.CATEGORY),
                        DSL.lower(STATUS.NAME))
                .fetch(r -> new Catalogue.Status(r.getId(), r.getName(), r.getDescription(),
                        StatusCategory.valueOf(r.getCategory()), r.getRetiredAt() != null));
    }

    @Transactional
    Catalogue.Status createStatus(CurrentUser by, String name, StatusCategory category, @Nullable String description) {
        UUID id = unique("status", name, () -> dsl.insertInto(STATUS)
                .set(STATUS.NAME, name.strip())
                .set(STATUS.CATEGORY, category.name())
                .set(STATUS.DESCRIPTION, blankToNull(description))
                .returningResult(STATUS.ID)
                .fetchSingle(STATUS.ID));
        record(by, "config.status.create", "status", id, Map.of("name", name.strip(), "category", category.name()));
        return status(id);
    }

    @Transactional
    Catalogue.Status updateStatus(CurrentUser by, UUID id, String name, StatusCategory category, @Nullable String description) {
        int updated = unique("status", name, () -> dsl.update(STATUS)
                .set(STATUS.NAME, name.strip())
                .set(STATUS.CATEGORY, category.name())
                .set(STATUS.DESCRIPTION, blankToNull(description))
                .set(STATUS.UPDATED_AT, DSL.currentOffsetDateTime())
                .where(STATUS.ID.eq(id))
                .execute());
        requireFound(updated, "status");
        record(by, "config.status.update", "status", id, Map.of("name", name.strip(), "category", category.name()));
        return status(id);
    }

    // ---- Issue types -------------------------------------------------------------------------------

    List<Catalogue.IssueType> issueTypes(boolean includeRetired) {
        return dsl.selectFrom(ISSUE_TYPE)
                .where(includeRetired ? DSL.noCondition() : ISSUE_TYPE.RETIRED_AT.isNull())
                .orderBy(ISSUE_TYPE.LEVEL.desc(), DSL.lower(ISSUE_TYPE.NAME))
                .fetch(r -> new Catalogue.IssueType(r.getId(), r.getName(), r.getDescription(), r.getLevel(),
                        r.getRetiredAt() != null));
    }

    @Transactional
    Catalogue.IssueType createIssueType(CurrentUser by, String name, int level, @Nullable String description) {
        if (level < -1 || level > 1) {
            throw badRequest("Level must be 1 (epic), 0 (standard) or -1 (sub-task)");
        }
        UUID id = unique("issue type", name, () -> dsl.insertInto(ISSUE_TYPE)
                .set(ISSUE_TYPE.NAME, name.strip())
                .set(ISSUE_TYPE.LEVEL, level)
                .set(ISSUE_TYPE.DESCRIPTION, blankToNull(description))
                .returningResult(ISSUE_TYPE.ID)
                .fetchSingle(ISSUE_TYPE.ID));
        record(by, "config.issue-type.create", "issue-type", id, Map.of("name", name.strip(), "level", level));
        return issueType(id);
    }

    /** The level can't change once created: existing parent links depend on it. */
    @Transactional
    Catalogue.IssueType updateIssueType(CurrentUser by, UUID id, String name, @Nullable String description) {
        int updated = unique("issue type", name, () -> dsl.update(ISSUE_TYPE)
                .set(ISSUE_TYPE.NAME, name.strip())
                .set(ISSUE_TYPE.DESCRIPTION, blankToNull(description))
                .set(ISSUE_TYPE.UPDATED_AT, DSL.currentOffsetDateTime())
                .where(ISSUE_TYPE.ID.eq(id))
                .execute());
        requireFound(updated, "issue type");
        record(by, "config.issue-type.update", "issue-type", id, Map.of("name", name.strip()));
        return issueType(id);
    }

    // ---- Priorities --------------------------------------------------------------------------------

    List<Catalogue.Priority> priorities(boolean includeRetired) {
        return dsl.selectFrom(PRIORITY)
                .where(includeRetired ? DSL.noCondition() : PRIORITY.RETIRED_AT.isNull())
                .orderBy(PRIORITY.POSITION)
                .fetch(r -> new Catalogue.Priority(r.getId(), r.getName(), r.getDescription(), r.getColor(),
                        r.getPosition(), r.getIsDefault(), r.getRetiredAt() != null));
    }

    @Transactional
    Catalogue.Priority createPriority(CurrentUser by, String name, String color, @Nullable String description) {
        int position = dsl.select(DSL.coalesce(DSL.max(PRIORITY.POSITION), 0)).from(PRIORITY).fetchSingle().value1() + 1;
        UUID id = unique("priority", name, () -> dsl.insertInto(PRIORITY)
                .set(PRIORITY.NAME, name.strip())
                .set(PRIORITY.COLOR, color)
                .set(PRIORITY.DESCRIPTION, blankToNull(description))
                .set(PRIORITY.POSITION, position)
                .returningResult(PRIORITY.ID)
                .fetchSingle(PRIORITY.ID));
        record(by, "config.priority.create", "priority", id, Map.of("name", name.strip()));
        return priority(id);
    }

    @Transactional
    Catalogue.Priority updatePriority(CurrentUser by, UUID id, String name, String color, @Nullable String description) {
        int updated = unique("priority", name, () -> dsl.update(PRIORITY)
                .set(PRIORITY.NAME, name.strip())
                .set(PRIORITY.COLOR, color)
                .set(PRIORITY.DESCRIPTION, blankToNull(description))
                .set(PRIORITY.UPDATED_AT, DSL.currentOffsetDateTime())
                .where(PRIORITY.ID.eq(id))
                .execute());
        requireFound(updated, "priority");
        record(by, "config.priority.update", "priority", id, Map.of("name", name.strip()));
        return priority(id);
    }

    @Transactional
    Catalogue.Priority makeDefaultPriority(CurrentUser by, UUID id) {
        Catalogue.Priority priority = priority(id);
        if (priority.retired()) {
            throw conflict("A retired priority can't be the default");
        }
        dsl.update(PRIORITY).set(PRIORITY.IS_DEFAULT, false).where(PRIORITY.IS_DEFAULT).execute();
        dsl.update(PRIORITY).set(PRIORITY.IS_DEFAULT, true).where(PRIORITY.ID.eq(id)).execute();
        record(by, "config.priority.default", "priority", id, Map.of());
        return priority(id);
    }

    @Transactional
    List<Catalogue.Priority> reorderPriorities(CurrentUser by, List<UUID> order) {
        reorder(order, dsl.fetch(PRIORITY).map(r -> r.getId()), (id, position) ->
                dsl.update(PRIORITY).set(PRIORITY.POSITION, position).where(PRIORITY.ID.eq(id)).execute());
        record(by, "config.priority.reorder", "priority", "all", Map.of());
        return priorities(true);
    }

    // ---- Resolutions -------------------------------------------------------------------------------

    List<Catalogue.Resolution> resolutions(boolean includeRetired) {
        return dsl.selectFrom(RESOLUTION)
                .where(includeRetired ? DSL.noCondition() : RESOLUTION.RETIRED_AT.isNull())
                .orderBy(RESOLUTION.POSITION)
                .fetch(r -> new Catalogue.Resolution(r.getId(), r.getName(), r.getDescription(), r.getPosition(),
                        r.getRetiredAt() != null));
    }

    @Transactional
    Catalogue.Resolution createResolution(CurrentUser by, String name, @Nullable String description) {
        int position = dsl.select(DSL.coalesce(DSL.max(RESOLUTION.POSITION), 0)).from(RESOLUTION).fetchSingle().value1() + 1;
        UUID id = unique("resolution", name, () -> dsl.insertInto(RESOLUTION)
                .set(RESOLUTION.NAME, name.strip())
                .set(RESOLUTION.DESCRIPTION, blankToNull(description))
                .set(RESOLUTION.POSITION, position)
                .returningResult(RESOLUTION.ID)
                .fetchSingle(RESOLUTION.ID));
        record(by, "config.resolution.create", "resolution", id, Map.of("name", name.strip()));
        return resolution(id);
    }

    @Transactional
    Catalogue.Resolution updateResolution(CurrentUser by, UUID id, String name, @Nullable String description) {
        int updated = unique("resolution", name, () -> dsl.update(RESOLUTION)
                .set(RESOLUTION.NAME, name.strip())
                .set(RESOLUTION.DESCRIPTION, blankToNull(description))
                .set(RESOLUTION.UPDATED_AT, DSL.currentOffsetDateTime())
                .where(RESOLUTION.ID.eq(id))
                .execute());
        requireFound(updated, "resolution");
        record(by, "config.resolution.update", "resolution", id, Map.of("name", name.strip()));
        return resolution(id);
    }

    @Transactional
    List<Catalogue.Resolution> reorderResolutions(CurrentUser by, List<UUID> order) {
        reorder(order, dsl.fetch(RESOLUTION).map(r -> r.getId()), (id, position) ->
                dsl.update(RESOLUTION).set(RESOLUTION.POSITION, position).where(RESOLUTION.ID.eq(id)).execute());
        record(by, "config.resolution.reorder", "resolution", "all", Map.of());
        return resolutions(true);
    }

    // ---- Retiring ----------------------------------------------------------------------------------

    enum Kind { STATUS, ISSUE_TYPE, PRIORITY, RESOLUTION }

    @Transactional
    void setRetired(CurrentUser by, Kind kind, UUID id, boolean retired) {
        if (kind == Kind.PRIORITY && retired && priority(id).isDefault()) {
            throw conflict("Make another priority the default before retiring this one");
        }
        var table = switch (kind) {
            case STATUS -> STATUS;
            case ISSUE_TYPE -> ISSUE_TYPE;
            case PRIORITY -> PRIORITY;
            case RESOLUTION -> RESOLUTION;
        };
        var retiredAt = table.field("retired_at", OffsetDateTime.class);
        var idField = table.field("id", UUID.class);
        int updated = dsl.update(table)
                .set(retiredAt, retired ? DSL.currentOffsetDateTime() : DSL.inline(null, retiredAt))
                .where(idField.eq(id))
                .execute();
        requireFound(updated, kind.name().toLowerCase().replace('_', ' '));
        String type = kind.name().toLowerCase().replace('_', '-');
        record(by, "config." + type + (retired ? ".retire" : ".unretire"), type, id, Map.of());
    }

    // ---- Fields ------------------------------------------------------------------------------------

    List<Catalogue.Field> fields() {
        return dsl.selectFrom(FIELD_DEFINITION)
                .orderBy(FIELD_DEFINITION.KIND.desc(), FIELD_DEFINITION.CREATED_AT, FIELD_DEFINITION.KEY)
                .fetch(r -> new Catalogue.Field(r.getKey(), r.getName(), r.getKind(), r.getValueType(), r.getSettable(),
                        r.getDescription()));
    }

    // ---- Helpers -----------------------------------------------------------------------------------

    Catalogue.Status status(UUID id) {
        return statuses(true).stream().filter(s -> s.id().equals(id)).findFirst()
                .orElseThrow(() -> notFound("status"));
    }

    private Catalogue.IssueType issueType(UUID id) {
        return issueTypes(true).stream().filter(t -> t.id().equals(id)).findFirst()
                .orElseThrow(() -> notFound("issue type"));
    }

    private Catalogue.Priority priority(UUID id) {
        return priorities(true).stream().filter(p -> p.id().equals(id)).findFirst()
                .orElseThrow(() -> notFound("priority"));
    }

    private Catalogue.Resolution resolution(UUID id) {
        return resolutions(true).stream().filter(r -> r.id().equals(id)).findFirst()
                .orElseThrow(() -> notFound("resolution"));
    }

    private interface PositionWriter {
        void write(UUID id, int position);
    }

    /** {@code order} must list every entry exactly once. */
    private static void reorder(List<UUID> order, List<UUID> existing, PositionWriter writer) {
        if (order.size() != existing.size() || !new HashSet<>(order).equals(new HashSet<>(existing))) {
            throw badRequest("Give every entry exactly once, in the new order");
        }
        for (int i = 0; i < order.size(); i++) {
            writer.write(order.get(i), i + 1);
        }
    }

    private static <T> T unique(String what, String name, Supplier<T> write) {
        try {
            return write.get();
        } catch (DuplicateKeyException e) {
            throw conflict("A " + what + " named " + name.strip() + " already exists");
        }
    }

    private void record(CurrentUser by, String action, String targetType, Object targetId, Map<String, Object> details) {
        audit.record(AuditRecord.success(by.auditActor(), action).target(targetType, targetId)
                .details(new LinkedHashMap<>(details)));
    }

    private static void requireFound(int updated, String what) {
        if (updated == 0) {
            throw notFound(what);
        }
    }

    static @Nullable String blankToNull(@Nullable String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }

    static ResponseStatusException notFound(String what) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "No such " + what);
    }
}
