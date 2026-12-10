import { Alert, Anchor, Badge, ColorSwatch, Container, Group, Stack, Table, Tabs, Text, Title } from "@mantine/core";
import { useQuery } from "@tanstack/react-query";
import { Link, useNavigate, useParams } from "react-router";
import { api } from "../../api";
import {
  categoryColor,
  levelLabel,
  useFields,
  useIssueTypes,
  usePriorities,
  useResolutions,
  useStatuses,
} from "../../config";
import type { Project } from "../../types";

type WorkflowSummary = {
  id: string;
  name: string;
  description: string | null;
  liveVersion: number | null;
  hasDraft: boolean;
  usedBySchemes: { id: string; name: string }[];
  projectCount: number;
};
type IssueTypeScheme = {
  id: string;
  name: string;
  description: string | null;
  issueTypeIds: string[];
  defaultIssueTypeId: string;
  projectIds: string[];
};
type WorkflowScheme = {
  id: string;
  name: string;
  description: string | null;
  defaultWorkflowId: string;
  workflowByIssueType: Record<string, string>;
  projectIds: string[];
};

const tabs = ["workflows", "schemes", "statuses", "issue-types", "priorities", "resolutions", "fields"] as const;

/** Read-only view of the configuration engine for tracker administrators. Changes go through the admin API (MD1). */
export function ConfigPage() {
  const { tab = "workflows" } = useParams();
  const navigate = useNavigate();

  return (
    <Container size="xl">
      <Stack>
        <Title order={2}>Configuration</Title>
        <Text size="sm" c="dimmed">
          Read-only. Changes are made through the admin API (<code>/api/v1/admin/config</code>) — see
          docs/runbooks/configuration.md.
        </Text>
        <Tabs value={tab} onChange={(value) => navigate(`/admin/config/${value ?? "workflows"}`)}>
          <Tabs.List>
            <Tabs.Tab value="workflows">Workflows</Tabs.Tab>
            <Tabs.Tab value="schemes">Schemes</Tabs.Tab>
            <Tabs.Tab value="statuses">Statuses</Tabs.Tab>
            <Tabs.Tab value="issue-types">Issue types</Tabs.Tab>
            <Tabs.Tab value="priorities">Priorities</Tabs.Tab>
            <Tabs.Tab value="resolutions">Resolutions</Tabs.Tab>
            <Tabs.Tab value="fields">Fields</Tabs.Tab>
          </Tabs.List>
          {tabs.map((t) => (
            <Tabs.Panel key={t} value={t} pt="md">
              {tab === t && <Panel tab={t} />}
            </Tabs.Panel>
          ))}
        </Tabs>
      </Stack>
    </Container>
  );
}

function Panel({ tab }: { tab: (typeof tabs)[number] }) {
  switch (tab) {
    case "workflows":
      return <Workflows />;
    case "schemes":
      return <Schemes />;
    case "statuses":
      return <Statuses />;
    case "issue-types":
      return <IssueTypes />;
    case "priorities":
      return <Priorities />;
    case "resolutions":
      return <Resolutions />;
    case "fields":
      return <Fields />;
  }
}

const Retired = ({ retired }: { retired: boolean }) => (retired ? <Badge color="gray">retired</Badge> : null);

function Workflows() {
  const workflows = useQuery({
    queryKey: ["admin", "workflows"],
    queryFn: () => api<WorkflowSummary[]>("/api/v1/admin/config/workflows"),
  });
  if (workflows.isError) return <Alert color="red">{workflows.error.message}</Alert>;
  return (
    <Table striped highlightOnHover>
      <Table.Thead>
        <Table.Tr>
          <Table.Th>Workflow</Table.Th>
          <Table.Th>Live version</Table.Th>
          <Table.Th>Used by schemes</Table.Th>
          <Table.Th>Projects</Table.Th>
        </Table.Tr>
      </Table.Thead>
      <Table.Tbody>
        {workflows.data?.map((w) => (
          <Table.Tr key={w.id}>
            <Table.Td>
              <Anchor component={Link} to={`/admin/config/workflows/${w.id}`}>
                {w.name}
              </Anchor>
              <Text size="xs" c="dimmed">
                {w.description}
              </Text>
            </Table.Td>
            <Table.Td>
              {w.liveVersion ? `v${w.liveVersion}` : <Badge color="yellow">not published</Badge>}{" "}
              {w.hasDraft && <Badge color="yellow" variant="light">draft</Badge>}
            </Table.Td>
            <Table.Td>{w.usedBySchemes.map((s) => s.name).join(", ") || "—"}</Table.Td>
            <Table.Td>{w.projectCount}</Table.Td>
          </Table.Tr>
        ))}
      </Table.Tbody>
    </Table>
  );
}

