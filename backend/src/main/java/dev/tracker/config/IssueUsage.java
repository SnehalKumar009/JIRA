package dev.tracker.config;

import java.util.Collection;
import java.util.UUID;

/**
 * Asked before configuration changes that would strand existing issues — switching a project's
 * schemes, or removing issue types from a scheme in use. Implemented by the issue module.
 */
public interface IssueUsage {

    boolean hasIssues(UUID projectId);

    boolean hasIssuesOfTypes(Collection<UUID> projectIds, Collection<UUID> issueTypeIds);
}
