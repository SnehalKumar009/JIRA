package dev.tracker.config.internal;

import static dev.tracker.jooq.Tables.PROJECT_CONFIG;
import static dev.tracker.jooq.Tables.WORKFLOW;
import static dev.tracker.jooq.Tables.WORKFLOW_SCHEME;
import static dev.tracker.jooq.Tables.WORKFLOW_SCHEME_ENTRY;
import static dev.tracker.jooq.Tables.WORKFLOW_TRANSITION;
import static dev.tracker.jooq.Tables.WORKFLOW_TRANSITION_FROM;
import static dev.tracker.jooq.Tables.WORKFLOW_VERSION;
import static dev.tracker.jooq.Tables.WORKFLOW_VERSION_STATUS;

import dev.tracker.config.ProjectConfiguration;
import dev.tracker.config.WorkflowDefinition;
import dev.tracker.jooq.tables.records.WorkflowVersionRecord;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Reads and writes workflow versions as rows; knows nothing about validation. */
@Component
class WorkflowStore {

    private static final TypeReference<List<Map<String, String>>> RULES = new TypeReference<>() {};

    private final DSLContext dsl;
    private final JsonMapper json;

    WorkflowStore(DSLContext dsl, JsonMapper json) {
        this.dsl = dsl;
        this.json = json;
    }

    Optional<WorkflowVersionRecord> latestPublished(UUID workflowId) {
        return dsl.selectFrom(WORKFLOW_VERSION)
                .where(WORKFLOW_VERSION.WORKFLOW_ID.eq(workflowId))
                .and(WORKFLOW_VERSION.STATE.eq("PUBLISHED"))
                .orderBy(WORKFLOW_VERSION.VERSION.desc())
                .limit(1)
                .fetchOptional();
    }

    Optional<WorkflowVersionRecord> draft(UUID workflowId) {
        return dsl.selectFrom(WORKFLOW_VERSION)
                .where(WORKFLOW_VERSION.WORKFLOW_ID.eq(workflowId))
                .and(WORKFLOW_VERSION.STATE.eq("DRAFT"))
                .fetchOptional();
    }

    Optional<WorkflowVersionRecord> version(UUID workflowId, int version) {
        return dsl.selectFrom(WORKFLOW_VERSION)
                .where(WORKFLOW_VERSION.WORKFLOW_ID.eq(workflowId))
                .and(WORKFLOW_VERSION.VERSION.eq(version))
                .fetchOptional();
    }

    List<WorkflowVersionRecord> versions(UUID workflowId) {
        return dsl.selectFrom(WORKFLOW_VERSION)
                .where(WORKFLOW_VERSION.WORKFLOW_ID.eq(workflowId))
                .orderBy(WORKFLOW_VERSION.VERSION)
                .fetch();
    }

    /** The live definition: the latest published version. */
    Optional<ProjectConfiguration.LiveWorkflow> live(UUID workflowId) {
        return latestPublished(workflowId).map(version -> new ProjectConfiguration.LiveWorkflow(workflowId,
                dsl.select(WORKFLOW.NAME).from(WORKFLOW).where(WORKFLOW.ID.eq(workflowId)).fetchSingle(WORKFLOW.NAME),
                version.getVersion(), definition(version.getId())));
    }

    WorkflowDefinition definition(UUID versionId) {
        UUID initial = dsl.select(WORKFLOW_VERSION.INITIAL_STATUS_ID).from(WORKFLOW_VERSION)
                .where(WORKFLOW_VERSION.ID.eq(versionId)).fetchSingle(WORKFLOW_VERSION.INITIAL_STATUS_ID);
        List<UUID> statuses = dsl.select(WORKFLOW_VERSION_STATUS.STATUS_ID)
                .from(WORKFLOW_VERSION_STATUS)
                .where(WORKFLOW_VERSION_STATUS.VERSION_ID.eq(versionId))
                .orderBy(WORKFLOW_VERSION_STATUS.POSITION)
                .fetch(WORKFLOW_VERSION_STATUS.STATUS_ID);
        Map<UUID, List<UUID>> fromByTransition = dsl.select(WORKFLOW_TRANSITION_FROM.TRANSITION_ID, WORKFLOW_TRANSITION_FROM.STATUS_ID)
                .from(WORKFLOW_TRANSITION_FROM)
                .join(WORKFLOW_TRANSITION).on(WORKFLOW_TRANSITION.ID.eq(WORKFLOW_TRANSITION_FROM.TRANSITION_ID))
                .where(WORKFLOW_TRANSITION.VERSION_ID.eq(versionId))
                .fetchGroups(WORKFLOW_TRANSITION_FROM.TRANSITION_ID, WORKFLOW_TRANSITION_FROM.STATUS_ID);
        List<WorkflowDefinition.Transition> transitions = dsl.selectFrom(WORKFLOW_TRANSITION)
                .where(WORKFLOW_TRANSITION.VERSION_ID.eq(versionId))
                .orderBy(WORKFLOW_TRANSITION.POSITION)
                .fetch(t -> new WorkflowDefinition.Transition(t.getName(),
                        fromByTransition.getOrDefault(t.getId(), List.of()), t.getFromAny(), t.getToStatusId(),
                        json.readValue(t.getConditions().data(), RULES), json.readValue(t.getValidators().data(), RULES)));
        return new WorkflowDefinition(statuses, initial, transitions);
    }

