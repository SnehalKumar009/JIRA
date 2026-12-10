-- Config module (DOMAIN_MODEL §3.3): the "scheme" layer. Global objects (statuses, issue types,
-- priorities, resolutions, workflows, fields) are defined once; schemes map them to projects.
-- Nothing in use is deleted: catalogue entries are retired instead (D10).

-- ---- Global catalogues --------------------------------------------------------------------------

CREATE TABLE status (
    id          uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    name        text        NOT NULL,
    description text,
    category    text        NOT NULL,
    retired_at  timestamptz,
    created_at  timestamptz NOT NULL DEFAULT now(),
    updated_at  timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT status_category_known CHECK (category IN ('TODO', 'IN_PROGRESS', 'DONE')),
    CONSTRAINT status_name_length CHECK (char_length(name) BETWEEN 1 AND 60)
);
CREATE UNIQUE INDEX status_name_unique ON status (lower(name));

CREATE TABLE issue_type (
    id          uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    name        text        NOT NULL,
    description text,
    -- Hierarchy level (D5): 1 epic, 0 standard, -1 sub-task. A parent is exactly one level up.
    level       integer     NOT NULL,
    retired_at  timestamptz,
    created_at  timestamptz NOT NULL DEFAULT now(),
    updated_at  timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT issue_type_level_known CHECK (level IN (-1, 0, 1)),
    CONSTRAINT issue_type_name_length CHECK (char_length(name) BETWEEN 1 AND 60)
);
CREATE UNIQUE INDEX issue_type_name_unique ON issue_type (lower(name));

CREATE TABLE priority (
    id          uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    name        text        NOT NULL,
    description text,
    color       text        NOT NULL DEFAULT '#868e96',
    position    integer     NOT NULL,
    is_default  boolean     NOT NULL DEFAULT false,
    retired_at  timestamptz,
    created_at  timestamptz NOT NULL DEFAULT now(),
    updated_at  timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT priority_color_format CHECK (color ~ '^#[0-9a-fA-F]{6}$'),
    CONSTRAINT priority_name_length CHECK (char_length(name) BETWEEN 1 AND 60)
);
CREATE UNIQUE INDEX priority_name_unique ON priority (lower(name));
CREATE UNIQUE INDEX priority_one_default ON priority (is_default) WHERE is_default;

CREATE TABLE resolution (
    id          uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    name        text        NOT NULL,
    description text,
    position    integer     NOT NULL,
    retired_at  timestamptz,
    created_at  timestamptz NOT NULL DEFAULT now(),
    updated_at  timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT resolution_name_length CHECK (char_length(name) BETWEEN 1 AND 60)
);
CREATE UNIQUE INDEX resolution_name_unique ON resolution (lower(name));

-- ---- Workflows: immutable published versions, at most one draft (D3) ----------------------------

CREATE TABLE workflow (
    id          uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    name        text        NOT NULL,
    description text,
    created_at  timestamptz NOT NULL DEFAULT now(),
    updated_at  timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT workflow_name_length CHECK (char_length(name) BETWEEN 1 AND 80)
);
CREATE UNIQUE INDEX workflow_name_unique ON workflow (lower(name));

CREATE TABLE workflow_version (
    id                uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    workflow_id       uuid        NOT NULL REFERENCES workflow (id),
    version           integer     NOT NULL,
    state             text        NOT NULL,
    initial_status_id uuid        NOT NULL REFERENCES status (id),
    created_at        timestamptz NOT NULL DEFAULT now(),
    published_at      timestamptz,
    CONSTRAINT workflow_version_state_known CHECK (state IN ('DRAFT', 'PUBLISHED')),
    CONSTRAINT workflow_version_published_at CHECK ((state = 'PUBLISHED') = (published_at IS NOT NULL)),
    UNIQUE (workflow_id, version)
);
CREATE UNIQUE INDEX workflow_one_draft ON workflow_version (workflow_id) WHERE state = 'DRAFT';

CREATE TABLE workflow_version_status (
    version_id uuid    NOT NULL REFERENCES workflow_version (id) ON DELETE CASCADE,
    status_id  uuid    NOT NULL REFERENCES status (id),
    position   integer NOT NULL,
    PRIMARY KEY (version_id, status_id)
);

