# ADR-0028: Issues, transitions and history

- **Status:** Accepted
- **Date:** 2026-12-10
- **Refines:** DOMAIN_MODEL D1, D5, D7, D10, invariants 1–6 and 10; ADR-0007, ADR-0011

## Context
M4 brings issues: the first feature that runs on everything before it — keys from projects,
the workflow engine and rules from config, permissions from access.

## Decision
**Module.** `issue` depends on `project`, `config`, `access`, `identity`, `platform`. The project
and config modules must refuse changes that would strand issues (deleting a component in use,
switching a project's schemes, changing a type's workflow), without depending on `issue`: each
defines a small interface (`ComponentUsage`, `IssueUsage`) that `issue` implements.

**Keys.** A per-project counter row is incremented inside the creating transaction. Concurrent
creates queue on its row lock and a rolled-back create releases its number: keys are never
duplicated or skipped (tested with 20 parallel creates). Keys resolve through a project's former
keys, so PROJ-12 keeps working after a rename; the response always carries the current key.

**Edits.** Partial updates: only fields present change, `null` clears. Every change names the
version it was read at; a stale version gets **409**, never a silent overwrite. Changing the
assignee needs *Assign issues* and the assignee must hold *Assignable user*; other fields need
*Edit issues*. Issue type can't change after creation (that is a move between workflows — P2).

**Hierarchy (D5).** A parent is exactly one level above (Epic › Story/Task/Bug › Sub-task); sub-tasks
need one, epics can't have one. In P0, parent and child are in the same project.

**Transitions** run in one transaction: permission → transition available from the current status →
conditions → resolution → validators → status change → history → outbox. A transition the caller's
conditions exclude isn't offered at all.

**Resolution (invariant 6, decision M4-1).** Entering a Done-category status requires a resolution
(the UI asks, with "Done" preselected); leaving Done clears it and `resolved_at`. The database also
checks that resolution and `resolved_at` are set together.

**History (D7).** One change group per action, one item per field, with raw values *and* the display
text of the moment — so history still reads "High → Low" and the old assignee's name after a rename
or deactivation. History tables are **append-only in the database**, like the audit log.

**Outbox (ADR-0007).** Every change writes one event (`issue.created`, `issue.updated`,
`issue.transitioned`, `issue.deleted`, `issue.restored`, `comment.*`) in its own transaction.
Consumers arrive in P1.

**Deletion (decision M4-2).** Soft delete with *Delete issues*; hidden everywhere. Project
Administrators list deleted issues and restore them. An issue with children can't be deleted until
they are; a child can't be restored while its parent is deleted. Deletion and restore are audited.

**Comments.** Rich text; edit/delete own or all, per the scheme; soft-deleted.

**Rich text (ADR-0011, decision M4-4).** Tiptap in the browser; ProseMirror JSON on the server,
**validated against an allow-list** of nodes, marks, attributes and link schemes (http, https,
mailto) — rejected, not sanitised. A plain-text projection is stored for search.

**Scale (decision M4-3).** `scripts/scale-test.sh` runs a separate throwaway stack, loads 100 projects
× 1,000 issues with ~500k history groups, ~800k items and 100k comments, and times the main reads.
Measured: every read under 135 ms. CI runs it.

## Consequences
- M5 (JQL) searches the `issue` table, using `description_text` and the permission model.
- Moving issues between projects or types, and bulk changes, are P2.
- Restoring an issue whose components were since deleted is impossible by construction: components
  in use can't be deleted.
