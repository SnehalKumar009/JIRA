import { Badge, ColorSwatch, Group, Text } from "@mantine/core";
import { categoryColor } from "../config";
import type { PriorityRef, StatusRef } from "../issues";

export const StatusBadge = ({ status }: { status: StatusRef }) => (
  <Badge color={categoryColor[status.category]} variant="light">
    {status.name}
  </Badge>
);

export const PriorityLabel = ({ priority }: { priority: PriorityRef }) => (
  <Group gap={6} wrap="nowrap">
    <ColorSwatch color={priority.color} size={10} />
    <Text size="sm">{priority.name}</Text>
  </Group>
);