CREATE TABLE workflow_transition (
    id           uuid    PRIMARY KEY DEFAULT gen_random_uuid(),
    version_id   uuid    NOT NULL REFERENCES workflow_version (id) ON DELETE CASCADE,
    name         text    NOT NULL,
    to_status_id uuid    NOT NULL REFERENCES status (id),
    -- A global transition: available from every status of the workflow.
    from_any     boolean NOT NULL DEFAULT false,
    position     integer NOT NULL,
    -- Rules as type + parameters (D4), e.g. [{"type": "not_assignee"}].
    conditions   jsonb   NOT NULL DEFAULT '[]'::jsonb,
    validators   jsonb   NOT NULL DEFAULT '[]'::jsonb,
    CONSTRAINT workflow_transition_name_length CHECK (char_length(name) BETWEEN 1 AND 60),
    CONSTRAINT workflow_transition_rules_are_arrays
        CHECK (jsonb_typeof(conditions) = 'array' AND jsonb_typeof(validators) = 'array')
);
CREATE UNIQUE INDEX workflow_transition_name_unique ON workflow_transition (version_id, lower(name));

CREATE TABLE workflow_transition_from (
    transition_id uuid NOT NULL REFERENCES workflow_transition (id) ON DELETE CASCADE,
    status_id     uuid NOT NULL REFERENCES status (id),
    PRIMARY KEY (transition_id, status_id)
);

-- Invariant 8: published workflow versions are never modified — enforced by the database.
CREATE FUNCTION workflow_version_reject_published_change() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    IF TG_OP = 'UPDATE' AND OLD.state = 'DRAFT' THEN
        RETURN NEW; -- drafts may change, including being published
    END IF;
    IF OLD.state = 'PUBLISHED' THEN
        RAISE EXCEPTION 'published workflow versions are immutable (% rejected)', TG_OP
            USING ERRCODE = 'insufficient_privilege';
    END IF;
    RETURN COALESCE(NEW, OLD);
END;
$$;

CREATE TRIGGER workflow_version_immutable
    BEFORE UPDATE OR DELETE ON workflow_version
    FOR EACH ROW EXECUTE FUNCTION workflow_version_reject_published_change();

-- Children of a published version are frozen too.
CREATE FUNCTION workflow_child_reject_published_change() RETURNS trigger
    LANGUAGE plpgsql AS
$$
DECLARE
    parent_version uuid;
BEGIN
    IF TG_TABLE_NAME = 'workflow_transition_from' THEN
        SELECT t.version_id INTO parent_version
        FROM workflow_transition t
        WHERE t.id = COALESCE(NEW.transition_id, OLD.transition_id);
    ELSE
        parent_version := COALESCE(NEW.version_id, OLD.version_id);
    END IF;
    IF EXISTS (SELECT 1 FROM workflow_version v WHERE v.id = parent_version AND v.state = 'PUBLISHED') THEN
        RAISE EXCEPTION 'published workflow versions are immutable (% on % rejected)', TG_OP, TG_TABLE_NAME
            USING ERRCODE = 'insufficient_privilege';
    END IF;
    RETURN COALESCE(NEW, OLD);
END;
$$;

CREATE TRIGGER workflow_version_status_immutable
    BEFORE INSERT OR UPDATE OR DELETE ON workflow_version_status
    FOR EACH ROW EXECUTE FUNCTION workflow_child_reject_published_change();
CREATE TRIGGER workflow_transition_immutable
    BEFORE INSERT OR UPDATE OR DELETE ON workflow_transition
    FOR EACH ROW EXECUTE FUNCTION workflow_child_reject_published_change();
CREATE TRIGGER workflow_transition_from_immutable
    BEFORE INSERT OR UPDATE OR DELETE ON workflow_transition_from
    FOR EACH ROW EXECUTE FUNCTION workflow_child_reject_published_change();

-- ---- Schemes -------------------------------------------------------------------------------------

