import type { Doc } from "./components/RichText";
import type { StatusCategory } from "./config";
import type { UserRef } from "./types";

// Shapes returned by the issue API (backend: dev.tracker.issue).

export type IssueTypeRef = { id: string; name: string; level: number };
export type StatusRef = { id: string; name: string; category: StatusCategory };
export type PriorityRef = { id: string; name: string; color: string };

export type IssueSummary = {
  key: string;
  issueType: IssueTypeRef;
  summary: string;
  status: StatusRef;
  priority: PriorityRef;
  assignee: UserRef | null;
  updatedAt: string;
};

export type AvailableTransition = {
  name: string;
  toStatusId: string;
  toStatusName: string;
  toCategory: StatusCategory;
  needsResolution: boolean;
  checks: string[];
};

export type Issue = {
  id: string;
  key: string;
  projectId: string;
  projectKey: string;
  projectName: string;
  issueType: IssueTypeRef;
  status: StatusRef;
  priority: PriorityRef;
  resolution: { id: string; name: string } | null;
  summary: string;
  description: Doc | null;
  assignee: UserRef | null;
  reporter: UserRef;
  parent: IssueSummary | null;
  children: IssueSummary[];
  labels: string[];
  components: { id: string; name: string }[];
  dueDate: string | null;
  storyPoints: number | null;
  createdAt: string;
  updatedAt: string;
  resolvedAt: string | null;
  version: number;
  can: { edit: boolean; assign: boolean; delete: boolean; comment: boolean; administer: boolean };
  transitions: AvailableTransition[];
};

export type Comment = {
  id: string;
  author: UserRef | null;
  body: Doc;
  createdAt: string;
  editedAt: string | null;
  version: number;
  canEdit: boolean;
  canDelete: boolean;
};

export type HistoryEntry = {
  id: string;
  action: "create" | "edit" | "transition" | "comment" | "delete" | "restore";
  author: UserRef | null;
  at: string;
  items: { field: string; fieldName: string; from: string | null; to: string | null }[];
};

export const dateTime = new Intl.DateTimeFormat(undefined, { dateStyle: "medium", timeStyle: "short" });
