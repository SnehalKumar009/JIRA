package dev.tracker.project;

import static dev.tracker.jooq.Tables.AUDIT_EVENT;
import static dev.tracker.support.SignedIn.json;
import static dev.tracker.support.SignedIn.newProjectKey;
import static dev.tracker.support.SignedIn.read;
import static org.assertj.core.api.Assertions.assertThat;

import dev.tracker.access.ProjectRole;
import dev.tracker.support.Browser;
import dev.tracker.support.KeycloakIntegrationTest;
import dev.tracker.support.SignedIn;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

class ProjectIntegrationTests extends KeycloakIntegrationTest {

    @Autowired
    DSLContext dsl;

    @Test
    void onlyTrackerAdminsCreateProjectsAndTheCreatorBecomesAdministrator() {
        SignedIn regular = signedIn(false);
        assertThat(regular.browser().postJson("/api/v1/projects", projectBody(newProjectKey())).statusCode())
                .isEqualTo(403);

        SignedIn admin = signedIn(true);
        String key = newProjectKey();
        HttpResponse<String> created = admin.browser().postJson("/api/v1/projects",
                json(Map.of("key", key.toLowerCase(), "name", "Website", "type", "software")));

        assertThat(created.statusCode()).isEqualTo(201);
        JsonNode project = read(created.body());
        assertThat(project.get("key").asString()).isEqualTo(key);
        assertThat(project.get("lead").get("id").asString()).isEqualTo(admin.userId().toString());
        assertThat(project.get("myPermissions").toString()).contains("BROWSE_PROJECTS", "ADMINISTER_PROJECTS");

        JsonNode roles = read(admin.browser().get("/api/v1/projects/" + key + "/roles").body());
        JsonNode administrators = roles.get(0);
        assertThat(administrators.get("role").get("name").asString()).isEqualTo("Administrator");
        assertThat(administrators.get("actors").get(0).get("user").get("id").asString())
                .isEqualTo(admin.userId().toString());
    }

    @Test
    void keysAreValidatedAndNeverReusedByAnotherProject() {
        SignedIn admin = signedIn(true);
        Browser browser = admin.browser();

        assertThat(browser.postJson("/api/v1/projects", projectBody("1ABC")).statusCode()).isEqualTo(400);
        assertThat(browser.postJson("/api/v1/projects", projectBody("A")).statusCode()).isEqualTo(400);

        String oldKey = newProjectKey();
        String newKey = newProjectKey();
        JsonNode project = read(browser.postJson("/api/v1/projects", projectBody(oldKey)).body());
        assertThat(browser.postJson("/api/v1/projects", projectBody(oldKey)).statusCode()).isEqualTo(409);

        HttpResponse<String> renamed = browser.putJson("/api/v1/projects/" + oldKey, updateBody(project, newKey, "Website"));
        assertThat(renamed.statusCode()).isEqualTo(200);

        // The old key still finds the project, which now reports its new key.
        JsonNode viaOldKey = read(browser.get("/api/v1/projects/" + oldKey).body());
        assertThat(viaOldKey.get("key").asString()).isEqualTo(newKey);
        assertThat(viaOldKey.get("formerKeys").toString()).contains(oldKey);
        // ...and nobody else can take it.
        assertThat(browser.postJson("/api/v1/projects", projectBody(oldKey)).statusCode()).isEqualTo(409);
        // The project itself can take it back.
        assertThat(browser.putJson("/api/v1/projects/" + newKey, updateBody(viaOldKey, oldKey, "Website")).statusCode())
                .isEqualTo(200);
    }

    @Test
    void concurrentEditsConflictInsteadOfOverwriting() {
        SignedIn admin = signedIn(true);
        String key = newProjectKey();
        JsonNode project = read(admin.browser().postJson("/api/v1/projects", projectBody(key)).body());

        assertThat(admin.browser().putJson("/api/v1/projects/" + key, updateBody(project, key, "First")).statusCode())
                .isEqualTo(200);
        HttpResponse<String> stale = admin.browser().putJson("/api/v1/projects/" + key, updateBody(project, key, "Second"));

        assertThat(stale.statusCode()).isEqualTo(409);
        assertThat(read(admin.browser().get("/api/v1/projects/" + key).body()).get("name").asString()).isEqualTo("First");
    }

    @Test
    void archivedProjectsAreHiddenAndReadOnlyUntilUnarchived() {
        SignedIn admin = signedIn(true);
        String key = newProjectKey();
        admin.browser().postJson("/api/v1/projects", projectBody(key));

        assertThat(admin.browser().postJson("/api/v1/projects/" + key + "/archive", "").statusCode()).isEqualTo(200);
        assertThat(admin.browser().get("/api/v1/projects").body()).doesNotContain(key);
        assertThat(admin.browser().get("/api/v1/projects?includeArchived=true").body()).contains(key);
        assertThat(admin.browser().postJson("/api/v1/projects/" + key + "/components",
                json(Map.of("name", "API"))).statusCode()).isEqualTo(409);

        assertThat(admin.browser().postJson("/api/v1/projects/" + key + "/unarchive", "").statusCode()).isEqualTo(200);
        assertThat(admin.browser().postJson("/api/v1/projects/" + key + "/components",
                json(Map.of("name", "API"))).statusCode()).isEqualTo(201);
    }

