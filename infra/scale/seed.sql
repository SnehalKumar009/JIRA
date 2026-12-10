-- Scale dataset (FEATURES §5): 100 projects × 1,000 issues, ~500k history groups / ~1M history
-- items, 100k comments, 51 users. For the throwaway scale-test stack only (scripts/scale-test.sh).
-- Generated in SQL so it loads in about a minute.
\set ON_ERROR_STOP on
BEGIN;

-- Users: one administrator who fills the Administrator role everywhere, and 50 members.
INSERT INTO app_user (id, idp_subject, username, display_name, email)
VALUES ('00000000-0000-0000-5ca1-000000000000', 'scale:admin', 'scale-admin', 'Scale Admin', NULL);
INSERT INTO app_user (id, idp_subject, username, display_name, email)
SELECT ('00000000-0000-0000-5ca1-' || lpad(n::text, 12, '0'))::uuid, 'scale:' || n, 'seed-user' || n,
       'Seed User ' || n, NULL
FROM generate_series(1, 50) n;

-- Projects, keyed SEED001…SEED100, with default permission scheme and software configuration.
CREATE TEMP TABLE seed_project AS
SELECT ('00000000-0000-0000-5ced-' || lpad(n::text, 12, '0'))::uuid AS id, n,
       'SEED' || lpad(n::text, 3, '0') AS key
FROM generate_series(1, 100) n;

INSERT INTO project (id, key, name, type, lead_user_id, description)
SELECT id, key, 'Seed project ' || n, 'software', '00000000-0000-0000-5ca1-000000000000', 'Scale-test data'
FROM seed_project;
INSERT INTO project_key (key, project_id, current) SELECT key, id, true FROM seed_project;
INSERT INTO project_permission_scheme (project_id, scheme_id)
SELECT id, '00000000-0000-0000-0000-00000000b001' FROM seed_project;
INSERT INTO project_config (project_id, issue_type_scheme_id, workflow_scheme_id)
SELECT id, '00000000-0000-0000-0000-000000002001', '00000000-0000-0000-0000-000000003001' FROM seed_project;
INSERT INTO role_actor (project_id, role_id, user_id)
SELECT id, '00000000-0000-0000-0000-00000000a001', '00000000-0000-0000-5ca1-000000000000' FROM seed_project;
-- Ten members per project.
INSERT INTO role_actor (project_id, role_id, user_id)
SELECT p.id, '00000000-0000-0000-0000-00000000a002',
       ('00000000-0000-0000-5ca1-' || lpad((1 + (p.n * 7 + m) % 50)::text, 12, '0'))::uuid
FROM seed_project p, generate_series(1, 10) m;
INSERT INTO issue_counter (project_id, next_number) SELECT id, 1001 FROM seed_project;

-- Issues: stories, tasks and bugs spread over the Development workflow's statuses. Resolution and
-- resolved_at are set exactly for Done (invariant 6).
INSERT INTO issue (project_id, number, issue_type_id, status_id, summary, description, description_text,
                   priority_id, resolution_id, assignee_id, reporter_id, labels, story_points,
                   created_at, updated_at, resolved_at, rank)
SELECT p.id, i,
       (ARRAY['00000000-0000-0000-0000-00000000d002', '00000000-0000-0000-0000-00000000d003',
              '00000000-0000-0000-0000-00000000d004'])[1 + i % 3]::uuid,
       s.status,
       'Seed issue ' || i || ' in ' || p.key,
       jsonb_build_object('type', 'doc', 'content', jsonb_build_array(jsonb_build_object('type', 'paragraph',
           'content', jsonb_build_array(jsonb_build_object('type', 'text', 'text', 'Generated description ' || i))))),
       'Generated description ' || i,
       ('00000000-0000-0000-0000-00000000e00' || (1 + i % 5))::uuid,
       CASE WHEN s.status = '00000000-0000-0000-0000-00000000c004'::uuid
            THEN '00000000-0000-0000-0000-00000000f001'::uuid END,
       CASE WHEN i % 4 = 0 THEN NULL
            ELSE ('00000000-0000-0000-5ca1-' || lpad((1 + (p.n * 7 + i) % 50)::text, 12, '0'))::uuid END,
       ('00000000-0000-0000-5ca1-' || lpad((1 + (p.n * 3 + i) % 50)::text, 12, '0'))::uuid,
       CASE i % 4 WHEN 0 THEN ARRAY['backend'] WHEN 1 THEN ARRAY['ui'] WHEN 2 THEN ARRAY['ui', 'auth']
                  ELSE ARRAY[]::text[] END,
       CASE WHEN i % 3 = 0 THEN (i % 13)::numeric END,
       now() - make_interval(days => 365 - (i % 365)),
       now() - make_interval(days => (i % 30)),
       CASE WHEN s.status = '00000000-0000-0000-0000-00000000c004'::uuid THEN now() - make_interval(days => i % 30) END,
       -- Evenly spaced fixed-width ranks (hex digits are within the rank alphabet), as in migration V10.
       lpad(to_hex((p.n * 1000 + i) * 4096), 10, '0')
FROM seed_project p
CROSS JOIN generate_series(1, 1000) i
CROSS JOIN LATERAL (SELECT (ARRAY['00000000-0000-0000-0000-00000000c001', '00000000-0000-0000-0000-00000000c002',
                                  '00000000-0000-0000-0000-00000000c003', '00000000-0000-0000-0000-00000000c004'])
                           [1 + (i * 7 + p.n) % 4]::uuid AS status) s;

-- History: a create entry plus four edits with two items each.
INSERT INTO change_group (issue_id, author_id, action, created_at)
SELECT i.id, i.reporter_id, 'create', i.created_at FROM issue i JOIN seed_project p ON p.id = i.project_id;

CREATE TEMP TABLE seed_group AS
SELECT gen_random_uuid() AS id, i.id AS issue_id, i.reporter_id AS author_id, e,
       i.created_at + make_interval(hours => e) AS at
FROM issue i JOIN seed_project p ON p.id = i.project_id
CROSS JOIN generate_series(1, 4) e;

INSERT INTO change_group (id, issue_id, author_id, action, created_at)
SELECT id, issue_id, author_id, 'edit', at FROM seed_group;
INSERT INTO change_item (group_id, field, old_value, old_display, new_value, new_display)
SELECT id, 'priority', '00000000-0000-0000-0000-00000000e003', 'Medium', '00000000-0000-0000-0000-00000000e002', 'High'
FROM seed_group;
INSERT INTO change_item (group_id, field, old_value, old_display, new_value, new_display)
SELECT id, 'summary', 'Draft ' || e, 'Draft ' || e, 'Revised ' || e, 'Revised ' || e FROM seed_group;

-- One comment per issue.
INSERT INTO comment (issue_id, author_id, body, body_text, created_at)
SELECT i.id, i.reporter_id,
       '{"type":"doc","content":[{"type":"paragraph","content":[{"type":"text","text":"Seed comment"}]}]}'::jsonb,
       'Seed comment', i.created_at + interval '1 day'
FROM issue i JOIN seed_project p ON p.id = i.project_id;

COMMIT;
ANALYZE;
