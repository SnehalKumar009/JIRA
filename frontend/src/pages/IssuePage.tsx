import {
  Alert,
  Anchor,
  Badge,
  Button,
  Card,
  Center,
  Container,
  Divider,
  Grid,
  Group,
  Loader,
  Modal,
  MultiSelect,
  NumberInput,
  Select,
  Stack,
  Table,
  Tabs,
  TagsInput,
  Text,
  TextInput,
  Title,
} from "@mantine/core";
import { useDisclosure } from "@mantine/hooks";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState, type ReactNode } from "react";
import { Link, Navigate, useNavigate, useParams } from "react-router";
import { ApiError, api } from "../api";
import { useMe } from "../auth";
import { CreateIssueModal } from "../components/CreateIssueModal";
import { PriorityLabel, StatusBadge } from "../components/IssueBadges";
import { isEmptyDoc, RichTextEditor, RichTextView, type Doc } from "../components/RichText";
import { UserPicker } from "../components/UserPicker";
import { usePriorities, useResolutions } from "../config";
import { dateTime, type AvailableTransition, type Comment, type HistoryEntry, type Issue } from "../issues";
import { can, type Component, type Project } from "../types";

export function IssuePage() {
  const { key = "" } = useParams();
  const issue = useQuery({ queryKey: ["issue", key], queryFn: () => api<Issue>(`/api/v1/issues/${encodeURIComponent(key)}`) });

  if (issue.isPending) {
    return (
      <Center p="xl">
        <Loader />
      </Center>
    );
  }
  if (issue.isError) {
    const notFound = issue.error instanceof ApiError && issue.error.status === 404;
    return (
      <Container size="lg">
        <Alert color={notFound ? "yellow" : "red"} title={notFound ? "Issue not found" : "Couldn't load issue"}>
          {notFound ? "It doesn't exist, was deleted, or you don't have access to it." : issue.error.message}
        </Alert>
      </Container>
    );
  }
  // Reached through a project's former key: show the current one.
  if (issue.data.key !== key.toUpperCase()) {
    return <Navigate to={`/issues/${issue.data.key}`} replace />;
  }
  return <IssueDetail issue={issue.data} />;
}

