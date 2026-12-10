package dev.tracker.issue.internal;

import static dev.tracker.jooq.Tables.CHANGE_GROUP;
import static dev.tracker.jooq.Tables.CHANGE_ITEM;
import static dev.tracker.jooq.Tables.ISSUE;
import static dev.tracker.jooq.Tables.ISSUE_COMPONENT;

import dev.tracker.access.Permission;
import dev.tracker.config.Catalogue;
import dev.tracker.config.StatusCategory;
import dev.tracker.identity.CurrentUser;
import dev.tracker.identity.UserRef;
import dev.tracker.jooq.tables.records.IssueRecord;
import dev.tracker.project.ProjectDirectory;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jooq.DSLContext;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Builds API responses for issues: the full issue view, list rows and history. */
@Component
class IssueViews {

    private final DSLContext dsl;
    private final Lookups lookups;
    private final ProjectDirectory projects;
    private final WorkflowRuntime workflows;
    private final JsonMapper json;

    IssueViews(DSLContext dsl, Lookups lookups, ProjectDirectory projects, WorkflowRuntime workflows, JsonMapper json) {
        this.dsl = dsl;
        this.lookups = lookups;
        this.projects = projects;
        this.workflows = workflows;
        this.json = json;
    }

    record Named(UUID id, String name) {}

    record StatusView(UUID id, String name, StatusCategory category) {}

    record TypeView(UUID id, String name, int level) {}

    record PriorityView(UUID id, String name, String color) {}

    record IssueSummary(String key, TypeView issueType, String summary, StatusView status, PriorityView priority,
            @Nullable UserRef assignee, OffsetDateTime updatedAt) {}

    record Can(boolean edit, boolean assign, boolean delete, boolean comment, boolean administer) {}

    record IssueView(
            UUID id,
            String key,
            UUID projectId,
            String projectKey,
            String projectName,
            TypeView issueType,
            StatusView status,
            PriorityView priority,
            @Nullable Named resolution,
            String summary,
            @Nullable JsonNode description,
            @Nullable UserRef assignee,
            UserRef reporter,
            @Nullable IssueSummary parent,
            List<IssueSummary> children,
            List<String> labels,
            List<Named> components,
            @Nullable LocalDate dueDate,
            @Nullable BigDecimal storyPoints,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt,
            @Nullable OffsetDateTime resolvedAt,
            int version,
            Can can,
            List<WorkflowRuntime.Available> transitions) {}

    IssueView full(CurrentUser user, IssueAccess.Loaded loaded) {
        IssueRecord issue = loaded.issue();
        Map<UUID, Catalogue.Resolution> resolutions = lookups.resolutions();
        List<IssueRecord> children = dsl.selectFrom(ISSUE)
                .where(ISSUE.PARENT_ID.eq(issue.getId()))
                .and(ISSUE.DELETED_AT.isNull())
                .orderBy(ISSUE.NUMBER)
                .fetch();
        IssueRecord parent = issue.getParentId() == null ? null
                : dsl.fetchOne(ISSUE, ISSUE.ID.eq(issue.getParentId()).and(ISSUE.DELETED_AT.isNull()));
        Set<UUID> userIds = new HashSet<>();
        Stream.concat(Stream.of(issue, parent), children.stream()).filter(Objects::nonNull).forEach(i -> {
            userIds.add(i.getReporterId());
            if (i.getAssigneeId() != null) {
                userIds.add(i.getAssigneeId());
            }
        });
        Map<UUID, UserRef> users = lookups.users(userIds);
        Map<UUID, String> componentNames = new HashMap<>();
        projects.components(issue.getProjectId()).forEach(c -> componentNames.put(c.id(), c.name()));
        List<Named> components = dsl.select(ISSUE_COMPONENT.COMPONENT_ID).from(ISSUE_COMPONENT)
                .where(ISSUE_COMPONENT.ISSUE_ID.eq(issue.getId()))
                .fetch(ISSUE_COMPONENT.COMPONENT_ID).stream()
                .map(id -> new Named(id, componentNames.getOrDefault(id, "?")))
                .sorted((a, b) -> a.name().compareToIgnoreCase(b.name()))
                .toList();

        boolean active = !loaded.project().archived();
        Can can = new Can(active && loaded.can(Permission.EDIT_ISSUES), active && loaded.can(Permission.ASSIGN_ISSUES),
                active && loaded.can(Permission.DELETE_ISSUES), active && loaded.can(Permission.ADD_COMMENTS),
                loaded.can(Permission.ADMINISTER_PROJECTS));

        return new IssueView(issue.getId(), loaded.key(), issue.getProjectId(), loaded.project().key(),
                loaded.project().name(), type(issue.getIssueTypeId()), status(issue.getStatusId()),
                priority(issue.getPriorityId()),
                issue.getResolutionId() == null ? null
                        : new Named(issue.getResolutionId(), resolutions.get(issue.getResolutionId()).name()),
                issue.getSummary(),
                issue.getDescription() == null ? null : json.readTree(issue.getDescription().data()),
                user(users, issue.getAssigneeId()), users.get(issue.getReporterId()),
                parent == null ? null : summary(parent, loaded.project().key(), users),
                children.stream().map(c -> summary(c, loaded.project().key(), users)).toList(),
                List.of(issue.getLabels()), components, issue.getDueDate(), issue.getStoryPoints(),
                issue.getCreatedAt(), issue.getUpdatedAt(), issue.getResolvedAt(), issue.getVersion(), can,
                workflows.available(user, loaded));
    }