function Schemes() {
  const typeSchemes = useQuery({
    queryKey: ["admin", "issue-type-schemes"],
    queryFn: () => api<IssueTypeScheme[]>("/api/v1/admin/config/issue-type-schemes"),
  });
  const workflowSchemes = useQuery({
    queryKey: ["admin", "workflow-schemes"],
    queryFn: () => api<WorkflowScheme[]>("/api/v1/admin/config/workflow-schemes"),
  });
  const workflows = useQuery({
    queryKey: ["admin", "workflows"],
    queryFn: () => api<WorkflowSummary[]>("/api/v1/admin/config/workflows"),
  });
  // Tracker administrators administer every project, so this lists them all.
  const projects = useQuery({ queryKey: ["projects", true], queryFn: () => api<Project[]>("/api/v1/projects?includeArchived=true") });
  const types = useIssueTypes();
  const typeName = (id: string) => types.data?.find((t) => t.id === id)?.name ?? "…";
  const workflowName = (id: string) => workflows.data?.find((w) => w.id === id)?.name ?? "…";
  const projectKeys = (ids: string[]) =>
    ids.map((id) => projects.data?.find((p) => p.id === id)?.key ?? "?").join(", ") || "—";

  return (
    <Stack>
      <Title order={4}>Issue type schemes</Title>
      <Table striped>
        <Table.Thead>
          <Table.Tr>
            <Table.Th>Scheme</Table.Th>
            <Table.Th>Issue types</Table.Th>
            <Table.Th>Projects</Table.Th>
          </Table.Tr>
        </Table.Thead>
        <Table.Tbody>
          {typeSchemes.data?.map((s) => (
            <Table.Tr key={s.id}>
              <Table.Td>{s.name}</Table.Td>
              <Table.Td>
                <Group gap={4}>
                  {s.issueTypeIds.map((id) => (
                    <Badge key={id} variant={id === s.defaultIssueTypeId ? "filled" : "light"}>
                      {typeName(id)}
                      {id === s.defaultIssueTypeId ? " (default)" : ""}
                    </Badge>
                  ))}
                </Group>
              </Table.Td>
              <Table.Td>{projectKeys(s.projectIds)}</Table.Td>
            </Table.Tr>
          ))}
        </Table.Tbody>
      </Table>

      <Title order={4}>Workflow schemes</Title>
      <Table striped>
        <Table.Thead>
          <Table.Tr>
            <Table.Th>Scheme</Table.Th>
            <Table.Th>Default workflow</Table.Th>
            <Table.Th>Overrides</Table.Th>
            <Table.Th>Projects</Table.Th>
          </Table.Tr>
        </Table.Thead>
        <Table.Tbody>
          {workflowSchemes.data?.map((s) => (
            <Table.Tr key={s.id}>
              <Table.Td>{s.name}</Table.Td>
              <Table.Td>{workflowName(s.defaultWorkflowId)}</Table.Td>
              <Table.Td>
                {Object.entries(s.workflowByIssueType).map(([typeId, workflowId]) => (
                  <Text size="sm" key={typeId}>
                    {typeName(typeId)} → {workflowName(workflowId)}
                  </Text>
                ))}
                {Object.keys(s.workflowByIssueType).length === 0 && "—"}
              </Table.Td>
              <Table.Td>{projectKeys(s.projectIds)}</Table.Td>
            </Table.Tr>
          ))}
        </Table.Tbody>
      </Table>
    </Stack>
  );
}

