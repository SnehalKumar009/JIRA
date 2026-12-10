package dev.tracker.issue.internal;

import static dev.tracker.jooq.Tables.ISSUE;

import dev.tracker.access.Permission;
import dev.tracker.access.Permissions;
import dev.tracker.identity.CurrentUser;
import dev.tracker.jooq.tables.records.IssueRecord;
import dev.tracker.project.ProjectDirectory;
import dev.tracker.project.ProjectRef;
import java.util.Set;
import org.jooq.DSLContext;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * Finds an issue by key, if the caller may see it. Issues in projects the caller can't browse are
 * reported as not found, like projects (ADR-0026). Tracker administrators without a role don't see
 * issues (decision M2-2).
 */
@Component
class IssueAccess {

    private final DSLContext dsl;
    private final ProjectDirectory projects;
    private final Permissions permissions;

    IssueAccess(DSLContext dsl, ProjectDirectory projects, Permissions permissions) {
        this.dsl = dsl;
        this.projects = projects;
        this.permissions = permissions;
    }

    record Loaded(IssueRecord issue, ProjectRef project, Set<Permission> permissions) {

        boolean can(Permission permission) {
            return permissions.contains(permission);
        }

        String key() {
            return IssueKey.format(project.key(), issue.getNumber());
        }

        Loaded require(Permission permission, String what) {
            if (!can(permission)) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You can't " + what + " in this project");
            }
            return this;
        }

        Loaded requireActiveProject() {
            if (project.archived()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "The project is archived; its issues are read-only");
            }
            return this;
        }
    }

    record Project(ProjectRef project, Set<Permission> permissions) {}

    Project project(CurrentUser user, String projectKey) {
        ProjectRef project = projects.byKey(projectKey)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No such project"));
        Set<Permission> granted = permissions.of(user, project.id());
        if (!granted.contains(Permission.BROWSE_PROJECTS)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No such project");
        }
        return new Project(project, granted);
    }

    /** @param forUpdate lock the row for the rest of the transaction (edits, transitions) */
    Loaded load(CurrentUser user, String key, boolean forUpdate) {
        return load(user, key, forUpdate, false);
    }

    /** A deleted issue, for its project's Administrators (restore). */
    Loaded loadDeleted(CurrentUser user, String key) {
        Loaded loaded = load(user, key, true, true);
        loaded.require(Permission.ADMINISTER_PROJECTS, "restore issues");
        return loaded;
    }

    private Loaded load(CurrentUser user, String key, boolean forUpdate, boolean deleted) {
        IssueKey parsed = IssueKey.parse(key);
        Project project = project(user, parsed.projectKey());
        var query = dsl.selectFrom(ISSUE)
                .where(ISSUE.PROJECT_ID.eq(project.project().id()))
                .and(ISSUE.NUMBER.eq(parsed.number()))
                .and(deleted ? ISSUE.DELETED_AT.isNotNull() : ISSUE.DELETED_AT.isNull());
        IssueRecord issue = (forUpdate ? query.forUpdate().fetchOptional() : query.fetchOptional())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No such issue"));
        return new Loaded(issue, project.project(), project.permissions());
    }

    static void requireVersion(IssueRecord issue, int version) {
        if (issue.getVersion() != version) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "The issue was changed by someone else since you loaded it; reload and try again");
        }
    }
}
