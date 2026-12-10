import {
  closestCorners,
  DndContext,
  DragOverlay,
  KeyboardSensor,
  PointerSensor,
  useDroppable,
  useSensor,
  useSensors,
  type DragEndEvent,
  type DragStartEvent,
} from "@dnd-kit/core";
import { SortableContext, sortableKeyboardCoordinates, useSortable, verticalListSortingStrategy } from "@dnd-kit/sortable";
import { CSS } from "@dnd-kit/utilities";
import {
  Alert,
  Anchor,
  Avatar,
  Badge,
  Box,
  Button,
  Card as MantineCard,
  Center,
  Chip,
  ColorSwatch,
  Container,
  Group,
  Loader,
  Modal,
  Paper,
  ScrollArea,
  SegmentedControl,
  Select,
  Stack,
  Text,
  Title,
  Tooltip,
} from "@mantine/core";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useMemo, useState } from "react";
import { Link, useNavigate, useParams } from "react-router";
import { ApiError, api } from "../../api";
import {
  cardsKey,
  useBoard,
  useProjectBoards,
  wip,
  type Board,
  type BoardColumn,
  type Card,
  type ColumnCards,
  type Move,
  type Swimlanes,
} from "../../boards";
import { useResolutions } from "../../config";

/**
 * A Kanban board (FEATURES §3.5, ADR-0030). Dragging a card to another column runs the workflow
 * transition that leads there, with all its rules; dragging within a column re-ranks it.
 */
export function BoardPage() {
  const { id = "" } = useParams();
  const board = useBoard(id);
  if (board.isPending) {
    return (
      <Center p="xl">
        <Loader />
      </Center>
    );
  }
  if (board.isError) {
    const notFound = board.error instanceof ApiError && board.error.status === 404;
    return (
      <Container size="lg">
        <Alert color={notFound ? "yellow" : "red"} title={notFound ? "Board not found" : "Couldn't load the board"}>
          {notFound ? "It doesn't exist, or you don't have access to its project." : board.error.message}
        </Alert>
      </Container>
    );
  }
  return <BoardView key={board.data.id} board={board.data} />;
}

type Lane = { id: string; title: string; filter: (c: Card) => boolean };

function lanesFor(swimlanes: Swimlanes, columns: ColumnCards[]): Lane[] {
  const all = columns.flatMap((c) => c.cards);
  if (swimlanes === "assignee") {
    const people = new Map<string, string>();
    all.forEach((c) => c.assignee && people.set(c.assignee.id, c.assignee.displayName));
    return [
      ...[...people].sort((a, b) => a[1].localeCompare(b[1]))
        .map(([pid, name]) => ({ id: `a:${pid}`, title: name, filter: (c: Card) => c.assignee?.id === pid })),
      { id: "a:none", title: "Unassigned", filter: (c: Card) => c.assignee === null },
    ];
  }
  if (swimlanes === "epic") {
    const epics = new Map<string, string>();
    all.forEach((c) => c.epic && epics.set(c.epic.key, `${c.epic.key} ${c.epic.summary}`));
    return [
      ...[...epics].map(([key, title]) => ({ id: `e:${key}`, title, filter: (c: Card) => c.epic?.key === key })),
      { id: "e:none", title: "No epic", filter: (c: Card) => c.epic === null },
    ];
  }
  return [{ id: "all", title: "", filter: () => true }];
}

/** Droppable IDs are "lane|column"; draggable IDs are issue keys. */
const dropId = (lane: string, column: string) => `${lane}|${column}`;

type Pending = { card: Card; column: BoardColumn; moves: Move[]; after: string | null; before: string | null };

