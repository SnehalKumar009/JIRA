package dev.tracker.access.internal;

import static dev.tracker.jooq.Tables.PERMISSION_GRANT;
import static dev.tracker.jooq.Tables.PROJECT_PERMISSION_SCHEME;
import static dev.tracker.jooq.Tables.ROLE_ACTOR;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import dev.tracker.access.Permission;
import dev.tracker.access.Permissions;
import dev.tracker.identity.CurrentUser;
import dev.tracker.identity.UserDirectory;
import dev.tracker.identity.UserGroupsChanged;
import java.time.Duration;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Resolves permissions from the database and caches the result per user and project. Any change
 * to role membership or to a user's groups clears the whole cache after it commits — cheap at this
 * scale, and never stale. The expiry is only a backstop.
 */
@Component
class JooqPermissions implements Permissions {

    private record Key(UUID userId, UUID projectId, boolean admin) {}

    private final DSLContext dsl;
    private final UserDirectory directory;
    private final Cache<Key, Set<Permission>> cache = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofMinutes(5))
            .maximumSize(50_000)
            .build();

    JooqPermissions(DSLContext dsl, UserDirectory directory) {
        this.dsl = dsl;
        this.directory = directory;
    }

    @Override
    public Set<Permission> of(CurrentUser user, UUID projectId) {
        return cache.get(new Key(user.userId(), projectId, user.admin()), this::load);
    }

    @Override
    public boolean userHas(UUID userId, UUID projectId, Permission permission) {
        return cache.get(new Key(userId, projectId, false), this::load).contains(permission);
    }

    @Override
    public Set<UUID> roleIdsOf(UUID userId, UUID projectId) {
        return Set.copyOf(dsl.selectDistinct(ROLE_ACTOR.ROLE_ID)
                .from(ROLE_ACTOR)
                .where(ROLE_ACTOR.PROJECT_ID.eq(projectId))
                .and(actorIs(userId))
                .fetch(ROLE_ACTOR.ROLE_ID));
    }

    @Override
    public Set<UUID> projectsWith(CurrentUser user, Permission permission) {
        Set<UUID> projects = new HashSet<>(dsl.selectDistinct(PROJECT_PERMISSION_SCHEME.PROJECT_ID)
                .from(PROJECT_PERMISSION_SCHEME)
                .join(PERMISSION_GRANT).on(PERMISSION_GRANT.SCHEME_ID.eq(PROJECT_PERMISSION_SCHEME.SCHEME_ID))
                .join(ROLE_ACTOR).on(ROLE_ACTOR.PROJECT_ID.eq(PROJECT_PERMISSION_SCHEME.PROJECT_ID)
                        .and(ROLE_ACTOR.ROLE_ID.eq(PERMISSION_GRANT.ROLE_ID)))
                .where(PERMISSION_GRANT.PERMISSION.eq(permission.name()))
                .and(actorIs(user.userId()))
                .fetch(PROJECT_PERMISSION_SCHEME.PROJECT_ID));
        if (user.admin() && permission == Permission.ADMINISTER_PROJECTS) {
            projects.addAll(dsl.select(PROJECT_PERMISSION_SCHEME.PROJECT_ID)
                    .from(PROJECT_PERMISSION_SCHEME)
                    .fetch(PROJECT_PERMISSION_SCHEME.PROJECT_ID));
        }
        return projects;
    }

    private Set<Permission> load(Key key) {
        Set<Permission> permissions = EnumSet.noneOf(Permission.class);
        dsl.selectDistinct(PERMISSION_GRANT.PERMISSION)
                .from(PROJECT_PERMISSION_SCHEME)
                .join(PERMISSION_GRANT).on(PERMISSION_GRANT.SCHEME_ID.eq(PROJECT_PERMISSION_SCHEME.SCHEME_ID))
                .join(ROLE_ACTOR).on(ROLE_ACTOR.PROJECT_ID.eq(PROJECT_PERMISSION_SCHEME.PROJECT_ID)
                        .and(ROLE_ACTOR.ROLE_ID.eq(PERMISSION_GRANT.ROLE_ID)))
                .where(PROJECT_PERMISSION_SCHEME.PROJECT_ID.eq(key.projectId()))
                .and(actorIs(key.userId()))
                .fetch(PERMISSION_GRANT.PERMISSION)
                .forEach(name -> permissions.add(Permission.valueOf(name)));
        // Tracker administrators can always fix a project's settings and people — but reading its
        // content still needs a role (decision M2-2).
        if (key.admin()) {
            permissions.add(Permission.ADMINISTER_PROJECTS);
        }
        return Set.copyOf(permissions);
    }

    /** The user directly, or any group the user belongs to. */
    private Condition actorIs(UUID userId) {
        List<UUID> groups = directory.groupIdsOf(userId);
        Condition direct = ROLE_ACTOR.USER_ID.eq(userId);
        return groups.isEmpty() ? direct : direct.or(ROLE_ACTOR.GROUP_ID.in(groups));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    void on(UserGroupsChanged event) {
        cache.invalidateAll();
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    void on(PermissionsChanged event) {
        cache.invalidateAll();
    }
}