function IssueDetail({ issue }: { issue: Issue }) {
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const [conflict, setConflict] = useState<string | null>(null);
  const project = useQuery({
    queryKey: ["project", issue.projectKey],
    queryFn: () => api<Project>(`/api/v1/projects/${issue.projectKey}`),
  });
  const refresh = (updated?: Issue) => {
    if (updated) queryClient.setQueryData(["issue", issue.key], updated);
    queryClient.invalidateQueries({ queryKey: ["issue", issue.key] });
    queryClient.invalidateQueries({ queryKey: ["history", issue.key] });
    queryClient.invalidateQueries({ queryKey: ["issues", issue.projectKey] });
  };
  const onError = (error: Error) => setConflict(error.message);

  // Every edit names the version it was made against; a stale one gets 409 instead of overwriting.
  const patch = useMutation({
    mutationFn: (fields: Record<string, unknown>) =>
      api<Issue>(`/api/v1/issues/${issue.key}`, { method: "PATCH", body: JSON.stringify({ version: issue.version, ...fields }) }),
    onSuccess: (updated) => {
      setConflict(null);
      refresh(updated);
    },
    onError,
  });
  const remove = useMutation({
    mutationFn: () => api<void>(`/api/v1/issues/${issue.key}`, { method: "DELETE" }),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ["issues", issue.projectKey] });
      navigate(`/projects/${issue.projectKey}/issues`);
    },
    onError,
  });
  const [childOpen, childModal] = useDisclosure(false);

  return (
    <Container size="xl">
      <Stack>
        <Group gap="xs">
          <Anchor component={Link} to={`/projects/${issue.projectKey}/issues`} size="sm">
            {issue.projectName}
          </Anchor>
          <Text size="sm" c="dimmed">
            /
          </Text>
          {issue.parent && (
            <>
              <Anchor component={Link} to={`/issues/${issue.parent.key}`} size="sm">
                {issue.parent.key}
              </Anchor>
              <Text size="sm" c="dimmed">
                /
              </Text>
            </>
          )}
          <Text size="sm" fw={600}>
            {issue.key}
          </Text>
          <Badge variant="outline">{issue.issueType.name}</Badge>
        </Group>

        {conflict && (
          <Alert color="red" withCloseButton onClose={() => setConflict(null)}>
            <Group justify="space-between">
              <span>{conflict}</span>
              <Button size="xs" variant="white" onClick={() => {
                setConflict(null);
                refresh();
              }}>
                Reload
              </Button>
            </Group>
          </Alert>
        )}

        <Grid gap="xl">
          <Grid.Col span={{ base: 12, md: 8 }}>
            <Stack>
              <EditableSummary issue={issue} onSave={(summary) => patch.mutate({ summary })} />
              <TransitionBar issue={issue} onDone={refresh} onError={onError} />
              <Description issue={issue} onSave={(description) => patch.mutate({ description })} saving={patch.isPending} />
              {(issue.children.length > 0 || issue.issueType.level >= 0) && (
                <Card withBorder>
                  <Group justify="space-between" mb="xs">
                    <Text fw={600} size="sm">
                      {issue.issueType.level === 1 ? "Issues in this epic" : "Sub-tasks"}
                    </Text>
                    {project.data && can(project.data, "CREATE_ISSUES") && !project.data.archived && (
                      <Button size="compact-xs" variant="light" onClick={childModal.open}>
                        Add
                      </Button>
                    )}
                  </Group>
                  {issue.children.length === 0 ? (
                    <Text size="sm" c="dimmed">
                      None.
                    </Text>
                  ) : (
                    <Table>
                      <Table.Tbody>
                        {issue.children.map((child) => (
                          <Table.Tr key={child.key}>
                            <Table.Td>
                              <Anchor component={Link} to={`/issues/${child.key}`} size="sm">
                                {child.key}
                              </Anchor>
                            </Table.Td>
                            <Table.Td>{child.summary}</Table.Td>
                            <Table.Td>
                              <StatusBadge status={child.status} />
                            </Table.Td>
                            <Table.Td>{child.assignee?.displayName ?? ""}</Table.Td>
                          </Table.Tr>
                        ))}
                      </Table.Tbody>
                    </Table>
                  )}
                </Card>
              )}
              <Tabs defaultValue="comments">
                <Tabs.List>
                  <Tabs.Tab value="comments">Comments</Tabs.Tab>
                  <Tabs.Tab value="history">History</Tabs.Tab>
                </Tabs.List>
                <Tabs.Panel value="comments" pt="md">
                  <Comments issue={issue} />
                </Tabs.Panel>
                <Tabs.Panel value="history" pt="md">
                  <History issueKey={issue.key} />
                </Tabs.Panel>
              </Tabs>
            </Stack>
          </Grid.Col>
          <Grid.Col span={{ base: 12, md: 4 }}>
            <Fields issue={issue} patch={(fields) => patch.mutate(fields)} />
            {issue.can.delete && (
              <Button mt="md" color="red" variant="subtle" size="xs" loading={remove.isPending} onClick={() => {
                if (window.confirm(`Delete ${issue.key}? Project administrators can restore it.`)) remove.mutate();
              }}>
                Delete issue
              </Button>
            )}
          </Grid.Col>
        </Grid>
      </Stack>
      {project.data && (
        <CreateIssueModal project={project.data} opened={childOpen} onClose={childModal.close} parentKey={issue.key}
          parentLevel={issue.issueType.level} />
      )}
    </Container>
  );
}

function EditableSummary({ issue, onSave }: { issue: Issue; onSave: (summary: string) => void }) {
  const [editing, setEditing] = useState(false);
  const [value, setValue] = useState(issue.summary);
  if (!editing) {
    return (
      <Title order={2} onClick={() => issue.can.edit && (setValue(issue.summary), setEditing(true))}
        style={{ cursor: issue.can.edit ? "text" : "default" }}>
        {issue.summary}
      </Title>
    );
  }
  const save = () => {
    setEditing(false);
    if (value.trim() && value.trim() !== issue.summary) onSave(value.trim());
  };
  return (
    <TextInput size="lg" autoFocus maxLength={255} value={value} onChange={(e) => setValue(e.currentTarget.value)}
      onBlur={save} onKeyDown={(e) => {
        if (e.key === "Enter") save();
        if (e.key === "Escape") setEditing(false);
      }} />
  );
}

