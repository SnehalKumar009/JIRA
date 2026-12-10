package dev.tracker.config.internal;

import static dev.tracker.jooq.Tables.WORKFLOW;

import dev.tracker.audit.AuditLog;
import dev.tracker.audit.AuditRecord;
import dev.tracker.config.ProjectConfiguration;
import dev.tracker.config.WorkflowDefinition;
import dev.tracker.identity.CurrentUser;
import dev.tracker.jooq.tables.records.WorkflowRecord;
import dev.tracker.jooq.tables.records.WorkflowVersionRecord;
import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Workflows as immutable published versions plus at most one draft (D3). Publishing makes the new
 * version live in every project whose scheme uses the workflow (decision M3-3). While a workflow
 * is in use, a new version may add statuses but not remove any (MD2): status migration is P2.
 */
@Service
class WorkflowService {

    private final DSLContext dsl;
    private final WorkflowStore store;
    private final WorkflowValidator validator;
    private final CatalogueService catalogues;
    private final AuditLog audit;

    WorkflowService(DSLContext dsl, WorkflowStore store, WorkflowValidator validator, CatalogueService catalogues,
            AuditLog audit) {
        this.dsl = dsl;
        this.store = store;
        this.validator = validator;
        this.catalogues = catalogues;
        this.audit = audit;
    }

    record Summary(UUID id, String name, @Nullable String description, @Nullable Integer liveVersion, boolean hasDraft,
            List<ProjectConfiguration.SchemeRef> usedBySchemes, int projectCount) {}

    record VersionInfo(int version, String state, OffsetDateTime createdAt, @Nullable OffsetDateTime publishedAt) {}

    record VersionView(int version, String state, WorkflowDefinition definition) {}

    record Detail(UUID id, String name, @Nullable String description, List<VersionInfo> versions,
            @Nullable VersionView live, @Nullable VersionView draft, List<ProjectConfiguration.SchemeRef> usedBySchemes,
            List<UUID> projectIds) {}

    List<Summary> list() {
        return dsl.selectFrom(WORKFLOW).orderBy(DSL.lower(WORKFLOW.NAME)).fetch(w -> new Summary(w.getId(), w.getName(),
                w.getDescription(), store.latestPublished(w.getId()).map(WorkflowVersionRecord::getVersion).orElse(null),
                store.draft(w.getId()).isPresent(), store.schemesUsing(w.getId()), store.projectsUsing(w.getId()).size()));
    }

    Detail get(UUID id) {
        WorkflowRecord workflow = workflow(id);
        return new Detail(id, workflow.getName(), workflow.getDescription(),
                store.versions(id).stream().map(v -> new VersionInfo(v.getVersion(), v.getState(), v.getCreatedAt(),
                        v.getPublishedAt())).toList(),
                store.latestPublished(id).map(this::view).orElse(null),
                store.draft(id).map(this::view).orElse(null),
                store.schemesUsing(id), store.projectsUsing(id));
    }

    VersionView version(UUID id, int version) {
        workflow(id);
        return store.version(id, version).map(this::view)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No such version"));
    }

    /** Creates the workflow with its first version as a draft; nothing uses it until it is published. */
    @Transactional
    Detail create(CurrentUser by, String name, @Nullable String description, WorkflowDefinition definition) {
        requireValid(definition, Set.of());
        UUID id;
        try {
            id = dsl.insertInto(WORKFLOW)
                    .set(WORKFLOW.NAME, name.strip())
                    .set(WORKFLOW.DESCRIPTION, CatalogueService.blankToNull(description))
                    .returningResult(WORKFLOW.ID)
                    .fetchSingle(WORKFLOW.ID);
        } catch (DuplicateKeyException e) {
            throw CatalogueService.conflict("A workflow named " + name.strip() + " already exists");
        }
        store.writeDraft(id, definition);
        record(by, "config.workflow.create", id, Map.of("name", name.strip()));
        return get(id);
    }

    @Transactional
    Detail saveDraft(CurrentUser by, UUID id, WorkflowDefinition definition) {
        workflow(id);
        requireValid(definition, liveStatuses(id));
        store.writeDraft(id, definition);
        record(by, "config.workflow.draft.save", id, Map.of());
        return get(id);
    }

    @Transactional
    Detail discardDraft(CurrentUser by, UUID id) {
        WorkflowVersionRecord draft = draftOrConflict(id);
        if (store.latestPublished(id).isEmpty()) {
            throw CatalogueService.conflict("This is the workflow's only version; it can't be discarded");
        }
        store.deleteDraft(draft.getId());
        record(by, "config.workflow.draft.discard", id, Map.of("version", draft.getVersion()));
        return get(id);
    }

    @Transactional
    Detail publish(CurrentUser by, UUID id) {
        WorkflowVersionRecord draft = draftOrConflict(id);
        WorkflowDefinition definition = store.definition(draft.getId());
        requireValid(definition, liveStatuses(id));

        Set<UUID> removed = new HashSet<>(liveStatuses(id));
        removed.removeAll(definition.statuses());
        int projects = store.projectsUsing(id).size();
        if (!removed.isEmpty() && projects > 0) {
            throw CatalogueService.conflict("This workflow is live in " + projects + " project(s). While it is in use, "
                    + "a new version may add statuses but not remove them; moving issues out of removed statuses "
                    + "arrives in P2. Removed: "
                    + String.join(", ", removed.stream().map(status -> catalogues.status(status).name()).sorted().toList()));
        }
        store.publish(draft.getId());
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("version", draft.getVersion());
        details.put("projects", projects);
        record(by, "config.workflow.publish", id, details);
        return get(id);
    }

    private Set<UUID> liveStatuses(UUID id) {
        return store.latestPublished(id).map(v -> Set.copyOf(store.definition(v.getId()).statuses())).orElse(Set.of());
    }

    private void requireValid(WorkflowDefinition definition, Set<UUID> alreadyUsed) {
        List<String> problems = validator.problems(definition, alreadyUsed);
        if (!problems.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid workflow: " + String.join("; ", problems));
        }
    }

    private WorkflowVersionRecord draftOrConflict(UUID id) {
        workflow(id);
        return store.draft(id).orElseThrow(() -> CatalogueService.conflict("The workflow has no draft"));
    }

    private WorkflowRecord workflow(UUID id) {
        return Optional.ofNullable(dsl.fetchOne(WORKFLOW, WORKFLOW.ID.eq(id)))
                .orElseThrow(() -> CatalogueService.notFound("workflow"));
    }

    private VersionView view(WorkflowVersionRecord version) {
        return new VersionView(version.getVersion(), version.getState(), store.definition(version.getId()));
    }

    private void record(CurrentUser by, String action, UUID workflowId, Map<String, Object> details) {
        audit.record(AuditRecord.success(by.auditActor(), action).target("workflow", workflowId).details(details));
    }
}
