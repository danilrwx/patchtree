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

import { marked } from "marked";

// Parse a tagged copy so code fences, duplicate labels, nested lists and CRLF
// cannot shift the marker we edit in the original description.
export function toggleTask(source: string, index: number, checked: boolean): string {
  const marker = /^(?:[ \t>]*)(?:[-*+]|\d+[.)])[ \t]+\[([ xX])\](?=[ \t])/gm;
  const offsets: number[] = [];
  let tag = "ptTask";
  while (source.includes(tag)) tag += "_";
  const tagged = source.replace(marker, (match: string, _state: string, offset: number) => {
    const id = offsets.push(offset + match.length - 2) - 1;
    return match + " " + tag + id + " ";
  });
  const ids: number[] = [];
  marked.walkTokens(marked.lexer(tagged), (token) => {
    if (token.type === "list_item" && token.task) {
      const label = token.text.trimStart();
      ids.push(label.startsWith(tag) ? Number(label.slice(tag.length).split(" ")[0]) : -1);
    }
  });
  const pos = offsets[ids[index]];
  if (pos === undefined || (source[pos] !== " ") === checked)
    throw new Error("Не удалось определить пункт списка. Обновите обзор.");
  const next = source.slice(0, pos) + (checked ? "x" : " ") + source.slice(pos + 1);
  const states = (text: string) => {
    const result: boolean[] = [];
    marked.walkTokens(marked.lexer(text), (token) => {
      if (token.type === "list_item" && token.task) result.push(!!token.checked);
    });
    return result;
  };
  const expected = states(source);
  expected[index] = checked;
  if (expected.length !== ids.length || expected.join() !== states(next).join())
    throw new Error("Не удалось однозначно определить пункт списка.");
  return next;
}
