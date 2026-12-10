package dev.tracker.identity;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Read access to users and groups for other modules. */
public interface UserDirectory {

    Optional<UserRef> findUser(UUID userId);

    /** Exact username, ignoring case; deactivated users too (history and search refer to them). */
    Optional<UserRef> findByUsername(String username);

    Map<UUID, UserRef> usersById(Collection<UUID> userIds);

    /** Active users whose username or display name contains {@code query}, case-insensitive. */
    List<UserRef> searchUsers(String query, int limit);

    List<UUID> groupIdsOf(UUID userId);

    List<String> groupNamesOf(UUID userId);

    Map<UUID, GroupRef> groupsById(Collection<UUID> groupIds);

    List<GroupRef> searchGroups(String query, int limit);

    /**
     * The group with this name, created if no member has signed in yet — so access can be granted
     * to an IdP group before anyone from it has used the app. Names are matched exactly, as the
     * IdP sends them.
     */
    GroupRef ensureGroup(String name);
}
