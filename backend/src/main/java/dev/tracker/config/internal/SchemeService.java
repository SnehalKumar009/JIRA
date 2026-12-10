package dev.tracker.config.internal;

import static dev.tracker.jooq.Tables.ISSUE_TYPE;
import static dev.tracker.jooq.Tables.ISSUE_TYPE_SCHEME;
import static dev.tracker.jooq.Tables.ISSUE_TYPE_SCHEME_ENTRY;
import static dev.tracker.jooq.Tables.PROJECT_CONFIG;
import static dev.tracker.jooq.Tables.WORKFLOW;
import static dev.tracker.jooq.Tables.WORKFLOW_SCHEME;
import static dev.tracker.jooq.Tables.WORKFLOW_SCHEME_ENTRY;

import dev.tracker.audit.AuditLog;
import dev.tracker.audit.AuditRecord;
import dev.tracker.config.Catalogue;
import dev.tracker.config.IssueUsage;
import dev.tracker.identity.CurrentUser;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Issue type schemes (which types a project offers) and workflow schemes (which workflow each type
 * follows). Shared by many projects: a change applies to all of them.
 */
@Service
class SchemeService {

    private final DSLContext dsl;
    private final CatalogueService catalogues;
    private final WorkflowStore workflows;
    private final AuditLog audit;
    private final List<IssueUsage> issues;

    SchemeService(DSLContext dsl, CatalogueService catalogues, WorkflowStore workflows, AuditLog audit,
            List<IssueUsage> issues) {
        this.dsl = dsl;
        this.catalogues = catalogues;
        this.workflows = workflows;
        this.audit = audit;
        this.issues = issues;
    }

    private boolean issuesExist(List<UUID> projectIds, Collection<UUID> issueTypeIds) {
        return !projectIds.isEmpty() && !issueTypeIds.isEmpty()
                && issues.stream().anyMatch(i -> i.hasIssuesOfTypes(projectIds, issueTypeIds));
    }

    record IssueTypeScheme(UUID id, String name, @Nullable String description, List<UUID> issueTypeIds,
            UUID defaultIssueTypeId, List<UUID> projectIds) {}

    record WorkflowScheme(UUID id, String name, @Nullable String description, UUID defaultWorkflowId,
            Map<UUID, UUID> workflowByIssueType, List<UUID> projectIds) {}

    // ---- Issue type schemes ------------------------------------------------------------------------

    List<IssueTypeScheme> issueTypeSchemes() {
        Map<UUID, List<UUID>> entries = dsl.selectFrom(ISSUE_TYPE_SCHEME_ENTRY)
                .orderBy(ISSUE_TYPE_SCHEME_ENTRY.POSITION)
                .fetchGroups(ISSUE_TYPE_SCHEME_ENTRY.SCHEME_ID, ISSUE_TYPE_SCHEME_ENTRY.ISSUE_TYPE_ID);
        Map<UUID, List<UUID>> projects = dsl.selectFrom(PROJECT_CONFIG)
                .fetchGroups(PROJECT_CONFIG.ISSUE_TYPE_SCHEME_ID, PROJECT_CONFIG.PROJECT_ID);
        return dsl.selectFrom(ISSUE_TYPE_SCHEME).orderBy(DSL.lower(ISSUE_TYPE_SCHEME.NAME)).fetch(s ->
                new IssueTypeScheme(s.getId(), s.getName(), s.getDescription(), entries.getOrDefault(s.getId(), List.of()),
                        s.getDefaultIssueTypeId(), projects.getOrDefault(s.getId(), List.of())));
    }

    IssueTypeScheme issueTypeScheme(UUID id) {
        return issueTypeSchemes().stream().filter(s -> s.id().equals(id)).findFirst()
                .orElseThrow(() -> CatalogueService.notFound("issue type scheme"));
    }