function Statuses() {
  const statuses = useStatuses();
  return (
    <Table striped>
      <Table.Thead>
        <Table.Tr>
          <Table.Th>Status</Table.Th>
          <Table.Th>Category</Table.Th>
          <Table.Th>Description</Table.Th>
          <Table.Th />
        </Table.Tr>
      </Table.Thead>
      <Table.Tbody>
        {statuses.data?.map((s) => (
          <Table.Tr key={s.id}>
            <Table.Td>{s.name}</Table.Td>
            <Table.Td>
              <Badge color={categoryColor[s.category]} variant="light">
                {s.category.replace("_", " ")}
              </Badge>
            </Table.Td>
            <Table.Td>{s.description ?? "—"}</Table.Td>
            <Table.Td>
              <Retired retired={s.retired} />
            </Table.Td>
          </Table.Tr>
        ))}
      </Table.Tbody>
    </Table>
  );
}

function IssueTypes() {
  const types = useIssueTypes();
  return (
    <Table striped>
      <Table.Thead>
        <Table.Tr>
          <Table.Th>Issue type</Table.Th>
          <Table.Th>Hierarchy</Table.Th>
          <Table.Th>Description</Table.Th>
          <Table.Th />
        </Table.Tr>
      </Table.Thead>
      <Table.Tbody>
        {types.data?.map((t) => (
          <Table.Tr key={t.id}>
            <Table.Td>{t.name}</Table.Td>
            <Table.Td>
              {levelLabel(t.level)} ({t.level})
            </Table.Td>
            <Table.Td>{t.description ?? "—"}</Table.Td>
            <Table.Td>
              <Retired retired={t.retired} />
            </Table.Td>
          </Table.Tr>
        ))}
      </Table.Tbody>
    </Table>
  );
}

function Priorities() {
  const priorities = usePriorities();
  return (
    <Table striped>
      <Table.Thead>
        <Table.Tr>
          <Table.Th>Priority</Table.Th>
          <Table.Th />
          <Table.Th />
        </Table.Tr>
      </Table.Thead>
      <Table.Tbody>
        {priorities.data?.map((p) => (
          <Table.Tr key={p.id}>
            <Table.Td>
              <Group gap="xs">
                <ColorSwatch color={p.color} size={14} />
                {p.name}
              </Group>
            </Table.Td>
            <Table.Td>{p.isDefault && <Badge>default</Badge>}</Table.Td>
            <Table.Td>
              <Retired retired={p.retired} />
            </Table.Td>
          </Table.Tr>
        ))}
      </Table.Tbody>
    </Table>
  );
}

function Resolutions() {
  const resolutions = useResolutions();
  return (
    <Table striped>
      <Table.Thead>
        <Table.Tr>
          <Table.Th>Resolution</Table.Th>
          <Table.Th>Description</Table.Th>
          <Table.Th />
        </Table.Tr>
      </Table.Thead>
      <Table.Tbody>
        {resolutions.data?.map((r) => (
          <Table.Tr key={r.id}>
            <Table.Td>{r.name}</Table.Td>
            <Table.Td>{r.description ?? "—"}</Table.Td>
            <Table.Td>
              <Retired retired={r.retired} />
            </Table.Td>
          </Table.Tr>
        ))}
      </Table.Tbody>
    </Table>
  );
}

function Fields() {
  const fields = useFields();
  return (
    <Stack>
      <Text size="sm" c="dimmed">
        One registry for system and (from P1) custom fields: rules, search and screens refer to fields by key.
      </Text>
      <Table striped>
        <Table.Thead>
          <Table.Tr>
            <Table.Th>Key</Table.Th>
            <Table.Th>Name</Table.Th>
            <Table.Th>Type</Table.Th>
            <Table.Th>Set by</Table.Th>
          </Table.Tr>
        </Table.Thead>
        <Table.Tbody>
          {fields.data?.map((f) => (
            <Table.Tr key={f.key}>
              <Table.Td>
                <code>{f.key}</code>
              </Table.Td>
              <Table.Td>{f.name}</Table.Td>
              <Table.Td>{f.valueType}</Table.Td>
              <Table.Td>{f.settable ? "people" : "the system"}</Table.Td>
            </Table.Tr>
          ))}
        </Table.Tbody>
      </Table>
    </Stack>
  );
}
