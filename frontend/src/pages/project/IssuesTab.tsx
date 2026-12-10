import { Alert, Button, Group, SegmentedControl, Stack, Table, Text } from "@mantine/core";
import { useDisclosure } from "@mantine/hooks";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { api } from "../../api";
import { CreateIssueModal } from "../../components/CreateIssueModal";
import { JqlSearch } from "../../components/JqlSearch";
import { dateTime } from "../../issues";
import { can, type Project, type UserRef } from "../../types";

type Deleted = { key: string; summary: string; deletedBy: UserRef | null; deletedAt: string };

export function IssuesTab({ project }: { project: Project }) {
  const [view, setView] = useState("issues");
  const [createOpen, createModal] = useDisclosure(false);
  const admin = can(project, "ADMINISTER_PROJECTS");

  return (
    <Stack>
      <Group justify="space-between">
        {admin ? (
          <SegmentedControl size="xs" value={view} onChange={setView} data={[
            { value: "issues", label: "Issues" },
            { value: "deleted", label: "Deleted" },
          ]} />
        ) : (
          <span />
        )}
        {can(project, "CREATE_ISSUES") && !project.archived && <Button onClick={createModal.open}>Create issue</Button>}
      </Group>
      {view === "issues" ? <IssueList project={project} /> : <DeletedList project={project} />}
      <CreateIssueModal project={project} opened={createOpen} onClose={createModal.close} />
    </Stack>
  );
}

/** The project's issues as a JQL search, pre-scoped to the project and editable. */
function IssueList({ project }: { project: Project }) {
  const [jql, setJql] = useState(`project = ${project.key} ORDER BY created DESC`);
  return <JqlSearch jql={jql} onJqlChange={setJql} />;
}

function DeletedList({ project }: { project: Project }) {
  const queryClient = useQueryClient();
  const deleted = useQuery({
    queryKey: ["deleted-issues", project.key],
    queryFn: () => api<Deleted[]>(`/api/v1/projects/${project.key}/issues/deleted`),
  });
  const restore = useMutation({
    mutationFn: (key: string) => api(`/api/v1/issues/${key}/restore`, { method: "POST" }),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ["deleted-issues", project.key] });
      queryClient.invalidateQueries({ queryKey: ["issues", project.key] });
    },
  });

  return (
    <Stack>
      {(deleted.isError || restore.isError) && <Alert color="red">{(deleted.error ?? restore.error)?.message}</Alert>}
      <Table striped>
        <Table.Thead>
          <Table.Tr>
            <Table.Th>Key</Table.Th>
            <Table.Th>Summary</Table.Th>
            <Table.Th>Deleted by</Table.Th>
            <Table.Th>When</Table.Th>
            <Table.Th />
          </Table.Tr>
        </Table.Thead>
        <Table.Tbody>
          {deleted.data?.length === 0 && (
            <Table.Tr>
              <Table.Td colSpan={5}>
                <Text size="sm" c="dimmed">
                  Nothing deleted.
                </Text>
              </Table.Td>
            </Table.Tr>
          )}
          {deleted.data?.map((d) => (
            <Table.Tr key={d.key}>
              <Table.Td>{d.key}</Table.Td>
              <Table.Td>{d.summary}</Table.Td>
              <Table.Td>{d.deletedBy?.displayName ?? "—"}</Table.Td>
              <Table.Td>{dateTime.format(new Date(d.deletedAt))}</Table.Td>
              <Table.Td>
                <Button size="xs" variant="light" loading={restore.isPending && restore.variables === d.key}
                  onClick={() => restore.mutate(d.key)}>
                  Restore
                </Button>
              </Table.Td>
            </Table.Tr>
          ))}
        </Table.Tbody>
      </Table>
    </Stack>
  );
}
