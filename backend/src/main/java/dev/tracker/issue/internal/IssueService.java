package dev.tracker.issue.internal;

import static dev.tracker.jooq.Tables.ISSUE;
import static dev.tracker.jooq.Tables.ISSUE_COMPONENT;
import static dev.tracker.jooq.Tables.ISSUE_COUNTER;

import dev.tracker.access.Permission;
import dev.tracker.access.Permissions;
import dev.tracker.audit.AuditLog;
import dev.tracker.audit.AuditRecord;
import dev.tracker.config.Catalogue;
import dev.tracker.config.ProjectConfiguration;
import dev.tracker.identity.CurrentUser;
import dev.tracker.identity.UserDirectory;
import dev.tracker.identity.UserRef;
import dev.tracker.jooq.tables.records.IssueRecord;
import dev.tracker.platform.Outbox;
import dev.tracker.platform.RichText;
import dev.tracker.project.ProjectDirectory;
import dev.tracker.project.ProjectRef;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.JSONB;
import org.jooq.impl.DSL;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

/**
 * Creating, editing, deleting and restoring issues. Every change bumps the issue's version, writes
 * one history group and one outbox event in the same transaction (invariants 5, 10).
 */
@Service
class IssueService {

    static final Set<String> EDITABLE = Set.of("summary", "description", "priorityId", "assigneeId", "labels",
            "componentIds", "dueDate", "storyPoints", "parentKey");
    private static final Pattern LABEL = Pattern.compile("[^\\s,]{1,50}");
    private static final int MAX_LABELS = 20;
    private static final BigDecimal MAX_POINTS = new BigDecimal("1000");

    private final DSLContext dsl;
    private final IssueAccess access;
    private final IssueViews views;
    private final WorkflowRuntime workflows;
    private final Lookups lookups;
    private final History history;
    private final Permissions permissions;
    private final ProjectDirectory projects;
    private final UserDirectory users;
    private final Outbox outbox;
    private final AuditLog audit;
    private final RankService ranks;

    IssueService(DSLContext dsl, IssueAccess access, IssueViews views, WorkflowRuntime workflows, Lookups lookups,
            History history, Permissions permissions, ProjectDirectory projects, UserDirectory users, Outbox outbox,
            AuditLog audit, RankService ranks) {
        this.dsl = dsl;
        this.access = access;
        this.views = views;
        this.workflows = workflows;
        this.lookups = lookups;
        this.history = history;
        this.permissions = permissions;
        this.projects = projects;
        this.users = users;
        this.outbox = outbox;
        this.audit = audit;
        this.ranks = ranks;
    }

    record CreateCommand(UUID issueTypeId, String summary, @Nullable JsonNode description, @Nullable UUID priorityId,
            @Nullable UUID assigneeId, @Nullable List<String> labels, @Nullable List<UUID> componentIds,
            @Nullable LocalDate dueDate, @Nullable BigDecimal storyPoints, @Nullable String parentKey) {}

    // ---- Create ------------------------------------------------------------------------------------

