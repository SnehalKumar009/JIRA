# ADR-0026: Projects, roles and permission resolution

- **Status:** Accepted
- **Date:** 2026-12-10
- **Refines:** DOMAIN_MODEL D1, D11

## Context
M2 introduces projects and Jira's permission model: permission → project role → users or groups,
per project, through a permission scheme. Every later feature asks "can this user do P here?".

## Decision
**Modules.** Two modules, with dependencies in one direction only (`project → access → identity`):
- `access` owns roles, role membership, permission schemes and resolution. It exposes
  `Permissions` (questions) and `ProjectMembers` (membership changes, audited).
- `project` owns projects, keys and components, and all project HTTP endpoints. It asks `access`
  before every operation.
- Deviation from DOMAIN_MODEL §3.2: which scheme a project uses is stored by `access`
  (`project_permission_scheme`), not as a column on `project`, so the permission model lives in
  one module and `access` never needs to read project tables.

**Permissions.** Thirteen project permissions, named as in Jira, defined now so M4 needs no
scheme migration. Default scheme:

| Permission | Administrator | Member | Viewer |
|---|---|---|---|
| Browse projects | ✓ | ✓ | ✓ |
| Administer projects | ✓ | | |
| Create, edit, transition, assign issues; be assignable | ✓ | ✓ | |
| Delete issues | ✓ | | |
| Add comments; edit/delete own comments | ✓ | ✓ | |
| Edit/delete all comments | ✓ | | |

**Product decisions (M2):**
1. Only tracker administrators create projects; the creator becomes the project's Administrator
   and default lead.
2. Tracker administrators hold *Administer projects* in every project — to fix settings and rescue
   orphaned projects — but no other permission without a role (they don't read content).
3. Keys can be renamed. Every key a project ever had is reserved for it forever (`project_key`, one
   row per key, primary key on the key): old keys keep resolving, no other project can take them,
   and a project can take back its own old key.
4. Any signed-in user can search users by name (no email returned) — Jira's "Browse users".

**Rules.**
- A project you can neither browse nor administer is reported as **404**, never 403, so keys can't
  be probed. 403 means "you can see it, but not do that".
- A project always keeps at least one Administrator role entry (checked under a per-project row
  lock, so concurrent removals can't both pass).
- Groups are granted by their IdP name, even before any member has signed in.
- Archived projects are hidden from lists and read-only until unarchived.
- Project edits carry the version the client read; a stale version gets 409 (optimistic locking).

**Caching.** Resolved permissions are cached per user and project. The whole cache is cleared
**after commit** of any role-membership change and whenever a user's groups change at sign-in
(identity publishes `UserGroupsChanged`). Clearing everything is cheap at this scale and never
stale; a 5-minute expiry is only a backstop.

## Consequences
- One question API for every later module; search (M5) will use `projectsWith`.
- Editing permission schemes and custom roles is P2; the model already supports both.
- Deleting a component is allowed while no issues exist; M4 must decide what happens to issues
  that use one.
