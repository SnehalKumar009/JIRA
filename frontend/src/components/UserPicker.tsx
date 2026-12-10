import { Select } from "@mantine/core";
import { useDebouncedValue } from "@mantine/hooks";
import { useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { api } from "../api";
import type { UserRef } from "../types";

const label = (user: UserRef) => `${user.displayName} (${user.username})`;

/** Searches users on the server as you type. Only users who have signed in at least once exist here. */
export function UserPicker({
  label: fieldLabel,
  value,
  onChange,
  initial,
  required,
  clearable,
}: {
  label: string;
  value: string | null;
  onChange: (userId: string | null) => void;
  initial?: UserRef | null;
  required?: boolean;
  clearable?: boolean;
}) {
  const [search, setSearch] = useState("");
  const [debounced] = useDebouncedValue(search, 250);
  const users = useQuery({
    queryKey: ["users", debounced],
    queryFn: () => api<UserRef[]>(`/api/v1/users?q=${encodeURIComponent(debounced)}&limit=20`),
  });

  const options = new Map<string, string>();
  if (initial) {
    options.set(initial.id, label(initial));
  }
  users.data?.forEach((user) => options.set(user.id, label(user)));

  return (
    <Select
      label={fieldLabel}
      placeholder="Type a name"
      searchable
      required={required}
      clearable={clearable}
      data={[...options].map(([id, text]) => ({ value: id, label: text }))}
      value={value}
      onChange={onChange}
      onSearchChange={setSearch}
      nothingFoundMessage={users.isFetching ? "Searching…" : "No matching user — have they signed in yet?"}
      filter={({ options: items }) => items}
    />
  );
}
