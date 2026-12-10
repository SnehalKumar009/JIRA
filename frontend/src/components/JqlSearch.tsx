import {
  Alert,
  Anchor,
  Badge,
  Button,
  Code,
  Group,
  Popover,
  Stack,
  Table,
  Text,
  Textarea,
} from "@mantine/core";
import { useInfiniteQuery } from "@tanstack/react-query";
import { useEffect, useState } from "react";
import { Link } from "react-router";
import { ApiError, api } from "../api";
import { dateTime, type IssueSummary } from "../issues";
import { PriorityLabel, StatusBadge } from "./IssueBadges";

type SearchResult = { issues: IssueSummary[]; total: number | null; nextCursor: string | null };
type JqlProblem = { detail: string; line?: number; column?: number };

/** Runs JQL against /api/v1/search, shows results with cursor paging, and points at errors. */
export function JqlSearch({
  jql,
  onJqlChange,
  toolbar,
}: {
  /** The query that is (or should be) running. */
  jql: string;
  onJqlChange: (jql: string) => void;
  toolbar?: React.ReactNode;
}) {
  const [draft, setDraft] = useState(jql);
  useEffect(() => setDraft(jql), [jql]);

  const results = useInfiniteQuery({
    queryKey: ["search", jql],
    queryFn: ({ pageParam }) =>
      api<SearchResult>(`/api/v1/search?limit=50&jql=${encodeURIComponent(jql)}${pageParam ? `&cursor=${pageParam}` : ""}`),
    initialPageParam: null as string | null,
    getNextPageParam: (last) => last.nextCursor,
    retry: false,
  });
  const issues = results.data?.pages.flatMap((p) => p.issues) ?? [];
  const total = results.data?.pages[0]?.total;
  const run = () => onJqlChange(draft.trim());

  return (
    <Stack>
      <Group align="flex-start" wrap="nowrap">
        <Textarea
          style={{ flex: 1 }}
          ff="monospace"
          autosize
          minRows={1}
          maxRows={6}
          placeholder="project = WEB AND assignee = currentUser() ORDER BY priority DESC"
          value={draft}
          onChange={(e) => setDraft(e.currentTarget.value)}
          onKeyDown={(e) => {
            if (e.key === "Enter" && !e.shiftKey) {
              e.preventDefault();
              run();
            }
          }}
          aria-label="JQL query"
        />
        <Button onClick={run}>Search</Button>
        <JqlHelp />
      </Group>
      {toolbar}

      {results.isError && <JqlError error={results.error} jql={jql} />}

      {results.isSuccess && (
        <Text size="sm" c="dimmed">
          {total === 1 ? "1 issue" : `${total ?? issues.length} issues`}
        </Text>
      )}
      <Table striped highlightOnHover>
        <Table.Thead>
          <Table.Tr>
            <Table.Th>Key</Table.Th>
            <Table.Th>Type</Table.Th>
            <Table.Th>Summary</Table.Th>
            <Table.Th>Status</Table.Th>
            <Table.Th>Priority</Table.Th>
            <Table.Th>Assignee</Table.Th>
            <Table.Th>Updated</Table.Th>
          </Table.Tr>
        </Table.Thead>
        <Table.Tbody>
          {issues.map((issue) => (
            <Table.Tr key={issue.key}>
              <Table.Td>
                <Anchor component={Link} to={`/issues/${issue.key}`} size="sm">
                  {issue.key}
                </Anchor>
              </Table.Td>
              <Table.Td>
                <Badge variant="outline" size="sm">
                  {issue.issueType.name}
                </Badge>
              </Table.Td>
              <Table.Td>{issue.summary}</Table.Td>
              <Table.Td>
                <StatusBadge status={issue.status} />
              </Table.Td>
              <Table.Td>
                <PriorityLabel priority={issue.priority} />
              </Table.Td>
              <Table.Td>{issue.assignee?.displayName ?? <Text c="dimmed" size="sm">Unassigned</Text>}</Table.Td>
              <Table.Td>
                <Text size="xs">{dateTime.format(new Date(issue.updatedAt))}</Text>
              </Table.Td>
            </Table.Tr>
          ))}
        </Table.Tbody>
      </Table>
      {results.hasNextPage && (
        <Button variant="subtle" loading={results.isFetchingNextPage} onClick={() => results.fetchNextPage()}>
          Load more
        </Button>
      )}
    </Stack>
  );
}

/** Shows the server's message and, for JQL errors, the query with a caret under the problem. */
function JqlError({ error, jql }: { error: Error; jql: string }) {
  const problem = error instanceof ApiError ? (error.problem as JqlProblem | undefined) : undefined;
  const lines = jql.split("\n");
  const line = problem?.line ? lines[problem.line - 1] : undefined;
  return (
    <Alert color="red" title="Can't run this query">
      <Stack gap="xs">
        <Text size="sm">{error.message}</Text>
        {line !== undefined && problem?.column && (
          <Code block>
            {line}
            {"\n"}
            {" ".repeat(problem.column - 1)}^
          </Code>
        )}
      </Stack>
    </Alert>
  );
}

function JqlHelp() {
  return (
    <Popover width={420} position="bottom-end" withArrow>
      <Popover.Target>
        <Button variant="subtle">Help</Button>
      </Popover.Target>
      <Popover.Dropdown>
        <Stack gap={6}>
          <Text size="sm" fw={600}>JQL (P0)</Text>
          <Text size="xs">
            <Code>field = value</Code> <Code>!=</Code> <Code>IN (a, b)</Code> <Code>NOT IN</Code> <Code>IS EMPTY</Code>{" "}
            <Code>IS NOT EMPTY</Code>, joined with <Code>AND</Code> / <Code>OR</Code> and parentheses; then{" "}
            <Code>ORDER BY field [ASC|DESC]</Code>.
          </Text>
          <Text size="xs">
            Fields: project, key, issuetype (type), status, statusCategory, priority, resolution, assignee, reporter,
            labels, component, parent. Sort also by created, updated, resolved, duedate, storypoints, summary.
          </Text>
          <Text size="xs">
            Values with spaces need quotes: <Code>status = "In Progress"</Code>. People by username, or{" "}
            <Code>currentUser()</Code>.
          </Text>
          <Text size="xs" c="dimmed">
            Empty query: every issue you can see, newest first. You only ever see issues in projects you can browse.
          </Text>
        </Stack>
      </Popover.Dropdown>
    </Popover>
  );
}
