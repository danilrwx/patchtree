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


export function record(value: unknown): value is Record<string, unknown> {
  return value !== null && typeof value === "object" && !Array.isArray(value);
}

export function validPath(value: unknown): value is string {
  return typeof value === "string" &&
    !value.includes("\\") && [...value].every((char) => char.charCodeAt(0) >= 32) &&
    value.split("/").every((part) => part && part !== "." && part !== "..");
}

export const encoder = new TextEncoder();
export const decoder = new TextDecoder();

export type Definition = { path: string; line: number; column: number; href: string; text?: string };
export type DefinitionLinks = Map<string, Definition>;
export type CodeSymbol = { name: string; links: DefinitionLinks; range?: Range };
export type Reference = { path: string; line: number; column: number; end: number; text: string };
export type ReferenceGroups = Map<string, Reference[]>;

export function isReferencesShortcut(event: KeyboardEvent) {
  return event.key === "F12" && event.shiftKey && !event.altKey && !event.ctrlKey && !event.metaKey;
}

export function caretColumn(cell: HTMLElement, selection: Selection) {
  const node = selection.focusNode;
  if (!node || !cell.contains(node)) return null;
  const prefix = document.createRange();
  prefix.selectNodeContents(cell);
  prefix.setEnd(node, selection.focusOffset);
  return encoder.encode(prefix.toString()).length;
}

export function byteColumn(cell: HTMLElement, event: MouseEvent) {
  const pos = document.caretPositionFromPoint?.(event.clientX, event.clientY);
  const fallback = pos ? null : document.caretRangeFromPoint?.(event.clientX, event.clientY);
  const node = pos?.offsetNode ?? fallback?.startContainer;
  const offset = pos?.offset ?? fallback?.startOffset;
  if (!node || offset === undefined || node.nodeType !== Node.TEXT_NODE || !cell.contains(node)) return null;
  const previous = document.createTreeWalker(cell, NodeFilter.SHOW_TEXT);
  previous.currentNode = node;
  const prevNode = offset > 0 ? node : previous.previousNode();
  const prevEnd = offset > 0 ? offset : prevNode?.textContent?.length ?? 0;
  const prefix = document.createRange();
  prefix.selectNodeContents(cell);
  prefix.setEnd(node, offset);
  // The caret API picks the nearest boundary. The right half of a glyph
  // can therefore report the position just past the indexed token.
  if (prevNode && prevEnd > 0) {
    const low = prevNode.textContent!.charCodeAt(prevEnd - 1);
    const prevStart = prevEnd - (prevEnd >= 2 && low >= 0xdc00 && low <= 0xdfff ? 2 : 1);
    const glyph = document.createRange();
    glyph.setStart(prevNode, prevStart);
    glyph.setEnd(prevNode, prevEnd);
    const box = glyph.getBoundingClientRect();
    if (event.clientX >= box.left && event.clientX < box.right &&
        event.clientY >= box.top && event.clientY < box.bottom) prefix.setEnd(prevNode, prevStart);
  }
  return encoder.encode(prefix.toString()).length;
}
