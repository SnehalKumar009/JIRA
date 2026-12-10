import {
  Alert,
  Button,
  Group,
  Input,
  Modal,
  MultiSelect,
  NumberInput,
  Select,
  Stack,
  TagsInput,
  TextInput,
} from "@mantine/core";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { useNavigate } from "react-router";
import { api } from "../api";
import { usePriorities, type ProjectConfig } from "../config";
import type { Issue } from "../issues";
import { can, type Component, type Project } from "../types";
import { isEmptyDoc, RichTextEditor, type Doc } from "./RichText";
import { UserPicker } from "./UserPicker";

export function CreateIssueModal({
  project,
  opened,
  onClose,
  parentKey,
  parentLevel,
}: {
  project: Project;
  opened: boolean;
  onClose: () => void;
  /** Creating a child: only types exactly one level below the parent are offered (D5). */
  parentKey?: string;
  parentLevel?: number;
}) {
  return (
    <Modal opened={opened} onClose={onClose} title={parentKey ? `New issue under ${parentKey}` : "Create issue"} size="xl">
      {opened && <CreateIssueForm project={project} onClose={onClose} parentKey={parentKey} parentLevel={parentLevel} />}
    </Modal>
  );
}

function CreateIssueForm({
  project,
  onClose,
  parentKey,
  parentLevel,
}: {
  project: Project;
  onClose: () => void;
  parentKey?: string;
  parentLevel?: number;
}) {
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const config = useQuery({
    queryKey: ["project-config", project.key],
    queryFn: () => api<ProjectConfig>(`/api/v1/projects/${project.key}/configuration`),
  });
  const components = useQuery({
    queryKey: ["components", project.key],
    queryFn: () => api<Component[]>(`/api/v1/projects/${project.key}/components`),
  });
  const priorities = usePriorities();

  const types = (config.data?.issueTypes ?? []).filter(
    (t) => !t.issueType.retired && (parentLevel === undefined ? t.issueType.level >= 0 : t.issueType.level === parentLevel - 1),
  );
  const [typeId, setTypeId] = useState<string | null>(null);
  const effectiveType = typeId ?? (types.find((t) => t.isDefault) ?? types[0])?.issueType.id ?? null;
  const [summary, setSummary] = useState("");
  const [description, setDescription] = useState<Doc | null>(null);
  const [priorityId, setPriorityId] = useState<string | null>(null);
  const [assigneeId, setAssigneeId] = useState<string | null>(null);
  const [labels, setLabels] = useState<string[]>([]);
  const [componentIds, setComponentIds] = useState<string[]>([]);
  const [dueDate, setDueDate] = useState("");
  const [storyPoints, setStoryPoints] = useState<string | number>("");
  const [parent, setParent] = useState(parentKey ?? "");

  const create = useMutation({
    mutationFn: () =>
      api<Issue>(`/api/v1/projects/${project.key}/issues`, {
        method: "POST",
        body: JSON.stringify({
          issueTypeId: effectiveType,
          summary,
          description: isEmptyDoc(description) ? null : description,
          priorityId,
          assigneeId,
          labels,
          componentIds,
          dueDate: dueDate || null,
          storyPoints: storyPoints === "" ? null : storyPoints,
          parentKey: parent.trim() || null,
        }),
      }),
    onSuccess: (issue) => {
      queryClient.invalidateQueries({ queryKey: ["issues", project.key] });
      queryClient.invalidateQueries({ queryKey: ["issue"] });
      onClose();
      navigate(`/issues/${issue.key}`);
    },
  });

  return (
    <form
      onSubmit={(event) => {
        event.preventDefault();
        create.mutate();
      }}
    >
      <Stack>
        <Group grow>
          <Select
            label="Issue type"
            required
            allowDeselect={false}
            data={types.map((t) => ({ value: t.issueType.id, label: t.issueType.name }))}
            value={effectiveType}
            onChange={setTypeId}
          />
          <Select
            label="Priority"
            placeholder="Default"
            clearable
            data={(priorities.data ?? []).filter((p) => !p.retired).map((p) => ({ value: p.id, label: p.name }))}
            value={priorityId}
            onChange={setPriorityId}
          />
        </Group>
        <TextInput label="Summary" required maxLength={255} value={summary} onChange={(e) => setSummary(e.currentTarget.value)} />
        <div>
          <Input.Label>Description</Input.Label>
          <RichTextEditor value={description} onChange={setDescription} />
        </div>
        <Group grow align="flex-start">
          {can(project, "ASSIGN_ISSUES") && (
            <UserPicker label="Assignee" value={assigneeId} onChange={setAssigneeId} clearable />
          )}
          <TextInput
            label="Parent"
            description="Epic for a story/task/bug; story/task/bug for a sub-task"
            placeholder={`${project.key}-1`}
            value={parent}
            disabled={!!parentKey}
            onChange={(e) => setParent(e.currentTarget.value.toUpperCase())}
          />
        </Group>
        <Group grow align="flex-start">
          <TagsInput label="Labels" description="No spaces" value={labels} onChange={setLabels} maxTags={20} />
          <MultiSelect
            label="Components"
            data={(components.data ?? []).map((c) => ({ value: c.id, label: c.name }))}
            value={componentIds}
            onChange={setComponentIds}
          />
        </Group>
        <Group grow>
          <TextInput label="Due date" type="date" value={dueDate} onChange={(e) => setDueDate(e.currentTarget.value)} />
          <NumberInput label="Story points" min={0} max={1000} decimalScale={1} value={storyPoints} onChange={setStoryPoints} />
        </Group>
        {create.isError && <Alert color="red">{create.error.message}</Alert>}
        <Group justify="flex-end">
          <Button variant="default" onClick={onClose}>
            Cancel
          </Button>
          <Button type="submit" loading={create.isPending} disabled={!summary.trim() || !effectiveType}>
            Create
          </Button>
        </Group>
      </Stack>
    </form>
  );
}