    /** Replaces any existing draft with {@code definition} as the next version number. */
    UUID writeDraft(UUID workflowId, WorkflowDefinition definition) {
        draft(workflowId).ifPresent(existing -> dsl.deleteFrom(WORKFLOW_VERSION)
                .where(WORKFLOW_VERSION.ID.eq(existing.getId())).execute());
        int next = dsl.select(DSL.coalesce(DSL.max(WORKFLOW_VERSION.VERSION), 0))
                .from(WORKFLOW_VERSION)
                .where(WORKFLOW_VERSION.WORKFLOW_ID.eq(workflowId))
                .fetchSingle().value1() + 1;
        UUID versionId = dsl.insertInto(WORKFLOW_VERSION)
                .set(WORKFLOW_VERSION.WORKFLOW_ID, workflowId)
                .set(WORKFLOW_VERSION.VERSION, next)
                .set(WORKFLOW_VERSION.STATE, "DRAFT")
                .set(WORKFLOW_VERSION.INITIAL_STATUS_ID, definition.initialStatusId())
                .returningResult(WORKFLOW_VERSION.ID)
                .fetchSingle(WORKFLOW_VERSION.ID);
        for (int i = 0; i < definition.statuses().size(); i++) {
            dsl.insertInto(WORKFLOW_VERSION_STATUS)
                    .set(WORKFLOW_VERSION_STATUS.VERSION_ID, versionId)
                    .set(WORKFLOW_VERSION_STATUS.STATUS_ID, definition.statuses().get(i))
                    .set(WORKFLOW_VERSION_STATUS.POSITION, i + 1)
                    .execute();
        }
        for (int i = 0; i < definition.transitions().size(); i++) {
            WorkflowDefinition.Transition t = definition.transitions().get(i);
            UUID transitionId = dsl.insertInto(WORKFLOW_TRANSITION)
                    .set(WORKFLOW_TRANSITION.VERSION_ID, versionId)
                    .set(WORKFLOW_TRANSITION.NAME, t.name().strip())
                    .set(WORKFLOW_TRANSITION.TO_STATUS_ID, t.to())
                    .set(WORKFLOW_TRANSITION.FROM_ANY, t.fromAny())
                    .set(WORKFLOW_TRANSITION.POSITION, i + 1)
                    .set(WORKFLOW_TRANSITION.CONDITIONS, JSONB.valueOf(json.writeValueAsString(t.conditions())))
                    .set(WORKFLOW_TRANSITION.VALIDATORS, JSONB.valueOf(json.writeValueAsString(t.validators())))
                    .returningResult(WORKFLOW_TRANSITION.ID)
                    .fetchSingle(WORKFLOW_TRANSITION.ID);
            if (!t.fromAny()) {
                for (UUID from : t.from()) {
                    dsl.insertInto(WORKFLOW_TRANSITION_FROM)
                            .set(WORKFLOW_TRANSITION_FROM.TRANSITION_ID, transitionId)
                            .set(WORKFLOW_TRANSITION_FROM.STATUS_ID, from)
                            .execute();
                }
            }
        }
        return versionId;
    }

    void publish(UUID versionId) {
        dsl.update(WORKFLOW_VERSION)
                .set(WORKFLOW_VERSION.STATE, "PUBLISHED")
                .set(WORKFLOW_VERSION.PUBLISHED_AT, DSL.currentOffsetDateTime())
                .where(WORKFLOW_VERSION.ID.eq(versionId))
                .execute();
    }

    void deleteDraft(UUID versionId) {
        dsl.deleteFrom(WORKFLOW_VERSION).where(WORKFLOW_VERSION.ID.eq(versionId)).execute();
    }

    /** Workflow schemes that use the workflow, as default or for an issue type. */
    List<ProjectConfiguration.SchemeRef> schemesUsing(UUID workflowId) {
        return dsl.selectDistinct(WORKFLOW_SCHEME.ID, WORKFLOW_SCHEME.NAME)
                .from(WORKFLOW_SCHEME)
                .leftJoin(WORKFLOW_SCHEME_ENTRY).on(WORKFLOW_SCHEME_ENTRY.SCHEME_ID.eq(WORKFLOW_SCHEME.ID))
                .where(WORKFLOW_SCHEME.DEFAULT_WORKFLOW_ID.eq(workflowId).or(WORKFLOW_SCHEME_ENTRY.WORKFLOW_ID.eq(workflowId)))
                .orderBy(WORKFLOW_SCHEME.NAME)
                .fetch(r -> new ProjectConfiguration.SchemeRef(r.value1(), r.value2()));
    }

    /** Projects whose workflow scheme uses the workflow — where publishing takes effect. */
    List<UUID> projectsUsing(UUID workflowId) {
        List<UUID> schemes = new ArrayList<>(schemesUsing(workflowId).stream().map(ProjectConfiguration.SchemeRef::id).toList());
        if (schemes.isEmpty()) {
            return List.of();
        }
        return dsl.select(PROJECT_CONFIG.PROJECT_ID)
                .from(PROJECT_CONFIG)
                .where(PROJECT_CONFIG.WORKFLOW_SCHEME_ID.in(schemes))
                .fetch(PROJECT_CONFIG.PROJECT_ID);
    }
}