function BoardView({ board }: { board: Board }) {
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const boards = useProjectBoards(board.projectKey);
  const [quickFilters, setQuickFilters] = useState<string[]>([]);
  const [swimlanes, setSwimlanes] = useState<Swimlanes>(board.swimlanes);
  const [error, setError] = useState<string | null>(null);
  const [dragging, setDragging] = useState<Card | null>(null);
  const [moves, setMoves] = useState<Move[] | null>(null);
  const [choice, setChoice] = useState<Pending | null>(null);

  const key = cardsKey(board.id, quickFilters);
  const cards = useQuery({
    queryKey: key,
    queryFn: () => {
      const params = new URLSearchParams();
      quickFilters.forEach((q) => params.append("quickFilter", q));
      return api<ColumnCards[]>(`/api/v1/boards/${board.id}/cards?${params}`);
    },
  });
  const sensors = useSensors(
    useSensor(PointerSensor, { activationConstraint: { distance: 6 } }),
    useSensor(KeyboardSensor, { coordinateGetter: sortableKeyboardCoordinates }),
  );
  const columns = cards.data ?? [];
  const lanes = useMemo(() => lanesFor(swimlanes, columns), [swimlanes, columns]);
  const columnOf = (cardKey: string) => columns.findIndex((c) => c.cards.some((card) => card.key === cardKey));

  const refresh = () => queryClient.invalidateQueries({ queryKey: ["board-cards", board.id] });
  const fail = (e: unknown) => {
    setError(e instanceof Error ? e.message : String(e));
    refresh();
  };

  const rank = useMutation({
    mutationFn: ({ card, after, before }: { card: string; after: string | null; before: string | null }) =>
      api<void>(`/api/v1/issues/${card}/rank`, {
        method: "POST",
        body: JSON.stringify({ afterKey: after, beforeKey: before }),
      }),
    onSettled: refresh,
    onError: fail,
  });
  const transition = useMutation({
    mutationFn: async ({ pending, move, resolutionId }: { pending: Pending; move: Move; resolutionId: string | null }) => {
      await api(`/api/v1/issues/${pending.card.key}/transitions`, {
        method: "POST",
        body: JSON.stringify({ transition: move.name, version: pending.card.version, resolutionId }),
      });
      // Then place it where it was dropped (best effort: the move itself already succeeded).
      if (pending.after || pending.before) {
        await api(`/api/v1/issues/${pending.card.key}/rank`, {
          method: "POST",
          body: JSON.stringify({ afterKey: pending.after, beforeKey: pending.before }),
        }).catch(() => undefined);
      }
    },
    onSuccess: () => setChoice(null),
    onSettled: refresh,
    onError: (e) => {
      setChoice(null);
      fail(e);
    },
  });

  const onDragStart = (event: DragStartEvent) => {
    const card = columns.flatMap((c) => c.cards).find((c) => c.key === event.active.id);
    setDragging(card ?? null);
    setMoves(null);
    setError(null);
    if (card) {
      api<Move[]>(`/api/v1/issues/${card.key}/moves`).then(setMoves, () => setMoves([]));
    }
  };

  const onDragEnd = async (event: DragEndEvent) => {
    const card = dragging;
    setDragging(null);
    const over = event.over;
    if (!card || !over || over.id === card.key) return;
    // Target column and lane: from a drop zone ("lane|column"), or from the card it was dropped onto.
    let targetColumn: number;
    let lane: Lane | undefined;
    let overCard: string | null = null;
    const overId = String(over.id);
    if (overId.includes("|")) {
      const [laneId, columnId] = overId.split("|");
      lane = lanes.find((l) => l.id === laneId);
      targetColumn = board.columns.findIndex((c) => c.id === columnId);
    } else {
      overCard = overId;
      targetColumn = columnOf(overCard);
      const target = columns[targetColumn]?.cards.find((c) => c.key === overCard);
      lane = lanes.find((l) => target !== undefined && l.filter(target));
    }
    const column = board.columns[targetColumn];
    const columnCards = columns[targetColumn]?.cards;
    if (!column || !columnCards || !lane) return;
    const sourceColumn = columnOf(card.key);

    // Neighbours where it was dropped, among the cards shown in that lane of that column.
    const inLane = columnCards.filter(lane.filter);
    const others = inLane.filter((c) => c.key !== card.key);
    let index = others.length;
    if (overCard) {
      index = others.findIndex((c) => c.key === overCard);
      const draggedDown = sourceColumn === targetColumn
        && inLane.findIndex((c) => c.key === card.key) < inLane.findIndex((c) => c.key === overCard);
      if (draggedDown) index += 1;
    }
    const after = others[index - 1]?.key ?? null;
    const before = others[index]?.key ?? null;

    if (sourceColumn === targetColumn) {
      if (after || before) {
        optimisticMove(card, targetColumn, after);
        rank.mutate({ card: card.key, after, before });
      }
      return;
    }

    const all = moves ?? (await api<Move[]>(`/api/v1/issues/${card.key}/moves`).catch(() => [] as Move[]));
    const leading = all.filter((m) => column.statusIds.includes(m.toStatusId));
    const allowed = leading.filter((m) => m.allowed);
    const only = allowed[0];
    if (leading.length === 0) {
      setError(`No transition in ${card.key}'s workflow leads from its current status to ${column.name}.`);
    } else if (!only) {
      setError(leading.map((m) => m.reason).join(" "));
    } else {
      const pending: Pending = { card, column, moves: allowed, after, before };
      if (allowed.length === 1 && !only.needsResolution) {
        optimisticMove(card, targetColumn, after);
        transition.mutate({ pending, move: only, resolutionId: null });
      } else {
        setChoice(pending); // several ways in, or a resolution to choose
      }
    }
  };

  /** Shows the card where it was dropped right away; the refetch afterwards has the final word. */
  const optimisticMove = (card: Card, column: number, after: string | null) => {
    queryClient.setQueryData<ColumnCards[]>(key, (old) => {
      if (!old) return old;
      const next = old.map((c) => ({ ...c, cards: c.cards.filter((x) => x.key !== card.key) }));
      const target = next[column]?.cards;
      if (target) {
        const at = after ? target.findIndex((x) => x.key === after) + 1 : 0;
        target.splice(at, 0, card);
      }
      return next;
    });
  };

  const reachable = (column: BoardColumn): "home" | "allowed" | "blocked" | "none" | "unknown" => {
    if (!dragging) return "unknown";
    if (column.statusIds.includes(dragging.statusId)) return "home";
    if (!moves) return "unknown";
    const leading = moves.filter((m) => column.statusIds.includes(m.toStatusId));
    return leading.some((m) => m.allowed) ? "allowed" : leading.length ? "blocked" : "none";
  };

  return (
    <Container fluid>
      <Stack>
        <Group justify="space-between">
          <Group gap="sm">
            <Anchor component={Link} to={`/projects/${board.projectKey}`} size="sm">{board.projectKey}</Anchor>
            <Text c="dimmed">/</Text>
            {(boards.data?.length ?? 0) > 1 ? (
              <Select size="sm" w={220} allowDeselect={false} value={board.id}
                data={(boards.data ?? []).map((b) => ({ value: b.id, label: b.name }))}
                onChange={(v) => v && navigate(`/boards/${v}`)} />
            ) : (
              <Title order={3}>{board.name}</Title>
            )}
          </Group>
          <Group gap="sm">
            <Text size="sm" c="dimmed">Swimlanes</Text>
            <SegmentedControl size="xs" value={swimlanes} onChange={(v) => setSwimlanes(v as Swimlanes)}
              data={[{ value: "none", label: "None" }, { value: "assignee", label: "Assignee" }, { value: "epic", label: "Epic" }]} />
            {board.canConfigure && (
              <Button size="xs" variant="default" component={Link} to={`/boards/${board.id}/settings`}>
                Configure
              </Button>
            )}
          </Group>
        </Group>

        {board.quickFilters.length > 0 && (
          <Chip.Group multiple value={quickFilters} onChange={setQuickFilters}>
            <Group gap="xs">
              <Text size="sm" c="dimmed">Quick filters</Text>
              {board.quickFilters.map((q) => (
                <Tooltip key={q.id} label={q.jql}>
                  <div><Chip size="xs" value={q.id}>{q.name}</Chip></div>
                </Tooltip>
              ))}
            </Group>
          </Chip.Group>
        )}
        {board.unmappedStatuses.length > 0 && (
          <Text size="xs" c="dimmed">
            Not on this board (no column): {board.unmappedStatuses.map((s) => s.name).join(", ")}
          </Text>
        )}
        {error && (
          <Alert color="red" title="That move isn't allowed" withCloseButton onClose={() => setError(null)}>
            {error}
          </Alert>
        )}
        {cards.isError && <Alert color="red" title="Couldn't load the cards">{cards.error.message}</Alert>}

        <ScrollArea>
          <DndContext sensors={sensors} collisionDetection={closestCorners} onDragStart={onDragStart}
            onDragEnd={onDragEnd} onDragCancel={() => setDragging(null)}>
            <Box style={{ display: "grid", gridTemplateColumns: `repeat(${board.columns.length}, minmax(220px, 1fr))`, gap: 12 }}>
              {board.columns.map((column, i) => {
                const data = columns[i];
                const state = data ? wip(column, data.total) : null;
                return (
                  <Paper key={column.id} p="xs" withBorder bg={state === "over" ? "red.0" : state === "under" ? "yellow.0" : "gray.0"}>
                    <Group justify="space-between" wrap="nowrap">
                      <Text size="xs" fw={700} tt="uppercase" c="dimmed" truncate>{column.name}</Text>
                      <Tooltip label={wipLabel(column, state)} disabled={column.wipMin === null && column.wipMax === null}>
                        <Badge size="sm" variant={state ? "filled" : "light"}
                          color={state === "over" ? "red" : state === "under" ? "yellow" : "gray"}>
                          {data?.total ?? "…"}
                          {column.wipMax !== null ? ` / ${column.wipMax}` : ""}
                        </Badge>
                      </Tooltip>
                    </Group>
                    {data && data.total > data.cards.length && (
                      <Text size="xs" c="dimmed">Showing the top {data.cards.length} of {data.total}</Text>
                    )}
                  </Paper>
                );
              })}
            </Box>
            {cards.isPending ? (
              <Center p="xl"><Loader /></Center>
            ) : (
              lanes.map((lane) => (
                <Stack key={lane.id} gap={4} mt="sm">
                  {lane.title && (
                    <Text size="sm" fw={600}>
                      {lane.title}{" "}
                      <Text span size="xs" c="dimmed">
                        ({columns.reduce((n, c) => n + c.cards.filter(lane.filter).length, 0)})
                      </Text>
                    </Text>
                  )}
                  <Box style={{ display: "grid", gridTemplateColumns: `repeat(${board.columns.length}, minmax(220px, 1fr))`, gap: 12 }}>
                    {board.columns.map((column, i) => (
                      <ColumnLane key={column.id} id={dropId(lane.id, column.id)} reach={reachable(column)}
                        cards={(columns[i]?.cards ?? []).filter(lane.filter)} hideEpic={swimlanes === "epic"} />
                    ))}
                  </Box>
                </Stack>
              ))
            )}
            <DragOverlay>{dragging && <CardView card={dragging} hideEpic={false} lifted />}</DragOverlay>
          </DndContext>
        </ScrollArea>
      </Stack>

      <MoveChooser pending={choice} running={transition.isPending} onCancel={() => setChoice(null)}
        onRun={(move, resolutionId) => {
          if (choice) {
            const column = board.columns.indexOf(choice.column);
            optimisticMove(choice.card, column, choice.after);
            transition.mutate({ pending: choice, move, resolutionId });
          }
        }} />
    </Container>
  );
}

