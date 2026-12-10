package dev.tracker.config.internal;

import static dev.tracker.jooq.Tables.ISSUE_TYPE_SCHEME;
import static dev.tracker.jooq.Tables.PROJECT_CONFIG;
import static dev.tracker.jooq.Tables.WORKFLOW_SCHEME;

import dev.tracker.audit.AuditLog;
import dev.tracker.audit.AuditRecord;
import dev.tracker.config.Catalogue;
import dev.tracker.config.IssueUsage;
import dev.tracker.config.ProjectConfiguration;
import dev.tracker.identity.CurrentUser;
import dev.tracker.jooq.tables.records.ProjectConfigRecord;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jooq.DSLContext;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Component
class JooqProjectConfiguration implements ProjectConfiguration {

    static final UUID DEFAULT_ISSUE_TYPE_SCHEME = UUID.fromString("00000000-0000-0000-0000-000000002001");
    static final UUID SOFTWARE_WORKFLOW_SCHEME = UUID.fromString("00000000-0000-0000-0000-000000003001");
    static final UUID BUSINESS_WORKFLOW_SCHEME = UUID.fromString("00000000-0000-0000-0000-000000003002");

    private final DSLContext dsl;
    private final SchemeService schemes;
    private final CatalogueService catalogues;
    private final WorkflowStore workflows;
    private final AuditLog audit;
    private final List<IssueUsage> issues;

    JooqProjectConfiguration(DSLContext dsl, SchemeService schemes, CatalogueService catalogues, WorkflowStore workflows,
            AuditLog audit, List<IssueUsage> issues) {
        this.dsl = dsl;
        this.schemes = schemes;
        this.catalogues = catalogues;
        this.workflows = workflows;
        this.audit = audit;
        this.issues = issues;
    }

    @Override
    @Transactional
    public void initializeProject(UUID projectId, String projectType) {
        dsl.insertInto(PROJECT_CONFIG)
                .set(PROJECT_CONFIG.PROJECT_ID, projectId)
                .set(PROJECT_CONFIG.ISSUE_TYPE_SCHEME_ID, DEFAULT_ISSUE_TYPE_SCHEME)
                .set(PROJECT_CONFIG.WORKFLOW_SCHEME_ID,
                        "software".equals(projectType) ? SOFTWARE_WORKFLOW_SCHEME : BUSINESS_WORKFLOW_SCHEME)
                .execute();
    }

    @Override
    public View of(UUID projectId) {
        ProjectConfigRecord config = dsl.fetchOptional(PROJECT_CONFIG, PROJECT_CONFIG.PROJECT_ID.eq(projectId))
                .orElseThrow(() -> new IllegalStateException("Project " + projectId + " has no configuration"));
        SchemeService.IssueTypeScheme typeScheme = schemes.issueTypeScheme(config.getIssueTypeSchemeId());
        SchemeService.WorkflowScheme workflowScheme = schemes.workflowScheme(config.getWorkflowSchemeId());
        Map<UUID, Catalogue.IssueType> types = catalogues.issueTypes(true).stream()
                .collect(Collectors.toMap(Catalogue.IssueType::id, Function.identity()));
        Map<UUID, LiveWorkflow> live = new HashMap<>();
        List<TypeConfig> issueTypes = typeScheme.issueTypeIds().stream()
                .map(typeId -> {
                    UUID workflowId = workflowScheme.workflowByIssueType()
                            .getOrDefault(typeId, workflowScheme.defaultWorkflowId());
                    LiveWorkflow workflow = live.computeIfAbsent(workflowId, id -> workflows.live(id)
                            .orElseThrow(() -> new IllegalStateException("Workflow " + id + " has no published version")));
                    return new TypeConfig(types.get(typeId), typeId.equals(typeScheme.defaultIssueTypeId()), workflow);
                })
                .toList();
        return new View(new SchemeRef(typeScheme.id(), typeScheme.name()),
                new SchemeRef(workflowScheme.id(), workflowScheme.name()), issueTypes);
    }

    /** Refused once the project has issues: moving them to other types or workflows is P2. */
    @Override
    @Transactional
    public View assign(CurrentUser by, UUID projectId, UUID issueTypeSchemeId, UUID workflowSchemeId) {
        if (!by.admin()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only tracker administrators change a project's schemes");
        }
        if (issues.stream().anyMatch(i -> i.hasIssues(projectId))) {
            throw CatalogueService.conflict("The project has issues; switching its schemes needs issue migration (P2)");
        }
        if (!dsl.fetchExists(ISSUE_TYPE_SCHEME, ISSUE_TYPE_SCHEME.ID.eq(issueTypeSchemeId))) {
            throw CatalogueService.badRequest("Unknown issue type scheme");
        }
        if (!dsl.fetchExists(WORKFLOW_SCHEME, WORKFLOW_SCHEME.ID.eq(workflowSchemeId))) {
            throw CatalogueService.badRequest("Unknown workflow scheme");
        }
        dsl.update(PROJECT_CONFIG)
                .set(PROJECT_CONFIG.ISSUE_TYPE_SCHEME_ID, issueTypeSchemeId)
                .set(PROJECT_CONFIG.WORKFLOW_SCHEME_ID, workflowSchemeId)
                .where(PROJECT_CONFIG.PROJECT_ID.eq(projectId))
                .execute();
        audit.record(AuditRecord.success(by.auditActor(), "config.project.assign")
                .target("project", projectId)
                .details(Map.of("issueTypeSchemeId", issueTypeSchemeId.toString(),
                        "workflowSchemeId", workflowSchemeId.toString())));
        return of(projectId);
    }
}
