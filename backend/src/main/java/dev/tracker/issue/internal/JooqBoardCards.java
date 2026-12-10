package dev.tracker.issue.internal;

import static dev.tracker.jooq.Tables.ISSUE;

import dev.tracker.access.Permission;
import dev.tracker.access.Permissions;
import dev.tracker.config.Catalogue;
import dev.tracker.identity.CurrentUser;
import dev.tracker.identity.UserRef;
import dev.tracker.issue.BoardCards;
import dev.tracker.jooq.tables.records.IssueRecord;
import dev.tracker.project.ProjectDirectory;
import dev.tracker.search.Jql;
import dev.tracker.search.JqlException;
import dev.tracker.search.JqlParser;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Component;

@Component
class JooqBoardCards implements BoardCards {

    private final DSLContext dsl;
    private final JqlCompiler compiler;
    private final Permissions permissions;
    private final ProjectDirectory projects;
    private final Lookups lookups;

    JooqBoardCards(DSLContext dsl, JqlCompiler compiler, Permissions permissions, ProjectDirectory projects,
            Lookups lookups) {
        this.dsl = dsl;
        this.compiler = compiler;
        this.permissions = permissions;
        this.projects = projects;
        this.lookups = lookups;
    }

    @Override
    public void validate(CurrentUser user, String jql) {
        where(user, jql, browsable(user));
    }

    @Override
    public List<Column> cards(CurrentUser user, UUID projectId, String boardJql, List<String> quickFilters,
            List<Set<UUID>> columns, int perColumn) {
        Set<UUID> browsable = browsable(user);
        // The board's project, the viewer's permissions, the board's JQL and the active quick filters.
        Condition base = ISSUE.DELETED_AT.isNull()
                .and(ISSUE.PROJECT_ID.eq(projectId))
                .and(ISSUE.PROJECT_ID.in(browsable))
                .and(where(user, boardJql, browsable));
        for (String quickFilter : quickFilters) {
            base = base.and(where(user, quickFilter, browsable));
        }
        String projectKey = projects.byId(projectId).orElseThrow().key();
        Map<UUID, Catalogue.IssueType> types = lookups.issueTypes();
        Map<UUID, Catalogue.Priority> priorities = lookups.priorities();

        List<List<IssueRecord>> rows = new ArrayList<>();
        List<Long> totals = new ArrayList<>();
        Set<UUID> userIds = new HashSet<>();
        Set<UUID> parentIds = new HashSet<>();
        for (Set<UUID> statuses : columns) {
            Condition inColumn = base.and(ISSUE.STATUS_ID.in(statuses));
            List<IssueRecord> column = dsl.selectFrom(ISSUE).where(inColumn)
                    .orderBy(ISSUE.RANK, ISSUE.ID).limit(perColumn).fetch();
            rows.add(column);
            totals.add(dsl.selectCount().from(ISSUE).where(inColumn).fetchSingle().value1().longValue());
            for (IssueRecord issue : column) {
                if (issue.getAssigneeId() != null) {
                    userIds.add(issue.getAssigneeId());
                }
                if (issue.getParentId() != null) {
                    parentIds.add(issue.getParentId());
                }
            }
        }
        Map<UUID, UserRef> users = lookups.users(userIds);
        Map<UUID, Epic> epics = epics(parentIds, types, projectKey);

        List<Column> result = new ArrayList<>();
        for (int c = 0; c < rows.size(); c++) {
            result.add(new Column(totals.get(c), rows.get(c).stream().map(i -> {
                Catalogue.IssueType type = types.get(i.getIssueTypeId());
                Catalogue.Priority priority = priorities.get(i.getPriorityId());
                return new Card(IssueKey.format(projectKey, i.getNumber()), i.getSummary(), type.name(), type.level(),
                        i.getStatusId(), priority.name(), priority.color(),
                        i.getAssigneeId() == null ? null : users.get(i.getAssigneeId()),
                        i.getParentId() == null ? null : epics.get(i.getParentId()),
                        List.of(i.getLabels()), i.getVersion());
            }).toList()));
        }
        return result;
    }

    /** The epic above each parent: the parent itself if it is an epic, else its own parent (for sub-tasks). */
    private Map<UUID, Epic> epics(Set<UUID> parentIds, Map<UUID, Catalogue.IssueType> types, String projectKey) {
        if (parentIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, IssueRecord> parents = dsl.selectFrom(ISSUE).where(ISSUE.ID.in(parentIds)).fetchMap(ISSUE.ID);
        Set<UUID> grandparentIds = new HashSet<>();
        parents.values().forEach(p -> {
            if (types.get(p.getIssueTypeId()).level() == 0 && p.getParentId() != null) {
                grandparentIds.add(p.getParentId());
            }
        });
        Map<UUID, IssueRecord> grandparents = grandparentIds.isEmpty() ? Map.of()
                : dsl.selectFrom(ISSUE).where(ISSUE.ID.in(grandparentIds)).fetchMap(ISSUE.ID);
        Map<UUID, Epic> epics = new HashMap<>();
        parents.forEach((id, parent) -> {
            IssueRecord epic = types.get(parent.getIssueTypeId()).level() == 1 ? parent
                    : parent.getParentId() == null ? null : grandparents.get(parent.getParentId());
            if (epic != null && epic.getDeletedAt() == null) {
                epics.put(id, new Epic(IssueKey.format(projectKey, epic.getNumber()), epic.getSummary()));
            }
        });
        return epics;
    }

    private Condition where(CurrentUser user, String jql, Set<UUID> browsable) {
        if (jql.isBlank()) {
            return DSL.trueCondition();
        }
        Jql.Query query = JqlParser.parse(jql);
        if (!query.orderBy().isEmpty()) {
            throw new JqlException("Boards are ordered by rank: remove ORDER BY",
                    query.orderBy().getFirst().field().position());
        }
        return compiler.compile(query, user, browsable).where();
    }

    private Set<UUID> browsable(CurrentUser user) {
        return permissions.projectsWith(user, Permission.BROWSE_PROJECTS);
    }
}