    @Transactional
    IssueViews.IssueView create(CurrentUser user, String projectKey, CreateCommand c) {
        IssueAccess.Project p = access.project(user, projectKey);
        ProjectRef project = p.project();
        if (!p.permissions().contains(Permission.CREATE_ISSUES)) {
            throw forbidden("create issues");
        }
        if (project.archived()) {
            throw conflict("The project is archived; its issues are read-only");
        }
        ProjectConfiguration.TypeConfig type = workflows.typeConfigOrNull(project.id(), c.issueTypeId());
        if (type == null) {
            throw badRequest("That issue type isn't available in this project");
        }
        if (type.issueType().retired()) {
            throw badRequest("Issue type " + type.issueType().name() + " is retired");
        }
        UUID priorityId = c.priorityId() != null ? activePriority(c.priorityId()).id() : lookups.defaultPriority().id();
        if (c.assigneeId() != null && !p.permissions().contains(Permission.ASSIGN_ISSUES)) {
            throw forbidden("assign issues");
        }
        UUID assigneeId = c.assigneeId() == null ? null : assignable(c.assigneeId(), project.id()).id();
        UUID parentId = parent(project, type.issueType(), c.parentKey(), null);
        List<UUID> componentIds = components(project.id(), c.componentIds());
        String[] labels = labels(c.labels());
        String summary = summary(c.summary());
        String descriptionText = c.description() == null ? null : RichText.validate(c.description());
        BigDecimal points = points(c.storyPoints());

        long number = dsl.insertInto(ISSUE_COUNTER)
                .set(ISSUE_COUNTER.PROJECT_ID, project.id())
                .set(ISSUE_COUNTER.NEXT_NUMBER, 2L)
                .onConflict(ISSUE_COUNTER.PROJECT_ID)
                .doUpdate()
                .set(ISSUE_COUNTER.NEXT_NUMBER, ISSUE_COUNTER.NEXT_NUMBER.plus(1))
                .returningResult(ISSUE_COUNTER.NEXT_NUMBER)
                .fetchSingle(ISSUE_COUNTER.NEXT_NUMBER) - 1;

        UUID id = dsl.insertInto(ISSUE)
                .set(ISSUE.PROJECT_ID, project.id())
                .set(ISSUE.NUMBER, number)
                .set(ISSUE.ISSUE_TYPE_ID, type.issueType().id())
                .set(ISSUE.STATUS_ID, type.workflow().definition().initialStatusId())
                .set(ISSUE.SUMMARY, summary)
                .set(ISSUE.DESCRIPTION, c.description() == null ? null : JSONB.valueOf(c.description().toString()))
                .set(ISSUE.DESCRIPTION_TEXT, descriptionText)
                .set(ISSUE.PRIORITY_ID, priorityId)
                .set(ISSUE.ASSIGNEE_ID, assigneeId)
                .set(ISSUE.REPORTER_ID, user.userId())
                .set(ISSUE.PARENT_ID, parentId)
                .set(ISSUE.LABELS, labels)
                .set(ISSUE.DUE_DATE, c.dueDate())
                .set(ISSUE.STORY_POINTS, points)
                .set(ISSUE.RANK, ranks.last())
                .returningResult(ISSUE.ID)
                .fetchSingle(ISSUE.ID);
        writeComponents(id, componentIds);

        String key = IssueKey.format(project.key(), number);
        history.start(id, user.userId(), "create");
        outbox.publish("issue.created", "issue", id, Map.of("key", key, "projectId", project.id(),
                "actorId", user.userId()));
        return views.full(user, access.load(user, key, false));
    }

    // ---- Edit --------------------------------------------------------------------------------------