    @Test
    void componentNamesAreUniquePerProjectIgnoringCase() {
        SignedIn admin = signedIn(true);
        String key = newProjectKey();
        admin.browser().postJson("/api/v1/projects", projectBody(key));
        String path = "/api/v1/projects/" + key + "/components";

        JsonNode api = read(admin.browser().postJson(path, json(Map.of("name", "API", "leadUserId", admin.userId()))).body());
        assertThat(api.get("lead").get("id").asString()).isEqualTo(admin.userId().toString());
        assertThat(admin.browser().postJson(path, json(Map.of("name", "api"))).statusCode()).isEqualTo(409);
        assertThat(admin.browser().putJson(path + "/" + api.get("id").asString(),
                json(Map.of("name", "Public API"))).statusCode()).isEqualTo(200);
        assertThat(admin.browser().delete(path + "/" + api.get("id").asString()).statusCode()).isEqualTo(204);
        assertThat(read(admin.browser().get(path).body())).isEmpty();
    }

    @Test
    void theLastAdministratorCannotBeRemoved() {
        SignedIn admin = signedIn(true);
        String key = newProjectKey();
        admin.browser().postJson("/api/v1/projects", projectBody(key));
        String actorId = read(admin.browser().get("/api/v1/projects/" + key + "/roles").body())
                .get(0).get("actors").get(0).get("id").asString();

        HttpResponse<String> response = admin.browser().delete("/api/v1/projects/" + key + "/actors/" + actorId);

        assertThat(response.statusCode()).isEqualTo(409);
        assertThat(response.body()).contains("at least one Administrator");
    }

    @Test
    void removingSomeoneFromARoleTakesEffectImmediately() {
        SignedIn admin = signedIn(true);
        SignedIn member = signedIn(false);
        String key = newProjectKey();
        admin.browser().postJson("/api/v1/projects", projectBody(key));
        JsonNode actor = read(admin.browser().postJson(rolePath(key, ProjectRole.MEMBER),
                json(Map.of("userId", member.userId()))).body());
        assertThat(member.browser().get("/api/v1/projects/" + key).statusCode()).isEqualTo(200);

        admin.browser().delete("/api/v1/projects/" + key + "/actors/" + actor.get("id").asString());

        // Same session, no sign-in in between: the permission cache was cleared on commit.
        assertThat(member.browser().get("/api/v1/projects/" + key).statusCode()).isEqualTo(404);
        assertThat(member.browser().get("/api/v1/projects").body()).doesNotContain(key);
    }

    @Test
    void accessThroughAGroupFollowsKeycloakMembershipAtNextSignIn() {
        SignedIn admin = signedIn(true);
        String key = newProjectKey();
        String groupName = "team-" + UUID.randomUUID().toString().substring(0, 8);
        admin.browser().postJson("/api/v1/projects", projectBody(key));
        // Granted by IdP group name before anyone from the group has signed in.
        assertThat(admin.browser().postJson(rolePath(key, ProjectRole.MEMBER),
                json(Map.of("groupName", groupName))).statusCode()).isEqualTo(201);

        TestUser user = createUser(false);
        String groupId = ensureKeycloakGroup(groupName);
        realm().users().get(user.keycloakId()).joinGroup(groupId);
        Browser inGroup = new Browser(appUrl("")).signIn(user.username(), user.password());
        JsonNode project = read(inGroup.get("/api/v1/projects/" + key).body());
        assertThat(project.get("myPermissions").toString()).contains("CREATE_ISSUES").doesNotContain("ADMINISTER");

        realm().users().get(user.keycloakId()).leaveGroup(groupId);
        Browser afterLeaving = new Browser(appUrl("")).signIn(user.username(), user.password());
        assertThat(afterLeaving.get("/api/v1/projects/" + key).statusCode()).isEqualTo(404);
    }

    @Test
    void projectChangesAreAudited() {
        SignedIn admin = signedIn(true);
        SignedIn member = signedIn(false);
        String key = newProjectKey();
        JsonNode project = read(admin.browser().postJson("/api/v1/projects", projectBody(key)).body());
        admin.browser().postJson(rolePath(key, ProjectRole.MEMBER), json(Map.of("userId", member.userId())));
        admin.browser().postJson("/api/v1/projects/" + key + "/components", json(Map.of("name", "Core")));
        admin.browser().putJson("/api/v1/projects/" + key, updateBody(project, key, "Renamed"));
        admin.browser().postJson("/api/v1/projects/" + key + "/archive", "");

        List<String> actions = dsl.select(AUDIT_EVENT.ACTION).from(AUDIT_EVENT)
                .where(AUDIT_EVENT.ACTOR_USER_ID.eq(admin.userId()))
                .fetch(AUDIT_EVENT.ACTION);
        assertThat(actions).contains("project.create", "role.actor.add", "component.create", "project.update",
                "project.archive");
    }

    static String projectBody(String key) {
        return json(Map.of("key", key, "name", "Project " + key, "type", "software"));
    }

    static String updateBody(JsonNode project, String key, String name) {
        return json(Map.of("key", key, "name", name, "leadUserId", project.get("lead").get("id").asString(),
                "version", project.get("version").asInt()));
    }

    static String rolePath(String key, UUID roleId) {
        return "/api/v1/projects/" + key + "/roles/" + roleId + "/actors";
    }
}
