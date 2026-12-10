package dev.tracker.issue;

import dev.tracker.identity.CurrentUser;
import dev.tracker.identity.UserRef;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Issues for a board, column by column, in rank order (D9). The same permission filter as search
 * applies: a board shows only issues the viewer can browse (ADR-0030).
 */
public interface BoardCards {

    /**
     * @param boardJql the board's own JQL; {@code quickFilters} are ANDed on top
     * @param columns each column's statuses
     * @param perColumn at most this many cards per column; totals are always exact
     */
    List<Column> cards(CurrentUser user, UUID projectId, String boardJql, List<String> quickFilters,
            List<Set<UUID>> columns, int perColumn);

    /** Checks JQL for use on a board: valid for this user, and without ORDER BY (boards order by rank). */
    void validate(CurrentUser user, String jql);

    record Column(long total, List<Card> cards) {}

    record Card(
            String key,
            String summary,
            String issueType,
            int issueTypeLevel,
            UUID statusId,
            String priority,
            String priorityColor,
            @Nullable UserRef assignee,
            @Nullable Epic epic,
            List<String> labels,
            int version) {}

    record Epic(String key, String summary) {}
}
