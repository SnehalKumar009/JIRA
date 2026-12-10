# Runbook: search (JQL)

**Search** (top bar) runs a JQL query over every project you can browse; each project's **Issues**
tab is the same search, started as `project = KEY ORDER BY created DESC`. Press Enter to run;
Shift+Enter for a new line. **Help** next to the box lists fields and operators.

## The language (P0)

| Write | Meaning |
|---|---|
| `status = Done`, `status != Done` | equals / doesn't equal |
| `status IN ("To Do", "In Progress")`, `NOT IN` | one of / none of |
| `assignee IS EMPTY`, `resolution IS NOT EMPTY` | has no value / has a value |
| `a AND b`, `a OR b`, `(a OR b) AND c` | AND binds tighter than OR |
| `… ORDER BY priority DESC, key` | sort; default is `created DESC` |
| `assignee = currentUser()` | you |

**Fields:** project, key (issuekey), issuetype (type), status, statusCategory ("To Do", "In Progress",
"Done"), priority, resolution, assignee, reporter, labels (label), component, parent.
**Sort also by:** created, updated, resolved, duedate, storypoints, summary.

Good to know:
- Values with spaces need quotes. People are usernames. Projects are keys — former keys work too.
- `assignee != alice` does **not** include unassigned issues (as in Jira) — add `OR assignee IS EMPTY`.
- `labels = ui` means *has the label ui*.
- `ORDER BY priority DESC` puts Highest first.
- Not in P0: text search (`summary ~ "login"`), dates and numbers (`created >= -7d`), `membersOf()`.

## Mistakes

An invalid query shows what is wrong and where, with a caret under the spot:

```
status = Doing
         ^   No status named 'Doing'; known: Done, In Progress, In Review, To Do
```

A project you can't see is reported as if it didn't exist: you can't find out which projects exist
by guessing keys.

## Saved filters

**Save as filter** keeps the current query, privately (only you see your filters). Pick one on the left
to run it; change the query and **Update** it. Filters run with the permissions of whoever runs them.

## API

```bash
tapi "https://tracker.test:8443/api/v1/search?jql=$(python3 -c 'import urllib.parse,sys;print(urllib.parse.quote(sys.argv[1]))' 'project = WEB AND status != Done')"
```

The response has `issues`, `total` and `nextCursor`; pass `cursor=<nextCursor>` with the same `jql` for
the next page (up to `limit=200` per page). Errors are `400` problems with `line` and `column`.
Saved filters: `GET/POST /api/v1/filters`, `GET/PUT/DELETE /api/v1/filters/{id}`.
