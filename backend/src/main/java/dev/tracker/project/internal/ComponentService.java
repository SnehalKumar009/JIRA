package dev.tracker.project.internal;

import static dev.tracker.jooq.Tables.COMPONENT;

import dev.tracker.audit.AuditLog;
import dev.tracker.audit.AuditRecord;
import dev.tracker.identity.CurrentUser;
import dev.tracker.identity.UserDirectory;
import dev.tracker.identity.UserRef;
import dev.tracker.jooq.tables.records.ComponentRecord;
import dev.tracker.project.ComponentUsage;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Components: named sub-areas of a project, optionally with a lead. Names are unique per project, ignoring case. */
@Service
class ComponentService {

    private final DSLContext dsl;
    private final ProjectService projects;
    private final UserDirectory directory;
    private final AuditLog audit;
    private final List<ComponentUsage> usage;

    ComponentService(DSLContext dsl, ProjectService projects, UserDirectory directory, AuditLog audit,
            List<ComponentUsage> usage) {
        this.dsl = dsl;
        this.projects = projects;
        this.directory = directory;
        this.audit = audit;
        this.usage = usage;
    }

    record ComponentView(UUID id, String name, @Nullable String description, @Nullable UserRef lead) {}

    List<ComponentView> list(CurrentUser user, String projectKey) {
        UUID projectId = projects.visible(user, projectKey).project().getId();
        List<ComponentRecord> rows = dsl.selectFrom(COMPONENT)
                .where(COMPONENT.PROJECT_ID.eq(projectId))
                .orderBy(DSL.lower(COMPONENT.NAME))
                .fetch();
        Map<UUID, UserRef> leads = directory.usersById(rows.stream()
                .map(ComponentRecord::getLeadUserId).filter(Objects::nonNull).toList());
        return rows.stream().map(row -> view(row, leads)).toList();
    }

    @Transactional
    ComponentView create(CurrentUser user, String projectKey, String name, @Nullable String description,
            @Nullable UUID leadUserId) {
        UUID projectId = editableProject(user, projectKey);
        try {
            ComponentRecord row = dsl.insertInto(COMPONENT)
                    .set(COMPONENT.PROJECT_ID, projectId)
                    .set(COMPONENT.NAME, name.strip())
                    .set(COMPONENT.DESCRIPTION, blankToNull(description))
                    .set(COMPONENT.LEAD_USER_ID, lead(leadUserId))
                    .returning()
                    .fetchSingle();
            audit.record(AuditRecord.success(user.auditActor(), "component.create")
                    .target("component", row.getId())
                    .details(Map.of("projectId", projectId.toString(), "name", row.getName())));
            return view(row, leads(row));
        } catch (DuplicateKeyException e) {
            throw nameTaken(name);
        }
    }

    @Transactional
    ComponentView update(CurrentUser user, String projectKey, UUID componentId, String name,
            @Nullable String description, @Nullable UUID leadUserId) {
        UUID projectId = editableProject(user, projectKey);
        try {
            ComponentRecord row = dsl.update(COMPONENT)
                    .set(COMPONENT.NAME, name.strip())
                    .set(COMPONENT.DESCRIPTION, blankToNull(description))
                    .set(COMPONENT.LEAD_USER_ID, lead(leadUserId))
                    .set(COMPONENT.UPDATED_AT, DSL.currentOffsetDateTime())
                    .where(COMPONENT.ID.eq(componentId))
                    .and(COMPONENT.PROJECT_ID.eq(projectId))
                    .returning()
                    .fetchOptional()
                    .orElseThrow(ComponentService::notFound);
            audit.record(AuditRecord.success(user.auditActor(), "component.update")
                    .target("component", row.getId())
                    .details(Map.of("projectId", projectId.toString(), "name", row.getName())));
            return view(row, leads(row));
        } catch (DuplicateKeyException e) {
            throw nameTaken(name);
        }
    }

    /** Refused while any issue uses the component: remove it from those issues first. */
    @Transactional
    void delete(CurrentUser user, String projectKey, UUID componentId) {
        UUID projectId = editableProject(user, projectKey);
        if (usage.stream().anyMatch(u -> u.inUse(componentId))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Issues use this component; remove it from them before deleting it");
        }
        ComponentRecord row = dsl.deleteFrom(COMPONENT)
                .where(COMPONENT.ID.eq(componentId))
                .and(COMPONENT.PROJECT_ID.eq(projectId))
                .returning()
                .fetchOptional()
                .orElseThrow(ComponentService::notFound);
        audit.record(AuditRecord.success(user.auditActor(), "component.delete")
                .target("component", row.getId())
                .details(Map.of("projectId", projectId.toString(), "name", row.getName())));
    }

    private UUID editableProject(CurrentUser user, String projectKey) {
        ProjectService.Visible project = projects.administrable(user, projectKey);
        ProjectService.requireActive(project.project());
        return project.project().getId();
    }

    private @Nullable UUID lead(@Nullable UUID leadUserId) {
        if (leadUserId == null) {
            return null;
        }
        return directory.findUser(leadUserId)
                .filter(UserRef::active)
                .map(UserRef::id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "The lead must be an active user"));
    }

    private Map<UUID, UserRef> leads(ComponentRecord row) {
        return row.getLeadUserId() == null ? Map.of() : directory.usersById(List.of(row.getLeadUserId()));
    }

    private static ComponentView view(ComponentRecord row, Map<UUID, UserRef> leads) {
        return new ComponentView(row.getId(), row.getName(), row.getDescription(),
                row.getLeadUserId() != null ? leads.get(row.getLeadUserId()) : null);
    }

    private static @Nullable String blankToNull(@Nullable String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static ResponseStatusException nameTaken(String name) {
        return new ResponseStatusException(HttpStatus.CONFLICT, "This project already has a component named " + name.strip());
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "No such component");
    }
}
