// Copyright 2026 Daniil Antoshin
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
//     http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

import { relativeTime } from "./relative-time";
import type { connect, Stats } from "./inbox-api";

export type Detail = Awaited<ReturnType<Awaited<ReturnType<typeof connect>>["detail"]>>;

const paths = {
  commit: "M2 12h5m10 0h5M17 12a5 5 0 1 1-10 0 5 5 0 1 1 10 0",
  review: "M3 5h18v14H3z M3 13h5l2 3h4l2-3h5",
  mine: "M16 8a4 4 0 1 1-8 0 4 4 0 0 1 8 0 M4 21a8 7 0 0 1 16 0",
  folder: "M3 6V4h7l3 3h8v13H3z M3 10h18",
  history: "M3 5v5h5 M3 10a9 9 0 1 1 1 7 M12 7v5l3 2",
  branch:
    "M7 8v8 M7 8a2.5 2.5 0 1 0 0-5 2.5 2.5 0 0 0 0 5 M7 21a2.5 2.5 0 1 0 0-5 2.5 2.5 0 0 0 0 5 M17 21a2.5 2.5 0 1 0 0-5 2.5 2.5 0 0 0 0 5 M17 16V9q0-4-5-4m3-3-3 3 3 3",
  diff: "M3 3h18v18H3z M9 9h6 M12 6v6 M9 16h6",
  chat: "M3 4h18v13H9l-5 4v-4H3z M7 9h10 M7 12h6",
  search: "M16 16l5 5 M18 10.5a7.5 7.5 0 1 1-15 0 7.5 7.5 0 1 1 15 0",
  external: "M13 4h7v7 M20 4 10 14 M10 5H4v15h15v-6",
  file: "M5 3h9l5 5v13H5z M14 3v6h5 M9 13h6 M9 16h5",
  expand: "M4 10V4h6 M14 4h6v6 M20 14v6h-6 M10 20H4v-6",
};
export function Icon(props: { name: keyof typeof paths }) {
  return (
    <svg
      aria-hidden="true"
      width="17"
      height="17"
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      stroke-width="1.75"
      stroke-linecap="round"
      stroke-linejoin="round"
    >
      <path d={paths[props.name]} />
    </svg>
  );
}
export function Avatar(props: { name?: string }) {
  const initials = () =>
    props.name
      ?.split(/[._-]/)
      .slice(0, 2)
      .map((p) => p.charAt(0))
      .join("")
      .toUpperCase() || "?";
  return (
    <span
      aria-hidden="true"
      class="avatar"
      style={{ "--h": String(((props.name?.charCodeAt(0) || 0) * 29) % 220) }}
    >
      {initials()}
    </span>
  );
}
export function Age(props: { date?: string }) {
  const date = props.date ?? "";
  const stamp = Date.parse(date);
  if (!Number.isFinite(stamp)) return null;
  return <time title={new Date(stamp).toLocaleString("en")}>{relativeTime(date)}</time>;
}
export function Counts(props: { n: Stats }) {
  return (
    <span class="counts">
      <span>+{props.n.additions}</span>
      <span>−{props.n.deletions}</span>
    </span>
  );
}
export function PipelineStatus(props: { status: string }) {
  const titles: Record<string, string> = {
    success: "Passed",
    failed: "Error",
    running: "Running",
    pending: "Queued",
    canceled: "Canceled",
    manual: "Manual",
    skipped: "Skipped",
  };
  return (
    <span class="ci" data-state={props.status}>
      <i />
      {titles[props.status] ?? props.status}
    </span>
  );
}
