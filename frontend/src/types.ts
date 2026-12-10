// Shapes returned by the API (backend records of the same names).

export type UserRef = { id: string; username: string; displayName: string; active: boolean };
export type GroupRef = { id: string; name: string };

export type Permission =
  | "BROWSE_PROJECTS"
  | "ADMINISTER_PROJECTS"
  | "CREATE_ISSUES"
  | "EDIT_ISSUES"
  | "DELETE_ISSUES"
  | "TRANSITION_ISSUES"
  | "ASSIGN_ISSUES"
  | "ASSIGNABLE_USER"
  | "ADD_COMMENTS"
  | "EDIT_OWN_COMMENTS"
  | "EDIT_ALL_COMMENTS"
  | "DELETE_OWN_COMMENTS"
  | "DELETE_ALL_COMMENTS";

export type Project = {
  id: string;
  key: string;
  formerKeys: string[];
  name: string;
  description: string | null;
  type: "software" | "business";
  lead: UserRef | null;
  archived: boolean;
  createdAt: string;
  updatedAt: string;
  version: number;
  myPermissions: Permission[];
};

export type Component = { id: string; name: string; description: string | null; lead: UserRef | null };

export type ProjectRole = { id: string; name: string; description: string };
export type Actor = { id: string; roleId: string; user: UserRef | null; group: GroupRef | null };
export type RoleMembers = { role: ProjectRole; actors: Actor[] };

export const can = (project: Project, permission: Permission) => project.myPermissions.includes(permission);
