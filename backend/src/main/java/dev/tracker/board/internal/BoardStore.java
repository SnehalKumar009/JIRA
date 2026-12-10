package dev.tracker.board.internal;

import static dev.tracker.jooq.Tables.BOARD;
import static dev.tracker.jooq.Tables.BOARD_COLUMN;
import static dev.tracker.jooq.Tables.BOARD_COLUMN_STATUS;
import static dev.tracker.jooq.Tables.QUICK_FILTER;

import dev.tracker.jooq.tables.records.BoardRecord;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Reads and writes board configuration as rows. */
@Component
class BoardStore {

    private final DSLContext dsl;

    BoardStore(DSLContext dsl) {
        this.dsl = dsl;
    }

    record Column(@Nullable UUID id, String name, List<UUID> statusIds, @Nullable Integer wipMin, @Nullable Integer wipMax) {}

    record QuickFilter(@Nullable UUID id, String name, String jql) {}

    record Config(BoardRecord board, List<Column> columns, List<QuickFilter> quickFilters) {}

    Optional<BoardRecord> find(UUID id) {
        return dsl.fetchOptional(BOARD, BOARD.ID.eq(id));
    }

    List<BoardRecord> ofProject(UUID projectId) {
        return dsl.selectFrom(BOARD).where(BOARD.PROJECT_ID.eq(projectId)).orderBy(BOARD.CREATED_AT, BOARD.ID).fetch();
    }

    int count(UUID projectId) {
        return dsl.fetchCount(BOARD, BOARD.PROJECT_ID.eq(projectId));
    }

    List<UUID> projectsWithoutBoards(List<UUID> projectIds) {
        if (projectIds.isEmpty()) {
            return List.of();
        }
        List<UUID> withBoards = dsl.selectDistinct(BOARD.PROJECT_ID).from(BOARD).where(BOARD.PROJECT_ID.in(projectIds))
                .fetch(BOARD.PROJECT_ID);
        return projectIds.stream().filter(id -> !withBoards.contains(id)).toList();
    }

    Config config(BoardRecord board) {
        Map<UUID, List<UUID>> statuses = dsl.selectFrom(BOARD_COLUMN_STATUS)
                .where(BOARD_COLUMN_STATUS.BOARD_ID.eq(board.getId()))
                .fetchGroups(BOARD_COLUMN_STATUS.COLUMN_ID, BOARD_COLUMN_STATUS.STATUS_ID);
        List<Column> columns = dsl.selectFrom(BOARD_COLUMN)
                .where(BOARD_COLUMN.BOARD_ID.eq(board.getId()))
                .orderBy(BOARD_COLUMN.POSITION)
                .fetch(c -> new Column(c.getId(), c.getName(), statuses.getOrDefault(c.getId(), List.of()),
                        c.getWipMin(), c.getWipMax()));
        List<QuickFilter> filters = dsl.selectFrom(QUICK_FILTER)
                .where(QUICK_FILTER.BOARD_ID.eq(board.getId()))
                .orderBy(QUICK_FILTER.POSITION)
                .fetch(q -> new QuickFilter(q.getId(), q.getName(), q.getJql()));
        return new Config(board, columns, filters);
    }

    UUID insert(UUID projectId, String name) {
        return dsl.insertInto(BOARD)
                .set(BOARD.PROJECT_ID, projectId)
                .set(BOARD.NAME, name)
                .returningResult(BOARD.ID)
                .fetchSingle(BOARD.ID);
    }

    /** @return false if the version is stale */
    boolean update(UUID id, int version, String name, String jql, String swimlanes) {
        return dsl.update(BOARD)
                .set(BOARD.NAME, name)
                .set(BOARD.JQL, jql)
                .set(BOARD.SWIMLANES, swimlanes)
                .set(BOARD.VERSION, BOARD.VERSION.plus(1))
                .set(BOARD.UPDATED_AT, DSL.currentOffsetDateTime())
                .where(BOARD.ID.eq(id))
                .and(BOARD.VERSION.eq(version))
                .execute() == 1;
    }

    /** Replaces columns and quick filters wholesale; column IDs are kept when given. */
    void replaceLayout(UUID boardId, List<Column> columns, List<QuickFilter> quickFilters) {
        dsl.deleteFrom(BOARD_COLUMN_STATUS).where(BOARD_COLUMN_STATUS.BOARD_ID.eq(boardId)).execute();
        dsl.deleteFrom(BOARD_COLUMN).where(BOARD_COLUMN.BOARD_ID.eq(boardId)).execute();
        dsl.deleteFrom(QUICK_FILTER).where(QUICK_FILTER.BOARD_ID.eq(boardId)).execute();
        for (int i = 0; i < columns.size(); i++) {
            Column c = columns.get(i);
            UUID columnId = dsl.insertInto(BOARD_COLUMN)
                    .set(BOARD_COLUMN.ID, c.id() != null ? c.id() : UUID.randomUUID())
                    .set(BOARD_COLUMN.BOARD_ID, boardId)
                    .set(BOARD_COLUMN.NAME, c.name().strip())
                    .set(BOARD_COLUMN.POSITION, i + 1)
                    .set(BOARD_COLUMN.WIP_MIN, c.wipMin())
                    .set(BOARD_COLUMN.WIP_MAX, c.wipMax())
                    .returningResult(BOARD_COLUMN.ID)
                    .fetchSingle(BOARD_COLUMN.ID);
            for (UUID status : c.statusIds()) {
                dsl.insertInto(BOARD_COLUMN_STATUS)
                        .set(BOARD_COLUMN_STATUS.BOARD_ID, boardId)
                        .set(BOARD_COLUMN_STATUS.COLUMN_ID, columnId)
                        .set(BOARD_COLUMN_STATUS.STATUS_ID, status)
                        .execute();
            }
        }
        for (int i = 0; i < quickFilters.size(); i++) {
            QuickFilter q = quickFilters.get(i);
            dsl.insertInto(QUICK_FILTER)
                    .set(QUICK_FILTER.ID, q.id() != null ? q.id() : UUID.randomUUID())
                    .set(QUICK_FILTER.BOARD_ID, boardId)
                    .set(QUICK_FILTER.NAME, q.name().strip())
                    .set(QUICK_FILTER.JQL, q.jql().strip())
                    .set(QUICK_FILTER.POSITION, i + 1)
                    .execute();
        }
    }

    void delete(UUID id) {
        dsl.deleteFrom(BOARD).where(BOARD.ID.eq(id)).execute();
    }
}
