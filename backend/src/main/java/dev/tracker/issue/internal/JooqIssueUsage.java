package dev.tracker.issue.internal;

import static dev.tracker.jooq.Tables.ISSUE;
import static dev.tracker.jooq.Tables.ISSUE_COMPONENT;

import dev.tracker.config.IssueUsage;
import dev.tracker.project.ComponentUsage;
import java.util.Collection;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/**
 * Answers the project and config modules' "is this in use?" questions. Deleted issues count:
 * they can be restored, and must still make sense when they are.
 */
@Component
class JooqIssueUsage implements IssueUsage, ComponentUsage {

    private final DSLContext dsl;

    JooqIssueUsage(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    public boolean hasIssues(UUID projectId) {
        return dsl.fetchExists(ISSUE, ISSUE.PROJECT_ID.eq(projectId));
    }

    @Override
    public boolean hasIssuesOfTypes(Collection<UUID> projectIds, Collection<UUID> issueTypeIds) {
        return dsl.fetchExists(ISSUE, ISSUE.PROJECT_ID.in(projectIds).and(ISSUE.ISSUE_TYPE_ID.in(issueTypeIds)));
    }

    @Override
    public boolean inUse(UUID componentId) {
        return dsl.fetchExists(ISSUE_COMPONENT, ISSUE_COMPONENT.COMPONENT_ID.eq(componentId));
    }
}
