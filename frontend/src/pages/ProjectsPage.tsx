import {
  Alert,
  Anchor,
  Badge,
  Button,
  Container,
  Group,
  Modal,
  SegmentedControl,
  Stack,
  Switch,
  Table,
  Text,
  TextInput,
  Textarea,
  Title,
} from "@mantine/core";
import { useDisclosure } from "@mantine/hooks";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { Link, useNavigate } from "react-router";
import { api } from "../api";
import type { Me } from "../auth";
import type { Project } from "../types";

export function ProjectsPage({ me }: { me: Me }) {
  const [includeArchived, setIncludeArchived] = useState(false);
  const projects = useQuery({
    queryKey: ["projects", includeArchived],
    queryFn: () => api<Project[]>(`/api/v1/projects?includeArchived=${includeArchived}`),
  });
  const [createOpen, createModal] = useDisclosure(false);

  return (
    <Container size="lg">
      <Stack>
        <Group justify="space-between">
          <Title order={2}>Projects</Title>
          <Group>
            <Switch
              label="Show archived"
              checked={includeArchived}
              onChange={(event) => setIncludeArchived(event.currentTarget.checked)}
            />
            {me.admin && <Button onClick={createModal.open}>Create project</Button>}
          </Group>
        </Group>

        {projects.isError && <Alert color="red">{projects.error.message}</Alert>}

        <Table striped highlightOnHover>
          <Table.Thead>
            <Table.Tr>
              <Table.Th>Key</Table.Th>
              <Table.Th>Name</Table.Th>
              <Table.Th>Type</Table.Th>
              <Table.Th>Lead</Table.Th>
              <Table.Th />
            </Table.Tr>
          </Table.Thead>
          <Table.Tbody>
            {projects.data?.length === 0 && (
              <Table.Tr>
                <Table.Td colSpan={5}>
                  <Text c="dimmed" size="sm">
                    {me.admin
                      ? "No projects yet. Create one to get started."
                      : "You aren't in any project yet. Ask a project administrator to add you."}
                  </Text>
                </Table.Td>
              </Table.Tr>
            )}
            {projects.data?.map((project) => (
              <Table.Tr key={project.id}>
                <Table.Td>
                  <Badge variant="light">{project.key}</Badge>
                </Table.Td>
                <Table.Td>
                  <Anchor component={Link} to={`/projects/${project.key}`}>
                    {project.name}
                  </Anchor>
                </Table.Td>
                <Table.Td>{project.type}</Table.Td>
                <Table.Td>{project.lead?.displayName ?? "—"}</Table.Td>
                <Table.Td>{project.archived && <Badge color="gray">archived</Badge>}</Table.Td>
              </Table.Tr>
            ))}
          </Table.Tbody>
        </Table>
      </Stack>

      <Modal opened={createOpen} onClose={createModal.close} title="Create project" size="lg">
        <CreateProjectForm onDone={createModal.close} />
      </Modal>
    </Container>
  );
}

/** Suggests a key from the name, like Jira: initials of the words, or the first letters of one word. */
function suggestKey(name: string): string {
  const words = name.toUpperCase().replace(/[^A-Z0-9 ]/g, "").split(/\s+/).filter(Boolean);
  const key = words.length > 1 ? words.map((w) => w[0]).join("") : (words[0] ?? "").slice(0, 4);
  return key.slice(0, 10);
}

function CreateProjectForm({ onDone }: { onDone: () => void }) {
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const [name, setName] = useState("");
  const [key, setKey] = useState("");
  const [keyEdited, setKeyEdited] = useState(false);
  const [type, setType] = useState("software");
  const [description, setDescription] = useState("");
  const create = useMutation({
    mutationFn: () =>
      api<Project>("/api/v1/projects", {
        method: "POST",
        body: JSON.stringify({ key, name, type, description }),
      }),
    onSuccess: (project) => {
      queryClient.invalidateQueries({ queryKey: ["projects"] });
      onDone();
      navigate(`/projects/${project.key}`);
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
        <TextInput
          label="Name"
          required
          maxLength={80}
          value={name}
          onChange={(event) => {
            setName(event.currentTarget.value);
            if (!keyEdited) {
              setKey(suggestKey(event.currentTarget.value));
            }
          }}
        />
        <TextInput
          label="Key"
          description="Prefix of every issue key, e.g. WEB-12. Letters, digits, underscores; 2–10 characters."
          required
          maxLength={10}
          value={key}
          onChange={(event) => {
            setKeyEdited(true);
            setKey(event.currentTarget.value.toUpperCase());
          }}
        />
        <div>
          <Text size="sm" fw={500} mb={4}>
            Type
          </Text>
          <SegmentedControl
            value={type}
            onChange={setType}
            data={[
              { value: "software", label: "Software" },
              { value: "business", label: "Business" },
            ]}
          />
        </div>
        <Textarea label="Description" autosize minRows={2} maxLength={2000} value={description}
          onChange={(event) => setDescription(event.currentTarget.value)} />
        <Text size="xs" c="dimmed">
          You become the project's lead and Administrator; both can be changed later.
        </Text>
        {create.isError && <Alert color="red">{create.error.message}</Alert>}
        <Group justify="flex-end">
          <Button variant="default" onClick={onDone}>
            Cancel
          </Button>
          <Button type="submit" loading={create.isPending} disabled={!name.trim() || key.length < 2}>
            Create
          </Button>
        </Group>
      </Stack>
    </form>
  );
}
