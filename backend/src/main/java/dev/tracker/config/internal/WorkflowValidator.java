package dev.tracker.config.internal;

import dev.tracker.access.ProjectMembers;
import dev.tracker.access.ProjectRole;
import dev.tracker.config.Catalogue;
import dev.tracker.config.RuleEngine;
import dev.tracker.config.WorkflowDefinition;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Structural rules every workflow version must satisfy before it can be saved or published.
 * Returns every problem at once, so an admin can fix a definition in one round.
 */
@Component
class WorkflowValidator {

    private static final Map<String, Set<String>> PARAMS = Map.of(
            "assignee_only", Set.of(),
            "reporter_only", Set.of(),
            "not_assignee", Set.of(),
            "in_role", Set.of("roleId"),
            "in_group", Set.of("group"),
            "field_required", Set.of("field"));

    private final CatalogueService catalogues;
    private final ProjectMembers members;

    WorkflowValidator(CatalogueService catalogues, ProjectMembers members) {
        this.catalogues = catalogues;
        this.members = members;
    }

    /**
     * @param alreadyUsed statuses in the previous published version — still allowed if retired since
     */
    List<String> problems(WorkflowDefinition definition, Set<UUID> alreadyUsed) {
        List<String> problems = new ArrayList<>();
        Map<UUID, Catalogue.Status> statuses = catalogues.statuses(true).stream()
                .collect(Collectors.toMap(Catalogue.Status::id, s -> s));
        Set<UUID> inWorkflow = new HashSet<>(definition.statuses());

        if (definition.statuses().isEmpty()) {
            problems.add("A workflow needs at least one status");
        }
        if (inWorkflow.size() != definition.statuses().size()) {
            problems.add("A status is listed more than once");
        }
        for (UUID id : inWorkflow) {
            Catalogue.Status status = statuses.get(id);
            if (status == null) {
                problems.add("Unknown status " + id);
            } else if (status.retired() && !alreadyUsed.contains(id)) {
                problems.add("Status " + status.name() + " is retired and can't be added");
            }
        }
        if (!inWorkflow.contains(definition.initialStatusId())) {
            problems.add("The initial status must be one of the workflow's statuses");
        }

        Set<String> names = new HashSet<>();
        for (WorkflowDefinition.Transition t : definition.transitions()) {
            String label = "Transition \"" + t.name() + "\"";
            if (t.name().isBlank() || t.name().strip().length() > 60) {
                problems.add("Transition names must be 1–60 characters");
            } else if (!names.add(t.name().strip().toLowerCase(Locale.ROOT))) {
                problems.add(label + " is defined twice");
            }
            if (!inWorkflow.contains(t.to())) {
                problems.add(label + " goes to a status that isn't in the workflow");
            }
            if (!t.fromAny() && t.from().isEmpty()) {
                problems.add(label + " needs at least one from-status, or fromAny");
            }
            if (!t.fromAny() && !inWorkflow.containsAll(t.from())) {
                problems.add(label + " starts from a status that isn't in the workflow");
            }
            t.conditions().forEach(rule -> checkRule(rule, RuleEngine.CONDITIONS, "condition", label, problems));
            t.validators().forEach(rule -> checkRule(rule, RuleEngine.VALIDATORS, "validator", label, problems));
        }

        if (problems.isEmpty()) {
            Set<UUID> unreachable = new HashSet<>(inWorkflow);
            unreachable.removeAll(reachable(definition));
            for (UUID id : unreachable) {
                problems.add("Status " + statuses.get(id).name() + " can't be reached from the initial status");
            }
        }
        return problems;
    }

    private void checkRule(Map<String, String> rule, Set<String> allowed, String kind, String label, List<String> problems) {
        String type = rule.get("type");
        if (type == null || !allowed.contains(type)) {
            problems.add(label + ": unknown " + kind + " " + type + "; use one of " + allowed);
            return;
        }
        Set<String> expected = PARAMS.get(type);
        Set<String> given = new HashSet<>(rule.keySet());
        given.remove("type");
        if (!given.equals(expected)) {
            problems.add(label + ": " + type + " takes exactly " + (expected.isEmpty() ? "no parameters" : expected));
            return;
        }
        switch (type) {
            case "in_role" -> {
                Set<UUID> roles = members.roles().stream().map(ProjectRole::id).collect(Collectors.toSet());
                try {
                    if (!roles.contains(UUID.fromString(rule.get("roleId")))) {
                        problems.add(label + ": unknown role " + rule.get("roleId"));
                    }
                } catch (IllegalArgumentException e) {
                    problems.add(label + ": roleId must be a role's ID");
                }
            }
            case "in_group" -> {
                if (rule.get("group").isBlank()) {
                    problems.add(label + ": group must be a group name");
                }
            }
            case "field_required" -> {
                boolean settable = catalogues.fields().stream()
                        .anyMatch(f -> f.key().equals(rule.get("field")) && f.settable());
                if (!settable) {
                    problems.add(label + ": " + rule.get("field") + " isn't a field people can set");
                }
            }
            default -> { }
        }
    }

    private static Set<UUID> reachable(WorkflowDefinition definition) {
        Set<UUID> seen = new HashSet<>();
        Deque<UUID> queue = new ArrayDeque<>();
        queue.add(definition.initialStatusId());
        seen.add(definition.initialStatusId());
        while (!queue.isEmpty()) {
            UUID current = queue.poll();
            for (WorkflowDefinition.Transition t : definition.transitions()) {
                if ((t.fromAny() || t.from().contains(current)) && seen.add(t.to())) {
                    queue.add(t.to());
                }
            }
        }
        return seen;
    }
}
