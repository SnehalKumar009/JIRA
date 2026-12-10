import { Alert, Button, Card, Group, Stack, Text, TextInput, Textarea } from "@mantine/core";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { useNavigate } from "react-router";
import { api } from "../../api";
import { UserPicker } from "../../components/UserPicker";
import type { Project } from "../../types";

export function SettingsTab({ project }: { project: Project }) {
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const [name, setName] = useState(project.name);
  const [key, setKey] = useState(project.key);
  const [description, setDescription] = useState(project.description ?? "");
  const [leadUserId, setLeadUserId] = useState<string | null>(project.lead?.id ?? null);

  const afterChange = (updated: Project) => {
    queryClient.invalidateQueries({ queryKey: ["projects"] });
    queryClient.invalidateQueries({ queryKey: ["project"] });
    if (updated.key !== project.key) {
      navigate(`/projects/${updated.key}/settings`, { replace: true });
    }
  };
  const save = useMutation({
    mutationFn: () =>
      api<Project>(`/api/v1/projects/${project.key}`, {
        method: "PUT",
        // The version makes a concurrent edit fail with 409 instead of silently overwriting.
        body: JSON.stringify({ key, name, description, leadUserId, version: project.version }),
      }),
    onSuccess: afterChange,
  });
  const archive = useMutation({
    mutationFn: () =>
      api<Project>(`/api/v1/projects/${project.key}/${project.archived ? "unarchive" : "archive"}`, { method: "POST" }),
    onSuccess: afterChange,
  });

  return (
    <Stack>
      <Card withBorder>
        <form
          onSubmit={(event) => {
            event.preventDefault();
            save.mutate();
          }}
        >
          <Stack>
            <Text fw={600}>Details</Text>
            <TextInput label="Name" required maxLength={80} value={name} disabled={project.archived}
              onChange={(e) => setName(e.currentTarget.value)} />
            <TextInput
              label="Key"
              description="Changing it keeps the old key working; no other project can ever take it."
              required
              maxLength={10}
              value={key}
              disabled={project.archived}
              onChange={(e) => setKey(e.currentTarget.value.toUpperCase())}
            />
            <UserPicker label="Lead" required value={leadUserId} onChange={setLeadUserId} initial={project.lead} />
            <Textarea label="Description" autosize minRows={2} maxLength={2000} value={description}
              disabled={project.archived} onChange={(e) => setDescription(e.currentTarget.value)} />
            {save.isError && <Alert color="red">{save.error.message}</Alert>}
            {save.isSuccess && <Alert color="green">Saved.</Alert>}
            <Group justify="flex-end">
              <Button type="submit" loading={save.isPending} disabled={project.archived || !leadUserId}>
                Save
              </Button>
            </Group>
          </Stack>
        </form>
      </Card>

      <Card withBorder>
        <Stack>
          <Text fw={600}>{project.archived ? "Unarchive" : "Archive"}</Text>
          <Text size="sm" c="dimmed">
            {project.archived
              ? "Make the project editable and visible in lists again."
              : "Hide the project from lists and make it read-only. Nothing is deleted; you can unarchive it any time."}
          </Text>
          {archive.isError && <Alert color="red">{archive.error.message}</Alert>}
          <Group justify="flex-end">
            <Button
              color={project.archived ? "indigo" : "orange"}
              variant="light"
              loading={archive.isPending}
              onClick={() => archive.mutate()}
            >
              {project.archived ? "Unarchive project" : "Archive project"}
            </Button>
          </Group>
        </Stack>
      </Card>
    </Stack>
  );
}