    /**
     * Partial update: only the fields present in the request change; {@code null} clears a field.
     * Changing the assignee needs Assign issues; everything else needs Edit issues.
     */
    @Transactional
    IssueViews.IssueView update(CurrentUser user, String key, JsonNode body) {
        IssueAccess.Loaded loaded = access.load(user, key, true).requireActiveProject();
        IssueRecord issue = loaded.issue();
        if (!body.path("version").isInt()) {
            throw badRequest("version is required: the issue version you are editing");
        }
        IssueAccess.requireVersion(issue, body.get("version").asInt());
        Set<String> fields = new LinkedHashSet<>(body.propertyNames());
        fields.remove("version");
        for (String field : fields) {
            if (!EDITABLE.contains(field)) {
                throw badRequest("'" + field + "' can't be edited; editable fields are " + EDITABLE);
            }
        }
        if (fields.isEmpty()) {
            return views.full(user, loaded);
        }
        if (fields.contains("assigneeId")) {
            loaded.require(Permission.ASSIGN_ISSUES, "assign issues");
        }
        if (fields.stream().anyMatch(f -> !f.equals("assigneeId"))) {
            loaded.require(Permission.EDIT_ISSUES, "edit issues");
        }

        Map<Field<?>, Object> changes = new LinkedHashMap<>();
        History.Group group = history.start(issue.getId(), user.userId(), "edit");
        for (String field : fields) {
            JsonNode value = body.get(field);
            switch (field) {
                case "summary" -> {
                    String summary = summary(value.isNull() ? "" : value.asString());
                    group.item("summary", issue.getSummary(), issue.getSummary(), summary, summary);
                    changes.put(ISSUE.SUMMARY, summary);
                }
                case "description" -> {
                    String text = value.isNull() ? null : RichText.validate(value);
                    group.item("description", null, issue.getDescriptionText(), null, text);
                    changes.put(ISSUE.DESCRIPTION, value.isNull() ? null : JSONB.valueOf(value.toString()));
                    changes.put(ISSUE.DESCRIPTION_TEXT, text);
                }
                case "priorityId" -> {
                    Catalogue.Priority priority = activePriority(uuid(value, field));
                    group.item("priority", issue.getPriorityId(), lookups.priorities().get(issue.getPriorityId()).name(),
                            priority.id(), priority.name());
                    changes.put(ISSUE.PRIORITY_ID, priority.id());
                }
                case "assigneeId" -> {
                    UUID assignee = value.isNull() ? null : assignable(uuid(value, field), issue.getProjectId()).id();
                    group.item("assignee", issue.getAssigneeId(), lookups.userName(issue.getAssigneeId()), assignee,
                            lookups.userName(assignee));
                    changes.put(ISSUE.ASSIGNEE_ID, assignee);
                }
                case "labels" -> {
                    List<String> requested = new ArrayList<>();
                    if (!value.isNull()) {
                        value.forEach(label -> requested.add(label.asString()));
                    }
                    String[] labels = labels(requested);
                    group.item("labels", String.join(" ", issue.getLabels()), String.join(" ", issue.getLabels()),
                            String.join(" ", labels), String.join(" ", labels));
                    changes.put(ISSUE.LABELS, labels);
                }
                case "componentIds" -> {
                    List<UUID> requested = new ArrayList<>();
                    if (!value.isNull()) {
                        value.forEach(id -> requested.add(uuid(id, field)));
                    }
                    replaceComponents(issue, components(issue.getProjectId(), requested), group);
                }
                case "dueDate" -> {
                    LocalDate due = value.isNull() ? null : date(value);
                    group.item("duedate", issue.getDueDate(), text(issue.getDueDate()), due, text(due));
                    changes.put(ISSUE.DUE_DATE, due);
                }
                case "storyPoints" -> {
                    BigDecimal points = value.isNull() ? null : points(value.decimalValue());
                    group.item("storypoints", issue.getStoryPoints(), text(issue.getStoryPoints()), points, text(points));
                    changes.put(ISSUE.STORY_POINTS, points);
                }
                case "parentKey" -> {
                    Catalogue.IssueType type = lookups.issueTypes().get(issue.getIssueTypeId());
                    UUID parentId = parent(loaded.project(), type, value.isNull() ? null : value.asString(), issue.getId());
                    group.item("parent", issue.getParentId(), keyOf(issue.getParentId()), parentId, keyOf(parentId));
                    changes.put(ISSUE.PARENT_ID, parentId);
                }
                default -> throw new IllegalStateException(field);
            }
        }
        if (group.items() > 0) {
            // set(Map) binds each value with its column's own type (arrays, JSON, dates).
            dsl.update(ISSUE)
                    .set(changes)
                    .set(ISSUE.VERSION, ISSUE.VERSION.plus(1))
                    .set(ISSUE.UPDATED_AT, DSL.currentOffsetDateTime())
                    .where(ISSUE.ID.eq(issue.getId()))
                    .execute();
            outbox.publish("issue.updated", "issue", issue.getId(), Map.of("key", loaded.key(),
                    "fields", List.copyOf(fields), "actorId", user.userId()));
        }
        return views.full(user, access.load(user, loaded.key(), false));
    }

