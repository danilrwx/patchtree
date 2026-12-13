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

// Reactive UI state shared between the (still imperative) content script and
// the Solid islands. content.js seeds these; the islands render from them.
import { createSignal, createMemo } from "solid-js";
import { createStore, reconcile } from "solid-js/store";
import type { Range } from "./diff";

export type FileStatus = "added" | "deleted" | "renamed" | "modified";

export interface TreeFile {
  path: string;
  adds: number;
  dels: number;
  status: FileStatus;
  // scroll the file's section into view
  select: () => void;
  // scroll to the file's first open thread (falls back to the section)
  selectComment: () => void;
  // combined old+new text, lowercased, for the content filter
  textLower: () => string;
  // same effect as the file header's Viewed box: folds the section and persists
  markViewed: (value: boolean) => void;
}

export const [treeFiles, setTreeFiles] = createSignal<TreeFile[]>([]);
export const [filter, setFilter] = createSignal("");

// path of the file the viewport is currently centered on — the tree highlights
// it and scrolls to follow (set by the scroll-spy in content.ts)
export const [activeFile, setActiveFile] = createSignal("");

// file-type / status filters driven by the funnel menu: extensions toggled off
// live in hiddenExts (ext → true), plus per-status show flags
export const [hiddenExts, setHiddenExts] = createStore<Record<string, boolean>>({});
export const [onlyChanged,setOnlyChanged] = createSignal(false);
export const [changedFiles,setChangedFiles] = createSignal(new Set<string>());
export const [showViewed, setShowViewed] = createSignal(true);
export const [showDeleted, setShowDeleted] = createSignal(true);

// filename extension key used by the tree + funnel (".png", "dotfile", "(none)")
export function extOf(path: string): string {
  const name = path.split("/").pop() ?? path;
  const i = name.lastIndexOf(".");
  if (i <= 0) return name.startsWith(".") ? "dotfile" : "(none)";
  return name.slice(i);
}
export const [viewMode, setViewMode] = createSignal<"unified" | "split">("unified");
// true while at least one file section is unfolded; drives the smart
// collapse/expand-all toggle in the toolbar
export const [anyExpanded, setAnyExpanded] = createSignal(true);
// Expanding hidden lines and the full-file view fetch source from the host, so
// they only make sense with a GitHub/GitLab provider — off for local patches.
export const [canExpand, setCanExpand] = createSignal(false);
export const [viewedDone, setViewedDone] = createSignal(0);
export const [viewedTotal, setViewedTotal] = createSignal(0);

// appearance settings (mirrors the persisted `settings` object) and the theme
// picker options; the gear <Settings> renders from these, the theme gallery
// updates them
export const [settings, setSettings] = createStore<Record<string, any>>({});
export const [themeOptions, setThemeOptions] = createSignal<SelectOptionLike[]>([]);
export interface SelectOptionLike {
  value: string | number;
  label: string;
}
export const [viewed, setViewed] = createStore<Record<string, boolean>>({});
export const [counts, setCounts] = createStore<Record<string, number>>({});

// syntax highlight ranges per (path, side, row); the diff cells render from here
export const [highlights, setHighlights] = createStore<Record<string, Range[]>>({});
export const hlKey = (path: string, side: string, row: number) => `${path}\n${side}\n${row}`;

// expander state: fetched context lines, their highlight, full/error flags
export interface CtxLine {
  o: number;
  n: number;
  text: string;
}
export const [ctxLines, setCtxLines] = createStore<Record<string, CtxLine[]>>({});
export const [ctxHl, setCtxHl] = createStore<Record<string, Range[]>>({});
export const [gapFull, setGapFull] = createStore<Record<string, boolean>>({});
export const [gapErr, setGapErr] = createStore<Record<string, string>>({});
export const ctxKey = (gapId: string, row: number) => `${gapId}\n${row}`;

// ---- review threads: populated by review.js, anchored + rendered by <DiffFile> ----
export interface ReviewNote {
  id: unknown;
  kind: string;
  author: string;
  authorId: unknown;
  createdAt: string;
  body: string;
  resolved: boolean;
  suggestions?: unknown[];
}
export interface ReviewThreadPos {
  path: string;
  oldPath: string;
  side: string;
  oldLine: number | null;
  newLine: number | null;
  // first line of a multi-line comment (GitHub); a suggestion then replaces
  // startLine..newLine even though its fence carries no range. null when single-line
  startLine?: number | null;
}
export interface ReviewThread {
  id: unknown;
  general: boolean;
  resolvable: boolean;
  resolved: boolean;
  replyToId?: unknown;
  pending?: boolean; // an unsubmitted draft note
  pos: ReviewThreadPos | null;
  notes: ReviewNote[];
}

