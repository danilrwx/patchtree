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


import { record, validPath, encoder, decoder, type CodeSymbol, type Definition, type Reference, type ReferenceGroups } from "./code-locations";
export const yieldToUI = () => new Promise<void>((resolve) => setTimeout(resolve, 0));

export async function referencesTo(files: Record<string, unknown>, definition: Definition, isOpen: () => boolean) {
  const references = new Map<string, Reference[]>();
  let deadline = performance.now() + 8;
  let scanned = 0;
  for (const path of Object.keys(files).sort()) {
    const rows = files[path];
    if (!validPath(path) || !record(rows)) continue;
    for (const [lineNumber, row] of Object.entries(rows)) {
      const line = Number(lineNumber);
      if (!Number.isSafeInteger(line) || line < 1 || !record(row) ||
          typeof row.text !== "string" || !Array.isArray(row.spans)) continue;
      let columns: Set<number> | undefined;
      for (const span of row.spans) {
        if (++scanned % 128 === 0 && performance.now() >= deadline) {
          await yieldToUI();
          if (!isOpen()) return;
          deadline = performance.now() + 8;
        }
        if (!record(span) || typeof span.start !== "number" || typeof span.end !== "number" ||
            !Number.isSafeInteger(span.start) || !Number.isSafeInteger(span.end) ||
            span.start < 0 || span.end <= span.start || !Array.isArray(span.targets) ||
            columns?.has(span.start)) continue;
        let matches = false;
        let declaration = false;
        for (const target of span.targets) {
          if (!record(target)) continue;
          if (target.path === definition.path && target.line === definition.line && target.column === definition.column)
            matches = true;
          if (target.path === path && target.line === line && target.column === span.start)
            declaration = true;
        }
        if (!matches || declaration) continue;
        (columns ??= new Set()).add(span.start);
        const ref = { path, line, column: span.start, end: span.end, text: row.text };
        let group = references.get(path);
        if (!group) references.set(path, group = []);
        group.push(ref);
      }
    }
  }
  return references;
}

export function referenceResults(
  symbol: CodeSymbol,
  query: (definition: Definition, isOpen: () => boolean) => Promise<ReferenceGroups | undefined>,
  open: (ref: Reference) => void,
) {
  const results = document.createElement("div");
  results.className = "pt-reference-results";
  results.setAttribute("role", "region");
  results.setAttribute("aria-label", `References for ${symbol.name}`);

  async function render(definition: Definition) {
    const summary = document.createElement("p");
    summary.className = "pt-reference-summary";
    summary.setAttribute("role", "status");
    summary.textContent = "Finding references…";
    results.replaceChildren(summary);
    await yieldToUI();
    if (!results.isConnected) return;
    let groups: ReferenceGroups | undefined;
    try {
      groups = await query(definition, () => results.isConnected);
    } catch (error) {
      if (results.isConnected) summary.textContent = error instanceof Error ? error.message : "Could not find references";
      return;
    }
    if (!groups || !results.isConnected) return;
    const count = [...groups.values()].reduce((sum, refs) => sum + refs.length, 0);
    summary.textContent = count ? `${count} ${count === 1 ? "reference" : "references"}` : "No indexed references";
    const rows = referenceRows(groups);
    const more = document.createElement("button");
    more.type = "button";
    more.className = "pt-reference-action";
    more.textContent = "Show more references";
    more.addEventListener("click", () => appendPage());
    results.append(more);
    let group: HTMLElement | undefined;
    let prevPath: string | undefined;
    let shown = 0;
    appendPage();

    function appendPage() {
      const end = Math.min(shown + 100, count);
      while (shown < end) {
        const ref = rows.next().value!;
        if (ref.path !== prevPath) {
          group = document.createElement("div");
          group.className = "pt-reference-group";
          const heading = document.createElement("strong");
          heading.textContent = ref.path;
          group.append(heading);
          more.before(group);
          prevPath = ref.path;
        }
        group!.append(referenceButton(ref));
        shown++;
      }
      more.hidden = shown === count;
    }
  }

  function* referenceRows(groups: ReferenceGroups) {
    for (const refs of groups.values())
      yield* refs.sort((a, b) => a.line - b.line || a.column - b.column);
  }

  function referenceButton(ref: Reference) {
    const item = document.createElement("button");
    item.type = "button";
    item.className = "pt-reference-row";
    item.setAttribute("aria-label", `${ref.path}:${ref.line}:${ref.column + 1}`);
    const line = document.createElement("span");
    line.textContent = String(ref.line);
    const snippet = document.createElement("code");
    const text = encoder.encode(ref.text);
    const before = decoder.decode(text.subarray(0, ref.column)).trimStart();
    const after = decoder.decode(text.subarray(ref.end, ref.end + 100));
    const match = document.createElement("mark");
    match.textContent = decoder.decode(text.subarray(ref.column, ref.end));
    snippet.append(before.length > 48 ? `…${before.slice(-48)}` : before, match, after);
    item.append(line, snippet);
    item.addEventListener("click", () => open(ref));
    return item;
  }

  if (symbol.links.size === 1) {
    void render(symbol.links.values().next().value!);
  } else {
    const prompt = document.createElement("p");
    prompt.className = "pt-reference-summary";
    prompt.textContent = "Choose a definition to find its references";
    results.append(prompt);
    for (const target of symbol.links.values()) {
      const choice = document.createElement("button");
      choice.type = "button";
      choice.className = "pt-reference-action";
      choice.textContent = `${target.path}:${target.line}:${target.column + 1}`;
      choice.addEventListener("click", () => {
        void render(target);
      });
      results.append(choice);
    }
  }
  return results;
}
