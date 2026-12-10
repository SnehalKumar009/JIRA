package dev.tracker.project;

import static dev.tracker.support.SignedIn.json;
import static dev.tracker.support.SignedIn.newProjectKey;
import static dev.tracker.support.SignedIn.read;
import static org.assertj.core.api.Assertions.assertThat;

import dev.tracker.access.Permission;
import dev.tracker.access.ProjectRole;
import dev.tracker.support.KeycloakIntegrationTest;
import dev.tracker.support.SignedIn;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * M2 exit criterion: every role against every project operation, through a browser session and
 * through access tokens, plus the exact permission set each role resolves to under the default scheme.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AuthorizationMatrixTests extends KeycloakIntegrationTest {

    enum Who { ADMINISTRATOR, MEMBER, VIEWER, OUTSIDER, TRACKER_ADMIN_WITHOUT_ROLE }

    enum Operation { VIEW_PROJECT, LIST_COMPONENTS, LIST_PEOPLE, EDIT_PROJECT, ADD_COMPONENT, ADD_PERSON }

    /** Expected HTTP status for each operation and caller. 404 means the project is invisible to them. */
    private static final Map<Operation, Map<Who, Integer>> EXPECTED = new EnumMap<>(Operation.class);

    static {
        expect(Operation.VIEW_PROJECT, 200, 200, 200, 404, 200);
        expect(Operation.LIST_COMPONENTS, 200, 200, 200, 404, 200);
        expect(Operation.LIST_PEOPLE, 200, 200, 200, 404, 200);
        expect(Operation.EDIT_PROJECT, 200, 403, 403, 404, 200);
        expect(Operation.ADD_COMPONENT, 201, 403, 403, 404, 201);
        expect(Operation.ADD_PERSON, 201, 403, 403, 404, 201);
    }

    private static final Set<Permission> MEMBER_PERMISSIONS = EnumSet.of(
            Permission.BROWSE_PROJECTS, Permission.CREATE_ISSUES, Permission.EDIT_ISSUES, Permission.TRANSITION_ISSUES,
            Permission.ASSIGN_ISSUES, Permission.ASSIGNABLE_USER, Permission.ADD_COMMENTS,
            Permission.EDIT_OWN_COMMENTS, Permission.DELETE_OWN_COMMENTS);

    private static final Map<Who, Set<Permission>> EXPECTED_PERMISSIONS = Map.of(
            Who.ADMINISTRATOR, EnumSet.allOf(Permission.class),
            Who.MEMBER, MEMBER_PERMISSIONS,
            Who.VIEWER, EnumSet.of(Permission.BROWSE_PROJECTS),
            // Decision M2-2: administers every project, reads none without a role.
            Who.TRACKER_ADMIN_WITHOUT_ROLE, EnumSet.of(Permission.ADMINISTER_PROJECTS));

    private final Map<Who, SignedIn> users = new EnumMap<>(Who.class);
    private final HttpClient http = HttpClient.newHttpClient();
    private String key;

    @BeforeAll
    void setUp() {
        users.put(Who.ADMINISTRATOR, signedIn(true));
        users.put(Who.MEMBER, signedIn(false));
        users.put(Who.VIEWER, signedIn(false));
        users.put(Who.OUTSIDER, signedIn(false));
        users.put(Who.TRACKER_ADMIN_WITHOUT_ROLE, signedIn(true));
        key = newProjectKey();
        var administrator = users.get(Who.ADMINISTRATOR).browser();
        administrator.postJson("/api/v1/projects", json(Map.of("key", key, "name", "Matrix", "type", "software")));
        administrator.postJson(rolePath(ProjectRole.MEMBER), json(Map.of("userId", users.get(Who.MEMBER).userId())));
        administrator.postJson(rolePath(ProjectRole.VIEWER), json(Map.of("userId", users.get(Who.VIEWER).userId())));
    }

    @Test
    void eachRoleResolvesToExactlyTheDefaultSchemeGrants() {
        EXPECTED_PERMISSIONS.forEach((who, expected) -> {
            var project = read(users.get(who).browser().get("/api/v1/projects/" + key).body());
            Set<Permission> actual = new HashSet<>();
            project.get("myPermissions").forEach(p -> actual.add(Permission.valueOf(p.asString())));
            assertThat(actual).as(who.name()).containsExactlyInAnyOrderElementsOf(expected);
        });
    }

    @Test
    void sessionMatrix() {
        Map<String, Integer> actual = new LinkedHashMap<>();
        Map<String, Integer> expected = new LinkedHashMap<>();
        for (Operation operation : Operation.values()) {
            for (Who who : Who.values()) {
                SignedIn user = users.get(who);
                actual.put(operation + " as " + who, call(operation, request -> switch (request.method()) {
                    case "GET" -> user.browser().get(request.path());
                    case "PUT" -> user.browser().putJson(request.path(), request.body());
                    default -> user.browser().postJson(request.path(), request.body());
                }).statusCode());
                expected.put(operation + " as " + who, EXPECTED.get(operation).get(who));
            }
        }
        assertThat(actual).containsExactlyEntriesOf(expected);
    }

    @Test
    void readOnlyTokensNeverWriteEvenForAnAdministrator() {
        String readToken = token(Who.ADMINISTRATOR, "read");
        assertThat(call(Operation.VIEW_PROJECT, bearer(readToken)).statusCode()).isEqualTo(200);
        for (Operation write : Set.of(Operation.EDIT_PROJECT, Operation.ADD_COMPONENT, Operation.ADD_PERSON)) {
            assertThat(call(write, bearer(readToken)).statusCode()).as(write.name()).isEqualTo(403);
        }
    }

    @Test
    void writeTokensActWithTheirOwnersRole() {
        String administratorToken = token(Who.ADMINISTRATOR, "write");
        String memberToken = token(Who.MEMBER, "write");
        String outsiderToken = token(Who.OUTSIDER, "write");

        assertThat(call(Operation.ADD_COMPONENT, bearer(administratorToken)).statusCode()).isEqualTo(201);
        assertThat(call(Operation.ADD_COMPONENT, bearer(memberToken)).statusCode()).isEqualTo(403);
        assertThat(call(Operation.VIEW_PROJECT, bearer(memberToken)).statusCode()).isEqualTo(200);
        assertThat(call(Operation.VIEW_PROJECT, bearer(outsiderToken)).statusCode()).isEqualTo(404);
    }

    private record Request(String method, String path, String body) {}

    private HttpResponse<String> call(Operation operation, Function<Request, HttpResponse<String>> send) {
        String base = "/api/v1/projects/" + key;
        return switch (operation) {
            case VIEW_PROJECT -> send.apply(new Request("GET", base, ""));
            case LIST_COMPONENTS -> send.apply(new Request("GET", base + "/components", ""));
            case LIST_PEOPLE -> send.apply(new Request("GET", base + "/roles", ""));
            case EDIT_PROJECT -> {
                // Read the current version as the administrator, so only authorization can fail.
                var project = read(users.get(Who.ADMINISTRATOR).browser().get(base).body());
                yield send.apply(new Request("PUT", base, json(Map.of("key", key, "name", "Matrix",
                        "leadUserId", project.get("lead").get("id").asString(),
                        "version", project.get("version").asInt()))));
            }
            case ADD_COMPONENT -> send.apply(new Request("POST", base + "/components",
                    json(Map.of("name", "c-" + UUID.randomUUID()))));
            case ADD_PERSON -> send.apply(new Request("POST", rolePath(ProjectRole.VIEWER),
                    json(Map.of("groupName", "matrix-" + UUID.randomUUID()))));
        };
    }

    private Function<Request, HttpResponse<String>> bearer(String token) {
        return request -> {
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(appUrl(request.path())))
                    .header("Authorization", "Bearer " + token)
                    .header("Content-Type", "application/json")
                    .method(request.method(), request.body().isEmpty()
                            ? HttpRequest.BodyPublishers.noBody()
                            : HttpRequest.BodyPublishers.ofString(request.body()));
            try {
                return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        };
    }

    private String token(Who who, String scope) {
        return read(users.get(who).browser().postJson("/api/v1/me/tokens",
                json(Map.of("name", "matrix", "scopes", Set.of(scope), "expiresInDays", 1))).body())
                .get("token").asString();
    }

    private String rolePath(UUID roleId) {
        return "/api/v1/projects/" + key + "/roles/" + roleId + "/actors";
    }

    private static void expect(Operation operation, int administrator, int member, int viewer, int outsider,
            int trackerAdmin) {
        Map<Who, Integer> row = new EnumMap<>(Who.class);
        row.put(Who.ADMINISTRATOR, administrator);
        row.put(Who.MEMBER, member);
        row.put(Who.VIEWER, viewer);
        row.put(Who.OUTSIDER, outsider);
        row.put(Who.TRACKER_ADMIN_WITHOUT_ROLE, trackerAdmin);
        EXPECTED.put(operation, row);
    }
}
