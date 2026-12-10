# Runbook: configuration (statuses, issue types, workflows, schemes)

How it fits together (ADR-0027):

```
project ──▶ issue type scheme ──▶ issue types (Epic, Story, Task, Bug, Sub-task)
        └─▶ workflow scheme   ──▶ issue type → workflow ──▶ live (latest published) version
                                                              ├─ statuses
                                                              └─ transitions + rules
```

## Look at it (UI)

- **Configuration** (top bar, tracker administrators): workflows, schemes, statuses, issue types,
  priorities, resolutions, fields. Click a workflow for its live version, draft and history.
- **Project → Workflows** (anyone who can see the project): which workflow each issue type follows.

## Change it (API, tracker administrators)

Changes are API-only in P0 (MD1). Make an access token with scopes **read, write, admin** (avatar
menu → Access tokens), then:

```bash
export TOKEN='trk_pat_…'
alias tapi='curl -s --cacert certs/tracker-local-ca.crt -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json"'
```

```bash
tapi https://tracker.test:8443/api/v1/config/statuses
```

### Add a status

```bash
tapi -X POST https://tracker.test:8443/api/v1/admin/config/statuses -d '{"name":"Blocked","category":"IN_PROGRESS"}'
```

### Create, publish and use a workflow

1. Create it (the first version is a draft). Status IDs come from `/api/v1/config/statuses`;
   the four defaults are `…c001` To Do, `…c002` In Progress, `…c003` In Review, `…c004` Done.

```bash
tapi -X POST https://tracker.test:8443/api/v1/admin/config/workflows -d '{
  "name": "Support workflow",
  "definition": {
    "statuses": ["00000000-0000-0000-0000-00000000c001", "00000000-0000-0000-0000-00000000c002", "00000000-0000-0000-0000-00000000c004"],
    "initialStatusId": "00000000-0000-0000-0000-00000000c001",
    "transitions": [
      {"name": "Pick up", "from": ["00000000-0000-0000-0000-00000000c001"], "to": "00000000-0000-0000-0000-00000000c002",
       "conditions": [], "validators": [{"type": "field_required", "field": "assignee"}]},
      {"name": "Resolve", "from": ["00000000-0000-0000-0000-00000000c002"], "to": "00000000-0000-0000-0000-00000000c004",
       "conditions": [{"type": "assignee_only"}], "validators": []},
      {"name": "Reopen", "fromAny": true, "to": "00000000-0000-0000-0000-00000000c001"}
    ]
  }
}'
```

2. Publish it: `tapi -X POST https://tracker.test:8443/api/v1/admin/config/workflows/<id>/publish`
3. Put it in a workflow scheme:

```bash
tapi -X POST https://tracker.test:8443/api/v1/admin/config/workflow-schemes -d '{"name":"Support scheme","defaultWorkflowId":"<workflow id>"}'
```

4. Give a project that scheme (the issue type scheme can stay the default `…2001`):

```bash
tapi -X PUT https://tracker.test:8443/api/v1/projects/<KEY>/configuration -d '{"issueTypeSchemeId":"00000000-0000-0000-0000-000000002001","workflowSchemeId":"<scheme id>"}'
```

### Change a workflow

`PUT …/workflows/<id>/draft` with a full definition, then `POST …/publish`. Publishing makes the new
version live **in every project using the workflow, immediately**. While it is in use, a new version
may add statuses but not remove any (MD2); `DELETE …/workflows/<id>/draft` discards a draft.

### Rules

| Rule | Kind | Parameters | Meaning |
|---|---|---|---|
| `assignee_only` | condition | — | Only the assignee may use the transition |
| `reporter_only` | condition | — | Only the reporter |
| `not_assignee` | condition | — | Anyone but the assignee (four-eyes) |
| `in_role` | condition | `roleId` | Members of a project role |
| `in_group` | condition | `group` | Members of a Keycloak group |
| `field_required` | validator | `field` | The field (a registry key people set) must have a value |

Invalid definitions are refused with every problem listed: unreachable statuses, unknown rules,
transitions to statuses outside the workflow, and so on.

### Retire instead of delete

`POST /api/v1/admin/config/{statuses|issue-types|priorities|resolutions}/<id>/retire` (or
`/unretire`). Retired entries keep working where used, but can't be newly chosen.

Every change is audited (`config.*` actions in `/api/v1/admin/audit-events`).
