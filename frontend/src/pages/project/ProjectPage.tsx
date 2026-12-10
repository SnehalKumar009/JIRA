import { Alert, Badge, Center, Container, Group, Loader, Stack, Tabs, Text, Title } from "@mantine/core";
import { useQuery } from "@tanstack/react-query";
import { Navigate, useNavigate, useParams } from "react-router";
import { ApiError, api } from "../../api";
import { can, type Project } from "../../types";
import { BoardsTab } from "./BoardsTab";
import { ComponentsTab } from "./ComponentsTab";
import { IssuesTab } from "./IssuesTab";
import { OverviewTab } from "./OverviewTab";
import { PeopleTab } from "./PeopleTab";
import { SettingsTab } from "./SettingsTab";
import { WorkflowsTab } from "./WorkflowsTab";

const tabs = ["issues", "boards", "overview", "workflows", "components", "people", "settings"] as const;
type Tab = (typeof tabs)[number];

export function ProjectPage() {
  const { key = "", tab = "issues" } = useParams();
  const navigate = useNavigate();
  const project = useQuery({
    queryKey: ["project", key],
    queryFn: () => api<Project>(`/api/v1/projects/${encodeURIComponent(key)}`),
  });

  if (project.isPending) {
    return (
      <Center p="xl">
        <Loader />
      </Center>
    );
  }
  if (project.isError) {
    const notFound = project.error instanceof ApiError && project.error.status === 404;
    return (
      <Container size="lg">
        <Alert color={notFound ? "yellow" : "red"} title={notFound ? "Project not found" : "Couldn't load project"}>
          {notFound ? "It doesn't exist, or you don't have access to it." : project.error.message}
        </Alert>
      </Container>
    );
  }

  const p = project.data;
  // Reached through a former key: move the address bar to the current one.
  if (p.key !== key.toUpperCase()) {
    return <Navigate to={`/projects/${p.key}/${tab}`} replace />;
  }
  const admin = can(p, "ADMINISTER_PROJECTS");
  const visibleTabs = tabs.filter(
    (t) => (t !== "settings" || admin) && ((t !== "issues" && t !== "boards") || can(p, "BROWSE_PROJECTS")),
  );
  // Without Browse (a tracker admin with no role) the issues aren't visible: start on Overview.
  const fallback: Tab = can(p, "BROWSE_PROJECTS") ? "issues" : "overview";
  const active: Tab = visibleTabs.includes(tab as Tab) ? (tab as Tab) : fallback;

  return (
    <Container size="lg">
      <Stack>
        <Group gap="sm">
          <Title order={2}>{p.name}</Title>
          <Badge variant="light">{p.key}</Badge>
          {p.archived && <Badge color="gray">archived</Badge>}
        </Group>
        {!can(p, "BROWSE_PROJECTS") && (
          <Text size="sm" c="dimmed">
            You administer this project as a tracker administrator, without a role in it: you can manage settings and
            people, but you won't see its issues.
          </Text>
        )}
        <Tabs value={active} onChange={(value) => navigate(`/projects/${p.key}/${value ?? fallback}`)}>
          <Tabs.List>
            {can(p, "BROWSE_PROJECTS") && <Tabs.Tab value="issues">Issues</Tabs.Tab>}
            {can(p, "BROWSE_PROJECTS") && <Tabs.Tab value="boards">Boards</Tabs.Tab>}
            <Tabs.Tab value="overview">Overview</Tabs.Tab>
            <Tabs.Tab value="workflows">Workflows</Tabs.Tab>
            <Tabs.Tab value="components">Components</Tabs.Tab>
            <Tabs.Tab value="people">People</Tabs.Tab>
            {admin && <Tabs.Tab value="settings">Settings</Tabs.Tab>}
          </Tabs.List>
          <Tabs.Panel value="issues" pt="md">
            {active === "issues" && <IssuesTab project={p} />}
          </Tabs.Panel>
          <Tabs.Panel value="boards" pt="md">
            {active === "boards" && <BoardsTab project={p} />}
          </Tabs.Panel>
          <Tabs.Panel value="overview" pt="md">
            <OverviewTab project={p} />
          </Tabs.Panel>
          <Tabs.Panel value="workflows" pt="md">
            {active === "workflows" && <WorkflowsTab project={p} />}
          </Tabs.Panel>
          <Tabs.Panel value="components" pt="md">
            <ComponentsTab project={p} />
          </Tabs.Panel>
          <Tabs.Panel value="people" pt="md">
            <PeopleTab project={p} />
          </Tabs.Panel>
          {admin && (
            <Tabs.Panel value="settings" pt="md">
              <SettingsTab project={p} />
            </Tabs.Panel>
          )}
        </Tabs>
      </Stack>
    </Container>
  );
}
