package dev.tracker.access;

import dev.tracker.identity.CurrentUser;
import dev.tracker.identity.GroupRef;
import dev.tracker.identity.UserRef;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Who fills each role in a project. Callers check that the acting user may administer the
 * project; this API enforces the rules of the membership itself and audits every change.
 */
public interface ProjectMembers {

    /** Sets up a new project: the default permission scheme, and its creator as Administrator. */
    void initializeProject(UUID projectId, UUID creatorUserId);

    List<ProjectRole> roles();

    List<RoleMembers> members(UUID projectId);

    Actor addUser(CurrentUser by, UUID projectId, UUID roleId, UUID userId);

    Actor addGroup(CurrentUser by, UUID projectId, UUID roleId, String groupName);

    /** Refuses to remove the project's last Administrator. */
    void removeActor(CurrentUser by, UUID projectId, UUID actorId);

    record RoleMembers(ProjectRole role, List<Actor> actors) {}

    /** Exactly one of user and group is set. */
    record Actor(UUID id, UUID roleId, @Nullable UserRef user, @Nullable GroupRef group) {}
}
