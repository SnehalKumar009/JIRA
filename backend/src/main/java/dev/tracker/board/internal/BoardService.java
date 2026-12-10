package dev.tracker.board.internal;

import dev.tracker.access.Permission;
import dev.tracker.access.Permissions;
import dev.tracker.audit.AuditLog;
import dev.tracker.audit.AuditRecord;
import dev.tracker.config.Catalogue;
import dev.tracker.config.Catalogues;
import dev.tracker.config.ProjectConfiguration;
import dev.tracker.config.StatusCategory;
import dev.tracker.identity.CurrentUser;
import dev.tracker.issue.BoardCards;
import dev.tracker.jooq.tables.records.BoardRecord;
import dev.tracker.project.ProjectDirectory;
import dev.tracker.project.ProjectRef;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Project boards (decision M6-1): anyone who can browse the project sees its boards; its
 * Administrators configure them. Every project has at least one board (decision M6-2).
 */
@Service
class BoardService {

    static final Set<String> SWIMLANES = Set.of("none", "assignee", "epic");
    static final int MAX_COLUMNS = 12;
    static final int MAX_QUICK_FILTERS = 10;
    static final int MAX_CARDS_PER_COLUMN = 200;

    private final BoardStore store;
    private final ProjectDirectory projects;
    private final Permissions permissions;
    private final ProjectConfiguration configuration;
    private final Catalogues catalogues;
    private final BoardCards cards;
    private final AuditLog audit;

    BoardService(BoardStore store, ProjectDirectory projects, Permissions permissions, ProjectConfiguration configuration,
            Catalogues catalogues, BoardCards cards, AuditLog audit) {
        this.store = store;
        this.projects = projects;
        this.permissions = permissions;
        this.configuration = configuration;
        this.catalogues = catalogues;
        this.cards = cards;
        this.audit = audit;
    }

    record BoardSummary(UUID id, String name) {}

    record StatusRef(UUID id, String name, StatusCategory category) {}

    record BoardView(UUID id, UUID projectId, String projectKey, String name, String jql, String swimlanes,
            List<BoardStore.Column> columns, List<BoardStore.QuickFilter> quickFilters, int version,
            boolean canConfigure, List<StatusRef> unmappedStatuses) {}

    record ColumnCards(UUID columnId, long total, List<BoardCards.Card> cards) {}

    // ---- Reading -----------------------------------------------------------------------------------

    List<BoardSummary> list(CurrentUser user, String projectKey) {
        ProjectRef project = visibleProject(user, projectKey);
        return store.ofProject(project.id()).stream().map(b -> new BoardSummary(b.getId(), b.getName())).toList();
    }

    BoardView get(CurrentUser user, UUID boardId) {
        BoardRecord board = visibleBoard(user, boardId);
        return view(user, store.config(board));
    }

