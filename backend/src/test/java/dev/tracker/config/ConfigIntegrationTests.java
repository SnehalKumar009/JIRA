package dev.tracker.config;

import static dev.tracker.jooq.Tables.AUDIT_EVENT;
import static dev.tracker.jooq.Tables.WORKFLOW_TRANSITION;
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
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

class ConfigIntegrationTests extends KeycloakIntegrationTest {

    static final String TODO = "00000000-0000-0000-0000-00000000c001";
    static final String IN_PROGRESS = "00000000-0000-0000-0000-00000000c002";
    static final String IN_REVIEW = "00000000-0000-0000-0000-00000000c003";
    static final String DONE = "00000000-0000-0000-0000-00000000c004";
    static final String STORY = "00000000-0000-0000-0000-00000000d002";
    static final String TASK = "00000000-0000-0000-0000-00000000d003";
    static final String SUB_TASK = "00000000-0000-0000-0000-00000000d005";
    static final String DEFAULT_ISSUE_TYPE_SCHEME = "00000000-0000-0000-0000-000000002001";
    static final String ADMIN_CONFIG = "/api/v1/admin/config";

    @Autowired
    DSLContext dsl;

    @Test
    void defaultsAreSeededAndReadableByEveryone() {
        SignedIn user = signedIn(false);

        assertThat(user.browser().get("/api/v1/config/statuses").body()).contains("To Do", "In Progress", "In Review", "Done");
        JsonNode types = read(user.browser().get("/api/v1/config/issue-types").body());
        assertThat(types.get(0).get("name").asString()).isEqualTo("Epic");
        assertThat(types.toString()).contains("Story", "Task", "Bug", "Sub-task");
        JsonNode priorities = read(user.browser().get("/api/v1/config/priorities").body());
        assertThat(priorities.get(0).get("name").asString()).isEqualTo("Highest");
        assertThat(priorities.get(2).get("isDefault").asBoolean()).isTrue();
        assertThat(user.browser().get("/api/v1/config/fields").body()).contains("\"key\":\"assignee\"", "\"key\":\"storypoints\"");
    }

    @Test
    void newProjectsGetWorkflowsByProjectType() {
        SignedIn admin = signedIn(true);
        String software = createProject(admin, "software");
        String business = createProject(admin, "business");

        JsonNode softwareConfig = read(admin.browser().get("/api/v1/projects/" + software + "/configuration").body());
        assertThat(workflowOf(softwareConfig, "Story")).isEqualTo("Development workflow");
        assertThat(workflowOf(softwareConfig, "Epic")).isEqualTo("Simple workflow");
        assertThat(workflowOf(softwareConfig, "Sub-task")).isEqualTo("Simple workflow");
        assertThat(softwareConfig.toString()).contains("\"not_assignee\"", "\"field_required\"");

        JsonNode businessConfig = read(admin.browser().get("/api/v1/projects/" + business + "/configuration").body());
        assertThat(workflowOf(businessConfig, "Story")).isEqualTo("Simple workflow");
    }

    /** M3 exit criterion: create, publish and attach a workflow through a scheme. */
    @Test
    void aNewWorkflowIsCreatedPublishedAndAttachedThroughAScheme() {
        SignedIn admin = signedIn(true);
        String key = createProject(admin, "software");
        String name = "Triage " + UUID.randomUUID();
        JsonNode created = read(admin.browser().postJson(ADMIN_CONFIG + "/workflows", json(Map.of(
                "name", name, "definition", definition(List.of(TODO, IN_PROGRESS, DONE), TODO)))).body());
        String workflowId = created.get("id").asString();
        assertThat(created.get("live").isNull()).isTrue();
        assertThat(created.get("draft").get("version").asInt()).isEqualTo(1);

        // A scheme can't point at a workflow that has only a draft.
        HttpResponse<String> tooEarly = admin.browser().postJson(ADMIN_CONFIG + "/workflow-schemes",
                json(Map.of("name", "Triage scheme " + UUID.randomUUID(), "defaultWorkflowId", workflowId)));
        assertThat(tooEarly.statusCode()).isEqualTo(400);
        assertThat(tooEarly.body()).contains("only a draft");

        assertThat(read(admin.browser().postJson(ADMIN_CONFIG + "/workflows/" + workflowId + "/publish", "").body())
                .get("live").get("version").asInt()).isEqualTo(1);
        String schemeId = read(admin.browser().postJson(ADMIN_CONFIG + "/workflow-schemes",
                json(Map.of("name", "Triage scheme " + UUID.randomUUID(), "defaultWorkflowId", workflowId))).body())
                .get("id").asString();

        HttpResponse<String> assigned = admin.browser().putJson("/api/v1/projects/" + key + "/configuration",
                json(Map.of("issueTypeSchemeId", DEFAULT_ISSUE_TYPE_SCHEME, "workflowSchemeId", schemeId)));
        assertThat(assigned.statusCode()).isEqualTo(200);
        assertThat(workflowOf(read(assigned.body()), "Story")).isEqualTo(name);
        assertThat(auditActions(admin)).contains("config.workflow.create", "config.workflow.publish",
                "config.workflow-scheme.create", "config.project.assign");
    }

