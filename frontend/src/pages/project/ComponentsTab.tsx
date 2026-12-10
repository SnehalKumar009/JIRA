import { ActionIcon, Alert, Button, Group, Stack, Table, Text, TextInput, Textarea } from "@mantine/core";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { api } from "../../api";
import { UserPicker } from "../../components/UserPicker";
import { can, type Component, type Project } from "../../types";

export function ComponentsTab({ project }: { project: Project }) {
  const queryClient = useQueryClient();
  const path = `/api/v1/projects/${project.key}/components`;
  const components = useQuery({ queryKey: ["components", project.key], queryFn: () => api<Component[]>(path) });
  const editable = can(project, "ADMINISTER_PROJECTS") && !project.archived;
  const refresh = () => queryClient.invalidateQueries({ queryKey: ["components", project.key] });
  const remove = useMutation({
    mutationFn: (id: string) => api<void>(`${path}/${id}`, { method: "DELETE" }),
    onSuccess: refresh,
  });

  return (
    <Stack>
      <Text size="sm" c="dimmed">
        Components are sub-areas of the project (e.g. API, Website). Issues will be filed against them.
      </Text>
      {components.isError && <Alert color="red">{components.error.message}</Alert>}
      {remove.isError && <Alert color="red">{remove.error.message}</Alert>}
      <Table striped>
        <Table.Thead>
          <Table.Tr>
            <Table.Th>Name</Table.Th>
            <Table.Th>Description</Table.Th>
            <Table.Th>Lead</Table.Th>
            {editable && <Table.Th />}
          </Table.Tr>
        </Table.Thead>
        <Table.Tbody>
          {components.data?.length === 0 && (
            <Table.Tr>
              <Table.Td colSpan={4}>
                <Text size="sm" c="dimmed">
                  No components yet.
                </Text>
              </Table.Td>
            </Table.Tr>
          )}
          {components.data?.map((component) => (
            <Table.Tr key={component.id}>
              <Table.Td>{component.name}</Table.Td>
              <Table.Td>{component.description ?? "—"}</Table.Td>
              <Table.Td>{component.lead?.displayName ?? "—"}</Table.Td>
              {editable && (
                <Table.Td>
                  <ActionIcon
                    variant="subtle"
                    color="red"
                    aria-label={`Delete ${component.name}`}
                    onClick={() => {
                      if (window.confirm(`Delete component "${component.name}"?`)) {
                        remove.mutate(component.id);
                      }
                    }}
                  >
                    ✕
                  </ActionIcon>
                </Table.Td>
              )}
            </Table.Tr>
          ))}
        </Table.Tbody>
      </Table>
      {editable && <AddComponent path={path} onAdded={refresh} />}
    </Stack>
  );
}

function AddComponent({ path, onAdded }: { path: string; onAdded: () => void }) {
  const [name, setName] = useState("");
  const [description, setDescription] = useState("");
  const [leadUserId, setLeadUserId] = useState<string | null>(null);
  const add = useMutation({
    mutationFn: () =>
      api<Component>(path, { method: "POST", body: JSON.stringify({ name, description, leadUserId }) }),
    onSuccess: () => {
      setName("");
      setDescription("");
      setLeadUserId(null);
      onAdded();
    },
  });

  return (
    <form
      onSubmit={(event) => {
        event.preventDefault();
        add.mutate();
      }}
    >
      <Stack gap="xs">
        <Text fw={600} size="sm">
          Add component
        </Text>
        <Group align="flex-end" grow>
          <TextInput label="Name" required maxLength={100} value={name} onChange={(e) => setName(e.currentTarget.value)} />
          <UserPicker label="Lead (optional)" value={leadUserId} onChange={setLeadUserId} clearable />
        </Group>
        <Textarea label="Description" autosize maxLength={2000} value={description}
          onChange={(e) => setDescription(e.currentTarget.value)} />
        {add.isError && <Alert color="red">{add.error.message}</Alert>}
        <Group justify="flex-end">
          <Button type="submit" loading={add.isPending} disabled={!name.trim()}>
            Add
          </Button>
        </Group>
      </Stack>
    </form>
  );
}
