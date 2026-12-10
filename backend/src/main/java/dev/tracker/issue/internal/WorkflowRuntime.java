package dev.tracker.issue.internal;

import dev.tracker.access.Permission;
import dev.tracker.access.ProjectRole;
import dev.tracker.access.Permissions;
import dev.tracker.config.Catalogue;
import dev.tracker.config.ProjectConfiguration;
import dev.tracker.config.RuleEngine;
import dev.tracker.config.StatusCategory;
import dev.tracker.config.WorkflowDefinition;
import dev.tracker.identity.CurrentUser;
import dev.tracker.identity.UserDirectory;
import dev.tracker.jooq.tables.records.IssueRecord;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** The live workflow of an issue, and which of its transitions the caller may use right now. */
@Component
class WorkflowRuntime {

    private final ProjectConfiguration configuration;
    private final Permissions permissions;
    private final UserDirectory users;
    private final Lookups lookups;

    WorkflowRuntime(ProjectConfiguration configuration, Permissions permissions, UserDirectory users, Lookups lookups) {
        this.configuration = configuration;
        this.permissions = permissions;
        this.users = users;
        this.lookups = lookups;
    }

    /** The type's configuration in the project, or null if the project doesn't offer that type. */
    ProjectConfiguration.@Nullable TypeConfig typeConfigOrNull(UUID projectId, UUID issueTypeId) {
        return configuration.of(projectId).issueTypes().stream()
                .filter(t -> t.issueType().id().equals(issueTypeId))
                .findFirst()
                .orElse(null);
    }

    ProjectConfiguration.TypeConfig typeConfig(UUID projectId, UUID issueTypeId) {
        return configuration.of(projectId).issueTypes().stream()
                .filter(t -> t.issueType().id().equals(issueTypeId))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Issue type " + issueTypeId + " not in project " + projectId));
    }

    WorkflowDefinition workflow(IssueRecord issue) {
        return typeConfig(issue.getProjectId(), issue.getIssueTypeId()).workflow().definition();
    }

    RuleEngine.Context context(CurrentUser user, IssueRecord issue) {
        return new RuleEngine.Context(user.userId(), issue.getAssigneeId(), issue.getReporterId(),
                permissions.roleIdsOf(user.userId(), issue.getProjectId()), Set.copyOf(users.groupNamesOf(user.userId())));
    }

    record Available(String name, UUID toStatusId, String toStatusName, StatusCategory toCategory,
            boolean needsResolution, List<String> checks) {}

    /**
     * Every transition out of the current status, including those the caller may not use, with the
     * reason. A board uses this to show where a card can be dropped (ADR-0030).
     */
    record Move(String name, UUID toStatusId, String toStatusName, boolean needsResolution, List<String> checks,
            boolean allowed, @Nullable String reason) {}

    private static final Map<UUID, String> ROLE_NAMES = Map.of(
            ProjectRole.ADMINISTRATOR, "Administrator", ProjectRole.MEMBER, "Member", ProjectRole.VIEWER, "Viewer");

    /** The message for a transition refused because of its conditions. */
    static String refusal(String transition, List<Map<String, String>> unmet) {
        return "You can't use '" + transition + "' on this issue: "
                + String.join("; ", unmet.stream().map(rule -> RuleEngine.explain(rule, ROLE_NAMES)).toList());
    }

    List<Move> moves(CurrentUser user, IssueAccess.Loaded loaded) {
        IssueRecord issue = loaded.issue();
        String blocked = loaded.project().archived() ? "The project is archived"
                : !loaded.can(Permission.TRANSITION_ISSUES) ? "You don't have permission to move issues in this project"
                : null;
        RuleEngine.Context context = context(user, issue);
        Map<UUID, Catalogue.Status> statuses = lookups.statuses();
        Map<String, String> fieldNames = lookups.fieldNames();
        return workflow(issue).transitions().stream()
                .filter(t -> t.availableFrom(issue.getStatusId()) && !t.to().equals(issue.getStatusId()))
                .map(t -> {
                    Catalogue.Status to = statuses.get(t.to());
                    List<Map<String, String>> unmet = RuleEngine.unmet(t.conditions(), context);
                    String reason = blocked != null ? blocked : unmet.isEmpty() ? null : refusal(t.name(), unmet);
                    List<String> checks = t.validators().stream()
                            .map(rule -> "Requires " + fieldNames.getOrDefault(rule.get("field"), rule.get("field")))
                            .toList();
                    return new Move(t.name(), to.id(), to.name(), to.category() == StatusCategory.DONE, checks,
                            reason == null, reason);
                })
                .toList();
    }

    /** Transitions from the current status whose conditions the caller meets. */
    List<Available> available(CurrentUser user, IssueAccess.Loaded loaded) {
        if (!loaded.can(Permission.TRANSITION_ISSUES) || loaded.project().archived()) {
            return List.of();
        }
        IssueRecord issue = loaded.issue();
        RuleEngine.Context context = context(user, issue);
        Map<UUID, Catalogue.Status> statuses = lookups.statuses();
        Map<String, String> fieldNames = lookups.fieldNames();
        return workflow(issue).transitions().stream()
                .filter(t -> t.availableFrom(issue.getStatusId()))
                .filter(t -> RuleEngine.allowed(t.conditions(), context))
                .map(t -> {
                    Catalogue.Status to = statuses.get(t.to());
                    List<String> checks = t.validators().stream()
                            .map(rule -> "Requires " + fieldNames.getOrDefault(rule.get("field"), rule.get("field")))
                            .toList();
                    return new Available(t.name(), to.id(), to.name(), to.category(), to.category() == StatusCategory.DONE,
                            checks);
                })
                .toList();
    }
}
