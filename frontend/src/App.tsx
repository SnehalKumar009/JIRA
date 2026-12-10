import { Alert, AppShell, Center, Loader } from "@mantine/core";
import { Navigate, Route, Routes } from "react-router";
import { useMe } from "./auth";
import { Header } from "./Header";
import { ConfigPage } from "./pages/admin/ConfigPage";
import { WorkflowPage } from "./pages/admin/WorkflowPage";
import { HomePage } from "./pages/HomePage";
import { IssuePage } from "./pages/IssuePage";
import { ProjectPage } from "./pages/project/ProjectPage";
import { ProjectsPage } from "./pages/ProjectsPage";
import { SearchPage } from "./pages/SearchPage";
import { SignInPage } from "./pages/SignInPage";
import { TokensPage } from "./pages/TokensPage";
import { BoardPage } from "./pages/board/BoardPage";
import { BoardSettingsPage } from "./pages/board/BoardSettingsPage";

export function App() {
  const me = useMe();

  if (me.isPending) {
    return (
      <Center h="100vh">
        <Loader />
      </Center>
    );
  }
  if (me.isError) {
    return (
      <Center h="100vh" p="md">
        <Alert color="red" title="Tracker is unavailable">
          {me.error.message}
        </Alert>
      </Center>
    );
  }
  if (me.data === null) {
    return <SignInPage />;
  }

  // Routes here must also be listed in the backend's SpaController.
  return (
    <AppShell header={{ height: 56 }} padding="md">
      <AppShell.Header>
        <Header me={me.data} />
      </AppShell.Header>
      <AppShell.Main>
        <Routes>
          <Route path="/" element={<HomePage me={me.data} />} />
          <Route path="/projects" element={<ProjectsPage me={me.data} />} />
          <Route path="/projects/:key" element={<ProjectPage />} />
          <Route path="/projects/:key/:tab" element={<ProjectPage />} />
          <Route path="/issues/:key" element={<IssuePage />} />
          <Route path="/search" element={<SearchPage />} />
          <Route path="/boards/:id" element={<BoardPage />} />
          <Route path="/boards/:id/settings" element={<BoardSettingsPage />} />
          <Route path="/settings/tokens" element={<TokensPage me={me.data} />} />
          {me.data.admin && <Route path="/admin/config" element={<ConfigPage />} />}
          {me.data.admin && <Route path="/admin/config/workflows/:id" element={<WorkflowPage />} />}
          {me.data.admin && <Route path="/admin/config/:tab" element={<ConfigPage />} />}
          <Route path="*" element={<Navigate to="/" replace />} />
        </Routes>
      </AppShell.Main>
    </AppShell>
  );
}
