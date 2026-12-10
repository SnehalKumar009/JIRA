package dev.tracker.issue;

import static dev.tracker.jooq.Tables.CHANGE_GROUP;
import static dev.tracker.jooq.Tables.CHANGE_ITEM;
import static dev.tracker.jooq.Tables.ISSUE;
import static dev.tracker.jooq.Tables.OUTBOX_EVENT;
import static dev.tracker.jooq.Tables.PROJECT;
import static dev.tracker.support.SignedIn.json;
import static dev.tracker.support.SignedIn.newProjectKey;
import static dev.tracker.support.SignedIn.read;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.tracker.access.ProjectRole;
import dev.tracker.support.KeycloakIntegrationTest;
import dev.tracker.support.SignedIn;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class IssueIntegrationTests extends KeycloakIntegrationTest {

    static final String EPIC = "00000000-0000-0000-0000-00000000d001";
    static final String STORY = "00000000-0000-0000-0000-00000000d002";
    static final String TASK = "00000000-0000-0000-0000-00000000d003";
    static final String SUB_TASK = "00000000-0000-0000-0000-00000000d005";
    static final String HIGH = "00000000-0000-0000-0000-00000000e002";
    static final String LOW = "00000000-0000-0000-0000-00000000e004";
    static final String DONE_RESOLUTION = "00000000-0000-0000-0000-00000000f001";

    @Autowired
    DSLContext dsl;

    SignedIn admin;
    SignedIn member;
    SignedIn reviewer;
    SignedIn viewer;
    SignedIn outsider;
    String key;

    @BeforeAll
    void setUp() {
        admin = signedIn(true);
        member = signedIn(false);
        reviewer = signedIn(false);
        viewer = signedIn(false);
        outsider = signedIn(false);
        key = newProject();
    }

    private String newProject() {
        String projectKey = newProjectKey();
        admin.browser().postJson("/api/v1/projects", json(Map.of("key", projectKey, "name", "Issues " + projectKey,
                "type", "software")));
        addRole(projectKey, ProjectRole.MEMBER, member);
        addRole(projectKey, ProjectRole.MEMBER, reviewer);
        addRole(projectKey, ProjectRole.VIEWER, viewer);
        return projectKey;
    }

    private void addRole(String projectKey, UUID role, SignedIn user) {
        admin.browser().postJson("/api/v1/projects/" + projectKey + "/roles/" + role + "/actors",
                json(Map.of("userId", user.userId())));
    }

    // ---- Exit criteria -----------------------------------------------------------------------------

    @Test
    void parallelCreatesGetUniqueGaplessKeys() throws Exception {
        String project = newProject();
        int count = 20;
        List<Callable<Integer>> creates = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            int n = i;
            creates.add(() -> member.browser().postJson("/api/v1/projects/" + project + "/issues",
                    json(Map.of("issueTypeId", TASK, "summary", "Parallel " + n))).statusCode());
        }
        try (ExecutorService pool = Executors.newFixedThreadPool(10)) {
            for (Future<Integer> f : pool.invokeAll(creates)) {
                assertThat(f.get()).isEqualTo(201);
            }
        }

        List<Long> numbers = dsl.select(ISSUE.NUMBER).from(ISSUE)
                .join(PROJECT).on(PROJECT.ID.eq(ISSUE.PROJECT_ID))
                .where(PROJECT.KEY.eq(project))
                .orderBy(ISSUE.NUMBER).fetch(ISSUE.NUMBER);
        List<Long> expected = new ArrayList<>();
        for (long n = 1; n <= count; n++) {
            expected.add(n);
        }
        assertThat(numbers).isEqualTo(expected);
    }

    @Test
    void concurrentEditsConflictInsteadOfOverwriting() {
        JsonNode issue = create(member, Map.of("issueTypeId", TASK, "summary", "Original"));
        String issueKey = issue.get("key").asString();

        HttpResponse<String> first = member.browser().patchJson("/api/v1/issues/" + issueKey,
                json(Map.of("version", 0, "summary", "First edit")));
        HttpResponse<String> second = reviewer.browser().patchJson("/api/v1/issues/" + issueKey,
                json(Map.of("version", 0, "summary", "Second edit")));

        assertThat(first.statusCode()).isEqualTo(200);
        assertThat(second.statusCode()).isEqualTo(409);
        assertThat(get(member, issueKey).get("summary").asString()).isEqualTo("First edit");
    }

    @Test
    void historyStaysReadableAfterARenameAndADeactivation() {
        SignedIn assignee = signedIn(false);
        addRole(key, ProjectRole.MEMBER, assignee);
        JsonNode issue = create(member, Map.of("issueTypeId", TASK, "summary", "History", "priorityId", HIGH));
        String issueKey = issue.get("key").asString();
        String assigneeName = read(assignee.browser().get("/api/v1/me").body()).get("displayName").asString();
        member.browser().patchJson("/api/v1/issues/" + issueKey,
                json(Map.of("version", 0, "priorityId", LOW, "assigneeId", assignee.userId())));

        // Rename the priority and deactivate the assignee after the fact.
        String newName = "Low-" + UUID.randomUUID().toString().substring(0, 6);
        admin.browser().putJson("/api/v1/admin/config/priorities/" + LOW,
                json(Map.of("name", newName, "color", "#37b24d")));
        admin.browser().postJson("/api/v1/admin/users/" + assignee.userId() + "/deactivate", "");
        try {
            JsonNode edit = read(member.browser().get("/api/v1/issues/" + issueKey + "/history").body()).get(0);
            assertThat(edit.get("action").asString()).isEqualTo("edit");
            assertThat(item(edit, "priority").get("from").asString()).isEqualTo("High");
            assertThat(item(edit, "priority").get("to").asString()).isEqualTo("Low");
            assertThat(item(edit, "assignee").get("to").asString()).isEqualTo(assigneeName);
            // The current value shows the new name; history keeps the old one.
            assertThat(get(member, issueKey).get("priority").get("name").asString()).isEqualTo(newName);
        } finally {
            admin.browser().putJson("/api/v1/admin/config/priorities/" + LOW, json(Map.of("name", "Low", "color", "#37b24d")));
        }
    }

    // ---- Workflow engine on real issues ------------------------------------------------------------

    @Test
    void developmentWorkflowRulesApply() {
        JsonNode story = create(member, Map.of("issueTypeId", STORY, "summary", "Login page"));
        String issueKey = story.get("key").asString();
        assertThat(story.get("status").get("name").asString()).isEqualTo("To Do");
        assertThat(names(story.get("transitions"))).containsExactly("Start progress");

        // Validator: starting needs an assignee.
        HttpResponse<String> unassigned = transition(member, issueKey, "Start progress", 0, null);
        assertThat(unassigned.statusCode()).isEqualTo(400);
        assertThat(unassigned.body()).contains("Assignee is required");

        member.browser().patchJson("/api/v1/issues/" + issueKey, json(Map.of("version", 0, "assigneeId", member.userId())));
        assertThat(transition(member, issueKey, "Start progress", 1, null).statusCode()).isEqualTo(200);
        assertThat(transition(member, issueKey, "Submit for review", 2, null).statusCode()).isEqualTo(200);

        // Condition: the assignee can't approve their own work.
        assertThat(names(get(member, issueKey).get("transitions"))).doesNotContain("Approve");
        assertThat(transition(member, issueKey, "Approve", 3, DONE_RESOLUTION).statusCode()).isEqualTo(403);
        assertThat(names(get(reviewer, issueKey).get("transitions"))).contains("Approve");

        // Invariant 6: Done needs a resolution...
        HttpResponse<String> noResolution = transition(reviewer, issueKey, "Approve", 3, null);
        assertThat(noResolution.statusCode()).isEqualTo(400);
        assertThat(noResolution.body()).contains("needs a resolution");
        JsonNode done = read(transition(reviewer, issueKey, "Approve", 3, DONE_RESOLUTION).body());
        assertThat(done.get("status").get("category").asString()).isEqualTo("DONE");
        assertThat(done.get("resolution").get("name").asString()).isEqualTo("Done");
        assertThat(done.get("resolvedAt").isNull()).isFalse();

        // ...and leaving Done clears it.
        JsonNode reopened = read(transition(member, issueKey, "Reopen", 4, null).body());
        assertThat(reopened.get("status").get("name").asString()).isEqualTo("To Do");
        assertThat(reopened.get("resolution").isNull()).isTrue();
        assertThat(reopened.get("resolvedAt").isNull()).isTrue();

        JsonNode transitionEntry = read(member.browser().get("/api/v1/issues/" + issueKey + "/history").body()).get(0);
        assertThat(transitionEntry.get("action").asString()).isEqualTo("transition");
        assertThat(item(transitionEntry, "status").get("from").asString()).isEqualTo("Done");
        assertThat(item(transitionEntry, "resolution").get("from").asString()).isEqualTo("Done");
    }

    @Test
    void transitionsMustBeAvailableFromTheCurrentStatus() {
        String issueKey = create(member, Map.of("issueTypeId", TASK, "summary", "Skip ahead")).get("key").asString();

        HttpResponse<String> response = transition(member, issueKey, "Approve", 0, DONE_RESOLUTION);

        assertThat(response.statusCode()).isEqualTo(409);
        assertThat(response.body()).contains("isn't available from To Do");
    }

    // ---- Invariants --------------------------------------------------------------------------------

    @Test
    void hierarchyRulesHold() {
        String epic = create(member, Map.of("issueTypeId", EPIC, "summary", "Epic")).get("key").asString();
        String story = create(member, Map.of("issueTypeId", STORY, "summary", "Story", "parentKey", epic)).get("key").asString();
        create(member, Map.of("issueTypeId", SUB_TASK, "summary", "Sub-task", "parentKey", story));

        assertRejected(Map.of("issueTypeId", SUB_TASK, "summary", "Orphan"), "needs a parent");
        assertRejected(Map.of("issueTypeId", SUB_TASK, "summary", "Too high", "parentKey", epic), "exactly one level above");
        assertRejected(Map.of("issueTypeId", EPIC, "summary", "Nested epic", "parentKey", epic), "can't have a parent");

        String other = newProject();
        String foreignEpic = create(member, other, Map.of("issueTypeId", EPIC, "summary", "Elsewhere")).get("key").asString();
        assertRejected(Map.of("issueTypeId", STORY, "summary", "Cross", "parentKey", foreignEpic), "same project");

        JsonNode epicView = get(member, epic);
        assertThat(epicView.get("children").get(0).get("key").asString()).isEqualTo(story);
    }

    @Test
    void issueTypesComponentsAndAssigneesMustFitTheProject() {
        String typeName = "Spike " + UUID.randomUUID().toString().substring(0, 6);
        String spike = read(admin.browser().postJson("/api/v1/admin/config/issue-types",
                json(Map.of("name", typeName, "level", 0))).body()).get("id").asString();
        assertRejected(Map.of("issueTypeId", spike, "summary", "Not in scheme"), "isn't available in this project");

        String otherProject = newProject();
        String foreignComponent = read(admin.browser().postJson("/api/v1/projects/" + otherProject + "/components",
                json(Map.of("name", "Elsewhere"))).body()).get("id").asString();
        assertRejected(Map.of("issueTypeId", TASK, "summary", "Wrong component", "componentIds", List.of(foreignComponent)),
                "belong to the issue's project");
        assertRejected(Map.of("issueTypeId", TASK, "summary", "Viewer assignee", "assigneeId", viewer.userId()),
                "can't be assigned");
    }

    @Test
    void permissionsGovernEveryAction() {
        String issueKey = create(member, Map.of("issueTypeId", TASK, "summary", "Guarded")).get("key").asString();

        assertThat(viewer.browser().postJson("/api/v1/projects/" + key + "/issues",
                json(Map.of("issueTypeId", TASK, "summary", "Nope"))).statusCode()).isEqualTo(403);
        assertThat(viewer.browser().get("/api/v1/issues/" + issueKey).statusCode()).isEqualTo(200);
        assertThat(viewer.browser().patchJson("/api/v1/issues/" + issueKey,
                json(Map.of("version", 0, "summary", "Nope"))).statusCode()).isEqualTo(403);
        assertThat(get(viewer, issueKey).get("transitions")).isEmpty();
        // Invisible to outsiders and to tracker admins without a role (decision M2-2).
        SignedIn trackerAdmin = signedIn(true);
        assertThat(outsider.browser().get("/api/v1/issues/" + issueKey).statusCode()).isEqualTo(404);
        assertThat(trackerAdmin.browser().get("/api/v1/issues/" + issueKey).statusCode()).isEqualTo(404);
    }

    @Test
    void everyChangeWritesOneHistoryGroupAndOneOutboxEvent() {
        String issueKey = create(member, Map.of("issueTypeId", TASK, "summary", "Counted")).get("key").asString();
        UUID id = UUID.fromString(get(member, issueKey).get("id").asString());

        member.browser().patchJson("/api/v1/issues/" + issueKey, json(Map.of("version", 0, "summary", "Counted 2",
                "labels", List.of("ui", "auth"))));
        transition(member, issueKey, "Start progress", 1, null); // refused: no assignee → nothing written
        member.browser().postJson("/api/v1/issues/" + issueKey + "/comments", json(Map.of("body", doc("Looks good"))));

        assertThat(dsl.fetchCount(CHANGE_GROUP, CHANGE_GROUP.ISSUE_ID.eq(id))).isEqualTo(3);
        assertThat(dsl.select(OUTBOX_EVENT.EVENT_TYPE).from(OUTBOX_EVENT).where(OUTBOX_EVENT.AGGREGATE_ID.eq(id))
                .orderBy(OUTBOX_EVENT.ID).fetch(OUTBOX_EVENT.EVENT_TYPE))
                .containsExactly("issue.created", "issue.updated", "comment.created");
        assertThatThrownBy(() -> dsl.deleteFrom(CHANGE_ITEM).execute()).rootCause().hasMessageContaining("append-only");
    }

    // ---- Delete and restore ------------------------------------------------------------------------

    @Test
    void deletedIssuesAreHiddenAndProjectAdministratorsRestoreThem() {
        String parent = create(member, Map.of("issueTypeId", STORY, "summary", "Parent")).get("key").asString();
        String child = create(member, Map.of("issueTypeId", SUB_TASK, "summary", "Child", "parentKey", parent))
                .get("key").asString();

        assertThat(member.browser().delete("/api/v1/issues/" + child).statusCode()).isEqualTo(403);
        assertThat(admin.browser().delete("/api/v1/issues/" + parent).statusCode()).isEqualTo(409);
        assertThat(admin.browser().delete("/api/v1/issues/" + child).statusCode()).isEqualTo(204);

        assertThat(member.browser().get("/api/v1/issues/" + child).statusCode()).isEqualTo(404);
        assertThat(member.browser().get("/api/v1/projects/" + key + "/issues/deleted").statusCode()).isEqualTo(403);
        assertThat(admin.browser().get("/api/v1/projects/" + key + "/issues/deleted").body()).contains(child);

        assertThat(admin.browser().postJson("/api/v1/issues/" + child + "/restore", "").statusCode()).isEqualTo(200);
        assertThat(member.browser().get("/api/v1/issues/" + child).statusCode()).isEqualTo(200);
    }

    // ---- Comments and rich text --------------------------------------------------------------------

    @Test
    void commentsFollowOwnAndAllPermissions() {
        String issueKey = create(member, Map.of("issueTypeId", TASK, "summary", "Discuss")).get("key").asString();
        String path = "/api/v1/issues/" + issueKey + "/comments";
        JsonNode comment = read(member.browser().postJson(path, json(Map.of("body", doc("First")))).body());
        String commentPath = path + "/" + comment.get("id").asString();

        assertThat(viewer.browser().postJson(path, json(Map.of("body", doc("Hi")))).statusCode()).isEqualTo(403);
        assertThat(reviewer.browser().putJson(commentPath, json(Map.of("body", doc("Hijack"), "version", 0))).statusCode())
                .isEqualTo(403);
        assertThat(member.browser().putJson(commentPath, json(Map.of("body", doc("Edited"), "version", 0))).statusCode())
                .isEqualTo(200);
        assertThat(admin.browser().putJson(commentPath, json(Map.of("body", doc("Moderated"), "version", 1))).statusCode())
                .isEqualTo(200);
        assertThat(reviewer.browser().delete(commentPath).statusCode()).isEqualTo(403);
        assertThat(member.browser().delete(commentPath).statusCode()).isEqualTo(204);
        assertThat(read(member.browser().get(path).body())).isEmpty();
    }

    @Test
    void richTextIsValidatedNotSanitised() {
        Map<String, Object> script = Map.of("type", "doc", "content", List.of(Map.of("type", "script")));
        Map<String, Object> jsLink = Map.of("type", "doc", "content", List.of(Map.of("type", "paragraph", "content",
                List.of(Map.of("type", "text", "text", "click", "marks",
                        List.of(Map.of("type", "link", "attrs", Map.of("href", "javascript:alert(1)"))))))));
        Map<String, Object> htmlAttr = Map.of("type", "doc", "content", List.of(Map.of("type", "paragraph",
                "attrs", Map.of("onclick", "x"))));

        for (Map<String, Object> bad : List.of(script, jsLink, htmlAttr)) {
            HttpResponse<String> response = member.browser().postJson("/api/v1/projects/" + key + "/issues",
                    json(Map.of("issueTypeId", TASK, "summary", "XSS", "description", bad)));
            assertThat(response.statusCode()).isEqualTo(400);
            assertThat(response.body()).contains("Invalid rich text");
        }
        JsonNode ok = create(member, Map.of("issueTypeId", TASK, "summary", "Fine", "description", doc("Plain words")));
        assertThat(ok.get("description").toString()).contains("Plain words");
    }

    // ---- Configuration in use ----------------------------------------------------------------------

    @Test
    void configurationInUseIsProtected() {
        String component = read(admin.browser().postJson("/api/v1/projects/" + key + "/components",
                json(Map.of("name", "In use " + UUID.randomUUID().toString().substring(0, 6)))).body()).get("id").asString();
        create(member, Map.of("issueTypeId", TASK, "summary", "Uses component", "componentIds", List.of(component)));

        assertThat(admin.browser().delete("/api/v1/projects/" + key + "/components/" + component).statusCode()).isEqualTo(409);
        assertThat(admin.browser().putJson("/api/v1/projects/" + key + "/configuration", json(Map.of(
                "issueTypeSchemeId", "00000000-0000-0000-0000-000000002001",
                "workflowSchemeId", "00000000-0000-0000-0000-000000003002"))).statusCode()).isEqualTo(409);
    }

    // ---- helpers -------------------------------------------------------------------------------------

    private JsonNode create(SignedIn user, Map<String, Object> body) {
        return create(user, key, body);
    }

    private JsonNode create(SignedIn user, String projectKey, Map<String, Object> body) {
        HttpResponse<String> response = user.browser().postJson("/api/v1/projects/" + projectKey + "/issues", json(body));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return read(response.body());
    }

    private void assertRejected(Map<String, Object> body, String reason) {
        HttpResponse<String> response = member.browser().postJson("/api/v1/projects/" + key + "/issues", json(body));
        assertThat(response.statusCode()).as(reason).isEqualTo(400);
        assertThat(response.body()).as(reason).contains(reason);
    }

    private JsonNode get(SignedIn user, String issueKey) {
        return read(user.browser().get("/api/v1/issues/" + issueKey).body());
    }

    private HttpResponse<String> transition(SignedIn user, String issueKey, String name, int version, String resolution) {
        Map<String, Object> body = new HashMap<>();
        body.put("transition", name);
        body.put("version", version);
        if (resolution != null) {
            body.put("resolutionId", resolution);
        }
        return user.browser().postJson("/api/v1/issues/" + issueKey + "/transitions", json(body));
    }

    private static List<String> names(JsonNode transitions) {
        List<String> names = new ArrayList<>();
        transitions.forEach(t -> names.add(t.get("name").asString()));
        return names;
    }

    private static JsonNode item(JsonNode entry, String field) {
        for (JsonNode item : entry.get("items")) {
            if (item.get("field").asString().equals(field)) {
                return item;
            }
        }
        throw new AssertionError("No " + field + " in " + entry);
    }

    static Map<String, Object> doc(String text) {
        return Map.of("type", "doc", "content", List.of(Map.of("type", "paragraph", "content",
                List.of(Map.of("type", "text", "text", text)))));
    }
}