function TransitionBar({ issue, onDone, onError }: { issue: Issue; onDone: (i: Issue) => void; onError: (e: Error) => void }) {
  const resolutions = useResolutions();
  const [pending, setPending] = useState<AvailableTransition | null>(null);
  const [resolutionId, setResolutionId] = useState<string | null>(null);
  const run = useMutation({
    mutationFn: ({ transition, resolution }: { transition: AvailableTransition; resolution: string | null }) =>
      api<Issue>(`/api/v1/issues/${issue.key}/transitions`, {
        method: "POST",
        body: JSON.stringify({ transition: transition.name, version: issue.version, resolutionId: resolution }),
      }),
    onSuccess: (updated) => {
      setPending(null);
      onDone(updated);
    },
    onError,
  });
  const choose = (t: AvailableTransition) => {
    if (t.needsResolution) {
      // Decision M4-1: ask, with "Done" preselected.
      setResolutionId(resolutions.data?.find((r) => r.name === "Done" && !r.retired)?.id ?? null);
      setPending(t);
    } else {
      run.mutate({ transition: t, resolution: null });
    }
  };

  return (
    <Group gap="xs">
      <StatusBadge status={issue.status} />
      {issue.resolution && <Badge color="green" variant="outline">{issue.resolution.name}</Badge>}
      {issue.transitions.map((t) => (
        <Button key={t.name} size="xs" variant="light" loading={run.isPending && run.variables?.transition.name === t.name}
          title={t.checks.join(", ") || undefined} onClick={() => choose(t)}>
          {t.name}
        </Button>
      ))}
      <Modal opened={pending !== null} onClose={() => setPending(null)} title={`${pending?.name} → ${pending?.toStatusName}`}>
        <Stack>
          <Select label="Resolution" required allowDeselect={false}
            data={(resolutions.data ?? []).filter((r) => !r.retired).map((r) => ({ value: r.id, label: r.name }))}
            value={resolutionId} onChange={setResolutionId} />
          <Group justify="flex-end">
            <Button variant="default" onClick={() => setPending(null)}>Cancel</Button>
            <Button disabled={!resolutionId} loading={run.isPending}
              onClick={() => pending && run.mutate({ transition: pending, resolution: resolutionId })}>
              {pending?.name}
            </Button>
          </Group>
        </Stack>
      </Modal>
    </Group>
  );
}

function Description({ issue, onSave, saving }: { issue: Issue; onSave: (d: Doc | null) => void; saving: boolean }) {
  const [editing, setEditing] = useState(false);
  const [draft, setDraft] = useState<Doc | null>(issue.description);
  return (
    <Card withBorder>
      <Group justify="space-between" mb="xs">
        <Text fw={600} size="sm">Description</Text>
        {issue.can.edit && !editing && (
          <Button size="compact-xs" variant="subtle" onClick={() => (setDraft(issue.description), setEditing(true))}>
            Edit
          </Button>
        )}
      </Group>
      {editing ? (
        <Stack>
          <RichTextEditor value={draft} onChange={setDraft} minHeight={150} />
          <Group justify="flex-end">
            <Button size="xs" variant="default" onClick={() => setEditing(false)}>Cancel</Button>
            <Button size="xs" loading={saving} onClick={() => {
              onSave(isEmptyDoc(draft) ? null : draft);
              setEditing(false);
            }}>
              Save
            </Button>
          </Group>
        </Stack>
      ) : issue.description ? (
        <RichTextView value={issue.description} />
      ) : (
        <Text size="sm" c="dimmed">No description.</Text>
      )}
    </Card>
  );
}

function Field({ label, children }: { label: string; children: ReactNode }) {
  return (
    <div>
      <Text size="xs" c="dimmed" fw={500}>{label}</Text>
      {children}
    </div>
  );
}

