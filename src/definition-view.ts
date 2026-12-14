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

import { renderLineHTML, resolveLang, type Range as HighlightRange } from "./diff";
import type { Lookup } from "./file-index";
import { icons } from "./icons";
import { indexLanguage } from "./index-language";
import type { Provider } from "./types";

import { encoder, decoder, isReferencesShortcut, caretColumn, byteColumn, type CodeSymbol, type Definition } from "./code-locations";
export function openDefinitionFile(
  P: Pick<Provider, "kind" | "fetchFile">,
  target: Definition,
  symbolAt: (cell: HTMLElement, path: string, line: number, column: number) => CodeSymbol | null,
  makeReferenceResults: (symbol: CodeSymbol, open: (target: Definition) => void) => HTMLElement,
  loadFileIndex: (path: string, point?: Lookup) => Promise<void>,
) {
  const history = [{ target, top: undefined as number | undefined, left: 0 }];
  let request = 0;
  let source: HTMLElement | undefined;
  let sourcePath: string | undefined;
  const dialog = document.createElement("dialog");
  dialog.className = "pt-definition-file";
  dialog.setAttribute("aria-labelledby", "pt-definition-file-title");
  const header = document.createElement("header");
  const title = document.createElement("strong");
  title.id = "pt-definition-file-title";
  const location = document.createElement("span");
  const external = document.createElement("a");
  external.className = "pt-hbtn";
  external.innerHTML = icons.external;
  external.target = "_blank";
  external.rel = "noopener";
  external.title = P.kind === "github" ? "Open on GitHub" : "Open on GitLab";
  external.setAttribute("aria-label", external.title);
  const close = document.createElement("button");
  close.type = "button";
  close.className = "pt-hbtn";
  close.textContent = "×";
  close.setAttribute("aria-label", "Close file");
  close.autofocus = true;
  close.addEventListener("click", () => dialog.close());
  const back = document.createElement("button");
  back.type = "button";
  back.className = "pt-hbtn";
  back.innerHTML = icons.arrowLeft;
  back.title = "Go back (Alt+Left)";
  back.setAttribute("aria-label", "Go back");
  back.addEventListener("click", goBack);
  header.append(back, title, location, external, close);
  const choices = document.createElement("div");
  choices.className = "pt-definition-choices";
  choices.hidden = true;
  const status = document.createElement("p");
  status.setAttribute("role", "status");
  dialog.append(header, choices, status);
  dialog.addEventListener("close", () => dialog.remove(), { once: true });
  dialog.addEventListener("keydown", (event) => {
    if (event.altKey && event.key === "ArrowLeft") {
      event.preventDefault();
      goBack();
    } else if (event.key === "Escape" && !choices.hidden) {
      event.preventDefault();
      clearChoices();
    } else if (isReferencesShortcut(event) || (event.key === "Enter" && (event.ctrlKey || event.metaKey))) {
      const selection = window.getSelection();
      const node = selection?.focusNode;
      const cell = node?.parentElement?.closest("code");
      if (!selection || !node || !cell || !source?.contains(cell)) return;
      const column = caretColumn(cell, selection);
      if (column !== null && followAt(cell, column, isReferencesShortcut(event))) event.preventDefault();
    }
  });
  document.body.append(dialog);
  dialog.showModal();
  void renderFile();

  function clearChoices() {
    choices.hidden = true;
    choices.replaceChildren();
  }

  function goBack() {
    if (history.length === 1) {
      dialog.close();
      return;
    }
    history.pop();
    void renderFile();
  }

  function follow(target: Definition) {
    const current = history[history.length - 1];
    if (target.href === current.target.href && target.column === current.target.column) {
      clearChoices();
      return;
    }
    current.top = source?.scrollTop;
    current.left = source?.scrollLeft ?? 0;
    history.push({ target, top: undefined, left: 0 });
    void renderFile();
  }

  function followAt(cell: HTMLElement, column: number, references = false, retried = false): boolean {
    const current = history[history.length - 1];
    const symbol = symbolAt(cell, current.target.path, Number(cell.dataset.line), column);
    clearChoices();
    if (!symbol && !retried && indexLanguage(current.target.path)) {
      const text = cell.textContent ?? "";
      const offset = decoder.decode(encoder.encode(text).subarray(0, column)).length;
      const word = [...text.matchAll(/[\p{L}_][\p{L}\p{Nd}_]*/gu)].find((m) => m.index <= offset && offset < m.index + m[0].length);
      if (!word) return false;
      const id = ++request;
      choices.hidden = false;
      choices.textContent = "Looking up definition…";
      void loadFileIndex(current.target.path, { text, line: Number(cell.dataset.line), column: encoder.encode(text.slice(0, word.index)).length })
        .then(() => {
          if (id !== request || !dialog.open || !cell.isConnected) return;
          if (!followAt(cell, column, references, true)) {
            choices.hidden = false;
            choices.textContent = "No indexed definition for this symbol";
          }
        }).catch((error) => { if (id === request) choices.textContent = String(error); });
      return true;
    }
    if (!symbol) return false;
    if (references) {
      choices.append(makeReferenceResults(symbol, follow));
      choices.hidden = false;
      choices.querySelector("button")?.focus();
      return true;
    }
    if (symbol.links.size === 1) {
      follow(symbol.links.values().next().value!);
      return true;
    }
    for (const definition of symbol.links.values()) {
      const option = document.createElement("button");
      option.type = "button";
      option.textContent = `${definition.path}:${definition.line}`;
      option.addEventListener("click", () => follow(definition));
      choices.append(option);
    }
    choices.hidden = false;
    choices.querySelector("button")?.focus();
    return true;
  }

  function centerDefinition(body: HTMLElement, frame: typeof history[number]) {
    const selected = body.querySelector(`code[data-line="${frame.target.line}"]`)?.parentElement;
    if (!selected) return;
    const previous = body.querySelector(".pt-definition-current-line");
    previous?.classList.remove("pt-definition-current-line");
    previous?.removeAttribute("aria-current");
    selected.classList.add("pt-definition-current-line");
    selected.setAttribute("aria-current", "location");
    body.scrollTop = frame.top ?? selected.offsetTop - (body.clientHeight - selected.offsetHeight) / 2;
    body.scrollLeft = frame.left;
    body.focus({ preventScroll: true });
  }

  async function renderFile() {
    const id = ++request;
    const frame = history[history.length - 1];
    const { target } = frame;
    clearChoices();
    title.textContent = target.path;
    location.textContent = `L${target.line}`;
    external.href = target.href;
    if (source && sourcePath === target.path) {
      centerDefinition(source, frame);
      return;
    }
    source?.remove();
    source = undefined;
    status.textContent = "Loading file…";
    dialog.append(status);
    try {
      void loadFileIndex(target.path).catch(() => {});
      const lines = await P.fetchFile(target.path);
      if (!dialog.open || id !== request) return;
      if (lines.length < target.line) throw new Error("The definition line is outside the file");
      const body = document.createElement("div");
      body.className = "pt-definition-source";
      body.tabIndex = 0;
      body.setAttribute("aria-label", "File contents");
      const code = lines.map((line, i) => {
        const row = document.createElement("div");
        const number = document.createElement("span");
        number.className = "pt-definition-line-number";
        number.textContent = String(i + 1);
        number.setAttribute("aria-hidden", "true");
        const text = document.createElement("code");
        text.dataset.line = String(i + 1);
        text.textContent = line.replace(/\r$/, "");
        row.append(number, text);
        body.append(row);
        return text;
      });
      body.addEventListener("click", (event) => {
        if (event.button !== 0 || event.shiftKey || event.altKey || !window.getSelection()?.isCollapsed) return;
        const cell = (event.target as Element).closest("code");
        if (!cell) return;
        const column = byteColumn(cell, event);
        if (column !== null) followAt(cell, column);
      });
      body.addEventListener("contextmenu", (event) => {
        const cell = (event.target as Element).closest("code");
        const column = cell ? byteColumn(cell, event) : null;
        if (cell && column !== null && followAt(cell, column, true)) event.preventDefault();
      });
      let hovered: HTMLElement | undefined;
      body.addEventListener("pointermove", (event) => {
        const cell = (event.target as Element).closest("code");
        const column = cell ? byteColumn(cell, event) : null;
        const symbol = cell && column !== null
          ? symbolAt(cell, target.path, Number(cell.dataset.line), column) : undefined;
        hovered?.classList.remove("pt-definition-hit");
        hovered = symbol ? cell! : undefined;
        hovered?.classList.add("pt-definition-hit");
      });
      body.addEventListener("pointerleave", () => hovered?.classList.remove("pt-definition-hit"));
      status.replaceWith(body);
      source = body;
      sourcePath = target.path;
      centerDefinition(body, frame);
      void highlightSource(target.path, code);
    } catch (error) {
      if (!dialog.open || id !== request) return;
      status.textContent = error instanceof Error ? `Could not open file (${error.message})` : "Could not open file";
    }
  }
}