    @Transactional
    IssueTypeScheme createIssueTypeScheme(CurrentUser by, String name, @Nullable String description,
            List<UUID> issueTypeIds, UUID defaultIssueTypeId) {
        requireValidIssueTypes(issueTypeIds, defaultIssueTypeId, Set.of());
        UUID id = uniqueName("issue type scheme", name, () -> dsl.insertInto(ISSUE_TYPE_SCHEME)
                .set(ISSUE_TYPE_SCHEME.NAME, name.strip())
                .set(ISSUE_TYPE_SCHEME.DESCRIPTION, CatalogueService.blankToNull(description))
                .set(ISSUE_TYPE_SCHEME.DEFAULT_ISSUE_TYPE_ID, defaultIssueTypeId)
                .returningResult(ISSUE_TYPE_SCHEME.ID)
                .fetchSingle(ISSUE_TYPE_SCHEME.ID));
        writeIssueTypes(id, issueTypeIds);
        record(by, "config.issue-type-scheme.create", "issue-type-scheme", id, Map.of("name", name.strip()));
        return issueTypeScheme(id);
    }

    /** Removing a type that issues in the scheme's projects use is refused (moving issues is P2). */
    @Transactional
    IssueTypeScheme updateIssueTypeScheme(CurrentUser by, UUID id, String name, @Nullable String description,
            List<UUID> issueTypeIds, UUID defaultIssueTypeId) {
        IssueTypeScheme current = issueTypeScheme(id);
        Set<UUID> existing = Set.copyOf(current.issueTypeIds());
        requireValidIssueTypes(issueTypeIds, defaultIssueTypeId, existing);
        Set<UUID> removed = new HashSet<>(existing);
        removed.removeAll(issueTypeIds);
        if (issuesExist(current.projectIds(), removed)) {
            throw CatalogueService.conflict("Issues in projects using this scheme have a type you are removing; "
                    + "moving them to another type is P2");
        }
        uniqueName("issue type scheme", name, () -> dsl.update(ISSUE_TYPE_SCHEME)
                .set(ISSUE_TYPE_SCHEME.NAME, name.strip())
                .set(ISSUE_TYPE_SCHEME.DESCRIPTION, CatalogueService.blankToNull(description))
                .set(ISSUE_TYPE_SCHEME.DEFAULT_ISSUE_TYPE_ID, defaultIssueTypeId)
                .set(ISSUE_TYPE_SCHEME.UPDATED_AT, DSL.currentOffsetDateTime())
                .where(ISSUE_TYPE_SCHEME.ID.eq(id))
                .execute());
        dsl.deleteFrom(ISSUE_TYPE_SCHEME_ENTRY).where(ISSUE_TYPE_SCHEME_ENTRY.SCHEME_ID.eq(id)).execute();
        writeIssueTypes(id, issueTypeIds);
        record(by, "config.issue-type-scheme.update", "issue-type-scheme", id, Map.of("name", name.strip()));
        return issueTypeScheme(id);
    }

    private void writeIssueTypes(UUID schemeId, List<UUID> issueTypeIds) {
        for (int i = 0; i < issueTypeIds.size(); i++) {
            dsl.insertInto(ISSUE_TYPE_SCHEME_ENTRY)
                    .set(ISSUE_TYPE_SCHEME_ENTRY.SCHEME_ID, schemeId)
                    .set(ISSUE_TYPE_SCHEME_ENTRY.ISSUE_TYPE_ID, issueTypeIds.get(i))
                    .set(ISSUE_TYPE_SCHEME_ENTRY.POSITION, i + 1)
                    .execute();
        }
    }