    // ---- Delete and restore (decision M4-2) --------------------------------------------------------

    @Transactional
    void delete(CurrentUser user, String key) {
        IssueAccess.Loaded loaded = access.load(user, key, true).requireActiveProject()
                .require(Permission.DELETE_ISSUES, "delete issues");
        IssueRecord issue = loaded.issue();
        int children = dsl.fetchCount(ISSUE, ISSUE.PARENT_ID.eq(issue.getId()).and(ISSUE.DELETED_AT.isNull()));
        if (children > 0) {
            throw conflict("This issue has " + children + " child issue(s); delete them or move them first");
        }
        dsl.update(ISSUE)
                .set(ISSUE.DELETED_AT, DSL.currentOffsetDateTime())
                .set(ISSUE.DELETED_BY, user.userId())
                .set(ISSUE.VERSION, ISSUE.VERSION.plus(1))
                .where(ISSUE.ID.eq(issue.getId()))
                .execute();
        history.start(issue.getId(), user.userId(), "delete");
        outbox.publish("issue.deleted", "issue", issue.getId(), Map.of("key", loaded.key(), "actorId", user.userId()));
        audit.record(AuditRecord.success(user.auditActor(), "issue.delete").target("issue", issue.getId())
                .details(Map.of("key", loaded.key())));
    }

    @Transactional
    IssueViews.IssueView restore(CurrentUser user, String key) {
        IssueAccess.Loaded loaded = access.loadDeleted(user, key).requireActiveProject();
        IssueRecord issue = loaded.issue();
        if (issue.getParentId() != null
                && dsl.fetchExists(ISSUE, ISSUE.ID.eq(issue.getParentId()).and(ISSUE.DELETED_AT.isNotNull()))) {
            throw conflict("Its parent " + keyOf(issue.getParentId()) + " is deleted too; restore the parent first");
        }
        dsl.update(ISSUE)
                .set(ISSUE.DELETED_AT, DSL.inline(null, ISSUE.DELETED_AT))
                .set(ISSUE.DELETED_BY, DSL.inline(null, ISSUE.DELETED_BY))
                .set(ISSUE.VERSION, ISSUE.VERSION.plus(1))
                .where(ISSUE.ID.eq(issue.getId()))
                .execute();
        history.start(issue.getId(), user.userId(), "restore");
        outbox.publish("issue.restored", "issue", issue.getId(), Map.of("key", loaded.key(), "actorId", user.userId()));
        audit.record(AuditRecord.success(user.auditActor(), "issue.restore").target("issue", issue.getId())
                .details(Map.of("key", loaded.key())));
        return views.full(user, access.load(user, loaded.key(), false));
    }

    // ---- Lists -------------------------------------------------------------------------------------

    record Page(List<IssueViews.IssueSummary> items, @Nullable Long nextBefore) {}

    /** Newest first, keyset-paginated by issue number. A simple API for scripts; the UI uses JQL (M5). */
    Page list(CurrentUser user, String projectKey, int limit, @Nullable Long before) {
        ProjectRef project = access.project(user, projectKey).project();
        List<IssueRecord> rows = dsl.selectFrom(ISSUE)
                .where(ISSUE.PROJECT_ID.eq(project.id()))
                .and(ISSUE.DELETED_AT.isNull())
                .and(before == null ? DSL.noCondition() : ISSUE.NUMBER.lt(before))
                .orderBy(ISSUE.NUMBER.desc())
                .limit(limit)
                .fetch();
        Long next = rows.size() == limit ? rows.getLast().getNumber() : null;
        return new Page(views.summaries(rows, project.key()), next);
    }

    record DeletedIssue(String key, String summary, @Nullable UserRef deletedBy, OffsetDateTime deletedAt) {}