    List<IssueSummary> summaries(List<IssueRecord> issues, String projectKey) {
        Set<UUID> userIds = new HashSet<>();
        issues.forEach(i -> {
            if (i.getAssigneeId() != null) {
                userIds.add(i.getAssigneeId());
            }
        });
        Map<UUID, UserRef> users = lookups.users(userIds);
        return issues.stream().map(i -> summary(i, projectKey, users)).toList();
    }

    IssueSummary summary(IssueRecord issue, String projectKey, Map<UUID, UserRef> users) {
        return new IssueSummary(IssueKey.format(projectKey, issue.getNumber()), type(issue.getIssueTypeId()),
                issue.getSummary(), status(issue.getStatusId()), priority(issue.getPriorityId()),
                user(users, issue.getAssigneeId()), issue.getUpdatedAt());
    }

    // ---- History -------------------------------------------------------------------------------------

    record HistoryItem(String field, String fieldName, @Nullable String from, @Nullable String to) {}

    record HistoryEntry(UUID id, String action, @Nullable UserRef author, OffsetDateTime at, List<HistoryItem> items) {}

    /** Newest first. Shows the display text recorded at the time, so renames don't rewrite the past (D7). */
    List<HistoryEntry> history(UUID issueId) {
        var groups = dsl.selectFrom(CHANGE_GROUP)
                .where(CHANGE_GROUP.ISSUE_ID.eq(issueId))
                .orderBy(CHANGE_GROUP.CREATED_AT.desc(), CHANGE_GROUP.ID)
                .fetch();
        var items = dsl.selectFrom(CHANGE_ITEM)
                .where(CHANGE_ITEM.GROUP_ID.in(groups.map(g -> g.getId())))
                .orderBy(CHANGE_ITEM.ID)
                .stream()
                .collect(Collectors.groupingBy(i -> i.getGroupId()));
        Map<UUID, UserRef> authors = lookups.users(groups.stream().map(g -> g.getAuthorId()).filter(Objects::nonNull).toList());
        Map<String, String> fieldNames = lookups.fieldNames();
        List<HistoryEntry> entries = new ArrayList<>();
        for (var group : groups) {
            List<HistoryItem> groupItems = items.getOrDefault(group.getId(), List.of()).stream()
                    .map(i -> new HistoryItem(i.getField(), fieldNames.getOrDefault(i.getField(), i.getField()),
                            i.getOldDisplay(), i.getNewDisplay()))
                    .toList();
            entries.add(new HistoryEntry(group.getId(), group.getAction(),
                    group.getAuthorId() == null ? null : authors.get(group.getAuthorId()), group.getCreatedAt(), groupItems));
        }
        return entries;
    }

    // ---- Small views ---------------------------------------------------------------------------------

    TypeView type(UUID id) {
        Catalogue.IssueType t = lookups.issueTypes().get(id);
        return new TypeView(t.id(), t.name(), t.level());
    }

    StatusView status(UUID id) {
        Catalogue.Status s = lookups.statuses().get(id);
        return new StatusView(s.id(), s.name(), s.category());
    }

    PriorityView priority(UUID id) {
        Catalogue.Priority p = lookups.priorities().get(id);
        return new PriorityView(p.id(), p.name(), p.color());
    }

    private static @Nullable UserRef user(Map<UUID, UserRef> users, @Nullable UUID id) {
        return id == null ? null : users.get(id);
    }
}
