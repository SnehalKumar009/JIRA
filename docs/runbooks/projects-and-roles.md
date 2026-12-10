# Runbook: projects and roles

How access works (ADR-0026): **permissions** are granted to **project roles** by the permission
scheme; in each project, you put **users or groups** into roles.

```
permission ──▶ role (Administrator / Member / Viewer) ──(per project)──▶ users and groups
```

## Create a project

Tracker administrators only (members of the Keycloak group `tracker-admins`): **Projects** →
**Create project** → name, key, type. You become the project's lead and Administrator.

Keys: 2–10 characters, a letter first, then letters, digits or underscores (`WEB`, `OPS_2`).

## Give people access

Project → **People** tab (project Administrators, and tracker administrators):

| Role | Can |
|---|---|
| Administrator | everything, including settings, components and people |
| Member | browse; create, edit, transition and assign issues; comment |
| Viewer | browse only |

Add a **user** (they must have signed in once, so the app knows them) or a **group** by its exact
Keycloak name — groups work even before any member has signed in. Group membership changes in
Keycloak take effect at that person's next sign-in. Adding or removing someone in a role takes
effect immediately.

The full permission table: `GET /api/v1/admin/permission-schemes/default` (tracker administrators).

## Rename a key

Project → **Settings** → change **Key** → Save. The old key keeps working (links like
`/projects/OLD` redirect) and can never be taken by another project.

## Archive

Project → **Settings** → **Archive project**. The project disappears from lists (tick "Show
archived" to see it) and becomes read-only. Nothing is deleted; unarchive any time.

## Locked out of a project

A project always keeps at least one Administrator entry. If those people have left, any tracker
administrator can open the project from **Projects** (they administer every project) and add a new
Administrator on the **People** tab.

## Audit

Every project, component and role change is in `GET /api/v1/admin/audit-events` (actions
`project.*`, `component.*`, `role.actor.*`).