    List<DeletedIssue> deleted(CurrentUser user, String projectKey) {
        IssueAccess.Project p = access.project(user, projectKey);
        if (!p.permissions().contains(Permission.ADMINISTER_PROJECTS)) {
            throw forbidden("see deleted issues");
        }
        List<IssueRecord> rows = dsl.selectFrom(ISSUE)
                .where(ISSUE.PROJECT_ID.eq(p.project().id()))
                .and(ISSUE.DELETED_AT.isNotNull())
                .orderBy(ISSUE.DELETED_AT.desc())
                .limit(200)
                .fetch();
        Map<UUID, UserRef> deleters = lookups.users(rows.stream().map(IssueRecord::getDeletedBy).toList());
        return rows.stream().map(i -> new DeletedIssue(IssueKey.format(p.project().key(), i.getNumber()), i.getSummary(),
                deleters.get(i.getDeletedBy()), i.getDeletedAt())).toList();
    }

    // ---- Validation helpers ------------------------------------------------------------------------

    /**
     * Hierarchy (D5): a parent is exactly one level above its child. Sub-tasks must have one; epics
     * can't. In P0, parent and child are in the same project.
     */
    private @Nullable UUID parent(ProjectRef project, Catalogue.IssueType childType, @Nullable String parentKey,
            @Nullable UUID selfId) {
        if (parentKey == null || parentKey.isBlank()) {
            if (childType.level() == -1) {
                throw badRequest("A " + childType.name() + " needs a parent issue");
            }
            return null;
        }
        if (childType.level() == 1) {
            throw badRequest(childType.name() + " issues are at the top of the hierarchy and can't have a parent");
        }
        IssueKey parsed;
        try {
            parsed = IssueKey.parse(parentKey);
        } catch (ResponseStatusException e) {
            throw badRequest("Parent must be an issue key like " + project.key() + "-1");
        }
        ProjectRef parentProject = projects.byKey(parsed.projectKey()).orElse(null);
        if (parentProject == null || !parentProject.id().equals(project.id())) {
            throw badRequest("The parent must be in the same project");
        }
        IssueRecord parent = dsl.fetchOptional(ISSUE, ISSUE.PROJECT_ID.eq(project.id())
                        .and(ISSUE.NUMBER.eq(parsed.number())).and(ISSUE.DELETED_AT.isNull()))
                .orElseThrow(() -> badRequest("No issue " + parentKey));
        if (parent.getId().equals(selfId)) {
            throw badRequest("An issue can't be its own parent");
        }
        Catalogue.IssueType parentType = lookups.issueTypes().get(parent.getIssueTypeId());
        if (parentType.level() != childType.level() + 1) {
            throw badRequest("A " + childType.name() + " can't be under a " + parentType.name()
                    + ": a parent must be exactly one level above (Epic › Story/Task/Bug › Sub-task)");
        }
        return parent.getId();
    }

    private UserRef assignable(UUID userId, UUID projectId) {
        UserRef user = users.findUser(userId).filter(UserRef::active)
                .orElseThrow(() -> badRequest("The assignee must be an active user"));
        if (!permissions.userHas(userId, projectId, Permission.ASSIGNABLE_USER)) {
            throw badRequest(user.displayName() + " can't be assigned issues in this project (needs a role with "
                    + "Assignable user)");
        }
        return user;
    }

    private Catalogue.Priority activePriority(UUID id) {
        Catalogue.Priority priority = lookups.priorities().get(id);
        if (priority == null || priority.retired()) {
            throw badRequest("Unknown or retired priority");
        }
        return priority;
    }

    private List<UUID> components(UUID projectId, @Nullable List<UUID> requested) {
        if (requested == null || requested.isEmpty()) {
            return List.of();
        }
        Set<UUID> inProject = new HashSet<>();
        projects.components(projectId).forEach(c -> inProject.add(c.id()));
        List<UUID> unique = List.copyOf(new LinkedHashSet<>(requested));
        if (!inProject.containsAll(unique)) {
            throw badRequest("Components must belong to the issue's project");
        }
        return unique;
    }

