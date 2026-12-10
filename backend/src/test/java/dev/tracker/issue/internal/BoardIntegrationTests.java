package dev.tracker.issue.internal;

import static dev.tracker.jooq.Tables.ISSUE;
import static dev.tracker.jooq.Tables.PROJECT;
import static dev.tracker.support.SignedIn.json;
import static dev.tracker.support.SignedIn.newProjectKey;
import static dev.tracker.support.SignedIn.read;
import static org.assertj.core.api.Assertions.assertThat;

import dev.tracker.access.ProjectRole;
import dev.tracker.support.KeycloakIntegrationTest;
import dev.tracker.support.SignedIn;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class BoardIntegrationTests extends KeycloakIntegrationTest {

    static final String TASK = "00000000-0000-0000-0000-00000000d003";
    static final String TODO = "00000000-0000-0000-0000-00000000c001";
    static final String IN_PROGRESS = "00000000-0000-0000-0000-00000000c002";
    static final String IN_REVIEW = "00000000-0000-0000-0000-00000000c003";
    static final String DONE = "00000000-0000-0000-0000-00000000c004";

    @Autowired
    DSLContext dsl;

    @Autowired
    RankRebalancer rebalancer;

    SignedIn admin;
    SignedIn member;
    SignedIn reviewer;
    SignedIn viewer;
    SignedIn outsider;

    @BeforeAll
    void setUp() {
        admin = signedIn(true);
        member = signedIn(false);
        reviewer = signedIn(false);
        viewer = signedIn(false);
        outsider = signedIn(false);
    }

    private String project(String type) {
        String key = newProjectKey();
        admin.browser().postJson("/api/v1/projects", json(Map.of("key", key, "name", "Board " + key, "type", type)));
        role(key, ProjectRole.MEMBER, member);
        role(key, ProjectRole.MEMBER, reviewer);
        role(key, ProjectRole.VIEWER, viewer);
        return key;
    }

    private void role(String key, UUID role, SignedIn user) {
        admin.browser().postJson("/api/v1/projects/" + key + "/roles/" + role + "/actors", json(Map.of("userId", user.userId())));
    }

    // ---- Default boards ----------------------------------------------------------------------------

    @Test
    void everyProjectGetsABoardFromItsWorkflow() {
        JsonNode software = board(project("software"));
        assertThat(columnNames(software)).containsExactly("To Do", "In Progress", "In Review", "Done");
        assertThat(software.get("unmappedStatuses")).isEmpty();

        JsonNode business = board(project("business"));
        assertThat(columnNames(business)).containsExactly("To Do", "In Progress", "Done");
    }

    // ---- Moves: transitions with their rules (exit criterion) --------------------------------------

    @Test
    void forbiddenMovesAreRejectedWithTheReason() {
        String key = project("software");
        String issue = createTask(key, "Card");

        // Dragging to In Progress runs "Start progress", whose validator needs an assignee.
        HttpResponse<String> unassigned = transition(member, issue, "Start progress", 0, null);
        assertThat(unassigned.statusCode()).isEqualTo(400);
        assertThat(unassigned.body()).contains("Assignee is required");

        member.browser().patchJson("/api/v1/issues/" + issue, json(Map.of("version", 0, "assigneeId", member.userId())));
        transition(member, issue, "Start progress", 1, null);
        transition(member, issue, "Submit for review", 2, null);

        // While dragging, the board asks where the card may go, and why not elsewhere.
        JsonNode moves = read(member.browser().get("/api/v1/issues/" + issue + "/moves").body());
        Map<String, JsonNode> byName = new HashMap<>();
        moves.forEach(m -> byName.put(m.get("name").asString(), m));
        assertThat(byName.get("Request changes").get("allowed").asBoolean()).isTrue();
        assertThat(byName.get("Approve").get("allowed").asBoolean()).isFalse();
        assertThat(byName.get("Approve").get("reason").asString()).contains("the assignee may not use it");
        assertThat(read(viewer.browser().get("/api/v1/issues/" + issue + "/moves").body()).get(0).get("reason").asString())
                .contains("permission");

        // Dragging to Done runs "Approve", which the assignee may not use.
        HttpResponse<String> ownWork = transition(member, issue, "Approve", 3, "00000000-0000-0000-0000-00000000f001");
        assertThat(ownWork.statusCode()).isEqualTo(403);
        assertThat(ownWork.body()).contains("You can't use 'Approve' on this issue: the assignee may not use it");
        // A viewer can't move cards at all.
        assertThat(transition(viewer, issue, "Request changes", 3, null).statusCode()).isEqualTo(403);
        assertThat(viewer.browser().postJson("/api/v1/issues/" + issue + "/rank",
                json(Map.of("afterKey", issue))).statusCode()).isEqualTo(403);

        // The reviewer can; the card then shows in the Done column.
        assertThat(transition(reviewer, issue, "Approve", 3, "00000000-0000-0000-0000-00000000f001").statusCode())
                .isEqualTo(200);
        assertThat(keysIn(cards(member, board(key)), 3)).containsExactly(issue);
    }

    // ---- Ranking (exit criterion) ------------------------------------------------------------------

    @Test
    void reRankingRewritesOnlyTheMovedIssue() {
        String key = project("software");
        String a = createTask(key, "A");
        String b = createTask(key, "B");
        String c = createTask(key, "C");
        JsonNode board = board(key);
        assertThat(keysIn(cards(member, board), 0)).containsExactly(a, b, c); // new issues go to the bottom

        Map<Long, String> before = ranks(key);
        HttpResponse<String> moved = member.browser().postJson("/api/v1/issues/" + c + "/rank",
                json(Map.of("beforeKey", a)));
        assertThat(moved.statusCode()).isEqualTo(204);
        Map<Long, String> after = ranks(key);

        assertThat(keysIn(cards(member, board), 0)).containsExactly(c, a, b);
        assertThat(after.get(1L)).isEqualTo(before.get(1L));
        assertThat(after.get(2L)).isEqualTo(before.get(2L));
        assertThat(after.get(3L)).isNotEqualTo(before.get(3L));

        // Neighbours that are no longer adjacent in that order are refused, not guessed.
        assertThat(member.browser().postJson("/api/v1/issues/" + a + "/rank",
                json(Map.of("afterKey", b, "beforeKey", c))).statusCode()).isEqualTo(409);
    }

    @Test
    void rebalancingKeepsTheOrderAndShortensRanks() {
        String key = project("software");
        String a = createTask(key, "A");
        String b = createTask(key, "B");
        String c = createTask(key, "C");
        // Keep splitting the gap just below A: ranks there grow by a digit every ~5 moves.
        for (int i = 0; i < 70; i++) {
            String moving = i % 2 == 0 ? c : b;
            String other = i % 2 == 0 ? b : c;
            member.browser().postJson("/api/v1/issues/" + moving + "/rank", json(Map.of("afterKey", a, "beforeKey", other)));
        }
        List<String> order = keysIn(cards(member, board(key)), 0);
        assertThat(ranks(key).values().stream().mapToInt(String::length).max().orElseThrow())
                .isGreaterThan(LexoRank.MAX_LENGTH);

        rebalancer.rebalance();

        assertThat(keysIn(cards(member, board(key)), 0)).isEqualTo(order);
        assertThat(ranks(key).values()).allMatch(r -> r.length() <= LexoRank.WIDTH + 1);
    }

    // ---- Configuration -----------------------------------------------------------------------------

    @Test
    void boardConfigurationIsValidatedAndRestricted() {
        String key = project("software");
        JsonNode board = board(key);
        String path = "/api/v1/boards/" + board.get("id").asString();

        // Invariant 7: one status, one column.
        HttpResponse<String> twice = admin.browser().putJson(path, update(board, List.of(
                column("Open", TODO, IN_PROGRESS), column("Busy", IN_PROGRESS)), List.of()));
        assertThat(twice.statusCode()).isEqualTo(400);
        assertThat(twice.body()).contains("In Progress is in more than one column");

        HttpResponse<String> badFilter = admin.browser().putJson(path, update(board, columnsOf(board),
                List.of(Map.of("name", "Mine", "jql", "assignee = nobody-at-all"))));
        assertThat(badFilter.statusCode()).isEqualTo(400);
        assertThat(read(badFilter.body()).get("column").asInt()).isEqualTo(12);

        Map<String, Object> ordered = updateBody(board, columnsOf(board), List.of());
        ordered.put("jql", "labels = ui ORDER BY created");
        assertThat(admin.browser().putJson(path, json(ordered)).statusCode()).isEqualTo(400);

        assertThat(member.browser().putJson(path, update(board, columnsOf(board), List.of())).statusCode()).isEqualTo(403);
        assertThat(outsider.browser().get(path).statusCode()).isEqualTo(404);
        assertThat(outsider.browser().get(path + "/cards").statusCode()).isEqualTo(404);
        assertThat(admin.browser().delete(path).statusCode()).isEqualTo(409); // the project's only board

        // Merge To Do and In Progress, add a WIP limit, save; a stale version then conflicts.
        HttpResponse<String> saved = admin.browser().putJson(path, update(board, List.of(
                columnWithWip("Open", 2, TODO, IN_PROGRESS), column("Review", IN_REVIEW), column("Done", DONE)), List.of()));
        assertThat(saved.statusCode()).isEqualTo(200);
        assertThat(columnNames(read(saved.body()))).containsExactly("Open", "Review", "Done");
        assertThat(read(saved.body()).get("columns").get(0).get("wipMax").asInt()).isEqualTo(2);
        assertThat(admin.browser().putJson(path, update(board, columnsOf(board), List.of())).statusCode()).isEqualTo(409);
    }

    @Test
    void quickFiltersAndBoardJqlNarrowTheCards() {
        String key = project("software");
        String mine = createTask(key, "Mine");
        member.browser().patchJson("/api/v1/issues/" + mine, json(Map.of("version", 0, "assigneeId", member.userId(),
                "labels", List.of("ui"))));
        createTask(key, "Someone else's");
        JsonNode board = board(key);
        JsonNode saved = read(admin.browser().putJson("/api/v1/boards/" + board.get("id").asString(), update(board,
                columnsOf(board), List.of(Map.of("name", "Only mine", "jql", "assignee = currentUser()")))).body());
        String filterId = saved.get("quickFilters").get(0).get("id").asString();

        assertThat(keysIn(cards(member, board), 0)).hasSize(2);
        JsonNode filtered = read(member.browser().get("/api/v1/boards/" + board.get("id").asString()
                + "/cards?quickFilter=" + filterId).body());
        assertThat(keysIn(filtered, 0)).containsExactly(mine);
        assertThat(filtered.get(0).get("total").asLong()).isEqualTo(1);

        Map<String, Object> scoped = updateBody(saved, columnsOf(saved), List.of());
        scoped.put("jql", "labels = ui");
        admin.browser().putJson("/api/v1/boards/" + board.get("id").asString(), json(scoped));
        assertThat(keysIn(cards(member, board), 0)).containsExactly(mine);
    }

    // ---- helpers -------------------------------------------------------------------------------------

    private JsonNode board(String key) {
        String id = read(member.browser().get("/api/v1/projects/" + key + "/boards").body()).get(0).get("id").asString();
        return read(admin.browser().get("/api/v1/boards/" + id).body());
    }

    private static JsonNode cards(SignedIn user, JsonNode board) {
        return read(user.browser().get("/api/v1/boards/" + board.get("id").asString() + "/cards").body());
    }

    private static List<String> keysIn(JsonNode columns, int column) {
        List<String> keys = new ArrayList<>();
        columns.get(column).get("cards").forEach(card -> keys.add(card.get("key").asString()));
        return keys;
    }

    private static List<String> columnNames(JsonNode board) {
        List<String> names = new ArrayList<>();
        board.get("columns").forEach(c -> names.add(c.get("name").asString()));
        return names;
    }

    private static List<Map<String, Object>> columnsOf(JsonNode board) {
        List<Map<String, Object>> columns = new ArrayList<>();
        board.get("columns").forEach(c -> {
            List<String> statuses = new ArrayList<>();
            c.get("statusIds").forEach(s -> statuses.add(s.asString()));
            columns.add(Map.of("id", c.get("id").asString(), "name", c.get("name").asString(), "statusIds", statuses));
        });
        return columns;
    }

    private static Map<String, Object> column(String name, String... statuses) {
        return Map.of("name", name, "statusIds", List.of(statuses));
    }

    private static Map<String, Object> columnWithWip(String name, int wipMax, String... statuses) {
        return Map.of("name", name, "statusIds", List.of(statuses), "wipMax", wipMax);
    }

    private static String update(JsonNode board, List<Map<String, Object>> columns, List<Map<String, String>> quickFilters) {
        return json(updateBody(board, columns, quickFilters));
    }

    private static Map<String, Object> updateBody(JsonNode board, List<Map<String, Object>> columns,
            List<Map<String, String>> quickFilters) {
        return new HashMap<>(Map.of("name", board.get("name").asString(), "jql", board.get("jql").asString(),
                "swimlanes", "assignee", "columns", columns, "quickFilters", quickFilters,
                "version", board.get("version").asInt()));
    }

    private String createTask(String key, String summary) {
        HttpResponse<String> response = member.browser().postJson("/api/v1/projects/" + key + "/issues",
                json(Map.of("issueTypeId", TASK, "summary", summary)));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return read(response.body()).get("key").asString();
    }

    private static HttpResponse<String> transition(SignedIn user, String issue, String name, int version, String resolution) {
        Map<String, Object> body = new HashMap<>(Map.of("transition", name, "version", version));
        if (resolution != null) {
            body.put("resolutionId", resolution);
        }
        return user.browser().postJson("/api/v1/issues/" + issue + "/transitions", json(body));
    }

    private Map<Long, String> ranks(String key) {
        return dsl.select(ISSUE.NUMBER, ISSUE.RANK).from(ISSUE).join(PROJECT).on(PROJECT.ID.eq(ISSUE.PROJECT_ID))
                .where(PROJECT.KEY.eq(key)).fetchMap(ISSUE.NUMBER, ISSUE.RANK);
    }
}
