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

"use strict";

import { resolveLang, buildFileModel, type Gap } from "./diff";
import { render } from "solid-js/web";
import { batch } from "solid-js";
import { DiffFile } from "./components/DiffFile";
import {
  setViewed, setChangedFiles, changedFiles,
  viewed,
  settings,
  setHighlights,
  hlKey,
  setCtxLines,
  ctxLines,
  setCtxHl,
  setGapFull,
  setGapErr,
  ctxKey,
  type FileStatus,
} from "./store";
import type { Provider } from "./types";

// Highlighting is skipped for sides bigger than this to keep the page responsive.
const MAX_HIGHLIGHT_CHARS = 300 * 1024;

// Every file's rows are in the DOM from the start (no lazy mounting) so scroll
// and jump-to-thread are exact. Only syntax highlighting stays lazy — it just
// colours existing rows, so it never affects layout or scroll position.
const highlightSetters = new WeakMap<Element, () => void>();
const highlightObserver = new IntersectionObserver(
  (entries) => {
    for (const e of entries)
      if (e.isIntersecting) {
        highlightSetters.get(e.target)?.();
        highlightObserver.unobserve(e.target);
      }
  },
  { rootMargin: "1500px 0px" }
);

// Fetch the hidden lines a gap hides and publish them (plus their highlight)
// to the store; <DiffFile> renders the context rows and hides the now-redundant
// following hunk header when the gap is fully filled.
const expandingGaps = new WeakMap<Gap, Promise<void>>();
type ContextFile = { path: string; lang: string | null; section: HTMLElement };

async function loadGap(provider: Provider | null, view: ContextFile, gap: Gap) {
  try {
    if (!provider?.fetchFile) throw new Error("file contents unavailable here");
    const lines = await provider.fetchFile(view.path);
    if (!view.section.isConnected) return;
    const to = Math.min(gap.newTo, lines.length);
    const arr: { o: number; n: number; text: string }[] = [];
    for (let n = gap.newFrom; n <= to; n++) {
      const o = gap.oldFrom + (n - gap.newFrom);
      arr.push({ o, n, text: lines[n - 1] ?? "" });
    }
    setCtxLines(gap.id, arr);
    // a fully expanded inter-hunk gap makes the following @@ header redundant
    if (to === gap.newTo) setGapFull(gap.id, true);
    if (view.lang && arr.length) {
      const resp: any = await chrome.runtime
        .sendMessage({ type: "highlight", lang: view.lang, text: arr.map((c) => c.text).join("\n") })
        .catch(() => null);
      if (view.section.isConnected && resp?.rows)
        for (const [row, ranges] of Object.entries(resp.rows)) setCtxHl(ctxKey(gap.id, +row), ranges as any);
    }
  } catch (e: any) {
    if (view.section.isConnected) setGapErr(gap.id, e.message);
  }
}

function expandGap(provider: Provider | null, view: ContextFile, gap: Gap) {
  if (ctxLines[gap.id]) return Promise.resolve();
  let expanding = expandingGaps.get(gap);
  if (!expanding) {
    expanding = loadGap(provider, view, gap).finally(() => expandingGaps.delete(gap));
    expandingGaps.set(gap, expanding);
  }
  return expanding;
}

const GENERATED_RE =
  /(^|\/)(go\.sum|package-lock\.json|yarn\.lock|pnpm-lock\.yaml|Cargo\.lock|composer\.lock|Gemfile\.lock|poetry\.lock)$|\.pb\.go$|zz_generated|\.generated\.|\.min\.(js|css)$|\.map$|(^|\/)vendor\//;

interface FileProgress {
  isViewed(path: string): boolean;
  mark(path: string, checked: boolean): void;
}

