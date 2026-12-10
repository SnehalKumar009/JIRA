import { Alert, Anchor, Card, Group, Loader, Stack, Text } from "@mantine/core";
import { Link } from "react-router";
import { useProjectBoards } from "../../boards";
import type { Project } from "../../types";

export function BoardsTab({ project }: { project: Project }) {
  const boards = useProjectBoards(project.key);
  if (boards.isPending) return <Loader />;
  if (boards.isError) return <Alert color="red">{boards.error.message}</Alert>;
  return (
    <Stack>
      {boards.data.map((b) => (
        <Card key={b.id} withBorder padding="sm">
          <Group justify="space-between">
            <Anchor component={Link} to={`/boards/${b.id}`} fw={600}>{b.name}</Anchor>
            <Text size="xs" c="dimmed">Kanban</Text>
          </Group>
        </Card>
      ))}
      <Text size="xs" c="dimmed">Administrators add boards from a board's Configure page.</Text>
    </Stack>
  );
}