    private void writeComponents(UUID issueId, List<UUID> componentIds) {
        for (UUID componentId : componentIds) {
            dsl.insertInto(ISSUE_COMPONENT)
                    .set(ISSUE_COMPONENT.ISSUE_ID, issueId)
                    .set(ISSUE_COMPONENT.COMPONENT_ID, componentId)
                    .execute();
        }
    }

    private void replaceComponents(IssueRecord issue, List<UUID> componentIds, History.Group group) {
        Map<UUID, String> names = new HashMap<>();
        projects.components(issue.getProjectId()).forEach(c -> names.put(c.id(), c.name()));
        List<UUID> before = dsl.select(ISSUE_COMPONENT.COMPONENT_ID).from(ISSUE_COMPONENT)
                .where(ISSUE_COMPONENT.ISSUE_ID.eq(issue.getId())).fetch(ISSUE_COMPONENT.COMPONENT_ID);
        dsl.deleteFrom(ISSUE_COMPONENT).where(ISSUE_COMPONENT.ISSUE_ID.eq(issue.getId())).execute();
        writeComponents(issue.getId(), componentIds);
        group.item("components", ids(before), display(before, names), ids(componentIds), display(componentIds, names));
    }

    private static String ids(List<UUID> ids) {
        return String.join(",", ids.stream().map(UUID::toString).sorted().toList());
    }

    private static String display(List<UUID> ids, Map<UUID, String> names) {
        return String.join(", ", ids.stream().map(id -> names.getOrDefault(id, "?")).sorted().toList());
    }

    private @Nullable String keyOf(@Nullable UUID issueId) {
        if (issueId == null) {
            return null;
        }
        IssueRecord issue = dsl.fetchSingle(ISSUE, ISSUE.ID.eq(issueId));
        return projects.byId(issue.getProjectId())
                .map(project -> IssueKey.format(project.key(), issue.getNumber()))
                .orElse(issueId.toString());
    }

    private static String summary(String raw) {
        String summary = raw.strip();
        if (summary.isEmpty() || summary.length() > 255) {
            throw badRequest("A summary is 1–255 characters");
        }
        return summary;
    }

    private static String[] labels(@Nullable List<String> raw) {
        if (raw == null) {
            return new String[0];
        }
        LinkedHashSet<String> labels = new LinkedHashSet<>();
        for (String label : raw) {
            String trimmed = label.strip();
            if (!LABEL.matcher(trimmed).matches()) {
                throw badRequest("Labels are 1–50 characters without spaces or commas: '" + label + "'");
            }
            labels.add(trimmed);
        }
        if (labels.size() > MAX_LABELS) {
            throw badRequest("At most " + MAX_LABELS + " labels");
        }
        return labels.toArray(String[]::new);
    }

    private static @Nullable BigDecimal points(@Nullable BigDecimal points) {
        if (points == null) {
            return null;
        }
        if (points.signum() < 0 || points.compareTo(MAX_POINTS) > 0 || points.scale() > 1) {
            throw badRequest("Story points are 0–1000, with at most one decimal");
        }
        return points;
    }

    private static UUID uuid(JsonNode value, String field) {
        try {
            return UUID.fromString(value.asString());
        } catch (IllegalArgumentException e) {
            throw badRequest(field + " must be an ID");
        }
    }

    private static LocalDate date(JsonNode value) {
        try {
            return LocalDate.parse(value.asString());
        } catch (RuntimeException e) {
            throw badRequest("dueDate must be a date like 2027-01-31");
        }
    }

    private static @Nullable String text(@Nullable Object value) {
        return value == null ? null : value.toString();
    }

    static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }

    static ResponseStatusException forbidden(String what) {
        return new ResponseStatusException(HttpStatus.FORBIDDEN, "You can't " + what + " in this project");
    }
}