    /** M3 exit criterion: invalid configurations are rejected, each with a reason. */
    @Test
    void invalidConfigurationsAreRejected() {
        SignedIn admin = signedIn(true);
        Map<String, Object> noInitial = Map.of("statuses", List.of(TODO, DONE), "initialStatusId", IN_PROGRESS,
                "transitions", List.of(transition("Finish", List.of(TODO), DONE, List.of(), List.of())));
        Map<String, Object> unreachable = definition(List.of(TODO, IN_PROGRESS, DONE), TODO,
                transition("Finish", List.of(TODO), DONE, List.of(), List.of()));
        Map<String, Object> unknownRule = definition(List.of(TODO, DONE), TODO,
                transition("Finish", List.of(TODO), DONE, List.of(Map.of("type", "magic")), List.of()));
        Map<String, Object> systemField = definition(List.of(TODO, DONE), TODO,
                transition("Finish", List.of(TODO), DONE, List.of(), List.of(Map.of("type", "field_required", "field", "created"))));
        Map<String, Object> unknownRole = definition(List.of(TODO, DONE), TODO,
                transition("Finish", List.of(TODO), DONE, List.of(Map.of("type", "in_role", "roleId", UUID.randomUUID().toString())), List.of()));

        assertRejected(admin, noInitial, "initial status");
        assertRejected(admin, unreachable, "can't be reached");
        assertRejected(admin, unknownRule, "unknown condition magic");
        assertRejected(admin, systemField, "isn't a field people can set");
        assertRejected(admin, unknownRole, "unknown role");

        HttpResponse<String> badDefault = admin.browser().postJson(ADMIN_CONFIG + "/issue-type-schemes", json(Map.of(
                "name", "Bad " + UUID.randomUUID(), "issueTypeIds", List.of(STORY), "defaultIssueTypeId", TASK)));
        assertThat(badDefault.statusCode()).isEqualTo(400);
        assertThat(badDefault.body()).contains("default issue type");
        HttpResponse<String> orphanSubTasks = admin.browser().postJson(ADMIN_CONFIG + "/issue-type-schemes", json(Map.of(
                "name", "Bad " + UUID.randomUUID(), "issueTypeIds", List.of(SUB_TASK), "defaultIssueTypeId", SUB_TASK)));
        assertThat(orphanSubTasks.statusCode()).isEqualTo(400);
        assertThat(orphanSubTasks.body()).contains("need a standard type");
    }

    /** Decision M3-3 and MD2: publishing goes live everywhere; while in use, versions only add statuses. */
    @Test
    void publishingIsLiveEverywhereAndAdditiveOnlyWhileInUse() {
        SignedIn admin = signedIn(true);
        String key = createProject(admin, "software");
        String name = "Flow " + UUID.randomUUID();
        String workflowId = read(admin.browser().postJson(ADMIN_CONFIG + "/workflows", json(Map.of(
                "name", name, "definition", definition(List.of(TODO, DONE), TODO)))).body()).get("id").asString();
        admin.browser().postJson(ADMIN_CONFIG + "/workflows/" + workflowId + "/publish", "");
        String schemeId = read(admin.browser().postJson(ADMIN_CONFIG + "/workflow-schemes",
                json(Map.of("name", "Flow scheme " + UUID.randomUUID(), "defaultWorkflowId", workflowId))).body())
                .get("id").asString();
        admin.browser().putJson("/api/v1/projects/" + key + "/configuration",
                json(Map.of("issueTypeSchemeId", DEFAULT_ISSUE_TYPE_SCHEME, "workflowSchemeId", schemeId)));

        // Adding a status: allowed, and live in the project at once.
        assertThat(admin.browser().putJson(ADMIN_CONFIG + "/workflows/" + workflowId + "/draft",
                json(definition(List.of(TODO, IN_PROGRESS, DONE), TODO))).statusCode()).isEqualTo(200);
        admin.browser().postJson(ADMIN_CONFIG + "/workflows/" + workflowId + "/publish", "");
        JsonNode story = typeConfig(read(admin.browser().get("/api/v1/projects/" + key + "/configuration").body()), "Story");
        assertThat(story.get("workflow").get("version").asInt()).isEqualTo(2);
        assertThat(story.get("workflow").get("definition").get("statuses").toString()).contains(IN_PROGRESS);

        // Removing one: refused while the workflow is in use; the draft can be discarded.
        admin.browser().putJson(ADMIN_CONFIG + "/workflows/" + workflowId + "/draft",
                json(definition(List.of(TODO, DONE), TODO)));
        HttpResponse<String> removal = admin.browser().postJson(ADMIN_CONFIG + "/workflows/" + workflowId + "/publish", "");
        assertThat(removal.statusCode()).isEqualTo(409);
        assertThat(removal.body()).contains("In Progress");
        assertThat(admin.browser().delete(ADMIN_CONFIG + "/workflows/" + workflowId + "/draft").statusCode()).isEqualTo(200);
    }

