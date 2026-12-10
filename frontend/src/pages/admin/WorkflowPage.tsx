import { Alert, Anchor, Badge, Card, Container, Group, Stack, Table, Text, Title } from "@mantine/core";
import { useQuery } from "@tanstack/react-query";
import { Link, useParams } from "react-router";
import { api } from "../../api";
import { WorkflowView } from "../../components/WorkflowView";
import type { WorkflowDefinition } from "../../config";

type VersionView = { version: number; state: string; definition: WorkflowDefinition };
type Detail = {
  id: string;
  name: string;
  description: string | null;
  versions: { version: number; state: string; createdAt: string; publishedAt: string | null }[];
  live: VersionView | null;
  draft: VersionView | null;
  usedBySchemes: { id: string; name: string }[];
  projectIds: string[];
};

const when = new Intl.DateTimeFormat(undefined, { dateStyle: "medium", timeStyle: "short" });

export function WorkflowPage() {
  const { id = "" } = useParams();
  const workflow = useQuery({
    queryKey: ["admin", "workflow", id],
    queryFn: () => api<Detail>(`/api/v1/admin/config/workflows/${id}`),
  });
  if (workflow.isError) {
    return (
      <Container size="xl">
        <Alert color="red">{workflow.error.message}</Alert>
      </Container>
    );
  }
  const w = workflow.data;
  if (!w) return null;

  return (
    <Container size="xl">
      <Stack>
        <Anchor component={Link} to="/admin/config/workflows" size="sm">
          ← Workflows
        </Anchor>
        <Title order={2}>{w.name}</Title>
        <Text c="dimmed">{w.description}</Text>
        <Text size="sm">
          Used by: {w.usedBySchemes.map((s) => s.name).join(", ") || "no scheme"} · live in {w.projectIds.length} project(s)
        </Text>

        {w.live ? (
          <Card withBorder>
            <Stack>
              <Group>
                <Text fw={600}>Live</Text>
                <Badge color="green">v{w.live.version}</Badge>
              </Group>
              <WorkflowView definition={w.live.definition} />
            </Stack>
          </Card>
        ) : (
          <Alert color="yellow">Not published yet: no scheme can use this workflow.</Alert>
        )}

        {w.draft && (
          <Card withBorder>
            <Stack>
              <Group>
                <Text fw={600}>Draft</Text>
                <Badge color="yellow">v{w.draft.version}</Badge>
                <Text size="xs" c="dimmed">
                  Publishing makes it live everywhere the workflow is used.
                </Text>
              </Group>
              <WorkflowView definition={w.draft.definition} />
            </Stack>
          </Card>
        )}

        <Title order={4}>History</Title>
        <Table striped>
          <Table.Thead>
            <Table.Tr>
              <Table.Th>Version</Table.Th>
              <Table.Th>State</Table.Th>
              <Table.Th>Created</Table.Th>
              <Table.Th>Published</Table.Th>
            </Table.Tr>
          </Table.Thead>
          <Table.Tbody>
            {w.versions.map((v) => (
              <Table.Tr key={v.version}>
                <Table.Td>v{v.version}</Table.Td>
                <Table.Td>{v.state.toLowerCase()}</Table.Td>
                <Table.Td>{when.format(new Date(v.createdAt))}</Table.Td>
                <Table.Td>{v.publishedAt ? when.format(new Date(v.publishedAt)) : "—"}</Table.Td>
              </Table.Tr>
            ))}
          </Table.Tbody>
        </Table>
      </Stack>
    </Container>
  );
}
