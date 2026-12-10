# ADR-0029: JQL search

- **Status:** Accepted
- **Date:** 2026-12-10
- **Refines:** ADR-0009, decision 3, MD3, DOMAIN_MODEL D11

## Context
M5 brings JQL: a query language over issues that must never show an issue the caller can't
browse, report mistakes precisely, and stay fast at the target scale.

## Decision
**Language (P0 subset, decision 3 and M5).** `=`, `!=`, `IN`, `NOT IN`, `IS [NOT] EMPTY`, `AND`
(binds tighter), `OR`, parentheses, `ORDER BY field [ASC|DESC], …`, and `currentUser()`. Text search
(`~`), date and number comparisons, and `membersOf()` were offered and left out of P0; queries using
them get a clear error. Keywords are case-insensitive; values with spaces need quotes.

**Pipeline.**
1. **Parse** — an ANTLR4 grammar (`backend/src/main/antlr4/…/Jql.g4`, the syntax's specification) in
   a pure `search` module turns text into our own typed syntax tree; ANTLR types don't leak out.
   Every node keeps its line and column; the first syntax error is reported with its position.
2. **Compile** — in the `issue` module (it owns the issue tables): fields resolve through the field
   registry (with Jira's aliases: `type`, `issuekey`, `component`); values resolve to IDs (names for
   catalogue entries, usernames or `currentUser()` for people, current or former keys for projects);
   unknown fields and values are errors at their position. Values are bound parameters — never SQL text.
3. **Run** — the compiled condition is always wrapped in the **permission filter**: projects the
   caller can *browse*, not deleted. No query, however written, reaches beyond it. A project the
   caller can't see is reported exactly like one that doesn't exist.

**Semantics (as in Jira).** `!=` and `NOT IN` don't match empty values (`assignee != x` excludes
unassigned issues); use `IS EMPTY` for those. For labels and components, `=` means *contains*.
`ORDER BY priority DESC` puts the highest priority first. The default order is `created DESC`.

**Sorting and paging.** Sort expressions are made null-free (empty values sort last ascending), catalogue
orders and names are inlined as `CASE` expressions (the issue module may not join other modules'
tables), and the issue ID is always appended, making the order total. Pages use **keyset cursors**:
an opaque, base64 token holding the last row's sort values and a fingerprint of the query and user,
so a cursor can't be replayed against another query. At most 200 results per page; a 5-second query
timeout (422 if exceeded); the total count is included.

**Saved filters (MD3).** Private to their owner, validated when saved, and run with the permissions of
whoever runs them — saving never widens access. Boards (M6) are built on them.

**Indexes** for common shapes (default order, project + created, project + status, labels GIN,
reporter), checked on the scale dataset: every common query under 100 ms across 100,000 issues.

## Consequences
- Boards (M6) get their filter and permission model for free.
- Adding `~` later means a full-text column and index; comparisons mean typed value parsing — both fit
  the same compile step.
- Errors are part of the API: `400` problems carry `line` and `column`, and the UI points at them.