CREATE TABLE issue_type_scheme (
    id                    uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    name                  text        NOT NULL,
    description           text,
    default_issue_type_id uuid        NOT NULL REFERENCES issue_type (id),
    created_at            timestamptz NOT NULL DEFAULT now(),
    updated_at            timestamptz NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX issue_type_scheme_name_unique ON issue_type_scheme (lower(name));

CREATE TABLE issue_type_scheme_entry (
    scheme_id     uuid    NOT NULL REFERENCES issue_type_scheme (id) ON DELETE CASCADE,
    issue_type_id uuid    NOT NULL REFERENCES issue_type (id),
    position      integer NOT NULL,
    PRIMARY KEY (scheme_id, issue_type_id)
);

-- Schemes point at workflows, not versions: a workflow's latest published version is live
-- everywhere it is used (decision M3-3, refining D3).
CREATE TABLE workflow_scheme (
    id                  uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    name                text        NOT NULL,
    description         text,
    default_workflow_id uuid        NOT NULL REFERENCES workflow (id),
    created_at          timestamptz NOT NULL DEFAULT now(),
    updated_at          timestamptz NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX workflow_scheme_name_unique ON workflow_scheme (lower(name));

CREATE TABLE workflow_scheme_entry (
    scheme_id     uuid NOT NULL REFERENCES workflow_scheme (id) ON DELETE CASCADE,
    issue_type_id uuid NOT NULL REFERENCES issue_type (id),
    workflow_id   uuid NOT NULL REFERENCES workflow (id),
    PRIMARY KEY (scheme_id, issue_type_id)
);

-- Which schemes each project uses (kept by this module, like permission schemes by access).
CREATE TABLE project_config (
    project_id           uuid PRIMARY KEY REFERENCES project (id),
    issue_type_scheme_id uuid NOT NULL REFERENCES issue_type_scheme (id),
    workflow_scheme_id   uuid NOT NULL REFERENCES workflow_scheme (id)
);

-- ---- Fields (D6): one registry over system and custom fields -------------------------------------

CREATE TABLE field_definition (
    id          uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    key         text        NOT NULL UNIQUE,
    name        text        NOT NULL,
    kind        text        NOT NULL,
    value_type  text        NOT NULL,
    -- Whether people set it (summary) or the system does (created): rules may require only the former.
    settable    boolean     NOT NULL,
    description text,
    created_at  timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT field_kind_known CHECK (kind IN ('system', 'custom')),
    CONSTRAINT field_value_type_known CHECK (value_type IN (
        'text', 'rich_text', 'number', 'date', 'datetime', 'user', 'labels', 'option', 'options',
        'issue_type', 'status', 'priority', 'resolution', 'components', 'issue', 'project', 'key')),
    CONSTRAINT field_key_format CHECK (key ~ '^[a-z][a-z0-9_]{0,59}$')
);

-- Custom fields are modelled now and exposed in P1 (decision 4 / MD5).
CREATE TABLE field_context (
    id            uuid    PRIMARY KEY DEFAULT gen_random_uuid(),
    field_id      uuid    NOT NULL REFERENCES field_definition (id),
    project_id    uuid    REFERENCES project (id),
    issue_type_id uuid    REFERENCES issue_type (id),
    required      boolean NOT NULL DEFAULT false,
    default_value jsonb
);

CREATE TABLE field_option (
    id         uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    context_id uuid        NOT NULL REFERENCES field_context (id),
    value      text        NOT NULL,
    position   integer     NOT NULL,
    retired_at timestamptz
);

-- ---- Default configuration: new projects work without any setup (MD4) ---------------------------

INSERT INTO status (id, name, category, description) VALUES
    ('00000000-0000-0000-0000-00000000c001', 'To Do',       'TODO',        'Not started'),
    ('00000000-0000-0000-0000-00000000c002', 'In Progress', 'IN_PROGRESS', 'Being worked on'),
    ('00000000-0000-0000-0000-00000000c003', 'In Review',   'IN_PROGRESS', 'Waiting for review'),
    ('00000000-0000-0000-0000-00000000c004', 'Done',        'DONE',        'Finished');

INSERT INTO issue_type (id, name, level, description) VALUES
    ('00000000-0000-0000-0000-00000000d001', 'Epic',     1,  'A large body of work, broken into stories and tasks'),
    ('00000000-0000-0000-0000-00000000d002', 'Story',    0,  'A feature, from the user''s point of view'),
    ('00000000-0000-0000-0000-00000000d003', 'Task',     0,  'A piece of work'),
    ('00000000-0000-0000-0000-00000000d004', 'Bug',      0,  'Something that doesn''t work as it should'),
    ('00000000-0000-0000-0000-00000000d005', 'Sub-task', -1, 'Part of a story, task or bug');

INSERT INTO priority (id, name, color, position, is_default) VALUES
    ('00000000-0000-0000-0000-00000000e001', 'Highest', '#e03131', 1, false),
    ('00000000-0000-0000-0000-00000000e002', 'High',    '#f76707', 2, false),
    ('00000000-0000-0000-0000-00000000e003', 'Medium',  '#f59f00', 3, true),
    ('00000000-0000-0000-0000-00000000e004', 'Low',     '#37b24d', 4, false),
    ('00000000-0000-0000-0000-00000000e005', 'Lowest',  '#1c7ed6', 5, false);

INSERT INTO resolution (id, name, position, description) VALUES
    ('00000000-0000-0000-0000-00000000f001', 'Done',             1, 'Work was completed'),
    ('00000000-0000-0000-0000-00000000f002', 'Won''t Do',        2, 'Decided not to do it'),
    ('00000000-0000-0000-0000-00000000f003', 'Duplicate',        3, 'Same as another issue'),
    ('00000000-0000-0000-0000-00000000f004', 'Cannot Reproduce', 4, 'The problem could not be reproduced');

-- Simple workflow: three statuses, any status to any other (like Jira's simplified workflow).
INSERT INTO workflow (id, name, description) VALUES
    ('00000000-0000-0000-0000-000000001001', 'Simple workflow', 'To Do, In Progress, Done; move between any of them');
INSERT INTO workflow_version (id, workflow_id, version, state, initial_status_id) VALUES
    ('00000000-0000-0000-0000-000000001101', '00000000-0000-0000-0000-000000001001', 1, 'DRAFT',
     '00000000-0000-0000-0000-00000000c001');
INSERT INTO workflow_version_status (version_id, status_id, position) VALUES
    ('00000000-0000-0000-0000-000000001101', '00000000-0000-0000-0000-00000000c001', 1),
    ('00000000-0000-0000-0000-000000001101', '00000000-0000-0000-0000-00000000c002', 2),
    ('00000000-0000-0000-0000-000000001101', '00000000-0000-0000-0000-00000000c004', 3);
INSERT INTO workflow_transition (version_id, name, to_status_id, from_any, position) VALUES
    ('00000000-0000-0000-0000-000000001101', 'To Do',       '00000000-0000-0000-0000-00000000c001', true, 1),
    ('00000000-0000-0000-0000-000000001101', 'In Progress', '00000000-0000-0000-0000-00000000c002', true, 2),
    ('00000000-0000-0000-0000-000000001101', 'Done',        '00000000-0000-0000-0000-00000000c004', true, 3);
UPDATE workflow_version SET state = 'PUBLISHED', published_at = now()
WHERE id = '00000000-0000-0000-0000-000000001101';

-- Development workflow: work goes through review. Two example rules (decision M3-2):
-- starting needs an assignee; approving can't be done by the issue's own assignee.
INSERT INTO workflow (id, name, description) VALUES
    ('00000000-0000-0000-0000-000000001002', 'Development workflow', 'To Do → In Progress → In Review → Done');
INSERT INTO workflow_version (id, workflow_id, version, state, initial_status_id) VALUES
    ('00000000-0000-0000-0000-000000001102', '00000000-0000-0000-0000-000000001002', 1, 'DRAFT',
     '00000000-0000-0000-0000-00000000c001');
INSERT INTO workflow_version_status (version_id, status_id, position) VALUES
    ('00000000-0000-0000-0000-000000001102', '00000000-0000-0000-0000-00000000c001', 1),
    ('00000000-0000-0000-0000-000000001102', '00000000-0000-0000-0000-00000000c002', 2),
    ('00000000-0000-0000-0000-000000001102', '00000000-0000-0000-0000-00000000c003', 3),
    ('00000000-0000-0000-0000-000000001102', '00000000-0000-0000-0000-00000000c004', 4);
INSERT INTO workflow_transition (id, version_id, name, to_status_id, position, conditions, validators) VALUES
    ('00000000-0000-0000-0000-000000001201', '00000000-0000-0000-0000-000000001102', 'Start progress',
     '00000000-0000-0000-0000-00000000c002', 1, '[]', '[{"type": "field_required", "field": "assignee"}]'),
    ('00000000-0000-0000-0000-000000001202', '00000000-0000-0000-0000-000000001102', 'Stop progress',
     '00000000-0000-0000-0000-00000000c001', 2, '[]', '[]'),
    ('00000000-0000-0000-0000-000000001203', '00000000-0000-0000-0000-000000001102', 'Submit for review',
     '00000000-0000-0000-0000-00000000c003', 3, '[]', '[]'),
    ('00000000-0000-0000-0000-000000001204', '00000000-0000-0000-0000-000000001102', 'Request changes',
     '00000000-0000-0000-0000-00000000c002', 4, '[]', '[]'),
    ('00000000-0000-0000-0000-000000001205', '00000000-0000-0000-0000-000000001102', 'Approve',
     '00000000-0000-0000-0000-00000000c004', 5, '[{"type": "not_assignee"}]', '[]'),
    ('00000000-0000-0000-0000-000000001206', '00000000-0000-0000-0000-000000001102', 'Reopen',
     '00000000-0000-0000-0000-00000000c001', 6, '[]', '[]');
INSERT INTO workflow_transition_from (transition_id, status_id) VALUES
    ('00000000-0000-0000-0000-000000001201', '00000000-0000-0000-0000-00000000c001'),
    ('00000000-0000-0000-0000-000000001202', '00000000-0000-0000-0000-00000000c002'),
    ('00000000-0000-0000-0000-000000001203', '00000000-0000-0000-0000-00000000c002'),
    ('00000000-0000-0000-0000-000000001204', '00000000-0000-0000-0000-00000000c003'),
    ('00000000-0000-0000-0000-000000001205', '00000000-0000-0000-0000-00000000c003'),
    ('00000000-0000-0000-0000-000000001206', '00000000-0000-0000-0000-00000000c004');
UPDATE workflow_version SET state = 'PUBLISHED', published_at = now()
WHERE id = '00000000-0000-0000-0000-000000001102';

INSERT INTO issue_type_scheme (id, name, description, default_issue_type_id) VALUES
    ('00000000-0000-0000-0000-000000002001', 'Default issue type scheme', 'All standard issue types',
     '00000000-0000-0000-0000-00000000d003');
INSERT INTO issue_type_scheme_entry (scheme_id, issue_type_id, position) VALUES
    ('00000000-0000-0000-0000-000000002001', '00000000-0000-0000-0000-00000000d001', 1),
    ('00000000-0000-0000-0000-000000002001', '00000000-0000-0000-0000-00000000d002', 2),
    ('00000000-0000-0000-0000-000000002001', '00000000-0000-0000-0000-00000000d003', 3),
    ('00000000-0000-0000-0000-000000002001', '00000000-0000-0000-0000-00000000d004', 4),
    ('00000000-0000-0000-0000-000000002001', '00000000-0000-0000-0000-00000000d005', 5);

-- Default by project type (decision M3-1): software work goes through review; epics and
-- sub-tasks stay simple everywhere.
INSERT INTO workflow_scheme (id, name, description, default_workflow_id) VALUES
    ('00000000-0000-0000-0000-000000003001', 'Software workflow scheme', 'Review before done',
     '00000000-0000-0000-0000-000000001002'),
    ('00000000-0000-0000-0000-000000003002', 'Business workflow scheme', 'Simple workflow for everything',
     '00000000-0000-0000-0000-000000001001');
INSERT INTO workflow_scheme_entry (scheme_id, issue_type_id, workflow_id) VALUES
    ('00000000-0000-0000-0000-000000003001', '00000000-0000-0000-0000-00000000d001', '00000000-0000-0000-0000-000000001001'),
    ('00000000-0000-0000-0000-000000003001', '00000000-0000-0000-0000-00000000d005', '00000000-0000-0000-0000-000000001001');

-- System fields of the registry.
INSERT INTO field_definition (key, name, kind, value_type, settable, description) VALUES
    ('project',     'Project',      'system', 'project',    false, 'The project the issue belongs to'),
    ('key',         'Key',          'system', 'key',        false, 'PROJ-123'),
    ('issuetype',   'Issue type',   'system', 'issue_type', true,  NULL),
    ('summary',     'Summary',      'system', 'text',       true,  'One-line title'),
    ('description', 'Description',  'system', 'rich_text',  true,  NULL),
    ('status',      'Status',       'system', 'status',     false, 'Changed only by transitions'),
    ('priority',    'Priority',     'system', 'priority',   true,  NULL),
    ('resolution',  'Resolution',   'system', 'resolution', true,  'Set when the issue reaches a Done status'),
    ('assignee',    'Assignee',     'system', 'user',       true,  NULL),
    ('reporter',    'Reporter',     'system', 'user',       true,  NULL),
    ('labels',      'Labels',       'system', 'labels',     true,  NULL),
    ('components',  'Components',   'system', 'components', true,  NULL),
    ('duedate',     'Due date',     'system', 'date',       true,  NULL),
    ('storypoints', 'Story points', 'system', 'number',     true,  NULL),
    ('parent',      'Parent',       'system', 'issue',      true,  'Epic or parent issue (D5)'),
    ('created',     'Created',      'system', 'datetime',   false, NULL),
    ('updated',     'Updated',      'system', 'datetime',   false, NULL),
    ('resolved',    'Resolved',     'system', 'datetime',   false, NULL);

-- Projects created in M2: default issue types, workflows by project type.
INSERT INTO project_config (project_id, issue_type_scheme_id, workflow_scheme_id)
SELECT p.id,
       '00000000-0000-0000-0000-000000002001',
       CASE p.type WHEN 'software' THEN '00000000-0000-0000-0000-000000003001'::uuid
                   ELSE '00000000-0000-0000-0000-000000003002'::uuid END
FROM project p;
