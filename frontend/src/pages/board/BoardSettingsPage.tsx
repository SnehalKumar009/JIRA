import {
  ActionIcon,
  Alert,
  Anchor,
  Button,
  Card,
  Center,
  Container,
  Group,
  Loader,
  MultiSelect,
  NumberInput,
  SegmentedControl,
  Stack,
  Text,
  Textarea,
  TextInput,
  Title,
} from "@mantine/core";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { Link, Navigate, useNavigate, useParams } from "react-router";
import { api } from "../../api";
import { useBoard, type Board, type Swimlanes } from "../../boards";
import { useStatuses } from "../../config";

type ColumnDraft = { id: string | null; name: string; statusIds: string[]; wipMin: number | null; wipMax: number | null };
type FilterDraft = { id: string | null; name: string; jql: string };

/** Board configuration, for the project's Administrators (decision M6-1). */
export function BoardSettingsPage() {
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
    return (
      <Container size="md">
        <Alert color="red" title="Couldn't load the board">{board.error.message}</Alert>
      </Container>
    );
  }
  if (!board.data.canConfigure) {
    return <Navigate to={`/boards/${id}`} replace />;
  }
  return <Settings key={board.data.version} board={board.data} />;
}

function Settings({ board }: { board: Board }) {
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const statuses = useStatuses();
  const [name, setName] = useState(board.name);
  const [jql, setJql] = useState(board.jql);
  const [swimlanes, setSwimlanes] = useState<Swimlanes>(board.swimlanes);
  const [columns, setColumns] = useState<ColumnDraft[]>(board.columns);
  const [filters, setFilters] = useState<FilterDraft[]>(board.quickFilters);
  const [newBoard, setNewBoard] = useState("");

  const statusName = (sid: string) => statuses.data?.find((s) => s.id === sid)?.name ?? sid;
  // Statuses the project's workflows use: those already on the board plus the unmapped ones.
  const usable = [...board.columns.flatMap((c) => c.statusIds), ...board.unmappedStatuses.map((s) => s.id)];
  const taken = (except: number) => new Set(columns.flatMap((c, i) => (i === except ? [] : c.statusIds)));
  const unmapped = usable.filter((sid) => !columns.some((c) => c.statusIds.includes(sid)));

  const save = useMutation({
    mutationFn: () =>
      api<Board>(`/api/v1/boards/${board.id}`, {
        method: "PUT",
        body: JSON.stringify({ name, jql, swimlanes, columns, quickFilters: filters, version: board.version }),
      }),
    onSuccess: (saved) => {
      queryClient.setQueryData(["board", board.id], saved);
      queryClient.invalidateQueries({ queryKey: ["boards", board.projectKey] });
      queryClient.invalidateQueries({ queryKey: ["board-cards", board.id] });
    },
  });
  const create = useMutation({
    mutationFn: () =>
      api<Board>(`/api/v1/projects/${board.projectKey}/boards`, { method: "POST", body: JSON.stringify({ name: newBoard }) }),
    onSuccess: (created) => {
      queryClient.invalidateQueries({ queryKey: ["boards", board.projectKey] });
      navigate(`/boards/${created.id}/settings`);
    },
  });
  const remove = useMutation({
    mutationFn: () => api<void>(`/api/v1/boards/${board.id}`, { method: "DELETE" }),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ["boards", board.projectKey] });
      navigate(`/projects/${board.projectKey}/boards`);
    },
  });

  const setColumn = (i: number, change: Partial<ColumnDraft>) =>
    setColumns(columns.map((c, j) => (j === i ? { ...c, ...change } : c)));
  const moveColumn = (i: number, by: number) => {
    const next = [...columns];
    const [moved] = next.splice(i, 1);
    if (moved) next.splice(i + by, 0, moved);
    setColumns(next);
  };
  const setFilter = (i: number, change: Partial<FilterDraft>) =>
    setFilters(filters.map((f, j) => (j === i ? { ...f, ...change } : f)));

  return (
    <Container size="md">
      <Stack>
        <Group justify="space-between">
          <Title order={2}>Configure {board.name}</Title>
          <Anchor component={Link} to={`/boards/${board.id}`}>Back to the board</Anchor>
        </Group>

        <Card withBorder>
          <Stack>
            <TextInput label="Name" value={name} onChange={(e) => setName(e.currentTarget.value)} maxLength={80} />
            <Textarea label="Board filter (JQL)" autosize minRows={1} value={jql}
              description={`Narrows the ${board.projectKey} issues shown, e.g. labels = ui. Leave empty for all. No ORDER BY: boards are ordered by rank.`}
              onChange={(e) => setJql(e.currentTarget.value)} styles={{ input: { fontFamily: "monospace" } }} />
            <div>
              <Text size="sm" fw={500} mb={4}>Default swimlanes</Text>
              <SegmentedControl value={swimlanes} onChange={(v) => setSwimlanes(v as Swimlanes)}
                data={[{ value: "none", label: "None" }, { value: "assignee", label: "Assignee" }, { value: "epic", label: "Epic" }]} />
            </div>
          </Stack>
        </Card>

        <Card withBorder>
          <Stack>
            <Group justify="space-between">
              <Text fw={600}>Columns</Text>
              <Button size="xs" variant="light" disabled={columns.length >= 12}
                onClick={() => setColumns([...columns, { id: null, name: "New column", statusIds: [], wipMin: null, wipMax: null }])}>
                Add column
              </Button>
            </Group>
            <Text size="xs" c="dimmed">
              Each status can be in one column at most. Issues in a status without a column don't appear on the board.
              WIP limits only warn: the column turns red above its maximum and yellow below its minimum.
            </Text>
            {columns.map((column, i) => (
              <Group key={column.id ?? `new-${i}`} align="flex-end" wrap="nowrap">
                <Stack gap={2}>
                  <ActionIcon size="xs" variant="subtle" disabled={i === 0} onClick={() => moveColumn(i, -1)} aria-label="Move left">↑</ActionIcon>
                  <ActionIcon size="xs" variant="subtle" disabled={i === columns.length - 1} onClick={() => moveColumn(i, 1)} aria-label="Move right">↓</ActionIcon>
                </Stack>
                <TextInput label={i === 0 ? "Name" : undefined} w={150} value={column.name} maxLength={40}
                  onChange={(e) => setColumn(i, { name: e.currentTarget.value })} />
                <MultiSelect label={i === 0 ? "Statuses" : undefined} style={{ flex: 1 }} value={column.statusIds}
                  data={usable.filter((sid) => !taken(i).has(sid)).map((sid) => ({ value: sid, label: statusName(sid) }))}
                  onChange={(v) => setColumn(i, { statusIds: v })} />
                <NumberInput label={i === 0 ? "WIP min" : undefined} w={80} min={0} value={column.wipMin ?? ""}
                  onChange={(v) => setColumn(i, { wipMin: typeof v === "number" ? v : null })} />
                <NumberInput label={i === 0 ? "WIP max" : undefined} w={80} min={1} value={column.wipMax ?? ""}
                  onChange={(v) => setColumn(i, { wipMax: typeof v === "number" ? v : null })} />
                <Button size="xs" variant="subtle" color="red" disabled={columns.length === 1}
                  onClick={() => setColumns(columns.filter((_, j) => j !== i))}>
                  Remove
                </Button>
              </Group>
            ))}
            {unmapped.length > 0 && (
              <Text size="xs" c="orange">Without a column: {unmapped.map(statusName).join(", ")}</Text>
            )}
          </Stack>
        </Card>

        <Card withBorder>
          <Stack>
            <Group justify="space-between">
              <Text fw={600}>Quick filters</Text>
              <Button size="xs" variant="light" disabled={filters.length >= 10}
                onClick={() => setFilters([...filters, { id: null, name: "", jql: "" }])}>
                Add quick filter
              </Button>
            </Group>
            <Text size="xs" c="dimmed">
              Toggles on the board; each active one narrows the cards further, e.g. assignee = currentUser().
            </Text>
            {filters.map((f, i) => (
              <Group key={f.id ?? `new-${i}`} wrap="nowrap" align="flex-end">
                <TextInput label={i === 0 ? "Name" : undefined} w={160} value={f.name} maxLength={40}
                  onChange={(e) => setFilter(i, { name: e.currentTarget.value })} />
                <TextInput label={i === 0 ? "JQL" : undefined} style={{ flex: 1 }} value={f.jql}
                  styles={{ input: { fontFamily: "monospace" } }} onChange={(e) => setFilter(i, { jql: e.currentTarget.value })} />
                <Button size="xs" variant="subtle" color="red" onClick={() => setFilters(filters.filter((_, j) => j !== i))}>
                  Remove
                </Button>
              </Group>
            ))}
          </Stack>
        </Card>

        {save.isError && <Alert color="red" title="Not saved">{save.error.message}</Alert>}
        {save.isSuccess && <Alert color="green">Saved.</Alert>}
        <Group justify="flex-end">
          <Button loading={save.isPending} onClick={() => save.mutate()}>Save board</Button>
        </Group>

        <Card withBorder>
          <Stack>
            <Text fw={600}>Other boards</Text>
            <Group align="flex-end">
              <TextInput label="New board for this project" placeholder="e.g. UI work" value={newBoard} maxLength={80}
                onChange={(e) => setNewBoard(e.currentTarget.value)} />
              <Button variant="light" disabled={!newBoard.trim()} loading={create.isPending} onClick={() => create.mutate()}>
                Create
              </Button>
            </Group>
            {create.isError && <Alert color="red">{create.error.message}</Alert>}
            <Group>
              <Button color="red" variant="outline" loading={remove.isPending}
                onClick={() => window.confirm(`Delete the board "${board.name}"? Its issues are not affected.`) && remove.mutate()}>
                Delete this board
              </Button>
              {remove.isError && <Text size="sm" c="red">{remove.error.message}</Text>}
            </Group>
          </Stack>
        </Card>
      </Stack>
    </Container>
  );
}
