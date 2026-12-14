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

import { setComposing, composing } from "./store";
import type { Provider } from "./types";

import type { PtView } from "./review";
export function installLineComments(P: Provider, view: PtView, hasCommit: () => boolean, hasRefs: () => boolean, status: (text: string, isError?: boolean) => void) {
  function lineNo(tr: HTMLElement, side: string) {
    return +((side === "old" ? tr.dataset.old : tr.dataset.new) as any) || 0;
  }

  function clickSide(td: HTMLTableCellElement, tr: HTMLElement) {
    if (tr.closest("table")!.classList.contains("pt-split"))
      return td.cellIndex === 0 ? "old" : "new";
    return tr.classList.contains("pt-del") ? "old" : "new";
  }

  function buildPosDesc(f: any) {
    const row = (tr: HTMLElement) => ({
      old: +(tr.dataset.old as any) || null,
      new: +(tr.dataset.new as any) || null,
      codeOld: tr.dataset.codeOld,
      codeNew: tr.dataset.codeNew,
      ctx: tr.dataset.ctx === "1",
    });
    const end = row(f.endTr);
    return {
      path: f.endTr.dataset.path,
      oldPath: f.endTr.dataset.oldPath || f.endTr.dataset.path,
      side: f.side,
      ctx: end.ctx,
      endOld: end.old,
      endNew: end.new,
      multiline: f.startTr !== f.endTr,
      start: row(f.startTr),
      end,
    };
  }

  // GitHub-style range selection: press on a line number and drag over others
  // to select a range (shift-click still works via onLineClick). The range is
  // committed live to `composing` as you drag; the trailing click is swallowed.
  let drag: { path: string; side: string; startLine: number; startTr: HTMLElement } | null = null;
  let didDrag = false;
  let suppressClick = false;
  let lastStart = 0;
  let lastEnd = 0;

  const rowFor = (path: string, side: string, n: number) =>
    document.querySelector<HTMLElement>(
      `tr[data-path="${CSS.escape(path)}"][data-${side}="${n}"]`
    );

  function onLineMouseDown(e: MouseEvent) {
    if (e.button !== 0 || e.altKey || e.shiftKey) return;
    const td = (e.target as HTMLElement).closest(".pt-no") as HTMLTableCellElement | null;
    if (!td || td.classList.contains("pt-void")) return;
    const tr = td.closest("tr") as HTMLElement | null;
    if (!tr?.dataset.path || !P.token || hasCommit() || !hasRefs()) return;
    const side = clickSide(td, tr);
    const line = lineNo(tr, side);
    if (!line) return;
    drag = { path: tr.dataset.path, side, startLine: line, startTr: tr };
    didDrag = false;
    lastStart = lastEnd = 0;
  }

  function onDocMouseMove(e: MouseEvent) {
    if (!drag) return;
    const el = document.elementFromPoint(e.clientX, e.clientY) as HTMLElement | null;
    const tr = el?.closest<HTMLElement>(`tr[data-path="${CSS.escape(drag.path)}"]`);
    const line = tr && lineNo(tr, drag.side);
    if (!line) return;
    if (!didDrag) {
      if (line === drag.startLine) return;
      didDrag = true;
      document.body.style.userSelect = "none";
    }
    const start = Math.min(drag.startLine, line);
    const end = Math.max(drag.startLine, line);
    if (start === lastStart && end === lastEnd) return;
    lastStart = start;
    lastEnd = end;
    const startTr = rowFor(drag.path, drag.side, start) || drag.startTr;
    const endTr = rowFor(drag.path, drag.side, end) || tr;
    setComposing({
      path: drag.path,
      oldPath: endTr.dataset.oldPath || endTr.dataset.path!,
      side: drag.side,
      startLine: start,
      endLine: end,
      desc: buildPosDesc({ side: drag.side, startTr, endTr }),
    });
  }

  function onDocMouseUp() {
    if (drag && didDrag) suppressClick = true;
    drag = null;
    document.body.style.userSelect = "";
  }

  function onLineClick(e: MouseEvent) {
    if (suppressClick) {
      suppressClick = false;
      return;
    }
    const td = (e.target as HTMLElement).closest(".pt-no") as HTMLTableCellElement | null;
    if (!td || td.classList.contains("pt-void")) return;
    const tr = td.closest("tr") as HTMLElement | null;
    if (!tr?.dataset.path) return;
    if (e.altKey) {
      const side0 = clickSide(td, tr);
      const n = lineNo(tr, side0);
      const p = side0 === "old" ? tr.dataset.oldPath || tr.dataset.path : tr.dataset.path;
      const url = n && P.permalink(p, side0, n);
      if (url) {
        navigator.clipboard.writeText(url);
        status("line link copied");
      }
      return;
    }
    if (!P.token) return;
    if (hasCommit()) {
      status("line comments work only in All commits view", true);
      return;
    }
    if (!hasRefs()) return;
    const side = clickSide(td, tr);
    const line = lineNo(tr, side);
    if (!line) return;

    // shift-click extends the open range on the same file+side; otherwise start
    // a fresh single-line selection
    const cur = composing();
    let start = line;
    let end = line;
    if (e.shiftKey && cur && cur.path === tr.dataset.path && cur.side === side) {
      start = Math.min(cur.startLine, line);
      end = Math.max(cur.endLine, line);
    }
    const rowAt = (n: number) => rowFor(tr.dataset.path!, side, n);
    const endTr = rowAt(end) || tr;

    // <DiffFile> renders the form after endLine and marks the range; the
    // descriptor carries the rows' data-* so the provider can build the position.
    setComposing({
      path: tr.dataset.path!,
      oldPath: endTr.dataset.oldPath || endTr.dataset.path!,
      side,
      startLine: start,
      endLine: end,
      desc: buildPosDesc({ side, startTr: rowAt(start) || tr, endTr }),
    });
  }

  view.root.addEventListener("click", onLineClick);
  view.root.addEventListener("mousedown", onLineMouseDown);
  document.addEventListener("mousemove", onDocMouseMove);
  document.addEventListener("mouseup", onDocMouseUp);
}
