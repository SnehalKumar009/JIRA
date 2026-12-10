package dev.tracker.access;

import dev.tracker.identity.CurrentUser;
import java.util.Set;
import java.util.UUID;

/**
 * Answers "can this user do P in project X?" (D11). Resolution: the project's permission scheme →
 * the roles holding P → is the user in one of them for X, directly or through a group. Tracker
 * administrators additionally administer every project, without gaining any other permission.
 */
public interface Permissions {

    Set<Permission> of(CurrentUser user, UUID projectId);

    default boolean has(CurrentUser user, UUID projectId, Permission permission) {
        return of(user, projectId).contains(permission);
    }

    /**
     * Whether some other user — not the caller — holds a permission through their roles, e.g. "may
     * this person be assigned issues here?". Tracker-administrator status doesn't count.
     */
    boolean userHas(UUID userId, UUID projectId, Permission permission);

    /** The project roles the user fills in the project, directly or through groups. */
    Set<UUID> roleIdsOf(UUID userId, UUID projectId);

    /** Every project in which the user holds the permission — for lists and, later, search filters. */
    Set<UUID> projectsWith(CurrentUser user, Permission permission);
}
