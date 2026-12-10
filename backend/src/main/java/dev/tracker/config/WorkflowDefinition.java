package dev.tracker.config;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The content of one workflow version: which statuses it uses, where issues start, and the
 * transitions between statuses. Rules are flat objects with a {@code type} and its parameters,
 * e.g. {@code {"type": "in_role", "roleId": "..."}} (D4); see {@link RuleEngine} for the types.
 */
public record WorkflowDefinition(List<UUID> statuses, UUID initialStatusId, List<Transition> transitions) {

    /**
     * @param from the statuses it starts from; ignored when {@code fromAny} is set
     * @param fromAny a global transition, available from every status
     */
    public record Transition(
            String name,
            List<UUID> from,
            boolean fromAny,
            UUID to,
            List<Map<String, String>> conditions,
            List<Map<String, String>> validators) {

        public boolean availableFrom(UUID status) {
            return !status.equals(to) && (fromAny || from.contains(status));
        }
    }
}