    private void requireValidIssueTypes(List<UUID> issueTypeIds, UUID defaultId, Set<UUID> alreadyInScheme) {
        List<String> problems = new ArrayList<>();
        Map<UUID, Catalogue.IssueType> types = catalogues.issueTypes(true).stream()
                .collect(Collectors.toMap(Catalogue.IssueType::id, t -> t));
        if (issueTypeIds.isEmpty()) {
            problems.add("A scheme needs at least one issue type");
        }
        if (new HashSet<>(issueTypeIds).size() != issueTypeIds.size()) {
            problems.add("An issue type is listed more than once");
        }
        for (UUID id : issueTypeIds) {
            Catalogue.IssueType type = types.get(id);
            if (type == null) {
                problems.add("Unknown issue type " + id);
            } else if (type.retired() && !alreadyInScheme.contains(id)) {
                problems.add("Issue type " + type.name() + " is retired and can't be added");
            }
        }
        if (!issueTypeIds.contains(defaultId)) {
            problems.add("The default issue type must be one of the scheme's types");
        } else if (types.containsKey(defaultId) && types.get(defaultId).level() == -1) {
            problems.add("A sub-task type can't be the default: sub-tasks need a parent");
        }
        boolean hasSubTask = issueTypeIds.stream().anyMatch(id -> types.containsKey(id) && types.get(id).level() == -1);
        boolean hasStandard = issueTypeIds.stream().anyMatch(id -> types.containsKey(id) && types.get(id).level() == 0);
        if (hasSubTask && !hasStandard) {
            problems.add("Sub-task types need a standard type in the same scheme to be their parent (D5)");
        }
        if (!problems.isEmpty()) {
            throw CatalogueService.badRequest("Invalid issue type scheme: " + String.join("; ", problems));
        }
    }

    // ---- Workflow schemes --------------------------------------------------------------------------

    List<WorkflowScheme> workflowSchemes() {
        Map<UUID, Map<UUID, UUID>> entries = new LinkedHashMap<>();
        dsl.selectFrom(WORKFLOW_SCHEME_ENTRY).forEach(e -> entries
                .computeIfAbsent(e.getSchemeId(), id -> new LinkedHashMap<>())
                .put(e.getIssueTypeId(), e.getWorkflowId()));
        Map<UUID, List<UUID>> projects = dsl.selectFrom(PROJECT_CONFIG)
                .fetchGroups(PROJECT_CONFIG.WORKFLOW_SCHEME_ID, PROJECT_CONFIG.PROJECT_ID);
        return dsl.selectFrom(WORKFLOW_SCHEME).orderBy(DSL.lower(WORKFLOW_SCHEME.NAME)).fetch(s ->
                new WorkflowScheme(s.getId(), s.getName(), s.getDescription(), s.getDefaultWorkflowId(),
                        entries.getOrDefault(s.getId(), Map.of()), projects.getOrDefault(s.getId(), List.of())));
    }

    WorkflowScheme workflowScheme(UUID id) {
        return workflowSchemes().stream().filter(s -> s.id().equals(id)).findFirst()
                .orElseThrow(() -> CatalogueService.notFound("workflow scheme"));
    }

    @Transactional
    WorkflowScheme createWorkflowScheme(CurrentUser by, String name, @Nullable String description,
            UUID defaultWorkflowId, Map<UUID, UUID> workflowByIssueType) {
        requireValidWorkflows(defaultWorkflowId, workflowByIssueType);
        UUID id = uniqueName("workflow scheme", name, () -> dsl.insertInto(WORKFLOW_SCHEME)
                .set(WORKFLOW_SCHEME.NAME, name.strip())
                .set(WORKFLOW_SCHEME.DESCRIPTION, CatalogueService.blankToNull(description))
                .set(WORKFLOW_SCHEME.DEFAULT_WORKFLOW_ID, defaultWorkflowId)
                .returningResult(WORKFLOW_SCHEME.ID)
                .fetchSingle(WORKFLOW_SCHEME.ID));
        writeMappings(id, workflowByIssueType);
        record(by, "config.workflow-scheme.create", "workflow-scheme", id, Map.of("name", name.strip()));
        return workflowScheme(id);
    }

