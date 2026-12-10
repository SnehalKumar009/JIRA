# ADR-0027: The configuration engine

- **Status:** Accepted
- **Date:** 2026-12-10
- **Refines:** DOMAIN_MODEL D2–D6, MD1, MD2

## Context
M3 builds the scheme layer: global catalogues, versioned workflows with rule-carrying transitions,
schemes that bind them to projects, and the field registry. Issues (M4) run on top of it.

## Decision
**Module.** A `config` module owns all of it (17 tables). Dependencies stay one-way:
`project → config → access → identity`. Which schemes a project uses is stored by `config`
(`project_config`), as with permission schemes in `access` (ADR-0026).

**Catalogues** — statuses (with a fixed category: To Do / In Progress / Done), issue types (with a
fixed hierarchy level), priorities (ordered, one default), resolutions (ordered). Names are unique
ignoring case. Entries are **retired**, never deleted: they keep working where used but can't be
newly chosen. An issue type's level never changes.

**Workflows** (refining D3):
- Each version is immutable once published — enforced by **database triggers** on the version and
  its statuses and transitions, not just by code. At most one draft per workflow.
- Schemes point at **workflows, not versions**: the latest published version is live wherever the
  workflow is used, immediately (decision M3-3, Jira's behaviour). Older versions remain as history.
- While a workflow is used by any project, a new version may **add** statuses but not remove any
  (MD2). Removing needs issue migration, which is P2.
- A version is valid only if: it has statuses; the initial status is one of them; every transition
  goes from and to its statuses; names are unique; every status is reachable from the initial one;
  every rule has a known type and exactly its parameters. All problems are reported at once.

**Rules** (D4) are flat JSON objects `{type, …params}` evaluated by a pure `RuleEngine`:
- conditions (who is offered the transition): `assignee_only`, `reporter_only`, `not_assignee`,
  `in_role {roleId}`, `in_group {group}`;
- validators (checked when it runs): `field_required {field}` — only fields people set.

**Schemes.** A workflow scheme may only use published workflows. An issue type scheme needs a
non-sub-task default, and sub-task types only with a standard type to parent them.

**Defaults** (decisions M3-1, M3-2): a Simple workflow (To Do / In Progress / Done, any-to-any) and a
Development workflow (To Do → In Progress → In Review → Done) whose *Start progress* requires an
assignee and whose *Approve* can't be done by the assignee. Software projects use Development for
stories, tasks and bugs; business projects use Simple; epics and sub-tasks use Simple everywhere.

**Fields** (D6): one registry (`field_definition`) holding the system fields now; custom fields and
their contexts and options are modelled but not exposed until P1.

**Access.** Tracker administrators change configuration (API only, MD1) and switch a project's
schemes. Everyone signed in can read the catalogues; anyone who can see a project can read its
configuration. Admins get read-only pages in the UI (decision M3-4).

## Consequences
- M4 gets a ready engine: the live workflow per project and issue type, and the rule evaluation.
- Changing a scheme or issue type scheme of a project *with issues* needs a migration step; M4 must
  refuse such changes until P2 provides it.
- Publishing changes behaviour in every project using the workflow at once — powerful, so it is
  audited (`config.workflow.publish`, with the number of projects affected).
