import { Badge, Card, Group, SimpleGrid, Stack, Text } from "@mantine/core";
import type { Project } from "../../types";

const permissionLabels: Record<string, string> = {
  BROWSE_PROJECTS: "browse",
  ADMINISTER_PROJECTS: "administer",
  CREATE_ISSUES: "create issues",
  EDIT_ISSUES: "edit issues",
  DELETE_ISSUES: "delete issues",
  TRANSITION_ISSUES: "transition issues",
  ASSIGN_ISSUES: "assign issues",
  ASSIGNABLE_USER: "be assigned",
  ADD_COMMENTS: "comment",
  EDIT_OWN_COMMENTS: "edit own comments",
  EDIT_ALL_COMMENTS: "edit all comments",
  DELETE_OWN_COMMENTS: "delete own comments",
  DELETE_ALL_COMMENTS: "delete all comments",
};

export function OverviewTab({ project }: { project: Project }) {
  return (
    <SimpleGrid cols={{ base: 1, sm: 2 }}>
      <Card withBorder>
        <Stack gap="xs">
          <Text fw={600}>About</Text>
          <Text size="sm">{project.description ?? "No description."}</Text>
          <Text size="sm">Lead: {project.lead?.displayName ?? "—"}</Text>
          <Text size="sm">Type: {project.type}</Text>
          {project.formerKeys.length > 0 && (
            <Text size="sm" c="dimmed">
              Former keys (still work): {project.formerKeys.join(", ")}
            </Text>
          )}
          <Text size="xs" c="dimmed">
            Issues arrive in milestone M4.
          </Text>
        </Stack>
      </Card>
      <Card withBorder>
        <Stack gap="xs">
          <Text fw={600}>What you can do here</Text>
          <Text size="xs" c="dimmed">
            From your roles in this project, through the default permission scheme.
          </Text>
          <Group gap={6}>
            {project.myPermissions.map((permission) => (
              <Badge key={permission} variant="light" size="sm">
                {permissionLabels[permission] ?? permission}
              </Badge>
            ))}
          </Group>
        </Stack>
      </Card>
    </SimpleGrid>
  );
}
