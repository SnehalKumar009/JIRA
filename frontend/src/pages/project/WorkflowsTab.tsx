import { Alert, Badge, Card, Group, Stack, Text } from "@mantine/core";
import { useQuery } from "@tanstack/react-query";
import { api } from "../../api";
import { WorkflowView } from "../../components/WorkflowView";
import { levelLabel, type ProjectConfig } from "../../config";
import type { Project } from "../../types";

/** Which issue types the project offers and how each moves through its workflow. */
export function WorkflowsTab({ project }: { project: Project }) {
  const config = useQuery({
    queryKey: ["project-config", project.key],
    queryFn: () => api<ProjectConfig>(`/api/v1/projects/${project.key}/configuration`),
  });

  if (config.isError) {
    return <Alert color="red">{config.error.message}</Alert>;
  }
  if (!config.data) {
    return null;
  }
  // Several issue types often share one workflow: show each workflow once.
  const byWorkflow = new Map<string, typeof config.data.issueTypes>();
  config.data.issueTypes.forEach((t) => byWorkflow.set(t.workflow.id, [...(byWorkflow.get(t.workflow.id) ?? []), t]));

  return (
    <Stack>
      <Text size="sm" c="dimmed">
        Issue type scheme: <b>{config.data.issueTypeScheme.name}</b> · Workflow scheme:{" "}
        <b>{config.data.workflowScheme.name}</b>. Shared with other projects; tracker administrators change them.
      </Text>
      {[...byWorkflow.values()].map((types) => {
        const workflow = types[0]!.workflow;
        return (
          <Card withBorder key={workflow.id}>
            <Stack gap="sm">
              <Group justify="space-between">
                <Text fw={600}>
                  {workflow.name}{" "}
                  <Text span size="xs" c="dimmed">
                    version {workflow.version}
                  </Text>
                </Text>
                <Group gap={4}>
                  {types.map((t) => (
                    <Badge key={t.issueType.id} variant={t.isDefault ? "filled" : "light"} title={levelLabel(t.issueType.level)}>
                      {t.issueType.name}
                      {t.isDefault ? " (default)" : ""}
                    </Badge>
                  ))}
                </Group>
              </Group>
              <WorkflowView definition={workflow.definition} />
            </Stack>
          </Card>
        );
      })}
    </Stack>
  );
}
