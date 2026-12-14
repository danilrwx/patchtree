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

import { createEffect, onMount, createSignal, For, onCleanup, Show } from "solid-js";
import { renderLineHTML, resolveLang, type Range, discussionLines, type DiffFile } from "./diff";
import type { Thread } from "./types";
export function DiscussionCode(props: {
  thread: Thread;
  syntax: boolean;
  head?: string;
  files: () => Promise<DiffFile[]>;
  jump: () => void;
}) {
  const pos = props.thread.pos!;
  const stale = !!pos.headSha && pos.headSha !== props.head;
  const left = pos.side === "old";
  const end = left ? pos.oldLine : pos.newLine;
  let root!: HTMLDivElement;
  const [rows, show] = createSignal<ReturnType<typeof discussionLines>>();
  const [extra, setExtra] = createSignal(0);
  const [more, setMore] = createSignal(false);
  let file: DiffFile | undefined;
  function expand(count: number) {
    if (!file || !end) return;
    const context = (n: number) => discussionLines(file!, left, end, pos.startLine ?? end, n);
    const lines = context(count);
    show(lines);
    setExtra(count);
    setMore(context(count + 10).length > lines.length);
  }
  const [tokens, setTokens] = createSignal<Range[][]>([]);
  createEffect(() => {
    const lines = rows();
    if (!props.syntax || !lines?.length) {
      setTokens([]);
      return;
    }
    const side = (skip: string) => lines.map((r) => (r.line.t === skip ? "" : r.line.s)).join("\n");
    const old = lines.some((r) => r.line.t === "-") ? side("+") : "";
    const next = side("-");
    const lang = resolveLang(pos.path, next || old);
    if (!lang || old.length + next.length > 300 * 1024) return;
    let active = true;
    onCleanup(() => {
      active = false;
    });
    void chrome.runtime
      .sendMessage({ type: "highlight", lang, old, new: next })
      .then((result) => {
        if (active && result)
          setTokens(lines.map((r, i) => result[r.line.t === "-" ? "old" : "new"]?.[i] ?? []));
      })
      .catch(() => {});
  });
  onMount(() => {
    if (stale || !end) return;
    const observer = new IntersectionObserver(
      (entries) => {
        if (!entries.some((e) => e.isIntersecting)) return;
        observer.disconnect();
        void props
          .files()
          .then((files) => {
            file = files.find((f) =>
              left ? f.oldPath === (pos.oldPath || pos.path) : f.newPath === pos.path,
            );
            if (file) expand(0);
            else show([]);
          })
          .catch(() => show([]));
      },
      { rootMargin: "400px" },
    );
    observer.observe(root);
    const resize = new ResizeObserver(() =>
      root.classList.toggle("scrollable", root.scrollWidth > root.clientWidth),
    );
    resize.observe(root);
    onCleanup(() => {
      observer.disconnect();
      resize.disconnect();
    });
  });
  return (
    <>
      <div ref={root} class="discussionCode">
        <Show
          when={rows()?.length}
          fallback={
            <small>
              {stale ? "Outdated" : rows() || !end ? "Snippet unavailable" : "Loading snippet…"}
            </small>
          }
        >
          <button type="button" aria-label="Go to line in diff" onClick={props.jump}>
            <For each={rows()}>
              {(r, i) => (
                <span class="codeRow" data-sign={r.line.t} data-marked={r.marked}>
                  <span>{r.before}</span>
                  <span>{r.after}</span>
                  <b>{r.line.t}</b>
                  <span innerHTML={renderLineHTML(r.line.s, tokens()[i()], null)} />
                </span>
              )}
            </For>
          </button>
        </Show>
      </div>
      <Show when={more()}>
        <button class="linkBtn" type="button" onClick={() => expand(extra() + 10)}>
          More lines
        </button>
      </Show>
      <Show when={extra()}>
        <button class="linkBtn" type="button" onClick={() => expand(0)}>
          Collapse code
        </button>
      </Show>
    </>
  );
}
