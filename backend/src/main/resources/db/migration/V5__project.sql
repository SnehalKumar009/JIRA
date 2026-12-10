-- Project module (DOMAIN_MODEL §3.2).

CREATE TABLE project (
    id           uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    key          text        NOT NULL UNIQUE,
    name         text        NOT NULL,
    description  text,
    type         text        NOT NULL,
    lead_user_id uuid        NOT NULL REFERENCES app_user (id),
    archived_at  timestamptz,
    created_at   timestamptz NOT NULL DEFAULT now(),
    updated_at   timestamptz NOT NULL DEFAULT now(),
    -- Optimistic locking: every update must name the version it read.
    version      integer     NOT NULL DEFAULT 0,
    CONSTRAINT project_key_format CHECK (key ~ '^[A-Z][A-Z0-9_]{1,9}$'),
    CONSTRAINT project_name_length CHECK (char_length(name) BETWEEN 1 AND 80),
    CONSTRAINT project_type_known CHECK (type IN ('software', 'business'))
);

-- Every key a project has ever had. A key is reserved forever for the project that used it, so
-- PROJ-12 keeps resolving after PROJ is renamed (D1). The primary key makes reservation atomic.
CREATE TABLE project_key (
    key        text        PRIMARY KEY,
    project_id uuid        NOT NULL REFERENCES project (id),
    current    boolean     NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX project_key_one_current ON project_key (project_id) WHERE current;

CREATE TABLE component (
    id           uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    project_id   uuid        NOT NULL REFERENCES project (id),
    name         text        NOT NULL,
    description  text,
    lead_user_id uuid        REFERENCES app_user (id),
    created_at   timestamptz NOT NULL DEFAULT now(),
    updated_at   timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT component_name_length CHECK (char_length(name) BETWEEN 1 AND 100)
);

CREATE UNIQUE INDEX component_name_per_project ON component (project_id, lower(name));
