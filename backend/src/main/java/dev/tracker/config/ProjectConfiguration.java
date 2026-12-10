package dev.tracker.config;

import dev.tracker.identity.CurrentUser;
import java.util.List;
import java.util.UUID;

/** What applies to a project: its issue types and, per type, the live workflow. */
public interface ProjectConfiguration {

    /** Default schemes for a new project: all standard types; workflows by project type (decision M3-1). */
    void initializeProject(UUID projectId, String projectType);

    View of(UUID projectId);

    /** Switch a project's schemes (tracker administrators). */
    View assign(CurrentUser by, UUID projectId, UUID issueTypeSchemeId, UUID workflowSchemeId);

    record View(SchemeRef issueTypeScheme, SchemeRef workflowScheme, List<TypeConfig> issueTypes) {}

    record SchemeRef(UUID id, String name) {}

    record TypeConfig(Catalogue.IssueType issueType, boolean isDefault, LiveWorkflow workflow) {}

    /** The latest published version of a workflow — what is live wherever it is used. */
    record LiveWorkflow(UUID id, String name, int version, WorkflowDefinition definition) {}
}