function Fields({ issue, patch }: { issue: Issue; patch: (fields: Record<string, unknown>) => void }) {
  const me = useMe();
  const priorities = usePriorities();
  const components = useQuery({
    queryKey: ["components", issue.projectKey],
    queryFn: () => api<Component[]>(`/api/v1/projects/${issue.projectKey}/components`),
  });
  const [points, setPoints] = useState<string | number>(issue.storyPoints ?? "");

  return (
    <Card withBorder>
      <Stack gap="sm">
        <Field label="Assignee">
          {issue.can.assign ? (
            <Stack gap={2}>
              <UserPicker label="" value={issue.assignee?.id ?? null} initial={issue.assignee} clearable
                onChange={(id) => patch({ assigneeId: id })} />
              {me.data && issue.assignee?.id !== me.data.id && (
                <Anchor size="xs" onClick={() => patch({ assigneeId: me.data!.id })}>Assign to me</Anchor>
              )}
            </Stack>
          ) : (
            <Text size="sm">{issue.assignee?.displayName ?? "Unassigned"}</Text>
          )}
        </Field>
        <Field label="Reporter">
          <Text size="sm">{issue.reporter.displayName}</Text>
        </Field>
        <Field label="Priority">
          {issue.can.edit ? (
            <Select allowDeselect={false} value={issue.priority.id}
              data={(priorities.data ?? []).filter((p) => !p.retired || p.id === issue.priority.id)
                .map((p) => ({ value: p.id, label: p.name }))}
              onChange={(id) => id && id !== issue.priority.id && patch({ priorityId: id })} />
          ) : (
            <PriorityLabel priority={issue.priority} />
          )}
        </Field>
        <Field label="Labels">
          {issue.can.edit ? (
            <TagsInput value={issue.labels} onChange={(labels) => patch({ labels })} maxTags={20} />
          ) : (
            <Group gap={4}>{issue.labels.map((l) => <Badge key={l} variant="light">{l}</Badge>)}</Group>
          )}
        </Field>
        <Field label="Components">
          {issue.can.edit ? (
            <MultiSelect value={issue.components.map((c) => c.id)}
              data={(components.data ?? []).map((c) => ({ value: c.id, label: c.name }))}
              onChange={(componentIds) => patch({ componentIds })} />
          ) : (
            <Text size="sm">{issue.components.map((c) => c.name).join(", ") || "—"}</Text>
          )}
        </Field>
        <Group grow>
          <Field label="Due date">
            {issue.can.edit ? (
              <TextInput type="date" value={issue.dueDate ?? ""} onChange={(e) => patch({ dueDate: e.currentTarget.value || null })} />
            ) : (
              <Text size="sm">{issue.dueDate ?? "—"}</Text>
            )}
          </Field>
          <Field label="Story points">
            {issue.can.edit ? (
              <NumberInput min={0} max={1000} decimalScale={1} value={points} onChange={setPoints}
                onBlur={() => {
                  const next = points === "" ? null : Number(points);
                  if (next !== issue.storyPoints) patch({ storyPoints: next });
                }} />
            ) : (
              <Text size="sm">{issue.storyPoints ?? "—"}</Text>
            )}
          </Field>
        </Group>
        {issue.parent && (
          <Field label="Parent">
            <Anchor component={Link} to={`/issues/${issue.parent.key}`} size="sm">
              {issue.parent.key} {issue.parent.summary}
            </Anchor>
          </Field>
        )}
        <Divider />
        <Text size="xs" c="dimmed">Created {dateTime.format(new Date(issue.createdAt))}</Text>
        <Text size="xs" c="dimmed">Updated {dateTime.format(new Date(issue.updatedAt))}</Text>
        {issue.resolvedAt && <Text size="xs" c="dimmed">Resolved {dateTime.format(new Date(issue.resolvedAt))}</Text>}
      </Stack>
    </Card>
  );
}

