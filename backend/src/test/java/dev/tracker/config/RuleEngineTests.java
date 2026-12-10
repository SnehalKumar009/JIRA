package dev.tracker.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RuleEngineTests {

    private final UUID alice = UUID.randomUUID();
    private final UUID bob = UUID.randomUUID();
    private final UUID memberRole = UUID.randomUUID();

    private RuleEngine.Context aliceActing(UUID assignee, UUID reporter) {
        return new RuleEngine.Context(alice, assignee, reporter, Set.of(memberRole), Set.of("web-team"));
    }

    @Test
    void noConditionsAlwaysAllow() {
        assertThat(RuleEngine.allowed(List.of(), aliceActing(null, null))).isTrue();
    }

    @Test
    void assigneeAndReporterConditions() {
        var assigneeOnly = List.of(Map.of("type", "assignee_only"));
        var reporterOnly = List.of(Map.of("type", "reporter_only"));

        assertThat(RuleEngine.allowed(assigneeOnly, aliceActing(alice, bob))).isTrue();
        assertThat(RuleEngine.allowed(assigneeOnly, aliceActing(bob, alice))).isFalse();
        assertThat(RuleEngine.allowed(assigneeOnly, aliceActing(null, alice))).isFalse();
        assertThat(RuleEngine.allowed(reporterOnly, aliceActing(bob, alice))).isTrue();
        assertThat(RuleEngine.allowed(reporterOnly, aliceActing(alice, bob))).isFalse();
    }

    @Test
    void fourEyesReviewExcludesTheAssignee() {
        var notAssignee = List.of(Map.of("type", "not_assignee"));

        assertThat(RuleEngine.allowed(notAssignee, aliceActing(alice, bob))).isFalse();
        assertThat(RuleEngine.allowed(notAssignee, aliceActing(bob, bob))).isTrue();
        assertThat(RuleEngine.allowed(notAssignee, aliceActing(null, bob))).isTrue();
    }

    @Test
    void roleAndGroupConditions() {
        assertThat(RuleEngine.allowed(List.of(Map.of("type", "in_role", "roleId", memberRole.toString())),
                aliceActing(null, null))).isTrue();
        assertThat(RuleEngine.allowed(List.of(Map.of("type", "in_role", "roleId", UUID.randomUUID().toString())),
                aliceActing(null, null))).isFalse();
        assertThat(RuleEngine.allowed(List.of(Map.of("type", "in_group", "group", "web-team")),
                aliceActing(null, null))).isTrue();
        assertThat(RuleEngine.allowed(List.of(Map.of("type", "in_group", "group", "ops")),
                aliceActing(null, null))).isFalse();
    }

    @Test
    void allConditionsMustHold() {
        var both = List.of(Map.of("type", "assignee_only"), Map.of("type", "in_group", "group", "ops"));

        assertThat(RuleEngine.allowed(both, aliceActing(alice, null))).isFalse();
    }

    @Test
    void requiredFieldsTreatNullBlankAndEmptyAsMissing() {
        var required = List.of(Map.of("type", "field_required", "field", "assignee"),
                Map.of("type", "field_required", "field", "labels"),
                Map.of("type", "field_required", "field", "summary"));
        Map<String, Object> values = new HashMap<>();
        values.put("assignee", null);
        values.put("labels", List.of());
        values.put("summary", "  ");
        var names = Map.of("assignee", "Assignee", "labels", "Labels", "summary", "Summary");

        assertThat(RuleEngine.violations(required, values, names))
                .containsExactly("Assignee is required", "Labels is required", "Summary is required");

        values.put("assignee", alice);
        values.put("labels", List.of("ui"));
        values.put("summary", "Fix login");
        assertThat(RuleEngine.violations(required, values, names)).isEmpty();
    }

    @Test
    void unknownRuleTypesAreErrorsNotSilentPasses() {
        assertThatThrownBy(() -> RuleEngine.allowed(List.of(Map.of("type", "magic")), aliceActing(null, null)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RuleEngine.violations(List.of(Map.of("type", "magic")), Map.of(), Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void transitionsAreAvailableFromTheirSourcesButNeverToThemselves() {
        UUID todo = UUID.randomUUID();
        UUID done = UUID.randomUUID();
        var fromTodo = new WorkflowDefinition.Transition("Finish", List.of(todo), false, done, List.of(), List.of());
        var global = new WorkflowDefinition.Transition("Done", List.of(), true, done, List.of(), List.of());

        assertThat(fromTodo.availableFrom(todo)).isTrue();
        assertThat(fromTodo.availableFrom(done)).isFalse();
        assertThat(global.availableFrom(todo)).isTrue();
        assertThat(global.availableFrom(done)).isFalse();
    }
}
