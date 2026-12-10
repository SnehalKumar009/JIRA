import { Badge, Group, Stack, Table, Text } from "@mantine/core";
import { categoryColor, describeRule, useFields, useStatuses, type WorkflowDefinition } from "../config";

/** A workflow version: its statuses in order, and every transition with its rules. */
export function WorkflowView({ definition }: { definition: WorkflowDefinition }) {
  const statuses = useStatuses();
  const fields = useFields();
  const status = (id: string) => statuses.data?.find((s) => s.id === id);
  const statusBadge = (id: string) => {
    const s = status(id);
    return (
      <Badge key={id} color={s ? categoryColor[s.category] : "gray"} variant="light">
        {s?.name ?? "…"}
      </Badge>
    );
  };

  return (
    <Stack gap="sm">
      <Group gap={6}>
        <Text size="sm" fw={500}>
          Statuses:
        </Text>
        {definition.statuses.map((id) => (
          <Group key={id} gap={4}>
            {statusBadge(id)}
            {id === definition.initialStatusId && (
              <Text size="xs" c="dimmed">
                (start)
              </Text>
            )}
          </Group>
        ))}
      </Group>
      <Table striped withTableBorder>
        <Table.Thead>
          <Table.Tr>
            <Table.Th>Transition</Table.Th>
            <Table.Th>From</Table.Th>
            <Table.Th>To</Table.Th>
            <Table.Th>Who may use it</Table.Th>
            <Table.Th>Checks</Table.Th>
          </Table.Tr>
        </Table.Thead>
        <Table.Tbody>
          {definition.transitions.map((t) => (
            <Table.Tr key={t.name}>
              <Table.Td>{t.name}</Table.Td>
              <Table.Td>
                {t.fromAny ? (
                  <Text size="sm" c="dimmed">
                    any status
                  </Text>
                ) : (
                  <Group gap={4}>{t.from.map(statusBadge)}</Group>
                )}
              </Table.Td>
              <Table.Td>{statusBadge(t.to)}</Table.Td>
              <Table.Td>
                {t.conditions.length === 0 ? (
                  <Text size="sm" c="dimmed">
                    anyone who can transition
                  </Text>
                ) : (
                  t.conditions.map((r, i) => (
                    <Badge key={i} color="grape" variant="outline" mr={4}>
                      {describeRule(r, fields.data)}
                    </Badge>
                  ))
                )}
              </Table.Td>
              <Table.Td>
                {t.validators.length === 0 ? (
                  <Text size="sm" c="dimmed">
                    —
                  </Text>
                ) : (
                  t.validators.map((r, i) => (
                    <Badge key={i} color="orange" variant="outline" mr={4}>
                      {describeRule(r, fields.data)}
                    </Badge>
                  ))
                )}
              </Table.Td>
            </Table.Tr>
          ))}
        </Table.Tbody>
      </Table>
    </Stack>
  );
}
