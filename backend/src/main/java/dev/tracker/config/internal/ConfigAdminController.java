package dev.tracker.config.internal;

import dev.tracker.config.Catalogue;
import dev.tracker.config.StatusCategory;
import dev.tracker.config.WorkflowDefinition;
import dev.tracker.identity.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Configuration management for tracker administrators (the security configuration restricts
 * /api/v1/admin/** to them). API only in P0 (MD1); the UI shows configuration read-only.
 */
@RestController
@RequestMapping("/api/v1/admin/config")
@Tag(name = "Admin: configuration")
class ConfigAdminController {

    private final CatalogueService catalogues;
    private final WorkflowService workflows;
    private final SchemeService schemes;

    ConfigAdminController(CatalogueService catalogues, WorkflowService workflows, SchemeService schemes) {
        this.catalogues = catalogues;
        this.workflows = workflows;
        this.schemes = schemes;
    }

    // ---- Catalogues --------------------------------------------------------------------------------

    record StatusRequest(@NotBlank @Size(max = 60) String name, @NotNull StatusCategory category,
            @Nullable @Size(max = 500) String description) {}

    record IssueTypeRequest(@NotBlank @Size(max = 60) String name, @Min(-1) @Max(1) int level,
            @Nullable @Size(max = 500) String description) {}

    record IssueTypeUpdate(@NotBlank @Size(max = 60) String name, @Nullable @Size(max = 500) String description) {}

    record PriorityRequest(@NotBlank @Size(max = 60) String name,
            @NotBlank @Pattern(regexp = "#[0-9a-fA-F]{6}") String color, @Nullable @Size(max = 500) String description) {}

    record ResolutionRequest(@NotBlank @Size(max = 60) String name, @Nullable @Size(max = 500) String description) {}

    record Order(@NotEmpty List<UUID> ids) {}

    @PostMapping("/statuses")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create a status")
    Catalogue.Status createStatus(CurrentUser user, @Valid @RequestBody StatusRequest r) {
        return catalogues.createStatus(user, r.name(), r.category(), r.description());
    }

    @PutMapping("/statuses/{id}")
    @Operation(summary = "Rename a status or change its category")
    Catalogue.Status updateStatus(CurrentUser user, @PathVariable UUID id, @Valid @RequestBody StatusRequest r) {
        return catalogues.updateStatus(user, id, r.name(), r.category(), r.description());
    }

    @PostMapping("/issue-types")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create an issue type; its level (1, 0, -1) is fixed for good")
    Catalogue.IssueType createIssueType(CurrentUser user, @Valid @RequestBody IssueTypeRequest r) {
        return catalogues.createIssueType(user, r.name(), r.level(), r.description());
    }

    @PutMapping("/issue-types/{id}")
    @Operation(summary = "Rename an issue type")
    Catalogue.IssueType updateIssueType(CurrentUser user, @PathVariable UUID id, @Valid @RequestBody IssueTypeUpdate r) {
        return catalogues.updateIssueType(user, id, r.name(), r.description());
    }

    @PostMapping("/priorities")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create a priority (added last)")
    Catalogue.Priority createPriority(CurrentUser user, @Valid @RequestBody PriorityRequest r) {
        return catalogues.createPriority(user, r.name(), r.color(), r.description());
    }

    @PutMapping("/priorities/{id}")
    @Operation(summary = "Update a priority")
    Catalogue.Priority updatePriority(CurrentUser user, @PathVariable UUID id, @Valid @RequestBody PriorityRequest r) {
        return catalogues.updatePriority(user, id, r.name(), r.color(), r.description());
    }

    @PostMapping("/priorities/{id}/default")
    @Operation(summary = "Make a priority the default for new issues")
    Catalogue.Priority defaultPriority(CurrentUser user, @PathVariable UUID id) {
        return catalogues.makeDefaultPriority(user, id);
    }

    @PutMapping("/priorities/order")
    @Operation(summary = "Reorder priorities, highest first")
    List<Catalogue.Priority> reorderPriorities(CurrentUser user, @Valid @RequestBody Order order) {
        return catalogues.reorderPriorities(user, order.ids());
    }

    @PostMapping("/resolutions")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create a resolution (added last)")
    Catalogue.Resolution createResolution(CurrentUser user, @Valid @RequestBody ResolutionRequest r) {
        return catalogues.createResolution(user, r.name(), r.description());
    }

    @PutMapping("/resolutions/{id}")
    @Operation(summary = "Update a resolution")
    Catalogue.Resolution updateResolution(CurrentUser user, @PathVariable UUID id, @Valid @RequestBody ResolutionRequest r) {
        return catalogues.updateResolution(user, id, r.name(), r.description());
    }

    @PutMapping("/resolutions/order")
    @Operation(summary = "Reorder resolutions")
    List<Catalogue.Resolution> reorderResolutions(CurrentUser user, @Valid @RequestBody Order order) {
        return catalogues.reorderResolutions(user, order.ids());
    }

    @PostMapping("/{kind:statuses|issue-types|priorities|resolutions}/{id}/{action:retire|unretire}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Retire (hide from new use, keep where used) or unretire a catalogue entry")
    void retire(CurrentUser user, @PathVariable String kind, @PathVariable UUID id, @PathVariable String action) {
        CatalogueService.Kind k = switch (kind) {
            case "statuses" -> CatalogueService.Kind.STATUS;
            case "issue-types" -> CatalogueService.Kind.ISSUE_TYPE;
            case "priorities" -> CatalogueService.Kind.PRIORITY;
            default -> CatalogueService.Kind.RESOLUTION;
        };
        catalogues.setRetired(user, k, id, "retire".equals(action));
    }

    // ---- Workflows ---------------------------------------------------------------------------------

    record TransitionRequest(
            @NotBlank String name,
            @Nullable List<UUID> from,
            boolean fromAny,
            @NotNull UUID to,
            @Nullable List<Map<String, String>> conditions,
            @Nullable List<Map<String, String>> validators) {}

    record DefinitionRequest(@NotEmpty List<UUID> statuses, @NotNull UUID initialStatusId,
            @NotNull List<@Valid TransitionRequest> transitions) {

        WorkflowDefinition toDefinition() {
            return new WorkflowDefinition(statuses, initialStatusId, transitions.stream()
                    .map(t -> new WorkflowDefinition.Transition(t.name(), t.from() != null ? t.from() : List.of(),
                            t.fromAny(), t.to(), t.conditions() != null ? t.conditions() : List.of(),
                            t.validators() != null ? t.validators() : List.of()))
                    .toList());
        }
    }

    record CreateWorkflowRequest(@NotBlank @Size(max = 80) String name, @Nullable @Size(max = 500) String description,
            @NotNull @Valid DefinitionRequest definition) {}

    @GetMapping("/workflows")
    @Operation(summary = "Workflows: live version, draft, and where they are used")
    List<WorkflowService.Summary> workflows() {
        return workflows.list();
    }

    @GetMapping("/workflows/{id}")
    @Operation(summary = "A workflow with its live version, draft and version history")
    WorkflowService.Detail workflow(@PathVariable UUID id) {
        return workflows.get(id);
    }

    @GetMapping("/workflows/{id}/versions/{version}")
    @Operation(summary = "One version of a workflow, published or draft")
    WorkflowService.VersionView version(@PathVariable UUID id, @PathVariable int version) {
        return workflows.version(id, version);
    }

    @PostMapping("/workflows")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create a workflow; its first version starts as a draft")
    WorkflowService.Detail createWorkflow(CurrentUser user, @Valid @RequestBody CreateWorkflowRequest r) {
        return workflows.create(user, r.name(), r.description(), r.definition().toDefinition());
    }

    @PutMapping("/workflows/{id}/draft")
    @Operation(summary = "Create or replace the workflow's draft")
    WorkflowService.Detail saveDraft(CurrentUser user, @PathVariable UUID id, @Valid @RequestBody DefinitionRequest r) {
        return workflows.saveDraft(user, id, r.toDefinition());
    }

    @DeleteMapping("/workflows/{id}/draft")
    @Operation(summary = "Discard the draft")
    WorkflowService.Detail discardDraft(CurrentUser user, @PathVariable UUID id) {
        return workflows.discardDraft(user, id);
    }

    @PostMapping("/workflows/{id}/publish")
    @Operation(summary = "Publish the draft: it becomes live wherever the workflow is used")
    WorkflowService.Detail publish(CurrentUser user, @PathVariable UUID id) {
        return workflows.publish(user, id);
    }

    // ---- Schemes -----------------------------------------------------------------------------------

    record IssueTypeSchemeRequest(@NotBlank @Size(max = 80) String name, @Nullable @Size(max = 500) String description,
            @NotEmpty List<UUID> issueTypeIds, @NotNull UUID defaultIssueTypeId) {}

    record WorkflowSchemeRequest(@NotBlank @Size(max = 80) String name, @Nullable @Size(max = 500) String description,
            @NotNull UUID defaultWorkflowId, @Nullable Map<UUID, UUID> workflowByIssueType) {}

    @GetMapping("/issue-type-schemes")
    @Operation(summary = "Issue type schemes and the projects using them")
    List<SchemeService.IssueTypeScheme> issueTypeSchemes() {
        return schemes.issueTypeSchemes();
    }

    @PostMapping("/issue-type-schemes")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create an issue type scheme")
    SchemeService.IssueTypeScheme createIssueTypeScheme(CurrentUser user, @Valid @RequestBody IssueTypeSchemeRequest r) {
        return schemes.createIssueTypeScheme(user, r.name(), r.description(), r.issueTypeIds(), r.defaultIssueTypeId());
    }

    @PutMapping("/issue-type-schemes/{id}")
    @Operation(summary = "Update an issue type scheme (applies to every project using it)")
    SchemeService.IssueTypeScheme updateIssueTypeScheme(CurrentUser user, @PathVariable UUID id,
            @Valid @RequestBody IssueTypeSchemeRequest r) {
        return schemes.updateIssueTypeScheme(user, id, r.name(), r.description(), r.issueTypeIds(), r.defaultIssueTypeId());
    }

    @GetMapping("/workflow-schemes")
    @Operation(summary = "Workflow schemes and the projects using them")
    List<SchemeService.WorkflowScheme> workflowSchemes() {
        return schemes.workflowSchemes();
    }

    @PostMapping("/workflow-schemes")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create a workflow scheme; every workflow in it must be published")
    SchemeService.WorkflowScheme createWorkflowScheme(CurrentUser user, @Valid @RequestBody WorkflowSchemeRequest r) {
        return schemes.createWorkflowScheme(user, r.name(), r.description(), r.defaultWorkflowId(),
                r.workflowByIssueType() != null ? r.workflowByIssueType() : Map.of());
    }

    @PutMapping("/workflow-schemes/{id}")
    @Operation(summary = "Update a workflow scheme (applies to every project using it)")
    SchemeService.WorkflowScheme updateWorkflowScheme(CurrentUser user, @PathVariable UUID id,
            @Valid @RequestBody WorkflowSchemeRequest r) {
        return schemes.updateWorkflowScheme(user, id, r.name(), r.description(), r.defaultWorkflowId(),
                r.workflowByIssueType() != null ? r.workflowByIssueType() : Map.of());
    }
}
