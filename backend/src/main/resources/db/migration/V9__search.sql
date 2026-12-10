-- Search (M5): indexes for common JQL shapes, checked against the scale dataset
-- (scripts/scale-test.sh), and private saved filters (MD3).

-- Default order (ORDER BY created DESC) and "recently updated" views, excluding deleted issues.
CREATE INDEX issue_created_idx ON issue (created_at DESC, id) WHERE deleted_at IS NULL;
CREATE INDEX issue_updated_idx ON issue (updated_at DESC, id) WHERE deleted_at IS NULL;
-- "project = X ORDER BY created", the project Issues tab.
CREATE INDEX issue_project_created_idx ON issue (project_id, created_at DESC, id) WHERE deleted_at IS NULL;
-- "project = X AND status = Y" (boards in M6).
CREATE INDEX issue_project_status_idx ON issue (project_id, status_id) WHERE deleted_at IS NULL;
CREATE INDEX issue_reporter_idx ON issue (reporter_id);
-- labels = x  →  labels @> '{x}'
CREATE INDEX issue_labels_idx ON issue USING gin (labels);

-- Saved filters are private to their owner in P0; sharing arrives in P1. Boards (M6) are built on them.
CREATE TABLE saved_filter (
    id          uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_id    uuid        NOT NULL REFERENCES app_user (id),
    name        text        NOT NULL,
    jql         text        NOT NULL,
    description text,
    created_at  timestamptz NOT NULL DEFAULT now(),
    updated_at  timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT saved_filter_name_length CHECK (char_length(name) BETWEEN 1 AND 100),
    CONSTRAINT saved_filter_jql_length CHECK (char_length(jql) <= 4000)
);
CREATE UNIQUE INDEX saved_filter_name_per_owner ON saved_filter (owner_id, lower(name));