function wipLabel(column: BoardColumn, state: "under" | "over" | null) {
  const limits = [column.wipMin !== null && `min ${column.wipMin}`, column.wipMax !== null && `max ${column.wipMax}`]
    .filter(Boolean).join(", ");
  return state === "over" ? `Over the WIP limit (${limits})` : state === "under" ? `Under the WIP minimum (${limits})` : `WIP limits: ${limits}`;
}

const reachColors = { home: undefined, allowed: "var(--mantine-color-green-5)", blocked: "var(--mantine-color-red-4)", none: "var(--mantine-color-gray-4)", unknown: undefined };

function ColumnLane({ id, cards, reach, hideEpic }: { id: string; cards: Card[]; reach: keyof typeof reachColors; hideEpic: boolean }) {
  const { setNodeRef, isOver } = useDroppable({ id });
  const color = reachColors[reach];
  return (
    <Paper ref={setNodeRef} p={6} radius="sm" bg="gray.0" mih={60}
      style={{
        outline: color ? `2px ${isOver ? "solid" : "dashed"} ${color}` : undefined,
        opacity: reach === "none" ? 0.5 : 1,
      }}>
      <SortableContext items={cards.map((c) => c.key)} strategy={verticalListSortingStrategy}>
        <Stack gap={6}>
          {cards.map((card) => <SortableCard key={card.key} card={card} hideEpic={hideEpic} />)}
        </Stack>
      </SortableContext>
    </Paper>
  );
}

