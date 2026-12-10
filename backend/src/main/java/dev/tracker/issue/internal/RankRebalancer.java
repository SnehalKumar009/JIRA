package dev.tracker.issue.internal;

import static dev.tracker.jooq.Tables.ISSUE;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.Query;
import org.jooq.impl.DSL;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Respaces every issue's rank evenly once some rank grows too long (D9): order is kept exactly,
 * and the gaps become wide again. At 100,000 issues it takes a few seconds; it holds the rank lock,
 * so moves made meanwhile simply wait.
 */
@Component
class RankRebalancer {

    private static final Logger log = LoggerFactory.getLogger(RankRebalancer.class);
    private static final int BATCH = 1_000;

    private final DSLContext dsl;
    private final TransactionTemplate transactions;

    RankRebalancer(DSLContext dsl, TransactionTemplate transactions) {
        this.dsl = dsl;
        this.transactions = transactions;
    }

    @Scheduled(fixedDelayString = "PT1M", initialDelayString = "PT1M")
    void rebalanceIfNeeded() {
        Integer longest = dsl.select(DSL.max(DSL.length(ISSUE.RANK))).from(ISSUE).fetchSingle().value1();
        if (longest != null && longest > LexoRank.MAX_LENGTH) {
            rebalance();
        }
    }

    /** @return how many issues were re-ranked */
    int rebalance() {
        Integer count = transactions.execute(status -> {
            RankService.lock(dsl);
            List<UUID> ids = dsl.select(ISSUE.ID).from(ISSUE).orderBy(ISSUE.RANK, ISSUE.ID).fetch(ISSUE.ID);
            List<Query> updates = new ArrayList<>(BATCH);
            for (int i = 0; i < ids.size(); i++) {
                updates.add(dsl.update(ISSUE)
                        .set(ISSUE.RANK, LexoRank.spaced(i, ids.size()))
                        .where(ISSUE.ID.eq(ids.get(i))));
                if (updates.size() == BATCH || i == ids.size() - 1) {
                    dsl.batch(updates).execute();
                    updates.clear();
                }
            }
            return ids.size();
        });
        log.info("Rebalanced the ranks of {} issues", count);
        return count == null ? 0 : count;
    }
}
