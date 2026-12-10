-- M6: LexoRank ordering for issues (D9) and Kanban boards.

-- One global rank per issue, compared byte by byte (C collation) so the database orders exactly
-- as the application's rank arithmetic does. Moving a card rewrites only that issue's rank.
ALTER TABLE issue ADD COLUMN rank text COLLATE "C";

-- Existing issues: evenly spaced, oldest first (fixed-width hex — all within the rank alphabet).
UPDATE issue SET rank = ranked.value
FROM (SELECT id, lpad(to_hex(row_number() OVER (ORDER BY created_at, id) * 4096), 10, '0') AS value
      FROM issue) ranked
WHERE issue.id = ranked.id;

ALTER TABLE issue ALTER COLUMN rank SET NOT NULL;
ALTER TABLE issue ADD CONSTRAINT issue_rank_alphabet CHECK (rank ~ '^[0-9a-z]+$');
CREATE INDEX issue_rank_idx ON issue (rank, id) WHERE deleted_at IS NULL;
CREATE INDEX issue_project_status_rank_idx ON issue (project_id, status_id, rank, id) WHERE deleted_at IS NULL;

-- Boards belong to projects (decision M6-1): visible to whoever can browse the project, configured
-- by its Administrators. A board's own JQL narrows the project's issues (e.g. "labels = ui").
CREATE TABLE board (
    id         uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    project_id uuid        NOT NULL REFERENCES project (id),
    name       text        NOT NULL,
    jql        text        NOT NULL DEFAULT '',
    swimlanes  text        NOT NULL DEFAULT 'none',
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    version    integer     NOT NULL DEFAULT 0,
    CONSTRAINT board_name_length CHECK (char_length(name) BETWEEN 1 AND 80),
    CONSTRAINT board_jql_length CHECK (char_length(jql) <= 2000),
    CONSTRAINT board_swimlanes_known CHECK (swimlanes IN ('none', 'assignee', 'epic'))
);
CREATE UNIQUE INDEX board_name_per_project ON board (project_id, lower(name));

CREATE TABLE board_column (
    id       uuid    PRIMARY KEY DEFAULT gen_random_uuid(),
    board_id uuid    NOT NULL REFERENCES board (id) ON DELETE CASCADE,
    name     text    NOT NULL,
    position integer NOT NULL,
    wip_min  integer,
    wip_max  integer,
    CONSTRAINT board_column_name_length CHECK (char_length(name) BETWEEN 1 AND 40),
    CONSTRAINT board_column_wip CHECK ((wip_min IS NULL OR wip_min >= 0) AND (wip_max IS NULL OR wip_max >= 1)
        AND (wip_min IS NULL OR wip_max IS NULL OR wip_min <= wip_max))
);

-- Invariant 7: a status maps to at most one column on a board.
CREATE TABLE board_column_status (
    board_id  uuid NOT NULL REFERENCES board (id) ON DELETE CASCADE,
    column_id uuid NOT NULL REFERENCES board_column (id) ON DELETE CASCADE,
    status_id uuid NOT NULL REFERENCES status (id),
    PRIMARY KEY (board_id, status_id)
);

CREATE TABLE quick_filter (
    id       uuid    PRIMARY KEY DEFAULT gen_random_uuid(),
    board_id uuid    NOT NULL REFERENCES board (id) ON DELETE CASCADE,
    name     text    NOT NULL,
    jql      text    NOT NULL,
    position integer NOT NULL,
    CONSTRAINT quick_filter_name_length CHECK (char_length(name) BETWEEN 1 AND 40),
    CONSTRAINT quick_filter_jql_length CHECK (char_length(jql) BETWEEN 1 AND 2000)
);