function SortableCard({ card, hideEpic }: { card: Card; hideEpic: boolean }) {
  const { attributes, listeners, setNodeRef, transform, transition, isDragging } = useSortable({ id: card.key });
  return (
    <div ref={setNodeRef} {...attributes} {...listeners}
      style={{ transform: CSS.Transform.toString(transform), transition, opacity: isDragging ? 0.3 : 1 }}>
      <CardView card={card} hideEpic={hideEpic} />
    </div>
  );
}

function initials(name: string) {
  return name.split(/\s+/).filter(Boolean).slice(0, 2).map((p) => p[0]?.toUpperCase() ?? "").join("");
}

function CardView({ card, hideEpic, lifted }: { card: Card; hideEpic: boolean; lifted?: boolean }) {
  return (
    <MantineCard withBorder padding="xs" radius="sm" shadow={lifted ? "md" : undefined} style={{ cursor: "grab" }}>
      <Text size="sm" lineClamp={3}>{card.summary}</Text>
      {!hideEpic && card.epic && (
        <Badge size="xs" variant="light" color="violet" mt={4} title={card.epic.summary}>{card.epic.summary}</Badge>
      )}
      {card.labels.length > 0 && (
        <Group gap={4} mt={4}>
          {card.labels.slice(0, 3).map((l) => <Badge key={l} size="xs" variant="outline" color="gray">{l}</Badge>)}
        </Group>
      )}
      <Group justify="space-between" mt={6} wrap="nowrap">
        <Group gap={6} wrap="nowrap">
          <Tooltip label={`${card.issueType} · ${card.priority}`}>
            <ColorSwatch color={card.priorityColor} size={10} />
          </Tooltip>
          <Anchor component={Link} to={`/issues/${card.key}`} size="xs" fw={600}
            onPointerDown={(e) => e.stopPropagation()}>
            {card.key}
          </Anchor>
          <Text size="xs" c="dimmed">{card.issueType}</Text>
        </Group>
        {card.assignee && (
          <Tooltip label={card.assignee.displayName}>
            <Avatar size="sm" radius="xl" color="indigo">{initials(card.assignee.displayName)}</Avatar>
          </Tooltip>
        )}
      </Group>
    </MantineCard>
  );
}

