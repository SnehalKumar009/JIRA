package dev.tracker.config;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Evaluates transition rules (D4). Pure: everything it needs is passed in, so it is tested in
 * isolation and used unchanged by the issue module in M4.
 *
 * <p>Conditions decide whether a transition is offered to the user at all:
 * <ul>
 *   <li>{@code assignee_only} — only the issue's assignee
 *   <li>{@code reporter_only} — only the issue's reporter
 *   <li>{@code not_assignee} — anyone but the assignee (four-eyes review)
 *   <li>{@code in_role} {@code roleId} — members of a project role
 *   <li>{@code in_group} {@code group} — members of an IdP group
 * </ul>
 * Validators check the issue when the transition runs:
 * <ul>
 *   <li>{@code field_required} {@code field} — a registry field must have a value
 * </ul>
 */
public final class RuleEngine {

    public static final Set<String> CONDITIONS = Set.of("assignee_only", "reporter_only", "not_assignee", "in_role", "in_group");
    public static final Set<String> VALIDATORS = Set.of("field_required");

    private RuleEngine() {}

    /** Who is acting, and on which issue. Role IDs are the actor's roles in the issue's project. */
    public record Context(
            UUID actorId,
            @Nullable UUID assigneeId,
            @Nullable UUID reporterId,
            Set<UUID> actorRoleIds,
            Set<String> actorGroups) {}

    /** All conditions must hold; an empty list always holds. */
    public static boolean allowed(List<Map<String, String>> conditions, Context context) {
        return conditions.stream().allMatch(rule -> holds(rule, context));
    }

    /** The conditions that don't hold, in order. */
    public static List<Map<String, String>> unmet(List<Map<String, String>> conditions, Context context) {
        return conditions.stream().filter(rule -> !holds(rule, context)).toList();
    }

    /**
     * A condition as the reason a transition is refused, e.g. "only the assignee may use it".
     *
     * @param roleNames names of project roles by ID, for in_role
     */
    public static String explain(Map<String, String> condition, Map<UUID, String> roleNames) {
        String type = condition.get("type");
        return switch (type == null ? "" : type) {
            case "assignee_only" -> "only the assignee may use it";
            case "reporter_only" -> "only the reporter may use it";
            case "not_assignee" -> "the assignee may not use it (someone else has to)";
            case "in_role" -> "only the " + roleNames.getOrDefault(UUID.fromString(condition.get("roleId")), "required")
                    + " role may use it";
            case "in_group" -> "only members of the group " + condition.get("group") + " may use it";
            default -> "its condition " + type + " isn't met";
        };
    }

    /**
     * @param fieldValues the issue's values by registry key, after any changes made with the transition
     * @return one message per failed validator; empty if the transition may proceed
     */
    public static List<String> violations(List<Map<String, String>> validators, Map<String, ?> fieldValues,
            Map<String, String> fieldNames) {
        List<String> violations = new ArrayList<>();
        for (Map<String, String> rule : validators) {
            if ("field_required".equals(rule.get("type"))) {
                String field = rule.get("field");
                if (isEmpty(fieldValues.get(field))) {
                    violations.add(fieldNames.getOrDefault(field, field) + " is required");
                }
            } else {
                throw new IllegalArgumentException("Unknown validator " + rule.get("type"));
            }
        }
        return violations;
    }

    private static boolean holds(Map<String, String> rule, Context context) {
        String type = rule.get("type");
        return switch (type == null ? "" : type) {
            case "assignee_only" -> context.actorId().equals(context.assigneeId());
            case "reporter_only" -> context.actorId().equals(context.reporterId());
            case "not_assignee" -> !context.actorId().equals(context.assigneeId());
            case "in_role" -> context.actorRoleIds().contains(UUID.fromString(rule.get("roleId")));
            case "in_group" -> context.actorGroups().contains(rule.get("group"));
            default -> throw new IllegalArgumentException("Unknown condition " + type);
        };
    }

    private static boolean isEmpty(@Nullable Object value) {
        return value == null
                || value instanceof String s && s.isBlank()
                || value instanceof Collection<?> c && c.isEmpty();
    }
}
