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
import { createSignal, For, Show } from "solid-js";
import type { Reaction, ReactTo } from "../types";

const emojis = {
  thumbsup: "👍",
  thumbsdown: "👎",
  heart: "❤️",
  tada: "🎉",
  eyes: "👀",
  rocket: "🚀",
  laughing: "😄",
};
export function Reactions(props: { note: { id: unknown; kind: string }; user: unknown; react: ReactTo }) {
  const [rows, set] = createSignal<Reaction[]>([]);
  const [open, toggle] = createSignal(false);
  const [busy, wait] = createSignal(false);
  const [error, fail] = createSignal(false);
  async function load(emoji?: string) {
    if (busy()) return;
    wait(true);
    fail(false);
    try {
      const own = rows().find((r) => r.user === props.user && r.emoji === emoji);
      set(await props.react(props.note, emoji, own?.id));
    } catch {
      fail(true);
    } finally {
      wait(false);
    }
  }
  return (
    <Show when={props.user != null && !!props.note.id}>
      <span class="pt-reactions">
        <button
          type="button"
          aria-label="Reactions"
          aria-expanded={open()}
          onClick={() => {
            toggle(!open());
            if (open()) void load();
          }}
        >
          ☺＋
        </button>
        <Show when={open()}>
          <For each={Object.entries(emojis)}>
            {([name, glyph]) => (
              <button
                type="button"
                title={name}
                aria-pressed={rows().some((r) => r.user === props.user && r.emoji === name)}
                disabled={busy() || error()}
                onClick={() => load(name)}
              >
                {glyph} {rows().filter((r) => r.emoji === name).length || ""}
              </button>
            )}
          </For>
          {error() ? "Check reactions on the server" : busy() ? "…" : ""}
        </Show>
      </span>
    </Show>
  );
}
