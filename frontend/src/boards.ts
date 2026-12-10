import { useQuery } from "@tanstack/react-query";
import { api } from "./api";
import type { StatusCategory } from "./config";
import type { UserRef } from "./types";

// Shapes returned by the board API (backend: dev.tracker.board, dev.tracker.issue.BoardCards).

export type Swimlanes = "none" | "assignee" | "epic";
export type BoardSummary = { id: string; name: string };
export type BoardColumn = { id: string; name: string; statusIds: string[]; wipMin: number | null; wipMax: number | null };
export type QuickFilter = { id: string; name: string; jql: string };
export type Board = {
  id: string;
  projectId: string;
  projectKey: string;
  name: string;
  jql: string;
  swimlanes: Swimlanes;
  columns: BoardColumn[];
  quickFilters: QuickFilter[];
  version: number;
  canConfigure: boolean;
  unmappedStatuses: { id: string; name: string; category: StatusCategory }[];
};

export type Card = {
  key: string;
  summary: string;
  issueType: string;
  issueTypeLevel: number;
  statusId: string;
  priority: string;
  priorityColor: string;
  assignee: UserRef | null;
  epic: { key: string; summary: string } | null;
  labels: string[];
  version: number;
};
export type ColumnCards = { columnId: string; total: number; cards: Card[] };

/** A transition out of the card's status, and whether the viewer may use it (GET /issues/{key}/moves). */
export type Move = {
  name: string;
  toStatusId: string;
  toStatusName: string;
  needsResolution: boolean;
  checks: string[];
  allowed: boolean;
  reason: string | null;
};

export const useBoard = (id: string) =>
  useQuery({ queryKey: ["board", id], queryFn: () => api<Board>(`/api/v1/boards/${id}`) });

export const useProjectBoards = (projectKey: string) =>
  useQuery({
    queryKey: ["boards", projectKey],
    queryFn: () => api<BoardSummary[]>(`/api/v1/projects/${encodeURIComponent(projectKey)}/boards`),
  });

export const cardsKey = (boardId: string, quickFilters: string[]) => ["board-cards", boardId, [...quickFilters].sort()];

/** WIP state of a column: below its minimum, over its maximum, or fine. */
export function wip(column: BoardColumn, count: number): "under" | "over" | null {
  if (column.wipMax !== null && count > column.wipMax) return "over";
  if (column.wipMin !== null && count < column.wipMin) return "under";
  return null;
}
