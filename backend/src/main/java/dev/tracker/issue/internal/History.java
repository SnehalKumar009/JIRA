package dev.tracker.issue.internal;

import static dev.tracker.jooq.Tables.CHANGE_GROUP;
import static dev.tracker.jooq.Tables.CHANGE_ITEM;

import java.util.Objects;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Writes change history (D7): one group per action, one item per changed field, with raw values
 * and the display text of the moment. Always called inside the changing transaction (invariant 5).
 */
@Component
class History {

    private static final int MAX_DISPLAY = 255;

    private final DSLContext dsl;

    History(DSLContext dsl) {
        this.dsl = dsl;
    }

    final class Group {

        private final UUID id;
        private int items;

        private Group(UUID id) {
            this.id = id;
        }

        /** Records a field change; no-op if nothing changed. */
        Group item(String field, @Nullable Object oldValue, @Nullable String oldDisplay, @Nullable Object newValue,
                @Nullable String newDisplay) {
            String oldRaw = oldValue == null ? null : oldValue.toString();
            String newRaw = newValue == null ? null : newValue.toString();
            if (Objects.equals(oldRaw, newRaw) && Objects.equals(oldDisplay, newDisplay)) {
                return this;
            }
            dsl.insertInto(CHANGE_ITEM)
                    .set(CHANGE_ITEM.GROUP_ID, id)
                    .set(CHANGE_ITEM.FIELD, field)
                    .set(CHANGE_ITEM.OLD_VALUE, oldRaw)
                    .set(CHANGE_ITEM.OLD_DISPLAY, truncate(oldDisplay))
                    .set(CHANGE_ITEM.NEW_VALUE, newRaw)
                    .set(CHANGE_ITEM.NEW_DISPLAY, truncate(newDisplay))
                    .execute();
            items++;
            return this;
        }

        int items() {
            return items;
        }
    }

    Group start(UUID issueId, UUID authorId, String action) {
        UUID id = dsl.insertInto(CHANGE_GROUP)
                .set(CHANGE_GROUP.ISSUE_ID, issueId)
                .set(CHANGE_GROUP.AUTHOR_ID, authorId)
                .set(CHANGE_GROUP.ACTION, action)
                .returningResult(CHANGE_GROUP.ID)
                .fetchSingle(CHANGE_GROUP.ID);
        return new Group(id);
    }

    private static @Nullable String truncate(@Nullable String text) {
        return text == null || text.length() <= MAX_DISPLAY ? text : text.substring(0, MAX_DISPLAY - 1) + "…";
    }
}