    List<ColumnCards> cards(CurrentUser user, UUID boardId, List<UUID> quickFilterIds, int perColumn) {
        BoardStore.Config config = store.config(visibleBoard(user, boardId));
        Map<UUID, String> quickFilters = config.quickFilters().stream()
                .collect(Collectors.toMap(BoardStore.QuickFilter::id, BoardStore.QuickFilter::jql));
        List<String> active = new ArrayList<>();
        for (UUID id : quickFilterIds) {
            String jql = quickFilters.get(id);
            if (jql == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "No such quick filter on this board");
            }
            active.add(jql);
        }
        List<BoardCards.Column> columns = cards.cards(user, config.board().getProjectId(), config.board().getJql(), active,
                config.columns().stream().map(c -> (Set<UUID>) new HashSet<>(c.statusIds())).toList(),
                Math.min(perColumn, MAX_CARDS_PER_COLUMN));
        List<ColumnCards> result = new ArrayList<>();
        for (int i = 0; i < columns.size(); i++) {
            result.add(new ColumnCards(config.columns().get(i).id(), columns.get(i).total(), columns.get(i).cards()));
        }
        return result;
    }

    // ---- Changing ----------------------------------------------------------------------------------

    @Transactional
    BoardView create(CurrentUser user, String projectKey, String name) {
        ProjectRef project = administrableProject(user, projectKey);
        UUID id = createDefault(project.id(), name);
        audit.record(AuditRecord.success(user.auditActor(), "board.create").target("board", id)
                .details(Map.of("projectId", project.id().toString(), "name", name.strip())));
        return get(user, id);
    }

    /**
     * A board with one column per status of the project's workflows, ordered To Do → In Progress →
     * Done and then as the workflows list them.
     */
    @Transactional
    UUID createDefault(UUID projectId, String name) {
        Map<UUID, Catalogue.Status> statuses = statuses();
        LinkedHashSet<UUID> inWorkflows = new LinkedHashSet<>();
        configuration.of(projectId).issueTypes().forEach(t -> inWorkflows.addAll(t.workflow().definition().statuses()));
        List<UUID> ordered = inWorkflows.stream()
                .sorted(Comparator.comparing(id -> statuses.get(id).category().ordinal()))
                .toList();
        UUID id;
        try {
            id = store.insert(projectId, name.strip());
        } catch (DuplicateKeyException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This project already has a board named " + name.strip());
        }
        store.replaceLayout(id, ordered.stream()
                .map(s -> new BoardStore.Column(null, statuses.get(s).name(), List.of(s), null, null))
                .toList(), List.of());
        return id;
    }

    @Transactional
    BoardView update(CurrentUser user, UUID boardId, int version, String name, String jql, String swimlanes,
            List<BoardStore.Column> columns, List<BoardStore.QuickFilter> quickFilters) {
        BoardRecord board = configurableBoard(user, boardId);
        validate(user, jql, swimlanes, columns, quickFilters);
        try {
            if (!store.update(boardId, version, name.strip(), jql.strip(), swimlanes)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "The board was changed by someone else since you loaded it; reload and try again");
            }
        } catch (DuplicateKeyException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This project already has a board named " + name.strip());
        }
        store.replaceLayout(boardId, columns, quickFilters);
        audit.record(AuditRecord.success(user.auditActor(), "board.update").target("board", boardId)
                .details(Map.of("projectId", board.getProjectId().toString(), "columns", columns.size())));
        return get(user, boardId);
    }

    @Transactional
    void delete(CurrentUser user, UUID boardId) {
        BoardRecord board = configurableBoard(user, boardId);
        if (store.count(board.getProjectId()) <= 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A project keeps at least one board");
        }
        store.delete(boardId);
        audit.record(AuditRecord.success(user.auditActor(), "board.delete").target("board", boardId)
                .details(Map.of("projectId", board.getProjectId().toString(), "name", board.getName())));
    }

    private void validate(CurrentUser user, String jql, String swimlanes, List<BoardStore.Column> columns,
            List<BoardStore.QuickFilter> quickFilters) {
        List<String> problems = new ArrayList<>();
        if (!SWIMLANES.contains(swimlanes)) {
            problems.add("Swimlanes are " + SWIMLANES);
        }
        if (columns.isEmpty() || columns.size() > MAX_COLUMNS) {
            problems.add("A board has 1–" + MAX_COLUMNS + " columns");
        }
        if (quickFilters.size() > MAX_QUICK_FILTERS) {
            problems.add("At most " + MAX_QUICK_FILTERS + " quick filters");
        }
        Map<UUID, Catalogue.Status> statuses = statuses();
        Set<UUID> mapped = new HashSet<>();
        for (BoardStore.Column c : columns) {
            if (c.name().isBlank() || c.name().strip().length() > 40) {
                problems.add("Column names are 1–40 characters");
            }
            for (UUID status : c.statusIds()) {
                if (!statuses.containsKey(status)) {
                    problems.add("Unknown status " + status);
                } else if (!mapped.add(status)) {
                    // Invariant 7.
                    problems.add("Status " + statuses.get(status).name() + " is in more than one column");
                }
            }
            if (c.wipMin() != null && c.wipMin() < 0 || c.wipMax() != null && c.wipMax() < 1
                    || c.wipMin() != null && c.wipMax() != null && c.wipMin() > c.wipMax()) {
                problems.add("Column " + c.name() + ": WIP minimum must be ≥ 0, maximum ≥ 1, and minimum ≤ maximum");
            }
        }
        if (!problems.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid board: " + String.join("; ", problems));
        }
        cards.validate(user, jql);
        for (BoardStore.QuickFilter q : quickFilters) {
            if (q.name().isBlank() || q.name().strip().length() > 40) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Quick filter names are 1–40 characters");
            }
            if (q.jql().isBlank()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Quick filter " + q.name() + " needs JQL");
            }
            cards.validate(user, q.jql());
        }
    }

    // ---- Access ------------------------------------------------------------------------------------

    private BoardView view(CurrentUser user, BoardStore.Config config) {
        BoardRecord board = config.board();
        ProjectRef project = projects.byId(board.getProjectId()).orElseThrow();
        Map<UUID, Catalogue.Status> statuses = statuses();
        Set<UUID> mapped = new HashSet<>();
        config.columns().forEach(c -> mapped.addAll(c.statusIds()));
        LinkedHashSet<UUID> inWorkflows = new LinkedHashSet<>();
        configuration.of(project.id()).issueTypes().forEach(t -> inWorkflows.addAll(t.workflow().definition().statuses()));
        List<StatusRef> unmapped = inWorkflows.stream().filter(id -> !mapped.contains(id))
                .map(id -> new StatusRef(id, statuses.get(id).name(), statuses.get(id).category())).toList();
        boolean canConfigure = permissions.has(user, project.id(), Permission.ADMINISTER_PROJECTS) && !project.archived();
        return new BoardView(board.getId(), project.id(), project.key(), board.getName(), board.getJql(),
                board.getSwimlanes(), config.columns(), config.quickFilters(), board.getVersion(), canConfigure, unmapped);
    }

    private ProjectRef visibleProject(CurrentUser user, String projectKey) {
        ProjectRef project = projects.byKey(projectKey).orElseThrow(BoardService::noProject);
        if (!permissions.has(user, project.id(), Permission.BROWSE_PROJECTS)) {
            throw noProject();
        }
        return project;
    }

    private ProjectRef administrableProject(CurrentUser user, String projectKey) {
        ProjectRef project = projects.byKey(projectKey).orElseThrow(BoardService::noProject);
        if (!permissions.has(user, project.id(), Permission.ADMINISTER_PROJECTS)) {
            throw permissions.has(user, project.id(), Permission.BROWSE_PROJECTS)
                    ? new ResponseStatusException(HttpStatus.FORBIDDEN, "You can't configure boards in this project")
                    : noProject();
        }
        if (project.archived()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The project is archived");
        }
        return project;
    }

    /** Boards of projects the caller can't browse are reported as not found. */
    private BoardRecord visibleBoard(CurrentUser user, UUID boardId) {
        BoardRecord board = store.find(boardId).orElseThrow(BoardService::noBoard);
        if (!permissions.has(user, board.getProjectId(), Permission.BROWSE_PROJECTS)) {
            throw noBoard();
        }
        return board;
    }

    private BoardRecord configurableBoard(CurrentUser user, UUID boardId) {
        BoardRecord board = store.find(boardId).orElseThrow(BoardService::noBoard);
        ProjectRef project = projects.byId(board.getProjectId()).orElseThrow();
        administrableProject(user, project.key());
        return board;
    }

    private Map<UUID, Catalogue.Status> statuses() {
        return catalogues.statuses().stream().collect(Collectors.toMap(Catalogue.Status::id, Function.identity()));
    }

    private static ResponseStatusException noProject() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "No such project");
    }

    private static ResponseStatusException noBoard() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "No such board");
    }
}
