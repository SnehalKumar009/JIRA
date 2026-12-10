# ADR-0030: Kanban boards and rank

- **Status:** Accepted
- **Date:** 2026-12-10
- **Refines:** DOMAIN_MODEL D9 and §3.5, ADR-0010 (dnd-kit), ADR-0029

## Context
M6 brings the Kanban board: columns mapped to statuses, drag-and-drop that must obey the workflow
and permissions exactly as the issue page does, a manual order that survives concurrent use, and
quick filters and swimlanes, at the target scale.

## Decision
**Boards belong to projects (decision M6-1).** DOMAIN_MODEL §3.5 planned "Board → Filter", but
saved filters are private in P0 (sharing is P1), so a shared board can't point at one. A board
belongs to a project and keeps its own JQL, which narrows the project's issues (empty means all).
Whoever can browse the project sees its boards; its Administrators configure them. Visibility still
follows the JQL permission filter: board cards go through the same compiler and filter as search
(ADR-0029). Board JQL and quick filters may not contain ORDER BY, since boards order by rank.

**Every project has a board (decision M6-2).** New projects get one in their creating transaction:
the project module publishes `ProjectCreated` and the board module listens. Projects from before M6
get theirs at startup. A project can't delete its last board. The default has one column per status
of the project's workflows, ordered To Do → In Progress → Done by category.

**Configuration** is one document (name, JQL, default swimlanes, columns, quick filters) replaced
with a `PUT` under optimistic locking (`version`, 409 on conflict). Up to 12 columns and 10 quick
filters. Invariant 7 (a status is in at most one column) is checked in the service and enforced by
the key of `board_column_status (board_id, status_id)`. Statuses without a column are listed as
unmapped and their issues don't show. **WIP limits** (minimum and maximum) only warn: the column is
coloured, and moves are never blocked (as planned).

**Moving a card is not a board operation.** The board UI calls the issue API:
- *Across columns:* `GET /issues/{key}/moves` lists every transition out of the current status, each
  with `allowed` and the reason when not: missing permission, archived project, or an unmet
  condition in words ("the assignee may not use it"). While dragging, columns are outlined green
  (reachable), red (blocked, with the reason on drop) or greyed out (no transition leads there). On
  drop, the transition runs through the normal transition endpoint. If several transitions lead
  into the column, or the target is Done (resolution, decision M4-1), the UI asks. Validators are
  checked by the server as always, and a failure comes back as a clear 400.
- *Within a column:* `POST /issues/{key}/rank {afterKey, beforeKey}` rewrites only that issue's rank
  (tested). Ranking needs *Edit issues*. Neighbours that are no longer adjacent in that order get a
  409 ("reload the board") rather than a guess. With one neighbour given, the other is the next
  issue in the global order.

**Rank (D9): one global LexoRank-style string per issue**, over `[0-9a-z]`, stored with `COLLATE "C"`
so PostgreSQL compares bytes exactly as Java does. Indexes are `(rank, id)` and
`(project_id, status_id, rank, id)`, both partial on not-deleted.
- *Between two neighbours:* the midpoint string (fractional indexing in base 36). Generated ranks
  never end in `0`, so a midpoint always exists. Each split of one gap adds about one character
  every five moves.
- *New issues* go to the bottom (as in Jira). They step the first six digits by 36² instead of
  halving the open end, which keeps appended ranks at six characters. That leaves room for about
  800,000 appends above a rebalanced range.
- *Rebalancing:* a scheduled job checks every minute and, once any rank exceeds 12 characters,
  respaces all ranks evenly as six-character values. They fill the middle half of the range,
  leaving room above for appends and below for moves to the top. Order is kept exactly (tested).
- *Concurrency:* rank changes, issue creation and rebalancing share a transaction-scoped Postgres
  advisory lock. Concurrent moves serialise instead of producing equal ranks; ties, should any
  appear, break by issue ID.
- *Existing issues* were backfilled by V10 in creation order with fixed-width hex values, which
  are inside the alphabet.

We kept Jira's single global rank rather than adding buckets. The three-bucket rotation exists so
that rebalancing happens online at Jira's scale. At ours (100,000 issues) one short locked pass is
simpler, and moves made meanwhile just wait.

**Cards** come per column in rank order: at most 100 by default (200 on request), with exact
totals, so WIP counts are right even when a column is truncated. Each card carries its epic, found
from the parent, or the grandparent for sub-tasks. **Swimlanes** (none, assignee, epic) are grouped
in the browser. The board stores a default and the viewer can switch.

## Alternatives considered
- **Board → saved filter** as planned: blocked by private filters in P0; revisit with sharing in P1.
- **Integer positions per column:** a move rewrites many rows, and the order is per board rather
  than global (D9 asks for one rank shared by boards and the backlog).
- **Jira's bucketed LexoRank:** online rebalancing isn't needed at our scale (see above).
- **Blocking WIP limits:** the plan says "shown and warned", which matches Jira's Kanban.

## Consequences
- Every rule of the workflow and the permission scheme applies to board moves unchanged, since
  they are the same endpoints.
- Ranking a card bumps neither its `version` nor its history. Rank is an ordering, not issue data
  (as in Jira).
- The board module depends on project, config, access, identity, issue (its `BoardCards` API), and
  search (for JQL errors). Nothing depends on it.
- The scale test now times the board. On a 1,000-issue project with all four columns it takes
  about 0.03 s. The rebalance pass hasn't been timed at 100,000 issues.
