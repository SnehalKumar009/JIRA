import { useQuery } from "@tanstack/react-query";
import { api } from "./api";

// Configuration shapes (backend: dev.tracker.config).

export type StatusCategory = "TODO" | "IN_PROGRESS" | "DONE";
export type Status = { id: string; name: string; description: string | null; category: StatusCategory; retired: boolean };
export type IssueType = { id: string; name: string; description: string | null; level: number; retired: boolean };
export type Priority = {
  id: string;
  name: string;
  description: string | null;
  color: string;
  position: number;
  isDefault: boolean;
  retired: boolean;
};
export type Resolution = { id: string; name: string; description: string | null; position: number; retired: boolean };
export type Field = { key: string; name: string; kind: string; valueType: string; settable: boolean; description: string | null };

export type Rule = Record<string, string> & { type: string };
export type Transition = {
  name: string;
  from: string[];
  fromAny: boolean;
  to: string;
  conditions: Rule[];
  validators: Rule[];
};
export type WorkflowDefinition = { statuses: string[]; initialStatusId: string; transitions: Transition[] };

export type SchemeRef = { id: string; name: string };
export type LiveWorkflow = { id: string; name: string; version: number; definition: WorkflowDefinition };
export type ProjectConfig = {
  issueTypeScheme: SchemeRef;
  workflowScheme: SchemeRef;
  issueTypes: { issueType: IssueType; isDefault: boolean; workflow: LiveWorkflow }[];
};

export const categoryColor: Record<StatusCategory, string> = { TODO: "gray", IN_PROGRESS: "blue", DONE: "green" };

export const levelLabel = (level: number) => (level === 1 ? "Epic level" : level === -1 ? "Sub-task level" : "Standard");

// The three P0 project roles have fixed IDs (V6 migration).
const roleNames: Record<string, string> = {
  "00000000-0000-0000-0000-00000000a001": "Administrator",
  "00000000-0000-0000-0000-00000000a002": "Member",
  "00000000-0000-0000-0000-00000000a003": "Viewer",
};

/** A rule as a short sentence, e.g. "Requires Assignee". */
export function describeRule(rule: Rule, fields: Field[] | undefined): string {
  switch (rule.type) {
    case "assignee_only":
      return "Only the assignee";
    case "reporter_only":
      return "Only the reporter";
    case "not_assignee":
      return "Not the assignee";
    case "in_role":
      return `Role: ${roleNames[rule.roleId ?? ""] ?? rule.roleId}`;
    case "in_group":
      return `Group: ${rule.group}`;
    case "field_required":
      return `Requires ${fields?.find((f) => f.key === rule.field)?.name ?? rule.field}`;
    default:
      return rule.type;
  }
}

const catalogue = <T,>(path: string) => () =>
  useQuery({ queryKey: ["config", path], queryFn: () => api<T[]>(`/api/v1/config/${path}?includeRetired=true`) });

export const useStatuses = catalogue<Status>("statuses");
export const useIssueTypes = catalogue<IssueType>("issue-types");
export const usePriorities = catalogue<Priority>("priorities");
export const useResolutions = catalogue<Resolution>("resolutions");
export const useFields = () =>
  useQuery({ queryKey: ["config", "fields"], queryFn: () => api<Field[]>("/api/v1/config/fields") });