    @Test
    void publishedVersionsAreImmutableInTheDatabaseItself() {
        assertThatThrownBy(() -> dsl.update(WORKFLOW_TRANSITION)
                .set(WORKFLOW_TRANSITION.NAME, "Hacked")
                .where(WORKFLOW_TRANSITION.NAME.eq("Approve"))
                .execute())
                .rootCause().hasMessageContaining("immutable");
    }

    @Test
    void onlyTrackerAdminsChangeConfiguration() {
        SignedIn admin = signedIn(true);
        SignedIn projectAdmin = signedIn(false);
        String key = createProject(admin, "software");
        admin.browser().postJson("/api/v1/projects/" + key + "/roles/" + ProjectRole.ADMINISTRATOR + "/actors",
                json(Map.of("userId", projectAdmin.userId())));

        assertThat(projectAdmin.browser().postJson(ADMIN_CONFIG + "/statuses",
                json(Map.of("name", "Blocked", "category", "IN_PROGRESS"))).statusCode()).isEqualTo(403);
        assertThat(projectAdmin.browser().get(ADMIN_CONFIG + "/workflows").statusCode()).isEqualTo(403);
        // A project Administrator reads the project's configuration but can't switch its schemes.
        assertThat(projectAdmin.browser().get("/api/v1/projects/" + key + "/configuration").statusCode()).isEqualTo(200);
        assertThat(projectAdmin.browser().putJson("/api/v1/projects/" + key + "/configuration",
                json(Map.of("issueTypeSchemeId", DEFAULT_ISSUE_TYPE_SCHEME,
                        "workflowSchemeId", "00000000-0000-0000-0000-000000003002"))).statusCode()).isEqualTo(403);
    }

    @Test
    void catalogueRulesHold() {
        SignedIn admin = signedIn(true);
        String name = "Blocked " + UUID.randomUUID().toString().substring(0, 8);
        assertThat(admin.browser().postJson(ADMIN_CONFIG + "/statuses",
                json(Map.of("name", name, "category", "IN_PROGRESS"))).statusCode()).isEqualTo(201);
        assertThat(admin.browser().postJson(ADMIN_CONFIG + "/statuses",
                json(Map.of("name", name.toUpperCase(), "category", "TODO"))).statusCode()).isEqualTo(409);

        String medium = "00000000-0000-0000-0000-00000000e003";
        assertThat(admin.browser().postJson(ADMIN_CONFIG + "/priorities/" + medium + "/retire", "").statusCode())
                .isEqualTo(409);
        assertThat(admin.browser().putJson(ADMIN_CONFIG + "/priorities/order",
                json(Map.of("ids", List.of(medium)))).statusCode()).isEqualTo(400);
    }

    // ---- helpers -------------------------------------------------------------------------------------

    private void assertRejected(SignedIn admin, Map<String, Object> definition, String reason) {
        HttpResponse<String> response = admin.browser().postJson(ADMIN_CONFIG + "/workflows",
                json(Map.of("name", "Invalid " + UUID.randomUUID(), "definition", definition)));
        assertThat(response.statusCode()).as(reason).isEqualTo(400);
        assertThat(response.body()).as(reason).contains(reason);
    }

    private static String createProject(SignedIn admin, String type) {
        String key = newProjectKey();
        admin.browser().postJson("/api/v1/projects", json(Map.of("key", key, "name", "Config " + key, "type", type)));
        return key;
    }

    /** Statuses in order, with transitions from each one to the next and back to the first. */
    private static Map<String, Object> definition(List<String> statuses, String initial) {
        List<Map<String, Object>> transitions = new ArrayList<>();
        for (int i = 1; i < statuses.size(); i++) {
            transitions.add(transition("To " + i, List.of(statuses.get(i - 1)), statuses.get(i), List.of(), List.of()));
        }
        return Map.of("statuses", statuses, "initialStatusId", initial, "transitions", transitions);
    }

    private static Map<String, Object> definition(List<String> statuses, String initial, Map<String, Object> transition) {
        return Map.of("statuses", statuses, "initialStatusId", initial, "transitions", List.of(transition));
    }

    private static Map<String, Object> transition(String name, List<String> from, String to,
            List<Map<String, String>> conditions, List<Map<String, String>> validators) {
        return Map.of("name", name, "from", from, "fromAny", false, "to", to,
                "conditions", conditions, "validators", validators);
    }

    private static JsonNode typeConfig(JsonNode config, String typeName) {
        for (JsonNode type : config.get("issueTypes")) {
            if (type.get("issueType").get("name").asString().equals(typeName)) {
                return type;
            }
        }
        throw new AssertionError("No issue type " + typeName + " in " + config);
    }

    private static String workflowOf(JsonNode config, String typeName) {
        return typeConfig(config, typeName).get("workflow").get("name").asString();
    }

    private List<String> auditActions(SignedIn user) {
        return dsl.select(AUDIT_EVENT.ACTION).from(AUDIT_EVENT).where(AUDIT_EVENT.ACTOR_USER_ID.eq(user.userId()))
                .fetch(AUDIT_EVENT.ACTION);
    }
}
