package dev.tracker.project.internal;

import dev.tracker.access.Permission;
import dev.tracker.access.Permissions;
import dev.tracker.access.ProjectMembers;
import dev.tracker.audit.AuditLog;
import dev.tracker.audit.AuditRecord;
import dev.tracker.config.ProjectConfiguration;
import dev.tracker.identity.CurrentUser;
import dev.tracker.identity.UserDirectory;
import dev.tracker.identity.UserRef;
import dev.tracker.jooq.tables.records.ProjectRecord;
import dev.tracker.project.ProjectCreated;
import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class ProjectService {

    /** Uppercase letter, then 1–9 uppercase letters, digits or underscores (Jira's rule). */
    static final Pattern KEY = Pattern.compile("[A-Z][A-Z0-9_]{1,9}");
    static final Set<String> TYPES = Set.of("software", "business");

    private final ProjectRepository projects;
    private final Permissions permissions;
    private final ProjectMembers members;
    private final ProjectConfiguration configuration;
    private final UserDirectory directory;
    private final AuditLog audit;
    private final ApplicationEventPublisher events;

    ProjectService(ProjectRepository projects, Permissions permissions, ProjectMembers members,
            ProjectConfiguration configuration, UserDirectory directory, AuditLog audit, ApplicationEventPublisher events) {
        this.projects = projects;
        this.permissions = permissions;
        this.members = members;
        this.configuration = configuration;
        this.directory = directory;
        this.audit = audit;
        this.events = events;
    }

    record ProjectView(
            UUID id,
            String key,
            List<String> formerKeys,
            String name,
            @Nullable String description,
            String type,
            @Nullable UserRef lead,
            boolean archived,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt,
            int version,
            Set<Permission> myPermissions) {}

    /** A project the caller can see, with the caller's permissions in it. */
    record Visible(ProjectRecord project, Set<Permission> permissions) {

        boolean can(Permission permission) {
            return permissions.contains(permission);
        }
    }

    @Transactional
    ProjectView create(CurrentUser user, String rawKey, String name, @Nullable String description, String type,
            @Nullable UUID leadUserId) {
        if (!user.admin()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only tracker administrators can create projects");
        }
        String key = normalizeKey(rawKey);
        requireType(type);
        UUID lead = leadUserId != null ? activeUser(leadUserId).id() : user.userId();
        UUID id = projects.insert(key, name.strip(), blankToNull(description), type, lead);
        members.initializeProject(id, user.userId());
        configuration.initializeProject(id, type);
        events.publishEvent(new ProjectCreated(id, key, type));
        audit.record(AuditRecord.success(user.auditActor(), "project.create")
                .target("project", id)
                .details(Map.of("key", key, "name", name.strip())));
        return view(visible(user, key));
    }

    List<ProjectView> list(CurrentUser user, boolean includeArchived) {
        Set<UUID> ids = new HashSet<>(permissions.projectsWith(user, Permission.BROWSE_PROJECTS));
        ids.addAll(permissions.projectsWith(user, Permission.ADMINISTER_PROJECTS));
        return projects.findByIds(ids, includeArchived).stream()
                .map(project -> view(new Visible(project, permissions.of(user, project.getId()))))
                .toList();
    }

    ProjectView get(CurrentUser user, String key) {
        return view(visible(user, key));
    }

    @Transactional
    ProjectView update(CurrentUser user, String key, int version, String name, @Nullable String description,
            UUID leadUserId, String rawNewKey) {
        ProjectRecord project = administrable(user, key).project();
        requireActive(project);
        String newKey = normalizeKey(rawNewKey);
        UUID lead = Objects.equals(leadUserId, project.getLeadUserId()) ? leadUserId : activeUser(leadUserId).id();

        Map<String, Object> changes = new LinkedHashMap<>();
        if (!project.getName().equals(name.strip())) {
            changes.put("name", name.strip());
        }
        if (!Objects.equals(project.getDescription(), blankToNull(description))) {
            changes.put("description", "changed");
        }
        if (!project.getLeadUserId().equals(lead)) {
            changes.put("leadUserId", lead.toString());
        }
        if (!projects.update(project.getId(), version, name.strip(), blankToNull(description), lead)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "The project was changed by someone else since you loaded it; reload and try again");
        }
        if (!newKey.equals(project.getKey())) {
            projects.rename(project.getId(), newKey);
            changes.put("key", project.getKey() + " -> " + newKey);
        }
        if (!changes.isEmpty()) {
            audit.record(AuditRecord.success(user.auditActor(), "project.update")
                    .target("project", project.getId())
                    .details(changes));
        }
        return view(visible(user, newKey));
    }

    @Transactional
    ProjectView setArchived(CurrentUser user, String key, boolean archived) {
        ProjectRecord project = administrable(user, key).project();
        if (projects.setArchived(project.getId(), archived)) {
            audit.record(AuditRecord.success(user.auditActor(), archived ? "project.archive" : "project.unarchive")
                    .target("project", project.getId()));
        }
        return view(visible(user, project.getKey()));
    }

    /**
     * The project, if the caller may see it. Callers without access get 404 rather than 403, so
     * project keys can't be probed.
     */
    Visible visible(CurrentUser user, String key) {
        ProjectRecord project = projects.findByKey(key.toUpperCase(Locale.ROOT))
                .orElseThrow(ProjectService::notFound);
        Set<Permission> granted = permissions.of(user, project.getId());
        if (!granted.contains(Permission.BROWSE_PROJECTS) && !granted.contains(Permission.ADMINISTER_PROJECTS)) {
            throw notFound();
        }
        return new Visible(project, granted);
    }

    Visible administrable(CurrentUser user, String key) {
        Visible visible = visible(user, key);
        if (!visible.can(Permission.ADMINISTER_PROJECTS)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You can't administer this project");
        }
        return visible;
    }

    static void requireActive(ProjectRecord project) {
        if (project.getArchivedAt() != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The project is archived; unarchive it first");
        }
    }

    private ProjectView view(Visible visible) {
        ProjectRecord p = visible.project();
        return new ProjectView(p.getId(), p.getKey(), projects.formerKeys(p.getId()), p.getName(), p.getDescription(),
                p.getType(), directory.findUser(p.getLeadUserId()).orElse(null), p.getArchivedAt() != null,
                p.getCreatedAt(), p.getUpdatedAt(), p.getVersion(), visible.permissions());
    }

    private UserRef activeUser(UUID userId) {
        return directory.findUser(userId)
                .filter(UserRef::active)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "The lead must be an active user"));
    }

    private static String normalizeKey(String raw) {
        String key = raw.strip().toUpperCase(Locale.ROOT);
        if (!KEY.matcher(key).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "A key is 2–10 characters: a letter, then letters, digits or underscores (e.g. PROJ, WEB_2)");
        }
        return key;
    }

    private static void requireType(String type) {
        if (!TYPES.contains(type)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Type must be one of " + TYPES);
        }
    }

    private static @Nullable String blankToNull(@Nullable String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "No such project");
    }
}
