package dev.tracker.access.internal;

import static dev.tracker.jooq.Tables.PERMISSION_GRANT;
import static dev.tracker.jooq.Tables.PERMISSION_SCHEME;
import static dev.tracker.jooq.Tables.PROJECT_ROLE;

import dev.tracker.access.Permission;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.jooq.DSLContext;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Read-only view of the default permission scheme. Editing schemes arrives in P2. */
@RestController
@Tag(name = "Admin")
class PermissionSchemeController {

    private final DSLContext dsl;

    PermissionSchemeController(DSLContext dsl) {
        this.dsl = dsl;
    }

    record Grant(Permission permission, String description, List<String> roles) {}

    record Scheme(String name, String description, List<Grant> grants) {}

    @GetMapping("/api/v1/admin/permission-schemes/default")
    @Operation(summary = "Which project roles hold each permission in the default scheme")
    Scheme defaultScheme() {
        var scheme = dsl.selectFrom(PERMISSION_SCHEME)
                .where(PERMISSION_SCHEME.ID.eq(JooqProjectMembers.DEFAULT_SCHEME))
                .fetchSingle();
        Map<String, List<String>> rolesByPermission = dsl.select(PERMISSION_GRANT.PERMISSION, PROJECT_ROLE.NAME)
                .from(PERMISSION_GRANT)
                .join(PROJECT_ROLE).on(PROJECT_ROLE.ID.eq(PERMISSION_GRANT.ROLE_ID))
                .where(PERMISSION_GRANT.SCHEME_ID.eq(scheme.getId()))
                .orderBy(PROJECT_ROLE.POSITION)
                .fetchGroups(PERMISSION_GRANT.PERMISSION, PROJECT_ROLE.NAME);
        List<Grant> grants = Arrays.stream(Permission.values())
                .map(p -> new Grant(p, p.description(), rolesByPermission.getOrDefault(p.name(), List.of())))
                .toList();
        return new Scheme(scheme.getName(), scheme.getDescription(), grants);
    }
}