export async function highlightSource(path: string, lines: HTMLElement[]) {
  const text = lines.map((line) => line.textContent ?? "").join("\n");
  const lang = text.length <= 300 * 1024 ? resolveLang(path, text) : null;
  if (!lang) return;
  const result = await chrome.runtime.sendMessage({ type: "highlight", lang, text })
    .catch(() => null) as { rows?: Record<string, HighlightRange[]> } | null;
  const selection = window.getSelection();
  for (const [row, ranges] of Object.entries(result?.rows ?? {})) {
    const line = lines[Number(row)];
    // Highlighting arrives asynchronously and must preserve the user's caret.
    if (line?.isConnected && !line.contains(selection?.anchorNode ?? null) && !line.contains(selection?.focusNode ?? null))
      line.innerHTML = renderLineHTML(line.textContent!, ranges, null);
  }
}

export function textRange(cell: HTMLElement, start: number, end: number) {
  const walker = document.createTreeWalker(cell, NodeFilter.SHOW_TEXT);
  let offset = 0;
  let range: Range | undefined;
  for (let node = walker.nextNode(); node; node = walker.nextNode()) {
    const size = node.textContent!.length;
    if (!range && start < offset + size) {
      range = document.createRange();
      range.setStart(node, start - offset);
    }
    if (range && end <= offset + size) {
      range.setEnd(node, end - offset);
      return range;
    }
    offset += size;
  }
  return undefined;
}
