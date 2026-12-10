package dev.tracker.issue.internal;

import static dev.tracker.jooq.Tables.ISSUE;

import dev.tracker.access.Permission;
import dev.tracker.identity.CurrentUser;
import dev.tracker.jooq.tables.records.IssueRecord;
import java.util.UUID;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.SortField;
import org.jooq.impl.DSL;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Moves an issue in the global rank order (D9): it lands between two neighbours, and only its own
 * row changes. Rank writes and rebalancing share one database lock, so a rebalance never interleaves
 * with a move.
 */
@Service
class RankService {

    /** Key of the transaction-scoped advisory lock that serialises rank changes. */
    static final long RANK_LOCK = 0x7261_6e6bL; // "rank"

    private final DSLContext dsl;
    private final IssueAccess access;

    RankService(DSLContext dsl, IssueAccess access) {
        this.dsl = dsl;
        this.access = access;
    }

    /**
     * Places the issue directly after {@code afterKey} and before {@code beforeKey}; at least one is
     * needed. Neighbours may be any issues the caller can see.
     */
    @Transactional
    void rank(CurrentUser user, String key, @Nullable String afterKey, @Nullable String beforeKey) {
        if (afterKey == null && beforeKey == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Give afterKey, beforeKey or both");
        }
        lock(dsl);
        IssueRecord issue = access.load(user, key, true).requireActiveProject()
                .require(Permission.EDIT_ISSUES, "rank issues").issue();
        String after = afterKey == null ? null : access.load(user, afterKey, false).issue().getRank();
        String before = beforeKey == null ? null : access.load(user, beforeKey, false).issue().getRank();
        // With one neighbour given, the other side is the next issue in the global order (whatever its
        // project or status), so ranks stay distinct.
        if (before == null) {
            before = neighbour(ISSUE.RANK.gt(after), ISSUE.RANK.asc(), issue.getId());
        } else if (after == null) {
            after = neighbour(ISSUE.RANK.lt(before), ISSUE.RANK.desc(), issue.getId());
        }
        if (after != null && before != null && after.compareTo(before) >= 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    afterKey + " is no longer directly above " + beforeKey + "; reload the board");
        }
        dsl.update(ISSUE)
                .set(ISSUE.RANK, LexoRank.between(after, before))
                .where(ISSUE.ID.eq(issue.getId()))
                .execute();
    }

    private @Nullable String neighbour(Condition side, SortField<String> order, UUID except) {
        return dsl.select(ISSUE.RANK).from(ISSUE).where(side).and(ISSUE.ID.ne(except))
                .orderBy(order).limit(1).fetchOne(ISSUE.RANK);
    }

    /**
     * The rank for a new issue: after every other issue (bottom of the backlog, as in Jira). Takes the
     * rank lock, so concurrent creations get distinct ranks; it is held until the creating commit.
     */
    String last() {
        lock(dsl);
        String max = dsl.select(DSL.max(ISSUE.RANK)).from(ISSUE).fetchSingle().value1();
        return LexoRank.after(max);
    }

    static void lock(DSLContext dsl) {
        dsl.execute("SELECT pg_advisory_xact_lock(?)", RANK_LOCK);
    }
}
