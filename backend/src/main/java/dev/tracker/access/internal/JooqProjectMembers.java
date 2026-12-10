package dev.tracker.access.internal;

import static dev.tracker.jooq.Tables.PROJECT_PERMISSION_SCHEME;
import static dev.tracker.jooq.Tables.PROJECT_ROLE;
import static dev.tracker.jooq.Tables.ROLE_ACTOR;

import dev.tracker.access.ProjectMembers;
import dev.tracker.access.ProjectRole;
import dev.tracker.audit.AuditActor;
import dev.tracker.audit.AuditLog;
import dev.tracker.audit.AuditRecord;
import dev.tracker.identity.CurrentUser;
import dev.tracker.identity.GroupRef;
import dev.tracker.identity.UserDirectory;
import dev.tracker.identity.UserRef;
import dev.tracker.jooq.tables.records.RoleActorRecord;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Component
class JooqProjectMembers implements ProjectMembers {

    static final UUID DEFAULT_SCHEME = UUID.fromString("00000000-0000-0000-0000-00000000b001");

    private final DSLContext dsl;
    private final UserDirectory directory;
    private final AuditLog audit;
    private final ApplicationEventPublisher events;

    JooqProjectMembers(DSLContext dsl, UserDirectory directory, AuditLog audit, ApplicationEventPublisher events) {
        this.dsl = dsl;
        this.directory = directory;
        this.audit = audit;
        this.events = events;
    }

    @Override
    @Transactional
    public void initializeProject(UUID projectId, UUID creatorUserId) {
        dsl.insertInto(PROJECT_PERMISSION_SCHEME)
                .set(PROJECT_PERMISSION_SCHEME.PROJECT_ID, projectId)
                .set(PROJECT_PERMISSION_SCHEME.SCHEME_ID, DEFAULT_SCHEME)
                .execute();
        dsl.insertInto(ROLE_ACTOR)
                .set(ROLE_ACTOR.PROJECT_ID, projectId)
                .set(ROLE_ACTOR.ROLE_ID, ProjectRole.ADMINISTRATOR)
                .set(ROLE_ACTOR.USER_ID, creatorUserId)
                .execute();
        events.publishEvent(new PermissionsChanged());
    }

    @Override
    public List<ProjectRole> roles() {
        return dsl.selectFrom(PROJECT_ROLE)
                .orderBy(PROJECT_ROLE.POSITION)
                .fetch(r -> new ProjectRole(r.getId(), r.getName(), r.getDescription()));
    }

    @Override
    public List<RoleMembers> members(UUID projectId) {
        List<RoleActorRecord> rows = dsl.selectFrom(ROLE_ACTOR)
                .where(ROLE_ACTOR.PROJECT_ID.eq(projectId))
                .orderBy(ROLE_ACTOR.CREATED_AT)
                .fetch();
        Map<UUID, UserRef> users = directory.usersById(rows.stream()
                .map(RoleActorRecord::getUserId).filter(id -> id != null).toList());
        Map<UUID, GroupRef> groups = directory.groupsById(rows.stream()
                .map(RoleActorRecord::getGroupId).filter(id -> id != null).toList());

        Map<UUID, List<Actor>> byRole = new LinkedHashMap<>();
        for (RoleActorRecord row : rows) {
            byRole.computeIfAbsent(row.getRoleId(), id -> new ArrayList<>()).add(toActor(row, users, groups));
        }
        return roles().stream()
                .map(role -> new RoleMembers(role, byRole.getOrDefault(role.id(), List.of())))
                .toList();
    }

    @Override
    @Transactional
    public Actor addUser(CurrentUser by, UUID projectId, UUID roleId, UUID userId) {
        requireRole(roleId);
        UserRef user = directory.findUser(userId)
                .filter(UserRef::active)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "No such active user"));
        RoleActorRecord row = insert(projectId, roleId, userId, null);
        record(by, "role.actor.add", projectId, roleId, "user", user.id());
        return new Actor(row.getId(), roleId, user, null);
    }

    @Override
    @Transactional
    public Actor addGroup(CurrentUser by, UUID projectId, UUID roleId, String groupName) {
        requireRole(roleId);
        GroupRef group = directory.ensureGroup(groupName);
        RoleActorRecord row = insert(projectId, roleId, null, group.id());
        record(by, "role.actor.add", projectId, roleId, "group", group.id());
        return new Actor(row.getId(), roleId, null, group);
    }

    @Override
    @Transactional
    public void removeActor(CurrentUser by, UUID projectId, UUID actorId) {
        lockProject(projectId);
        RoleActorRecord row = dsl.selectFrom(ROLE_ACTOR)
                .where(ROLE_ACTOR.ID.eq(actorId))
                .and(ROLE_ACTOR.PROJECT_ID.eq(projectId))
                .fetchOptional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No such member"));
        if (row.getRoleId().equals(ProjectRole.ADMINISTRATOR)) {
            int administrators = dsl.fetchCount(ROLE_ACTOR, ROLE_ACTOR.PROJECT_ID.eq(projectId)
                    .and(ROLE_ACTOR.ROLE_ID.eq(ProjectRole.ADMINISTRATOR)));
            if (administrators <= 1) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "A project needs at least one Administrator; add another before removing this one");
            }
        }
        row.delete();
        record(by, "role.actor.remove", projectId, row.getRoleId(),
                row.getUserId() != null ? "user" : "group",
                row.getUserId() != null ? row.getUserId() : row.getGroupId());
        events.publishEvent(new PermissionsChanged());
    }

    private RoleActorRecord insert(UUID projectId, UUID roleId, @Nullable UUID userId, @Nullable UUID groupId) {
        lockProject(projectId);
        try {
            RoleActorRecord row = dsl.insertInto(ROLE_ACTOR)
                    .set(ROLE_ACTOR.PROJECT_ID, projectId)
                    .set(ROLE_ACTOR.ROLE_ID, roleId)
                    .set(ROLE_ACTOR.USER_ID, userId)
                    .set(ROLE_ACTOR.GROUP_ID, groupId)
                    .returning()
                    .fetchSingle();
            events.publishEvent(new PermissionsChanged());
            return row;
        } catch (DuplicateKeyException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Already in this role");
        }
    }

    /** Serialises membership changes per project, so two removals can't both pass the last-admin check. */
    private void lockProject(UUID projectId) {
        dsl.selectFrom(PROJECT_PERMISSION_SCHEME)
                .where(PROJECT_PERMISSION_SCHEME.PROJECT_ID.eq(projectId))
                .forUpdate()
                .fetchOptional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No such project"));
    }

    private void requireRole(UUID roleId) {
        if (!dsl.fetchExists(PROJECT_ROLE, PROJECT_ROLE.ID.eq(roleId))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No such role");
        }
    }

    private void record(CurrentUser by, String action, UUID projectId, UUID roleId, String actorType, UUID actorId) {
        AuditActor actor = by.auditActor();
        audit.record(AuditRecord.success(actor, action)
                .target("project", projectId)
                .details(Map.of("roleId", roleId.toString(), "actorType", actorType, "actorId", actorId.toString())));
    }

    private static Actor toActor(RoleActorRecord row, Map<UUID, UserRef> users, Map<UUID, GroupRef> groups) {
        return new Actor(row.getId(), row.getRoleId(),
                row.getUserId() != null ? users.get(row.getUserId()) : null,
                row.getGroupId() != null ? groups.get(row.getGroupId()) : null);
    }
}
