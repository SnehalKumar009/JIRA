import {
  ActionIcon,
  Alert,
  Autocomplete,
  Badge,
  Button,
  Card,
  Group,
  SegmentedControl,
  SimpleGrid,
  Stack,
  Text,
} from "@mantine/core";
import { useDebouncedValue } from "@mantine/hooks";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { api } from "../../api";
import { UserPicker } from "../../components/UserPicker";
import { can, type Actor, type GroupRef, type Project, type RoleMembers } from "../../types";

export function PeopleTab({ project }: { project: Project }) {
  const queryClient = useQueryClient();
  const roles = useQuery({
    queryKey: ["roles", project.key],
    queryFn: () => api<RoleMembers[]>(`/api/v1/projects/${project.key}/roles`),
  });
  const editable = can(project, "ADMINISTER_PROJECTS") && !project.archived;
  const refresh = () => {
    queryClient.invalidateQueries({ queryKey: ["roles", project.key] });
    // Our own permissions may have changed too.
    queryClient.invalidateQueries({ queryKey: ["project"] });
  };
  const remove = useMutation({
    mutationFn: (actor: Actor) => api<void>(`/api/v1/projects/${project.key}/actors/${actor.id}`, { method: "DELETE" }),
    onSuccess: refresh,
  });

  return (
    <Stack>
      <Text size="sm" c="dimmed">
        Permissions are granted to roles, not people. Put users — or whole groups from your identity provider — into
        roles here.
      </Text>
      {roles.isError && <Alert color="red">{roles.error.message}</Alert>}
      {remove.isError && <Alert color="red">{remove.error.message}</Alert>}
      <SimpleGrid cols={{ base: 1, md: 3 }}>
        {roles.data?.map(({ role, actors }) => (
          <Card withBorder key={role.id}>
            <Stack gap="xs">
              <Text fw={600}>{role.name}</Text>
              <Text size="xs" c="dimmed">
                {role.description}
              </Text>
              {actors.length === 0 && (
                <Text size="sm" c="dimmed">
                  Nobody.
                </Text>
              )}
              {actors.map((actor) => (
                <Group key={actor.id} justify="space-between" wrap="nowrap">
                  {actor.user ? (
                    <Text size="sm">
                      {actor.user.displayName}{" "}
                      <Text span c="dimmed" size="xs">
                        {actor.user.username}
                        {!actor.user.active && " · deactivated"}
                      </Text>
                    </Text>
                  ) : (
                    <Group gap={6}>
                      <Badge variant="outline" size="sm">
                        group
                      </Badge>
                      <Text size="sm">{actor.group?.name}</Text>
                    </Group>
                  )}
                  {editable && (
                    <ActionIcon
                      variant="subtle"
                      color="red"
                      aria-label="Remove"
                      onClick={() => remove.mutate(actor)}
                    >
                      ✕
                    </ActionIcon>
                  )}
                </Group>
              ))}
              {editable && <AddActor projectKey={project.key} roleId={role.id} onAdded={refresh} />}
            </Stack>
          </Card>
        ))}
      </SimpleGrid>
    </Stack>
  );
}

function AddActor({ projectKey, roleId, onAdded }: { projectKey: string; roleId: string; onAdded: () => void }) {
  const [kind, setKind] = useState("user");
  const [userId, setUserId] = useState<string | null>(null);
  const [groupName, setGroupName] = useState("");
  const [debouncedGroup] = useDebouncedValue(groupName, 250);
  const groups = useQuery({
    queryKey: ["groups", debouncedGroup],
    queryFn: () => api<GroupRef[]>(`/api/v1/groups?q=${encodeURIComponent(debouncedGroup)}`),
    enabled: kind === "group",
  });
  const add = useMutation({
    mutationFn: () =>
      api<Actor>(`/api/v1/projects/${projectKey}/roles/${roleId}/actors`, {
        method: "POST",
        body: JSON.stringify(kind === "user" ? { userId } : { groupName }),
      }),
    onSuccess: () => {
      setUserId(null);
      setGroupName("");
      onAdded();
    },
  });

  return (
    <Stack gap={6} mt="xs">
      <SegmentedControl size="xs" value={kind} onChange={setKind} data={["user", "group"]} />
      {kind === "user" ? (
        <UserPicker label="User" value={userId} onChange={setUserId} />
      ) : (
        <Autocomplete
          label="Group"
          description="Exact name from the identity provider"
          value={groupName}
          onChange={setGroupName}
          data={groups.data?.map((group) => group.name) ?? []}
        />
      )}
      {add.isError && <Alert color="red">{add.error.message}</Alert>}
      <Button
        size="xs"
        variant="light"
        loading={add.isPending}
        disabled={kind === "user" ? !userId : !groupName.trim()}
        onClick={() => add.mutate()}
      >
        Add
      </Button>
    </Stack>
  );
}