export function buildFileView(file: import("./diff").DiffFile, provider: Provider | null, progress: FileProgress) {
  const section = document.createElement("section");
  section.className = "pt-file";

  const path = file.newPath || file.oldPath || "(unknown)";
  section.dataset.path = path;
  let adds = 0;
  let dels = 0;
  for (const h of file.hunks)
    for (const l of h.lines) {
      if (l.t === "+") adds++;
      else if (l.t === "-") dels++;
    }

  const generated = GENERATED_RE.test(path);
  const model = buildFileModel(file);
  if (model.full) section.classList.add("pt-full");

  const status: FileStatus = file.isDeleted
    ? "deleted"
    : file.isNew
      ? "added"
      : file.isRenamed
        ? "renamed"
        : "modified";

  const view = {
    section,
    path,
    adds,
    dels,
    status,
    texts: { old: model.oldText, new: model.newText },
    lang: resolveLang(path, `${model.newText}\n${model.oldText}`),
    markViewed: (checked: boolean) => markViewed(checked),
    revealLine: async (line: number) => {
      const findRow = () => [...section.querySelectorAll<HTMLTableRowElement>(`tr[data-new="${line}"]`)]
        .find((row) => row.getClientRects().length > 0);
      const visible = findRow();
      if (visible) return visible;
      section.classList.remove("pt-exp-hide");
      const gap = gaps.find((item) => item.newFrom <= line && line <= item.newTo);
      if (gap) await expandGap(provider, view, gap);
      return findRow();
    },
  };

  const setFolded = (f: boolean) => section.classList.toggle("pt-folded", f);
  const markViewed = (checked: boolean) => {
    progress.mark(path, checked);
    if (checked) {
      delete section.dataset.changedSinceReview;
      if (changedFiles().has(path)) setChangedFiles(old=>{const next=new Set(old);next.delete(path);return next;});
    }
    if (!settings.keepViewedOpen) setFolded(checked);
    setViewed(path, checked);
  };
  const gaps = [...model.segments.map((s) => s.gap), model.trailingGap].filter((gap): gap is Gap => gap !== null);

  // rows render immediately; highlighting runs when the section nears the
  // viewport (colours existing rows, so no layout/scroll effect)
  highlightSetters.set(section, () => highlightFile(view));
  highlightObserver.observe(section);

  const initiallyViewed = progress.isViewed(path);
  render(
    () =>
      DiffFile({
        model,
        adds,
        dels,
        generated,
        binary: !!file.binary,
        renamed: status === "renamed",
        status,
        oldPath: file.oldPath,
        newPath: file.newPath,
        image: provider ? (side) => provider!.imageDataUrl(path, side) : undefined,
        viewed: () => !!viewed[path],
        onCopy: () => navigator.clipboard.writeText(path),
        onToggleFold: () => setFolded(!section.classList.contains("pt-folded")),
        onToggleFull: (checked) => {
          section.classList.toggle("pt-exp-hide", !checked);
          section.classList.toggle("pt-hunks-hidden", checked);
          if (checked) for (const g of gaps) expandGap(provider, view, g);
        },
        onToggleViewed: (value) => {
          markViewed(value);
          if(value && settings.nextUnseen) section.dispatchEvent(new CustomEvent("pt-next-unseen",{bubbles:true}));
        },
        onExpand: (gap) => expandGap(provider, view, gap),
      }),
    section
  );
  if (initiallyViewed || generated) setFolded(true);
  return view;
}

// Highlight both sides of a file in one round-trip, then write all rows in a
// single reactive batch so the mounted cells re-render once, not per line.
async function highlightFile(v: { lang: string | null; texts: { old: string; new: string }; path: string }) {
  if (!v.lang) return;
  const fits = (t: string) => t && t.length <= MAX_HIGHLIGHT_CHARS;
  const oldT = fits(v.texts.old) ? v.texts.old : "";
  const newT = fits(v.texts.new) ? v.texts.new : "";
  if (!oldT && !newT) return;
  let resp: any;
  try {
    resp = await chrome.runtime.sendMessage({ type: "highlight", lang: v.lang, old: oldT, new: newT });
  } catch {
    return;
  }
  if (!resp) return;
  batch(() => {
    for (const [row, ranges] of Object.entries(resp.new || {}))
      setHighlights(hlKey(v.path, "new", +row), ranges as any);
    for (const [row, ranges] of Object.entries(resp.old || {}))
      setHighlights(hlKey(v.path, "old", +row), ranges as any);
  });
}