/** Picks the transition (when several lead into the column) and the resolution (when moving to Done). */
function MoveChooser({ pending, running, onCancel, onRun }: {
  pending: Pending | null;
  running: boolean;
  onCancel: () => void;
  onRun: (move: Move, resolutionId: string | null) => void;
}) {
  const resolutions = useResolutions();
  const [moveName, setMoveName] = useState<string | null>(null);
  const [resolutionId, setResolutionId] = useState<string | null>(null);
  const move = pending?.moves.find((m) => m.name === moveName) ?? pending?.moves[0] ?? null;
  const defaultResolution = resolutions.data?.find((r) => r.name === "Done" && !r.retired)?.id ?? null;
  const resolution = resolutionId ?? defaultResolution; // decision M4-1: "Done" preselected
  return (
    <Modal opened={pending !== null} onClose={onCancel}
      title={pending ? `Move ${pending.card.key} to ${pending.column.name}` : ""}>
      {pending && move && (
        <Stack>
          {pending.moves.length > 1 && (
            <Select label="Transition" allowDeselect={false} value={move.name} onChange={setMoveName}
              data={pending.moves.map((m) => ({ value: m.name, label: `${m.name} → ${m.toStatusName}` }))} />
          )}
          {move.checks.length > 0 && <Text size="xs" c="dimmed">{move.checks.join(", ")}</Text>}
          {move.needsResolution && (
            <Select label="Resolution" required allowDeselect={false} value={resolution} onChange={setResolutionId}
              data={(resolutions.data ?? []).filter((r) => !r.retired).map((r) => ({ value: r.id, label: r.name }))} />
          )}
          <Group justify="flex-end">
            <Button variant="default" onClick={onCancel}>Cancel</Button>
            <Button loading={running} disabled={move.needsResolution && !resolution}
              onClick={() => onRun(move, move.needsResolution ? resolution : null)}>
              {move.name}
            </Button>
          </Group>
        </Stack>
      )}
    </Modal>
  );
}
