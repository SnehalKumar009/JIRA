package dev.tracker.issue.internal;

import static dev.tracker.jooq.Tables.SAVED_FILTER;

import dev.tracker.identity.CurrentUser;
import dev.tracker.jooq.tables.records.SavedFilterRecord;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Saved JQL queries, private to their owner (MD3). A filter is validated when saved, but runs with
 * the permissions of whoever runs it — saving never widens access.
 */
@Service
class SavedFilterService {

    static final int MAX_PER_USER = 100;

    private final DSLContext dsl;
    private final IssueSearch search;

    SavedFilterService(DSLContext dsl, IssueSearch search) {
        this.dsl = dsl;
        this.search = search;
    }

    record FilterView(UUID id, String name, String jql, @Nullable String description, OffsetDateTime updatedAt) {}

    List<FilterView> mine(CurrentUser user) {
        return dsl.selectFrom(SAVED_FILTER)
                .where(SAVED_FILTER.OWNER_ID.eq(user.userId()))
                .orderBy(DSL.lower(SAVED_FILTER.NAME))
                .fetch(SavedFilterService::view);
    }

    FilterView get(CurrentUser user, UUID id) {
        return view(owned(user, id));
    }

    @Transactional
    FilterView create(CurrentUser user, String name, String jql, @Nullable String description) {
        if (dsl.fetchCount(SAVED_FILTER, SAVED_FILTER.OWNER_ID.eq(user.userId())) >= MAX_PER_USER) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "You have " + MAX_PER_USER + " filters; delete one first");
        }
        search.validate(user, jql);
        try {
            return view(dsl.insertInto(SAVED_FILTER)
                    .set(SAVED_FILTER.OWNER_ID, user.userId())
                    .set(SAVED_FILTER.NAME, name.strip())
                    .set(SAVED_FILTER.JQL, jql.strip())
                    .set(SAVED_FILTER.DESCRIPTION, description == null || description.isBlank() ? null : description.strip())
                    .returning()
                    .fetchSingle());
        } catch (DuplicateKeyException e) {
            throw nameTaken(name);
        }
    }

    @Transactional
    FilterView update(CurrentUser user, UUID id, String name, String jql, @Nullable String description) {
        owned(user, id);
        search.validate(user, jql);
        try {
            return view(dsl.update(SAVED_FILTER)
                    .set(SAVED_FILTER.NAME, name.strip())
                    .set(SAVED_FILTER.JQL, jql.strip())
                    .set(SAVED_FILTER.DESCRIPTION, description == null || description.isBlank() ? null : description.strip())
                    .set(SAVED_FILTER.UPDATED_AT, DSL.currentOffsetDateTime())
                    .where(SAVED_FILTER.ID.eq(id))
                    .returning()
                    .fetchSingle());
        } catch (DuplicateKeyException e) {
            throw nameTaken(name);
        }
    }

    @Transactional
    void delete(CurrentUser user, UUID id) {
        owned(user, id);
        dsl.deleteFrom(SAVED_FILTER).where(SAVED_FILTER.ID.eq(id)).execute();
    }

    /** Other people's filters are reported as not found: they are private. */
    private SavedFilterRecord owned(CurrentUser user, UUID id) {
        return dsl.fetchOptional(SAVED_FILTER, SAVED_FILTER.ID.eq(id).and(SAVED_FILTER.OWNER_ID.eq(user.userId())))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No such filter"));
    }

    private static FilterView view(SavedFilterRecord r) {
        return new FilterView(r.getId(), r.getName(), r.getJql(), r.getDescription(), r.getUpdatedAt());
    }

    private static ResponseStatusException nameTaken(String name) {
        return new ResponseStatusException(HttpStatus.CONFLICT, "You already have a filter named " + name.strip());
    }
}
