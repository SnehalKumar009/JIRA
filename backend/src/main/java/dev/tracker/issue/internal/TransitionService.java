package dev.tracker.issue.internal;

import static dev.tracker.jooq.Tables.ISSUE;
import static dev.tracker.jooq.Tables.ISSUE_COMPONENT;

import dev.tracker.access.Permission;
import dev.tracker.config.Catalogue;
import dev.tracker.config.RuleEngine;
import dev.tracker.config.StatusCategory;
import dev.tracker.config.WorkflowDefinition;
import dev.tracker.identity.CurrentUser;
import dev.tracker.jooq.tables.records.IssueRecord;
import dev.tracker.platform.Outbox;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Moves an issue through its workflow (D4), all in one transaction: permission → transition
 * available from the current status → conditions → resolution → validators → status change →
 * history → outbox. Any failure changes nothing.
 *
 * <p>Invariant 6: an issue has a resolution exactly when its status is in the Done category.
 * Entering Done requires one (the UI preselects "Done", decision M4-1); leaving Done clears it.
 */
@Service
class TransitionService {

    private final DSLContext dsl;
    private final IssueAccess access;
    private final IssueViews views;
    private final WorkflowRuntime workflows;
    private final Lookups lookups;
    private final History history;
    private final Outbox outbox;

    TransitionService(DSLContext dsl, IssueAccess access, IssueViews views, WorkflowRuntime workflows, Lookups lookups,
            History history, Outbox outbox) {
        this.dsl = dsl;
        this.access = access;
        this.views = views;
        this.workflows = workflows;
        this.lookups = lookups;
        this.history = history;
        this.outbox = outbox;
    }

    @Transactional
    IssueViews.IssueView transition(CurrentUser user, String key, String transitionName, int version,
            @Nullable UUID resolutionId) {
        IssueAccess.Loaded loaded = access.load(user, key, true).requireActiveProject()
                .require(Permission.TRANSITION_ISSUES, "transition issues");
        IssueRecord issue = loaded.issue();
        IssueAccess.requireVersion(issue, version);

        WorkflowDefinition workflow = workflows.workflow(issue);
        WorkflowDefinition.Transition transition = workflow.transitions().stream()
                .filter(t -> t.name().equalsIgnoreCase(transitionName.strip()))
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "This issue's workflow has no transition '" + transitionName + "'"));
        Map<UUID, Catalogue.Status> statuses = lookups.statuses();
        if (!transition.availableFrom(issue.getStatusId())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "'" + transition.name() + "' isn't available from "
                    + statuses.get(issue.getStatusId()).name());
        }
        RuleEngine.Context context = workflows.context(user, issue);
        List<Map<String, String>> unmet = RuleEngine.unmet(transition.conditions(), context);
        if (!unmet.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, WorkflowRuntime.refusal(transition.name(), unmet));
        }

        Catalogue.Status from = statuses.get(issue.getStatusId());
        Catalogue.Status to = statuses.get(transition.to());
        UUID resolution = resolution(to, resolutionId);

        List<String> violations = RuleEngine.violations(transition.validators(), fieldValues(issue, resolution),
                lookups.fieldNames());
        if (!violations.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Can't '" + transition.name() + "': " + String.join("; ", violations));
        }

        boolean wasDone = from.category() == StatusCategory.DONE;
        boolean isDone = to.category() == StatusCategory.DONE;
        OffsetDateTime resolvedAt = isDone ? (wasDone && issue.getResolvedAt() != null ? issue.getResolvedAt()
                : OffsetDateTime.now()) : null;
        dsl.update(ISSUE)
                .set(ISSUE.STATUS_ID, to.id())
                .set(ISSUE.RESOLUTION_ID, resolution)
                .set(ISSUE.RESOLVED_AT, resolvedAt)
                .set(ISSUE.VERSION, ISSUE.VERSION.plus(1))
                .set(ISSUE.UPDATED_AT, DSL.currentOffsetDateTime())
                .where(ISSUE.ID.eq(issue.getId()))
                .execute();

        Map<UUID, Catalogue.Resolution> resolutions = lookups.resolutions();
        history.start(issue.getId(), user.userId(), "transition")
                .item("status", from.id(), from.name(), to.id(), to.name())
                .item("resolution", issue.getResolutionId(), name(resolutions, issue.getResolutionId()), resolution,
                        name(resolutions, resolution));
        outbox.publish("issue.transitioned", "issue", issue.getId(), Map.of("key", loaded.key(),
                "transition", transition.name(), "from", from.id(), "to", to.id(), "actorId", user.userId()));
        return views.full(user, access.load(user, loaded.key(), false));
    }

    private @Nullable UUID resolution(Catalogue.Status to, @Nullable UUID requested) {
        if (to.category() != StatusCategory.DONE) {
            return null;
        }
        if (requested == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Moving to " + to.name() + " needs a resolution");
        }
        Catalogue.Resolution resolution = lookups.resolutions().get(requested);
        if (resolution == null || resolution.retired()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown or retired resolution");
        }
        return resolution.id();
    }

    /** The issue's values by field-registry key, as validators see them after the transition. */
    private Map<String, Object> fieldValues(IssueRecord issue, @Nullable UUID resolution) {
        Map<String, Object> values = new HashMap<>();
        values.put("summary", issue.getSummary());
        values.put("description", issue.getDescriptionText());
        values.put("issuetype", issue.getIssueTypeId());
        values.put("priority", issue.getPriorityId());
        values.put("resolution", resolution);
        values.put("assignee", issue.getAssigneeId());
        values.put("reporter", issue.getReporterId());
        values.put("labels", List.of(issue.getLabels()));
        values.put("components", dsl.select(ISSUE_COMPONENT.COMPONENT_ID).from(ISSUE_COMPONENT)
                .where(ISSUE_COMPONENT.ISSUE_ID.eq(issue.getId())).fetch(ISSUE_COMPONENT.COMPONENT_ID));
        values.put("duedate", issue.getDueDate());
        values.put("storypoints", issue.getStoryPoints());
        values.put("parent", issue.getParentId());
        return values;
    }

    private static @Nullable String name(Map<UUID, Catalogue.Resolution> resolutions, @Nullable UUID id) {
        return id == null ? null : resolutions.get(id).name();
    }
}
