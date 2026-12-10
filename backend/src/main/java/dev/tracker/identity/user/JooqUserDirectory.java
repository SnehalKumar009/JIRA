package dev.tracker.identity.user;

import static dev.tracker.jooq.Tables.APP_GROUP;
import static dev.tracker.jooq.Tables.APP_USER;
import static dev.tracker.jooq.Tables.GROUP_MEMBERSHIP;

import dev.tracker.identity.GroupRef;
import dev.tracker.identity.UserDirectory;
import dev.tracker.identity.UserRef;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
class JooqUserDirectory implements UserDirectory {

    private static final int MAX_GROUP_NAME = 200;

    private final DSLContext dsl;

    JooqUserDirectory(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    public Optional<UserRef> findUser(UUID userId) {
        return Optional.ofNullable(usersById(List.of(userId)).get(userId));
    }

    @Override
    public Optional<UserRef> findByUsername(String username) {
        return dsl.select(APP_USER.ID, APP_USER.USERNAME, APP_USER.DISPLAY_NAME, APP_USER.ACTIVE)
                .from(APP_USER)
                .where(DSL.lower(APP_USER.USERNAME).eq(username.strip().toLowerCase()))
                .fetchOptional(r -> new UserRef(r.value1(), r.value2(), r.value3(), r.value4()));
    }

    @Override
    public Map<UUID, UserRef> usersById(Collection<UUID> userIds) {
        if (userIds.isEmpty()) {
            return Map.of();
        }
        return dsl.select(APP_USER.ID, APP_USER.USERNAME, APP_USER.DISPLAY_NAME, APP_USER.ACTIVE)
                .from(APP_USER)
                .where(APP_USER.ID.in(userIds))
                .fetchMap(APP_USER.ID, r -> new UserRef(r.value1(), r.value2(), r.value3(), r.value4()));
    }

    @Override
    public List<UserRef> searchUsers(String query, int limit) {
        String pattern = "%" + escapeLike(query.strip().toLowerCase()) + "%";
        return dsl.select(APP_USER.ID, APP_USER.USERNAME, APP_USER.DISPLAY_NAME, APP_USER.ACTIVE)
                .from(APP_USER)
                .where(APP_USER.ACTIVE)
                .and(DSL.lower(APP_USER.USERNAME).like(pattern, '\\')
                        .or(DSL.lower(APP_USER.DISPLAY_NAME).like(pattern, '\\')))
                .orderBy(DSL.lower(APP_USER.USERNAME))
                .limit(limit)
                .fetch(r -> new UserRef(r.value1(), r.value2(), r.value3(), r.value4()));
    }

    @Override
    public List<UUID> groupIdsOf(UUID userId) {
        return dsl.select(GROUP_MEMBERSHIP.GROUP_ID)
                .from(GROUP_MEMBERSHIP)
                .where(GROUP_MEMBERSHIP.USER_ID.eq(userId))
                .fetch(GROUP_MEMBERSHIP.GROUP_ID);
    }

    @Override
    public List<String> groupNamesOf(UUID userId) {
        return dsl.select(APP_GROUP.NAME)
                .from(GROUP_MEMBERSHIP)
                .join(APP_GROUP).on(APP_GROUP.ID.eq(GROUP_MEMBERSHIP.GROUP_ID))
                .where(GROUP_MEMBERSHIP.USER_ID.eq(userId))
                .fetch(APP_GROUP.NAME);
    }

    @Override
    public Map<UUID, GroupRef> groupsById(Collection<UUID> groupIds) {
        if (groupIds.isEmpty()) {
            return Map.of();
        }
        return dsl.select(APP_GROUP.ID, APP_GROUP.NAME)
                .from(APP_GROUP)
                .where(APP_GROUP.ID.in(groupIds))
                .fetchMap(APP_GROUP.ID, r -> new GroupRef(r.value1(), r.value2()));
    }

    @Override
    public List<GroupRef> searchGroups(String query, int limit) {
        String pattern = "%" + escapeLike(query.strip().toLowerCase()) + "%";
        return dsl.select(APP_GROUP.ID, APP_GROUP.NAME)
                .from(APP_GROUP)
                .where(DSL.lower(APP_GROUP.NAME).like(pattern, '\\'))
                .orderBy(APP_GROUP.NAME)
                .limit(limit)
                .fetch(r -> new GroupRef(r.value1(), r.value2()));
    }

    @Override
    public GroupRef ensureGroup(String name) {
        String trimmed = name.strip();
        if (trimmed.isEmpty() || trimmed.length() > MAX_GROUP_NAME) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Group name must be 1–" + MAX_GROUP_NAME + " characters");
        }
        dsl.insertInto(APP_GROUP, APP_GROUP.NAME).values(trimmed).onConflictDoNothing().execute();
        return dsl.select(APP_GROUP.ID, APP_GROUP.NAME)
                .from(APP_GROUP)
                .where(APP_GROUP.NAME.eq(trimmed))
                .fetchSingle(r -> new GroupRef(r.value1(), r.value2()));
    }

    private static String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
