import { Alert, Button, Container, Grid, Group, Modal, NavLink, Stack, Text, TextInput, Title } from "@mantine/core";
import { useDisclosure } from "@mantine/hooks";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { useSearchParams } from "react-router";
import { api } from "../api";
import { JqlSearch } from "../components/JqlSearch";

type Filter = { id: string; name: string; jql: string; description: string | null; updatedAt: string };

/** Global search: JQL over every project you can browse, plus your saved (private) filters. */
export function SearchPage() {
  const [params, setParams] = useSearchParams();
  const jql = params.get("jql") ?? "assignee = currentUser() AND statusCategory != Done ORDER BY updated DESC";
  const filterId = params.get("filter");
  const queryClient = useQueryClient();
  const filters = useQuery({ queryKey: ["filters"], queryFn: () => api<Filter[]>("/api/v1/filters") });
  const selected = filters.data?.find((f) => f.id === filterId) ?? null;

  const run = (next: string, keepFilter = true) =>
    setParams((p) => {
      p.set("jql", next);
      if (!keepFilter) p.delete("filter");
      return p;
    });

  const [saveOpen, saveModal] = useDisclosure(false);
  const update = useMutation({
    mutationFn: () => api<Filter>(`/api/v1/filters/${selected!.id}`, {
      method: "PUT",
      body: JSON.stringify({ name: selected!.name, jql, description: selected!.description }),
    }),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ["filters"] }),
  });
  const remove = useMutation({
    mutationFn: (id: string) => api<void>(`/api/v1/filters/${id}`, { method: "DELETE" }),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ["filters"] });
      setParams((p) => (p.delete("filter"), p));
    },
  });

  return (
    <Container size="xl">
      <Grid gap="xl">
        <Grid.Col span={{ base: 12, md: 3 }}>
          <Stack gap="xs">
            <Text fw={600} size="sm">Saved filters</Text>
            <Text size="xs" c="dimmed">Private to you.</Text>
            {filters.data?.length === 0 && <Text size="sm" c="dimmed">None yet.</Text>}
            {filters.data?.map((f) => (
              <NavLink key={f.id} label={f.name} active={f.id === filterId}
                onClick={() => setParams({ jql: f.jql, filter: f.id })} />
            ))}
          </Stack>
        </Grid.Col>
        <Grid.Col span={{ base: 12, md: 9 }}>
          <Stack>
            <Title order={2}>{selected ? selected.name : "Search"}</Title>
            <JqlSearch
              jql={jql}
              onJqlChange={(next) => run(next)}
              toolbar={
                <Group gap="xs">
                  <Button size="xs" variant="light" onClick={saveModal.open}>Save as filter</Button>
                  {selected && selected.jql !== jql && (
                    <Button size="xs" variant="light" loading={update.isPending} onClick={() => update.mutate()}>
                      Update "{selected.name}"
                    </Button>
                  )}
                  {selected && (
                    <Button size="xs" variant="subtle" color="red" onClick={() => {
                      if (window.confirm(`Delete filter "${selected.name}"?`)) remove.mutate(selected.id);
                    }}>
                      Delete filter
                    </Button>
                  )}
                </Group>
              }
            />
            {(update.isError || remove.isError) && <Alert color="red">{(update.error ?? remove.error)?.message}</Alert>}
          </Stack>
        </Grid.Col>
      </Grid>
      <Modal opened={saveOpen} onClose={saveModal.close} title="Save filter">
        {saveOpen && <SaveFilter jql={jql} onSaved={(f) => {
          saveModal.close();
          queryClient.invalidateQueries({ queryKey: ["filters"] });
          setParams({ jql: f.jql, filter: f.id });
        }} />}
      </Modal>
    </Container>
  );
}

function SaveFilter({ jql, onSaved }: { jql: string; onSaved: (f: Filter) => void }) {
  const [name, setName] = useState("");
  const save = useMutation({
    mutationFn: () => api<Filter>("/api/v1/filters", { method: "POST", body: JSON.stringify({ name, jql }) }),
    onSuccess: onSaved,
  });
  return (
    <form onSubmit={(e) => {
      e.preventDefault();
      save.mutate();
    }}>
      <Stack>
        <TextInput label="Name" required maxLength={100} value={name} onChange={(e) => setName(e.currentTarget.value)} />
        <Text size="xs" c="dimmed" ff="monospace">{jql || "(every issue you can see)"}</Text>
        {save.isError && <Alert color="red">{save.error.message}</Alert>}
        <Group justify="flex-end">
          <Button type="submit" loading={save.isPending} disabled={!name.trim()}>Save</Button>
        </Group>
      </Stack>
    </form>
  );
}
