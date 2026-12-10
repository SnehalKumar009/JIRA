-- Access module (DOMAIN_MODEL §3.1, D11): permission -> project role -> users / groups, per project.

-- Global role definitions. The three P0 roles have fixed IDs so code and seed data can name them.
CREATE TABLE project_role (
    id          uuid        PRIMARY KEY,
    name        text        NOT NULL UNIQUE,
    description text        NOT NULL,
    position    integer     NOT NULL,
    created_at  timestamptz NOT NULL DEFAULT now()
);

INSERT INTO project_role (id, name, description, position) VALUES
    ('00000000-0000-0000-0000-00000000a001', 'Administrator', 'Manages the project: settings, components and people', 1),
    ('00000000-0000-0000-0000-00000000a002', 'Member',        'Works on the project: creates and updates issues',     2),
    ('00000000-0000-0000-0000-00000000a003', 'Viewer',        'Reads the project',                                    3);

-- Who fills a role in a project: one user or one group per row.
CREATE TABLE role_actor (
    id         uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    project_id uuid        NOT NULL REFERENCES project (id),
    role_id    uuid        NOT NULL REFERENCES project_role (id),
    user_id    uuid        REFERENCES app_user (id),
    group_id   uuid        REFERENCES app_group (id),
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT role_actor_user_or_group CHECK ((user_id IS NULL) <> (group_id IS NULL))
);

CREATE UNIQUE INDEX role_actor_user_once ON role_actor (project_id, role_id, user_id) WHERE user_id IS NOT NULL;
CREATE UNIQUE INDEX role_actor_group_once ON role_actor (project_id, role_id, group_id) WHERE group_id IS NOT NULL;
CREATE INDEX role_actor_user_idx ON role_actor (user_id) WHERE user_id IS NOT NULL;
CREATE INDEX role_actor_group_idx ON role_actor (group_id) WHERE group_id IS NOT NULL;

-- Permission schemes: reusable permission -> role grants, shared by many projects.
CREATE TABLE permission_scheme (
    id          uuid        PRIMARY KEY,
    name        text        NOT NULL UNIQUE,
    description text        NOT NULL,
    created_at  timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE permission_grant (
    scheme_id  uuid NOT NULL REFERENCES permission_scheme (id),
    permission text NOT NULL,
    role_id    uuid NOT NULL REFERENCES project_role (id),
    PRIMARY KEY (scheme_id, permission, role_id),
    CONSTRAINT permission_known CHECK (permission IN (
        'BROWSE_PROJECTS', 'ADMINISTER_PROJECTS',
        'CREATE_ISSUES', 'EDIT_ISSUES', 'DELETE_ISSUES', 'TRANSITION_ISSUES',
        'ASSIGN_ISSUES', 'ASSIGNABLE_USER',
        'ADD_COMMENTS', 'EDIT_OWN_COMMENTS', 'EDIT_ALL_COMMENTS', 'DELETE_OWN_COMMENTS', 'DELETE_ALL_COMMENTS'))
);

-- Which scheme a project uses. Kept here, not on project, so the access module owns all of the
-- permission model (ADR-0026).
CREATE TABLE project_permission_scheme (
    project_id uuid PRIMARY KEY REFERENCES project (id),
    scheme_id  uuid NOT NULL REFERENCES permission_scheme (id)
);

INSERT INTO permission_scheme (id, name, description) VALUES
    ('00000000-0000-0000-0000-00000000b001', 'Default permission scheme', 'Used by every project in P0');

-- Default grants. A = Administrator, M = Member, V = Viewer.
INSERT INTO permission_grant (scheme_id, permission, role_id)
SELECT '00000000-0000-0000-0000-00000000b001', grants.permission, grants.role_id::uuid
FROM (VALUES
    ('BROWSE_PROJECTS',     '00000000-0000-0000-0000-00000000a001'),
    ('BROWSE_PROJECTS',     '00000000-0000-0000-0000-00000000a002'),
    ('BROWSE_PROJECTS',     '00000000-0000-0000-0000-00000000a003'),
    ('ADMINISTER_PROJECTS', '00000000-0000-0000-0000-00000000a001'),
    ('CREATE_ISSUES',       '00000000-0000-0000-0000-00000000a001'),
    ('CREATE_ISSUES',       '00000000-0000-0000-0000-00000000a002'),
    ('EDIT_ISSUES',         '00000000-0000-0000-0000-00000000a001'),
    ('EDIT_ISSUES',         '00000000-0000-0000-0000-00000000a002'),
    ('DELETE_ISSUES',       '00000000-0000-0000-0000-00000000a001'),
    ('TRANSITION_ISSUES',   '00000000-0000-0000-0000-00000000a001'),
    ('TRANSITION_ISSUES',   '00000000-0000-0000-0000-00000000a002'),
    ('ASSIGN_ISSUES',       '00000000-0000-0000-0000-00000000a001'),
    ('ASSIGN_ISSUES',       '00000000-0000-0000-0000-00000000a002'),
    ('ASSIGNABLE_USER',     '00000000-0000-0000-0000-00000000a001'),
    ('ASSIGNABLE_USER',     '00000000-0000-0000-0000-00000000a002'),
    ('ADD_COMMENTS',        '00000000-0000-0000-0000-00000000a001'),
    ('ADD_COMMENTS',        '00000000-0000-0000-0000-00000000a002'),
    ('EDIT_OWN_COMMENTS',   '00000000-0000-0000-0000-00000000a001'),
    ('EDIT_OWN_COMMENTS',   '00000000-0000-0000-0000-00000000a002'),
    ('EDIT_ALL_COMMENTS',   '00000000-0000-0000-0000-00000000a001'),
    ('DELETE_OWN_COMMENTS', '00000000-0000-0000-0000-00000000a001'),
    ('DELETE_OWN_COMMENTS', '00000000-0000-0000-0000-00000000a002'),
    ('DELETE_ALL_COMMENTS', '00000000-0000-0000-0000-00000000a001')
) AS grants (permission, role_id);
