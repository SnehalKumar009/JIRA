package dev.tracker.issue;

import static dev.tracker.support.SignedIn.json;
import static dev.tracker.support.SignedIn.newProjectKey;
import static dev.tracker.support.SignedIn.read;
import static org.assertj.core.api.Assertions.assertThat;

import dev.tracker.access.ProjectRole;
import dev.tracker.support.KeycloakIntegrationTest;
import dev.tracker.support.SignedIn;
import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import tools.jackson.databind.JsonNode;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SearchIntegrationTests extends KeycloakIntegrationTest {

    static final String EPIC = "00000000-0000-0000-0000-00000000d001";
    static final String STORY = "00000000-0000-0000-0000-00000000d002";
    static final String TASK = "00000000-0000-0000-0000-00000000d003";
    static final String BUG = "00000000-0000-0000-0000-00000000d004";
    static final String HIGH = "00000000-0000-0000-0000-00000000e002";
    static final String DONE_RESOLUTION = "00000000-0000-0000-0000-00000000f001";

    SignedIn admin;
    SignedIn alice;
    SignedIn bob;
    String a;
    String b;
    String component;
    String epicKey;

    @BeforeAll
    void setUp() {
        admin = signedIn(true);
        alice = signedIn(false);
        bob = signedIn(false);
        a = project(alice);
        b = project(bob);
        component = "Search " + UUID.randomUUID().toString().substring(0, 6);
        String componentId = read(admin.browser().postJson("/api/v1/projects/" + a + "/components",
                json(Map.of("name", component))).body()).get("id").asString();

        epicKey = create(alice, a, Map.of("issueTypeId", EPIC, "summary", "Epic")).get("key").asString();
        create(alice, a, Map.of("issueTypeId", STORY, "summary", "Mine", "assigneeId", alice.userId(),
                "labels", List.of("ui"), "parentKey", epicKey, "priorityId", HIGH));
        create(alice, a, Map.of("issueTypeId", BUG, "summary", "Component bug", "componentIds", List.of(componentId)));
        String done = create(alice, a, Map.of("issueTypeId", TASK, "summary", "Finished", "assigneeId", alice.userId()))
                .get("key").asString();
        alice.browser().postJson("/api/v1/issues/" + done + "/transitions",
                json(Map.of("transition", "Start progress", "version", 0)));
        alice.browser().postJson("/api/v1/issues/" + done + "/transitions",
                json(Map.of("transition", "Submit for review", "version", 1)));
        admin.browser().postJson("/api/v1/projects/" + a + "/roles/" + ProjectRole.MEMBER + "/actors",
                json(Map.of("userId", bob.userId())));
        bob.browser().postJson("/api/v1/issues/" + done + "/transitions",
                json(Map.of("transition", "Approve", "version", 2, "resolutionId", DONE_RESOLUTION)));
        admin.browser().delete("/api/v1/projects/" + a + "/actors/" + actorId(a, bob));

        create(bob, b, Map.of("issueTypeId", TASK, "summary", "Bob's task"));
    }

    // ---- Permission isolation (exit criterion) -----------------------------------------------------

    @Test
    void noQueryReachesIssuesInProjectsYouCantBrowse() {
        // Everything Bob can see is in his own project.
        JsonNode everything = search(bob, "");
        assertThat(keys(everything)).isNotEmpty().allMatch(k -> k.startsWith(b + "-"));

        // Naming the other project is an error, worded like a project that doesn't exist.
        HttpResponse<String> named = searchRaw(bob, "project = " + a);
        assertThat(named.statusCode()).isEqualTo(400);
        assertThat(named.body()).contains("No project '" + a + "' that you can see");

        // Keys, parents and OR don't open a way round.
        assertThat(keys(search(bob, "key = " + a + "-1"))).isEmpty();
        assertThat(keys(search(bob, "project = " + b + " OR key = " + a + "-2"))).allMatch(k -> k.startsWith(b + "-"));
        assertThat(keys(search(bob, "parent = " + epicKey))).isEmpty();
        // Direct fetch agrees.
        assertThat(bob.browser().get("/api/v1/issues/" + a + "-1").statusCode()).isEqualTo(404);

        // A tracker admin without a role reads nothing (decision M2-2). (`admin` created these projects,
        // so it is their Administrator; a second admin isn't in any of them.)
        assertThat(keys(search(signedIn(true), ""))).isEmpty();
    }

    // ---- Operators ---------------------------------------------------------------------------------

    @Test
    void operatorsAndFields() {
        String in = "project = " + a + " AND ";
        assertThat(summaries(search(alice, in + "assignee = currentUser()"))).containsExactlyInAnyOrder("Mine", "Finished");
        assertThat(summaries(search(alice, in + "assignee IS EMPTY"))).containsExactlyInAnyOrder("Epic", "Component bug");
        assertThat(summaries(search(alice, in + "status = Done"))).containsExactly("Finished");
        assertThat(summaries(search(alice, in + "statusCategory = \"To Do\""))).doesNotContain("Finished");
        assertThat(summaries(search(alice, in + "status != Done"))).doesNotContain("Finished").contains("Mine");
        assertThat(summaries(search(alice, in + "issuetype IN (Story, Bug)"))).containsExactlyInAnyOrder("Mine", "Component bug");
        assertThat(summaries(search(alice, in + "type NOT IN (Story, Bug)"))).containsExactlyInAnyOrder("Epic", "Finished");
        assertThat(summaries(search(alice, in + "labels = ui"))).containsExactly("Mine");
        assertThat(summaries(search(alice, in + "labels IS EMPTY"))).doesNotContain("Mine");
        assertThat(summaries(search(alice, in + "component = \"" + component + "\""))).containsExactly("Component bug");
        assertThat(summaries(search(alice, in + "parent = " + epicKey))).containsExactly("Mine");
        assertThat(summaries(search(alice, in + "resolution IS NOT EMPTY"))).containsExactly("Finished");
        assertThat(summaries(search(alice, in + "priority = high"))).containsExactly("Mine");
        assertThat(summaries(search(alice, in + "(labels = ui OR status = Done) AND assignee = currentUser()")))
                .containsExactlyInAnyOrder("Mine", "Finished");
        // != follows Jira: unassigned issues match neither = nor !=.
        assertThat(summaries(search(alice, in + "assignee != currentUser()"))).isEmpty();
    }

    @Test
    void aFormerProjectKeyStillWorksInQueries() {
        String old = project(alice);
        create(alice, old, Map.of("issueTypeId", TASK, "summary", "Before rename"));
        JsonNode p = read(alice.browser().get("/api/v1/projects/" + old).body());
        String renamed = newProjectKey();
        admin.browser().putJson("/api/v1/projects/" + old, json(Map.of("key", renamed, "name", p.get("name").asString(),
                "leadUserId", p.get("lead").get("id").asString(), "version", p.get("version").asInt())));

        assertThat(keys(search(alice, "project = " + old))).containsExactly(renamed + "-1");
    }

    // ---- Ordering and pagination -------------------------------------------------------------------

    @Test
    void cursorPaginationVisitsEveryIssueOnceInOrder() {
        String p = project(alice);
        for (int i = 0; i < 25; i++) {
            Map<String, Object> body = new HashMap<>(Map.of("issueTypeId", TASK, "summary", "Page " + i));
            if (i % 3 == 0) {
                body.put("priorityId", HIGH);
            }
            create(alice, p, body);
        }
        String jql = "project = " + p + " ORDER BY priority DESC, key";
        List<String> all = keys(search(alice, jql, 200, null));
        assertThat(all).hasSize(25);

        List<String> paged = new ArrayList<>();
        String cursor = null;
        int pages = 0;
        do {
            JsonNode page = search(alice, jql, 10, cursor);
            assertThat(page.get("total").asLong()).isEqualTo(25);
            paged.addAll(keys(page));
            cursor = page.get("nextCursor").isNull() ? null : page.get("nextCursor").asString();
            pages++;
        } while (cursor != null);

        assertThat(pages).isEqualTo(3);
        assertThat(paged).isEqualTo(all);
        assertThat(new LinkedHashSet<>(paged)).hasSize(25);
        // The first page holds the High issues, in key order.
        assertThat(paged.subList(0, 9)).allMatch(k -> Integer.parseInt(k.substring(k.indexOf('-') + 1)) % 3 == 1);

        // A cursor only works with the query that produced it.
        String firstCursor = search(alice, jql, 10, null).get("nextCursor").asString();
        HttpResponse<String> mismatched = alice.browser().get("/api/v1/search?limit=10&cursor=" + firstCursor
                + "&jql=" + encode("project = " + p));
        assertThat(mismatched.statusCode()).isEqualTo(400);
    }

    // ---- Errors ------------------------------------------------------------------------------------

    @Test
    void errorsSayWhatAndWhere() {
        assertError("project = " + a + " AND colour = red", "Unknown field 'colour'", a.length() + 16);
        assertError("status = Doing", "No status named 'Doing'", 10);
        assertError("summary = login", "text search (~) isn't available", 1);
        assertError("created = 2026-01-01", "date and number comparisons aren't available", 1);
        assertError("status = currentUser()", "can't be used here", 10);
        assertError("assignee in (membersOf(\"x\"))", "Unknown function membersOf()", 14);
        assertError("assignee = nobody-here", "No user 'nobody-here'", 12);
        assertError("project = " + a + " ORDER BY labels", "Can't order by labels", a.length() + 21);
        assertError("project = " + a + " ORDER BY", "Unexpected the end of the query", a.length() + 20);
    }

    // ---- Saved filters -----------------------------------------------------------------------------

    @Test
    void savedFiltersArePrivateAndValidated() {
        String name = "My open work " + UUID.randomUUID().toString().substring(0, 4);
        String jql = "assignee = currentUser() AND statusCategory != Done";
        JsonNode filter = read(alice.browser().postJson("/api/v1/filters", json(Map.of("name", name, "jql", jql))).body());
        String id = filter.get("id").asString();

        assertThat(alice.browser().postJson("/api/v1/filters", json(Map.of("name", "Broken", "jql", "status = Doing")))
                .statusCode()).isEqualTo(400);
        assertThat(alice.browser().postJson("/api/v1/filters", json(Map.of("name", name, "jql", jql))).statusCode())
                .isEqualTo(409);
        assertThat(bob.browser().get("/api/v1/filters/" + id).statusCode()).isEqualTo(404);
        assertThat(bob.browser().get("/api/v1/filters").body()).doesNotContain(name);
        assertThat(summaries(search(alice, filter.get("jql").asString()))).contains("Mine").doesNotContain("Finished");
    }

    // ---- helpers -------------------------------------------------------------------------------------

    private String project(SignedIn member) {
        String key = newProjectKey();
        admin.browser().postJson("/api/v1/projects", json(Map.of("key", key, "name", "Search " + key, "type", "software")));
        admin.browser().postJson("/api/v1/projects/" + key + "/roles/" + ProjectRole.MEMBER + "/actors",
                json(Map.of("userId", member.userId())));
        return key;
    }

    private String actorId(String project, SignedIn user) {
        for (JsonNode role : read(admin.browser().get("/api/v1/projects/" + project + "/roles").body())) {
            for (JsonNode actor : role.get("actors")) {
                if (!actor.get("user").isNull() && actor.get("user").get("id").asString().equals(user.userId().toString())) {
                    return actor.get("id").asString();
                }
            }
        }
        throw new AssertionError("not a member");
    }

    private static JsonNode create(SignedIn user, String project, Map<String, Object> body) {
        HttpResponse<String> response = user.browser().postJson("/api/v1/projects/" + project + "/issues", json(body));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return read(response.body());
    }

    private static JsonNode search(SignedIn user, String jql) {
        return search(user, jql, 200, null);
    }

    private static JsonNode search(SignedIn user, String jql, int limit, String cursor) {
        HttpResponse<String> response = user.browser().get("/api/v1/search?limit=" + limit + "&jql=" + encode(jql)
                + (cursor == null ? "" : "&cursor=" + cursor));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return read(response.body());
    }

    private static HttpResponse<String> searchRaw(SignedIn user, String jql) {
        return user.browser().get("/api/v1/search?jql=" + encode(jql));
    }

    private void assertError(String jql, String message, int column) {
        HttpResponse<String> response = searchRaw(alice, jql);
        assertThat(response.statusCode()).as(jql).isEqualTo(400);
        JsonNode problem = read(response.body());
        assertThat(problem.get("detail").asString()).as(jql).contains(message);
        assertThat(problem.get("column").asInt()).as(jql).isEqualTo(column);
    }

    private static List<String> keys(JsonNode result) {
        List<String> keys = new ArrayList<>();
        result.get("issues").forEach(i -> keys.add(i.get("key").asString()));
        return keys;
    }

    private static List<String> summaries(JsonNode result) {
        List<String> summaries = new ArrayList<>();
        result.get("issues").forEach(i -> summaries.add(i.get("summary").asString()));
        return summaries;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
