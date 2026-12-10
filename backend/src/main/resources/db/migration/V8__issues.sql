-- Issue module (DOMAIN_MODEL §3.4) and the platform outbox (ADR-0007).

-- Per-project issue numbers. Allocation increments this row inside the creating transaction, so
-- concurrent creates queue on the row lock and a rolled-back create gives its number back:
-- keys are never duplicated and never skipped (invariant 1).
CREATE TABLE issue_counter (
    project_id  uuid   PRIMARY KEY REFERENCES project (id),
    next_number bigint NOT NULL
);

CREATE TABLE issue (
    id               uuid          PRIMARY KEY DEFAULT gen_random_uuid(),
    project_id       uuid          NOT NULL REFERENCES project (id),
    number           bigint        NOT NULL,
    issue_type_id    uuid          NOT NULL REFERENCES issue_type (id),
    status_id        uuid          NOT NULL REFERENCES status (id),
    summary          text          NOT NULL,
    -- Rich text as validated ProseMirror JSON (ADR-0011), plus a plain-text projection for search.
    description      jsonb,
    description_text text,
    priority_id      uuid          NOT NULL REFERENCES priority (id),
    resolution_id    uuid          REFERENCES resolution (id),
    assignee_id      uuid          REFERENCES app_user (id),
    reporter_id      uuid          NOT NULL REFERENCES app_user (id),
    parent_id        uuid          REFERENCES issue (id),
    labels           text[]        NOT NULL DEFAULT '{}',
    due_date         date,
    story_points     numeric(6, 1),
    created_at       timestamptz   NOT NULL DEFAULT now(),
    updated_at       timestamptz   NOT NULL DEFAULT now(),
    resolved_at      timestamptz,
    deleted_at       timestamptz,
    deleted_by       uuid          REFERENCES app_user (id),
    -- Optimistic locking: every change names the version it read.
    version          integer       NOT NULL DEFAULT 0,
    UNIQUE (project_id, number),
    CONSTRAINT issue_summary_length CHECK (char_length(summary) BETWEEN 1 AND 255),
    CONSTRAINT issue_story_points_positive CHECK (story_points IS NULL OR story_points >= 0),
    CONSTRAINT issue_not_own_parent CHECK (parent_id IS NULL OR parent_id <> id),
    -- Invariant 6, its time half: resolved_at exists exactly when a resolution does.
    CONSTRAINT issue_resolved_consistent CHECK ((resolution_id IS NULL) = (resolved_at IS NULL)),
    CONSTRAINT issue_deleted_consistent CHECK ((deleted_at IS NULL) = (deleted_by IS NULL))
);

CREATE INDEX issue_project_idx ON issue (project_id, number DESC) WHERE deleted_at IS NULL;
CREATE INDEX issue_parent_idx ON issue (parent_id) WHERE parent_id IS NOT NULL;
CREATE INDEX issue_assignee_idx ON issue (assignee_id) WHERE assignee_id IS NOT NULL;
CREATE INDEX issue_status_idx ON issue (status_id);

CREATE TABLE issue_component (
    issue_id     uuid NOT NULL REFERENCES issue (id),
    component_id uuid NOT NULL REFERENCES component (id),
    PRIMARY KEY (issue_id, component_id)
);
CREATE INDEX issue_component_component_idx ON issue_component (component_id);

CREATE TABLE comment (
    id         uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    issue_id   uuid        NOT NULL REFERENCES issue (id),
    author_id  uuid        NOT NULL REFERENCES app_user (id),
    body       jsonb       NOT NULL,
    body_text  text        NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    edited_at  timestamptz,
    deleted_at timestamptz,
    version    integer     NOT NULL DEFAULT 0
);
CREATE INDEX comment_issue_idx ON comment (issue_id, created_at);

-- Change history (D7): one group per user action, one item per field. Raw value and display text
-- are both kept, so history reads correctly after renames and user deactivation.
CREATE TABLE change_group (
    id         uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    issue_id   uuid        NOT NULL REFERENCES issue (id),
    author_id  uuid        REFERENCES app_user (id),
    action     text        NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT change_group_action_known CHECK (action IN (
        'create', 'edit', 'transition', 'comment', 'delete', 'restore'))
);
CREATE INDEX change_group_issue_idx ON change_group (issue_id, created_at);

CREATE TABLE change_item (
    id          uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    group_id    uuid NOT NULL REFERENCES change_group (id),
    field       text NOT NULL,
    old_value   text,
    old_display text,
    new_value   text,
    new_display text
);
CREATE INDEX change_item_group_idx ON change_item (group_id);

-- History is append-only, like the audit log.
CREATE FUNCTION history_reject_change() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    RAISE EXCEPTION '% is append-only (% rejected)', TG_TABLE_NAME, TG_OP
        USING ERRCODE = 'insufficient_privilege';
END;
$$;

CREATE TRIGGER change_group_append_only BEFORE UPDATE OR DELETE ON change_group
    FOR EACH ROW EXECUTE FUNCTION history_reject_change();
CREATE TRIGGER change_item_append_only BEFORE UPDATE OR DELETE ON change_item
    FOR EACH ROW EXECUTE FUNCTION history_reject_change();

-- Transactional outbox (ADR-0007): side effects are recorded in the same transaction as the change.
-- Consumers (notifications, webhooks) arrive in P1.
CREATE TABLE outbox_event (
    id             bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_type     text        NOT NULL,
    aggregate_type text        NOT NULL,
    aggregate_id   uuid        NOT NULL,
    payload        jsonb       NOT NULL,
    created_at     timestamptz NOT NULL DEFAULT now(),
    processed_at   timestamptz,
    attempts       integer     NOT NULL DEFAULT 0
);
CREATE INDEX outbox_event_pending_idx ON outbox_event (id) WHERE processed_at IS NULL;
