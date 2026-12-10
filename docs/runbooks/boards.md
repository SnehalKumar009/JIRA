# Runbook: boards (Kanban)

Every project has at least one board: open the project, then the **Boards** tab. A new project's
board has one column per status of its workflows (software: To Do, In Progress, In Review, Done;
business: To Do, In Progress, Done). Design: [ADR-0030](../adr/0030-kanban-boards-and-rank.md).

## Using a board

| Do | What happens |
|---|---|
| Drag a card to another column | Runs the workflow transition that leads there, with all its rules. If several lead there, or it's Done (resolution), you're asked. |
| Drag a card up or down in its column | Re-orders it. Only that issue's rank changes. Needs *Edit issues*. |
| Click a card's key | Opens the issue. |
| **Quick filters** chips | Each active chip narrows the cards further (they combine with AND). |
| **Swimlanes** None / Assignee / Epic | Groups the cards into rows; your choice lasts until you reload (the board's default is in Configure). |

While you drag, each column's outline tells you where the card may go:
- **green**: a transition you may use leads there;
- **red**: one leads there but you may not use it; drop there to see why;
- **greyed out**: no transition from the current status leads there.

The column header shows the number of issues, and the maximum when a WIP limit is set. It turns
**red** above the maximum and **yellow** below the minimum. Limits only warn and never block. A
column shows the top 100 cards by rank; the count is always exact.

## Try it (Development workflow, two users)

1. As **admin** (a tracker admin), create a software project. Under **People**, give **alice** the
   *Member* role, and give yourself *Member* too.
2. As alice, create a Task and open the board. Drag it to **In Progress**: refused, because "Start
   progress" requires an assignee. Assign it to yourself on the issue page and drag again: it moves.
3. Drag it to **In Review** (Submit for review), then to **Done**. Refused: *the assignee may not
   use 'Approve'*.
4. As admin, drag it to **Done**: you're asked for a resolution, with Done preselected.
5. Create three more tasks and drag them into a different order in To Do. Reload: the order stays.

## Configuring (project Administrators)

**Configure** on the board (only shown to the project's Administrators):
- **Board filter (JQL):** narrows which of the project's issues appear, e.g. `labels = ui` or
  `type != Epic`. No ORDER BY, because the board is ordered by rank.
- **Columns:** rename, reorder (↑↓), add, remove, and choose each column's statuses. A status can be
  in one column only. Statuses with no column are listed, and their issues don't appear.
- **WIP min / max** per column.
- **Quick filters:** a name and JQL each, e.g. *Mine* = `assignee = currentUser()`, *Bugs* = `type = Bug`.
- **Other boards:** create another board for the project, or delete this one (a project keeps at
  least one; deleting a board never touches issues).

Saving replaces the whole configuration. If someone else saved in the meantime you'll get a
conflict: reload and redo your change.

## Rank

The order on boards is one global rank per issue: a short string compared byte by byte. New issues
go to the bottom. Moving a card writes only that card. When ranks grow long from repeated moves
into the same gap, a background job (checked every minute) respaces them all. Order is kept, and
moves made during the pass wait a moment. It logs `Rebalanced the ranks of N issues`.

```bash
docker compose logs app | grep -i rebalanced
```

## API

| Call | Purpose |
|---|---|
| `GET /api/v1/projects/{key}/boards` | The project's boards |
| `POST /api/v1/projects/{key}/boards {name}` | New board with default columns (Administrators) |
| `GET /api/v1/boards/{id}` | Configuration, with `canConfigure` and `unmappedStatuses` |
| `PUT /api/v1/boards/{id}` | Replace the configuration (needs the current `version`) |
| `DELETE /api/v1/boards/{id}` | Delete (not the last one) |
| `GET /api/v1/boards/{id}/cards?quickFilter={id}&perColumn=100` | Cards per column, in rank order, with totals |
| `GET /api/v1/issues/{key}/moves` | Transitions out of the current status, `allowed` and `reason` |
| `POST /api/v1/issues/{key}/rank {afterKey, beforeKey}` | Place between two issues (one may be omitted) |
