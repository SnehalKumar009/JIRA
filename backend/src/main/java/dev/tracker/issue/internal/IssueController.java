package dev.tracker.issue.internal;

import dev.tracker.identity.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/** Issues, their transitions, comments and history. Keys may use a project's former key. */
@RestController
@Tag(name = "Issues")
@Validated
class IssueController {

    private final IssueService issues;
    private final TransitionService transitions;
    private final CommentService comments;
    private final IssueAccess access;
    private final IssueViews views;
    private final RankService ranks;
    private final WorkflowRuntime workflows;

    IssueController(IssueService issues, TransitionService transitions, CommentService comments, IssueAccess access,
            IssueViews views, RankService ranks, WorkflowRuntime workflows) {
        this.issues = issues;
        this.transitions = transitions;
        this.comments = comments;
        this.access = access;
        this.views = views;
        this.ranks = ranks;
        this.workflows = workflows;
    }

    /** Neighbours by key; at least one. */
    record RankRequest(@Nullable String afterKey, @Nullable String beforeKey) {}

    @PostMapping("/api/v1/issues/{key}/rank")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Move the issue in the rank order, between two neighbours (needs Edit issues)")
    void rank(CurrentUser user, @PathVariable String key, @RequestBody RankRequest r) {
        ranks.rank(user, key, r.afterKey(), r.beforeKey());
    }

    record CreateRequest(
            @NotNull UUID issueTypeId,
            @NotBlank String summary,
            @Nullable JsonNode description,
            @Nullable UUID priorityId,
            @Nullable UUID assigneeId,
            @Nullable List<String> labels,
            @Nullable List<UUID> componentIds,
            @Nullable LocalDate dueDate,
            @Nullable BigDecimal storyPoints,
            @Nullable String parentKey) {}

    record TransitionRequest(@NotBlank String transition, @NotNull Integer version, @Nullable UUID resolutionId) {}

    record CommentRequest(@NotNull JsonNode body) {}

    record CommentEdit(@NotNull JsonNode body, @NotNull Integer version) {}

    @PostMapping("/api/v1/projects/{projectKey}/issues")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create an issue; it starts in its workflow's initial status")
    IssueViews.IssueView create(CurrentUser user, @PathVariable String projectKey, @Valid @RequestBody CreateRequest r) {
        return issues.create(user, projectKey, new IssueService.CreateCommand(r.issueTypeId(), r.summary(), r.description(),
                r.priorityId(), r.assigneeId(), r.labels(), r.componentIds(), r.dueDate(), r.storyPoints(), r.parentKey()));
    }

    @GetMapping("/api/v1/projects/{projectKey}/issues")
    @Operation(summary = "A project's issues, newest first (page with 'before')")
    IssueService.Page list(CurrentUser user, @PathVariable String projectKey,
            @RequestParam(defaultValue = "50") @Min(1) @Max(200) int limit,
            @RequestParam(required = false) @Nullable Long before) {
        return issues.list(user, projectKey, limit, before);
    }

    @GetMapping("/api/v1/projects/{projectKey}/issues/deleted")
    @Operation(summary = "Deleted issues (project Administrators)")
    List<IssueService.DeletedIssue> deleted(CurrentUser user, @PathVariable String projectKey) {
        return issues.deleted(user, projectKey);
    }

    @GetMapping("/api/v1/issues/{key}")
    @Operation(summary = "An issue, with the transitions you can use now")
    IssueViews.IssueView get(CurrentUser user, @PathVariable String key) {
        return views.full(user, access.load(user, key, false));
    }

    @PatchMapping("/api/v1/issues/{key}")
    @Operation(summary = "Change fields: send 'version' and only the fields to change; null clears")
    IssueViews.IssueView update(CurrentUser user, @PathVariable String key, @RequestBody JsonNode body) {
        return issues.update(user, key, body);
    }

    @DeleteMapping("/api/v1/issues/{key}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Delete (recoverable by project Administrators)")
    void delete(CurrentUser user, @PathVariable String key) {
        issues.delete(user, key);
    }

    @PostMapping("/api/v1/issues/{key}/restore")
    @Operation(summary = "Restore a deleted issue (project Administrators)")
    IssueViews.IssueView restore(CurrentUser user, @PathVariable String key) {
        return issues.restore(user, key);
    }

    @PostMapping("/api/v1/issues/{key}/transitions")
    @Operation(summary = "Run a workflow transition; moving to Done needs a resolutionId")
    IssueViews.IssueView transition(CurrentUser user, @PathVariable String key, @Valid @RequestBody TransitionRequest r) {
        return transitions.transition(user, key, r.transition(), r.version(), r.resolutionId());
    }

    @GetMapping("/api/v1/issues/{key}/moves")
    @Operation(summary = "Every transition out of the current status, with whether the caller may use it and why not")
    List<WorkflowRuntime.Move> moves(CurrentUser user, @PathVariable String key) {
        return workflows.moves(user, access.load(user, key, false));
    }

    @GetMapping("/api/v1/issues/{key}/history")
    @Operation(summary = "Change history, newest first")
    List<IssueViews.HistoryEntry> history(CurrentUser user, @PathVariable String key) {
        return views.history(access.load(user, key, false).issue().getId());
    }

    @GetMapping("/api/v1/issues/{key}/comments")
    @Operation(summary = "Comments, oldest first")
    List<CommentService.CommentView> comments(CurrentUser user, @PathVariable String key) {
        return comments.list(user, key);
    }

    @PostMapping("/api/v1/issues/{key}/comments")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Add a comment (rich text as a ProseMirror document)")
    CommentService.CommentView comment(CurrentUser user, @PathVariable String key, @Valid @RequestBody CommentRequest r) {
        return comments.add(user, key, r.body());
    }

    @PutMapping("/api/v1/issues/{key}/comments/{commentId}")
    @Operation(summary = "Edit a comment")
    CommentService.CommentView editComment(CurrentUser user, @PathVariable String key, @PathVariable UUID commentId,
            @Valid @RequestBody CommentEdit r) {
        return comments.edit(user, key, commentId, r.version(), r.body());
    }

    @DeleteMapping("/api/v1/issues/{key}/comments/{commentId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Delete a comment")
    void deleteComment(CurrentUser user, @PathVariable String key, @PathVariable UUID commentId) {
        comments.delete(user, key, commentId);
    }
}