function Comments({ issue }: { issue: Issue }) {
  const queryClient = useQueryClient();
  const path = `/api/v1/issues/${issue.key}/comments`;
  const comments = useQuery({ queryKey: ["comments", issue.key], queryFn: () => api<Comment[]>(path) });
  const refresh = () => {
    queryClient.invalidateQueries({ queryKey: ["comments", issue.key] });
    queryClient.invalidateQueries({ queryKey: ["history", issue.key] });
  };
  const [draft, setDraft] = useState<Doc | null>(null);
  const [editorKey, setEditorKey] = useState(0);
  const add = useMutation({
    mutationFn: () => api<Comment>(path, { method: "POST", body: JSON.stringify({ body: draft }) }),
    onSuccess: () => {
      setDraft(null);
      setEditorKey((k) => k + 1);
      refresh();
    },
  });
  const remove = useMutation({
    mutationFn: (id: string) => api<void>(`${path}/${id}`, { method: "DELETE" }),
    onSuccess: refresh,
  });

  return (
    <Stack>
      {comments.data?.length === 0 && <Text size="sm" c="dimmed">No comments yet.</Text>}
      {comments.data?.map((c) => (
        <CommentItem key={c.id} comment={c} path={path} onChanged={refresh}
          onDelete={() => window.confirm("Delete this comment?") && remove.mutate(c.id)} />
      ))}
      {remove.isError && <Alert color="red">{remove.error.message}</Alert>}
      {issue.can.comment && (
        <Stack gap="xs">
          <RichTextEditor key={editorKey} value={null} onChange={setDraft} minHeight={60} />
          {add.isError && <Alert color="red">{add.error.message}</Alert>}
          <Group justify="flex-end">
            <Button size="xs" disabled={isEmptyDoc(draft)} loading={add.isPending} onClick={() => add.mutate()}>
              Comment
            </Button>
          </Group>
        </Stack>
      )}
    </Stack>
  );
}

function CommentItem({ comment, path, onChanged, onDelete }: {
  comment: Comment;
  path: string;
  onChanged: () => void;
  onDelete: () => void;
}) {
  const [editing, setEditing] = useState(false);
  const [draft, setDraft] = useState<Doc | null>(comment.body);
  const save = useMutation({
    mutationFn: () => api<Comment>(`${path}/${comment.id}`, {
      method: "PUT",
      body: JSON.stringify({ body: draft, version: comment.version }),
    }),
    onSuccess: () => {
      setEditing(false);
      onChanged();
    },
  });
  return (
    <Card withBorder padding="sm">
      <Group justify="space-between" mb={4}>
        <Text size="sm" fw={600}>
          {comment.author?.displayName ?? "Unknown"}{" "}
          <Text span size="xs" c="dimmed">
            {dateTime.format(new Date(comment.createdAt))}
            {comment.editedAt && " · edited"}
          </Text>
        </Text>
        <Group gap={4}>
          {comment.canEdit && !editing && (
            <Button size="compact-xs" variant="subtle" onClick={() => (setDraft(comment.body), setEditing(true))}>Edit</Button>
          )}
          {comment.canDelete && <Button size="compact-xs" variant="subtle" color="red" onClick={onDelete}>Delete</Button>}
        </Group>
      </Group>
      {editing ? (
        <Stack gap="xs">
          <RichTextEditor value={draft} onChange={setDraft} minHeight={60} />
          {save.isError && <Alert color="red">{save.error.message}</Alert>}
          <Group justify="flex-end">
            <Button size="xs" variant="default" onClick={() => setEditing(false)}>Cancel</Button>
            <Button size="xs" loading={save.isPending} disabled={isEmptyDoc(draft)} onClick={() => save.mutate()}>Save</Button>
          </Group>
        </Stack>
      ) : (
        <RichTextView value={comment.body} />
      )}
    </Card>
  );
}

const actionText: Record<HistoryEntry["action"], string> = {
  create: "created the issue",
  edit: "changed",
  transition: "moved",
  comment: "commented",
  delete: "deleted the issue",
  restore: "restored the issue",
};

function History({ issueKey }: { issueKey: string }) {
  const history = useQuery({
    queryKey: ["history", issueKey],
    queryFn: () => api<HistoryEntry[]>(`/api/v1/issues/${issueKey}/history`),
  });
  return (
    <Stack gap="sm">
      {history.data?.map((entry) => (
        <div key={entry.id}>
          <Text size="sm">
            <b>{entry.author?.displayName ?? "System"}</b> {actionText[entry.action]}{" "}
            <Text span size="xs" c="dimmed">{dateTime.format(new Date(entry.at))}</Text>
          </Text>
          {entry.items.filter((i) => i.field !== "comment").map((item, n) => (
            <Text key={n} size="sm" c="dimmed" pl="md">
              {item.fieldName}: <s>{item.from ?? "none"}</s> → {item.to ?? "none"}
            </Text>
          ))}
        </div>
      ))}
    </Stack>
  );
}
