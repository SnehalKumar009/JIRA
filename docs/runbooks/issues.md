# Runbook: issues

## Everyday use

- **Project → Issues** lists issues, newest first. **Create issue** needs *Create issues* (Members
  and Administrators). The issue type list is the project's issue type scheme.
- **Issue page** (`/issues/KEY-12`): click the summary to rename; change fields on the right;
  description and comments use the rich-text editor; **History** shows every change with who and when.
- **Transition buttons** next to the status are only the ones you may use right now. In the
  Development workflow: *Start progress* needs an assignee; *Approve* can't be done by the assignee.
  Moving to **Done** asks for a resolution (Done is preselected); reopening clears it.
- **Sub-tasks and epics:** on a story/task/bug, **Add** under *Sub-tasks*; on an epic, **Add** under
  *Issues in this epic*. Parents must be exactly one level up, in the same project.

## "Someone else changed this issue"

Every edit carries the version you loaded. If someone changed the issue in between, your change is
refused (HTTP 409) rather than silently overwriting theirs. Click **Reload** and redo your change.

## Deleting and restoring

- Deleting needs *Delete issues* (Administrators by default). An issue with sub-tasks or epic children
  can't be deleted until they are.
- Project Administrators: **Issues → Deleted** lists deleted issues with **Restore**. Restore a parent
  before its children.

## Why can't I…

| Refused | Reason |
|---|---|
| Delete a component | Issues use it. Remove it from them first. |
| Switch a project's schemes | The project has issues; moving issues between types or workflows is P2. |
| Change a scheme's workflow for a type | Projects using the scheme have issues of that type (same reason). |
| Assign someone | They need a role with *Assignable user* in the project (Member or Administrator). |
| Paste HTML or a `javascript:` link | Rich text is validated against an allow-list; only http, https and mailto links. |

## API

```bash
tapi -X POST https://tracker.test:8443/api/v1/projects/WEB/issues \
  -d '{"issueTypeId":"00000000-0000-0000-0000-00000000d003","summary":"Fix login"}'
tapi https://tracker.test:8443/api/v1/issues/WEB-1
tapi -X PATCH https://tracker.test:8443/api/v1/issues/WEB-1 -d '{"version":0,"assigneeId":"<your user id>"}'
tapi -X POST https://tracker.test:8443/api/v1/issues/WEB-1/transitions \
  -d '{"transition":"Start progress","version":1}'
```

(`tapi` is defined in configuration.md. Writes need a token with the `write` scope. Your user id is in
`/api/v1/me`. In a software project, *Start progress* needs an assignee first.)

## Scale check

`scripts/scale-test.sh` starts a separate stack (project `tracker-scale`, port 9443, its own
`.env.scale`), loads 100 projects × 1,000 issues, times the main reads and removes everything.
`--keep` leaves it running to browse (the seeded data has no Keycloak users; use the timing output).