    /** Changing the workflow of a type that has issues is refused: status mapping is P2. */
    @Transactional
    WorkflowScheme updateWorkflowScheme(CurrentUser by, UUID id, String name, @Nullable String description,
            UUID defaultWorkflowId, Map<UUID, UUID> workflowByIssueType) {
        WorkflowScheme current = workflowScheme(id);
        requireValidWorkflows(defaultWorkflowId, workflowByIssueType);
        Set<UUID> changedTypes = new HashSet<>();
        for (Catalogue.IssueType type : catalogues.issueTypes(true)) {
            UUID before = current.workflowByIssueType().getOrDefault(type.id(), current.defaultWorkflowId());
            UUID after = workflowByIssueType.getOrDefault(type.id(), defaultWorkflowId);
            if (!before.equals(after)) {
                changedTypes.add(type.id());
            }
        }
        if (issuesExist(current.projectIds(), changedTypes)) {
            throw CatalogueService.conflict("Issues in projects using this scheme would change workflow; "
                    + "moving them between workflows is P2");
        }
        uniqueName("workflow scheme", name, () -> dsl.update(WORKFLOW_SCHEME)
                .set(WORKFLOW_SCHEME.NAME, name.strip())
                .set(WORKFLOW_SCHEME.DESCRIPTION, CatalogueService.blankToNull(description))
                .set(WORKFLOW_SCHEME.DEFAULT_WORKFLOW_ID, defaultWorkflowId)
                .set(WORKFLOW_SCHEME.UPDATED_AT, DSL.currentOffsetDateTime())
                .where(WORKFLOW_SCHEME.ID.eq(id))
                .execute());
        dsl.deleteFrom(WORKFLOW_SCHEME_ENTRY).where(WORKFLOW_SCHEME_ENTRY.SCHEME_ID.eq(id)).execute();
        writeMappings(id, workflowByIssueType);
        record(by, "config.workflow-scheme.update", "workflow-scheme", id, Map.of("name", name.strip()));
        return workflowScheme(id);
    }

    private void writeMappings(UUID schemeId, Map<UUID, UUID> workflowByIssueType) {
        workflowByIssueType.forEach((issueTypeId, workflowId) -> dsl.insertInto(WORKFLOW_SCHEME_ENTRY)
                .set(WORKFLOW_SCHEME_ENTRY.SCHEME_ID, schemeId)
                .set(WORKFLOW_SCHEME_ENTRY.ISSUE_TYPE_ID, issueTypeId)
                .set(WORKFLOW_SCHEME_ENTRY.WORKFLOW_ID, workflowId)
                .execute());
    }

    /** Only published workflows may be used: a draft-only workflow has nothing live to run. */
    private void requireValidWorkflows(UUID defaultWorkflowId, Map<UUID, UUID> workflowByIssueType) {
        List<String> problems = new ArrayList<>();
        Set<UUID> workflowsToCheck = new HashSet<>(workflowByIssueType.values());
        workflowsToCheck.add(defaultWorkflowId);
        for (UUID workflowId : workflowsToCheck) {
            if (!dsl.fetchExists(WORKFLOW, WORKFLOW.ID.eq(workflowId))) {
                problems.add("Unknown workflow " + workflowId);
            } else if (workflows.latestPublished(workflowId).isEmpty()) {
                String name = dsl.select(WORKFLOW.NAME).from(WORKFLOW).where(WORKFLOW.ID.eq(workflowId)).fetchSingle(WORKFLOW.NAME);
                problems.add("Workflow " + name + " has only a draft; publish it before using it in a scheme");
            }
        }
        for (UUID issueTypeId : workflowByIssueType.keySet()) {
            if (!dsl.fetchExists(ISSUE_TYPE, ISSUE_TYPE.ID.eq(issueTypeId))) {
                problems.add("Unknown issue type " + issueTypeId);
            }
        }
        if (!problems.isEmpty()) {
            throw CatalogueService.badRequest("Invalid workflow scheme: " + String.join("; ", problems));
        }
    }

    // ---- Helpers -----------------------------------------------------------------------------------

    private static <T> T uniqueName(String what, String name, Supplier<T> write) {
        try {
            return write.get();
        } catch (DuplicateKeyException e) {
            throw CatalogueService.conflict("A " + what + " named " + name.strip() + " already exists");
        }
    }

    private void record(CurrentUser by, String action, String type, UUID id, Map<String, Object> details) {
        audit.record(AuditRecord.success(by.auditActor(), action).target(type, id).details(details));
    }
}