export const [reviewThreads, setReviewThreads] = createSignal<ReviewThread[]>([]);

// a ```suggestion``` block (or a plain markdown run) split out of a note body
export interface SugPart {
  sug?: string;
  md?: string;
  minus: number;
  plus: number;
}

// review-layer actions, implemented by review.ts and consumed by the thread
// components — a store signal instead of a window bridge now that everything
// bundles together
export interface ReviewApi {
  react: import("./types").ReactTo;
  localDraft: (id: string) => { read(): string; write(body: string): void; restore(): string };
  me: { id: unknown; name: string } | null;
  token: boolean;
  can: { resolve?: boolean; applySuggestion?: boolean; drafts?: boolean };
  // suggestion block syntax differs: GitHub uses a plain ```suggestion fence
  // (multi-line comes from the comment's line range), GitLab uses ```suggestion:-N+0
  suggestionSyntax: "github" | "gitlab";
  renderMarkdown: (t: string) => Promise<string>;
  status: (m: string, isError?: boolean) => void;
  reply: (t: ReviewThread, body: string) => Promise<void>;
  draftReply: (t: ReviewThread, body: string) => Promise<void>;
  resolve: (t: ReviewThread, value: boolean) => Promise<void>;
  editNote: (t: ReviewThread, n: ReviewNote, body: string) => Promise<void>;
  deleteNote: (t: ReviewThread, n: ReviewNote) => Promise<void>;
  discardDraft: (t: ReviewThread) => Promise<void>;
  submitComment: (pos: Composing, body: string) => Promise<void>;
  draftComment: (pos: Composing, body: string) => Promise<void>;
  applySuggestion: (t: ReviewThread, part: SugPart, line: number, meta: unknown) => Promise<void>;
  dismissSuggestion: (t: ReviewThread) => Promise<void>;
}
export const [reviewApi, setReviewApi] = createSignal<ReviewApi | null>(null);

// new-side line text by line number, per path — lets <Suggestion> show the
// lines a ```suggestion``` block replaces without reading them back from the DOM
export const [fileLines, setFileLines] = createSignal<Record<string, Record<number, string>>>({});

// an open new-comment form over a line range [startLine, endLine] on one side;
// <DiffFile> renders the form after endLine and marks the rows in between
export interface Composing {
  path: string;
  oldPath: string;
  side: string;
  startLine: number;
  endLine: number;
  desc: unknown;
}
export const [composing, setComposing] = createSignal<Composing | null>(null);

// is a diff row on (side, line) inside the open comment range?
export const inComposeRange = (path: string, side: string, line: number | null): boolean => {
  const c = composing();
  return (
    !!c &&
    line != null &&
    c.path === path &&
    c.side === side &&
    line >= c.startLine &&
    line <= c.endLine
  );
};

// a thread anchors to the diff row that shows its side's line number
export const anchorKey = (path: string, side: string, line: number | null) =>
  `${path} ${side === "old" ? "o" : "n"}${line}`;

// map of anchor key → threads on that row, rebuilt only when the thread list changes
export const threadIndex = createMemo(() => {
  const m = new Map<string, ReviewThread[]>();
  for (const t of reviewThreads()) {
    if (!t.pos) continue;
    const k = anchorKey(t.pos.path, t.pos.side, t.pos.side === "old" ? t.pos.oldLine : t.pos.newLine);
    const arr = m.get(k);
    if (arr) arr.push(t);
    else m.set(k, [t]);
  }
  return m;
});

// clear per-diff state before rendering a new diff (e.g. a commit filter change)
export function resetDiffState(): void {
  setHighlights(reconcile({}));
  setCtxLines(reconcile({}));
  setCtxHl(reconcile({}));
  setGapFull(reconcile({}));
  setGapErr(reconcile({}));
  setReviewThreads([]);
  setComposing(null);
  setFileLines({});
}
