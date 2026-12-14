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

import { For, createMemo, createEffect, batch } from "solid-js";
import { icons } from "../icons";
import {
  treeFiles,
  filter,
  viewed,
  counts,
  activeFile,
  hiddenExts,
  showViewed, onlyChanged, changedFiles,
  showDeleted,
  extOf,
  type TreeFile,
} from "../store";

interface Node {
  dirs: Map<string, Node>;
  files: TreeFile[];
}

function build(files: TreeFile[]): Node {
  const root: Node = { dirs: new Map(), files: [] };
  for (const f of files) {
    const parts = f.path.split("/");
    let node = root;
    for (const part of parts.slice(0, -1)) {
      if (!node.dirs.has(part)) node.dirs.set(part, { dirs: new Map(), files: [] });
      node = node.dirs.get(part)!;
    }
    node.files.push(f);
  }
  return root;
}

// collapse single-child directory chains (foo → foo/bar → …) into one label
function mergeChain(name: string, node: Node): [string, Node] {
  while (node.dirs.size === 1 && node.files.length === 0) {
    const [subName, subChild] = node.dirs.entries().next().value!;
    name += `/${subName}`;
    node = subChild;
  }
  return [name, node];
}

function collectFiles(node: Node, out: TreeFile[] = []): TreeFile[] {
  out.push(...node.files);
  for (const child of node.dirs.values()) collectFiles(child, out);
  return out;
}

// `ignoreViewed` keeps a folder's checkbox acting on the files it stands for
// even while the "Viewed files" filter hides the ones already marked
function isVisible(f: TreeFile, q: string, ignoreViewed = false): boolean {
  if (onlyChanged() && !changedFiles().has(f.path)) return false;
  if (hiddenExts[extOf(f.path)]) return false;
  if (!ignoreViewed && !showViewed() && viewed[f.path]) return false;
  if (!showDeleted() && f.status === "deleted") return false;
  if (!q) return true;
  if (f.path.toLowerCase().includes(q)) return true;
  return q.length >= 3 && f.textLower().includes(q);
}

function TreeNode(props: { node: Node }) {
  // treeFiles arrives in treeOrder and build() preserves it at every node,
  // so renderDiff is the single ordering authority for both panes
  const dirs = createMemo(() =>
    [...props.node.dirs].map(([name, child]) => mergeChain(name, child))
  );
  const files = createMemo(() => props.node.files);
  const q = () => filter().trim().toLowerCase();

  return (
    <>
      <For each={dirs()}>
        {([name, child]) => {
          const inside = collectFiles(child);
          const anyVisible = () => inside.some((f) => isVisible(f, q()));
          const targets = createMemo(() => inside.filter((f) => isVisible(f, q(), true)));
          const allViewed = () => {
            const t = targets();
            return t.length > 0 && t.every((f) => viewed[f.path]);
          };
          const someViewed = () => targets().some((f) => viewed[f.path]);
          let details!: HTMLDetailsElement;
          // A folder with nothing left to read collapses out of the way, like a
          // viewed file's section does. Driven by an effect, not by the checkbox,
          // so a reload folds what was already viewed — the viewed set is read
          // from storage after the tree mounts. Counted over every file in the
          // folder, ignoring the filter, so narrowing the search never folds
          // away the rows it just matched.
          createEffect(() => {
            details.open = !inside.every((f) => viewed[f.path]);
          });
          return (
            <details ref={details} open style={{ display: anyVisible() ? "" : "none" }}>
              <summary>
                <input
                  type="checkbox"
                  class="pt-tree-check"
                  title={`Mark every file under ${name} viewed`}
                  checked={allViewed()}
                  ref={(el) =>
                    createEffect(() => {
                      el.indeterminate = someViewed() && !allViewed();
                    })
                  }
                  // a click reaching the <summary> would fold the folder;
                  // preventDefault is not an option, it also rolls the box back
                  onClick={(e) => e.stopPropagation()}
                  onChange={(e) => {
                    const next = e.currentTarget.checked;
                    batch(() => {
                      for (const f of targets()) f.markViewed(next);
                    });
                  }}
                />
                {name}
              </summary>
              <div class="pt-tree-kids">
                <TreeNode node={child} />
              </div>
            </details>
          );
        }}
      </For>
      <For each={files()}>
        {(f) => (
          <div class="pt-tree-row" style={{ display: isVisible(f, q()) ? "" : "none" }}>
            <input
              type="checkbox"
              class="pt-tree-check"
              title="Mark viewed"
              checked={!!viewed[f.path]}
              onChange={(e) => f.markViewed(e.currentTarget.checked)}
            />
            <button
              type="button"
              class="pt-tree-file"
              classList={{ "pt-viewed-file": !!viewed[f.path], [`pt-st-${f.status}`]: true }}
              data-path={f.path}
              onClick={(e) => {
                if ((e.target as Element).closest(".pt-tree-cmt")) f.selectComment();
                else f.select();
              }}
            >
              <span class="pt-tree-name">{f.path.split("/").pop()}</span>
              <span
                class="pt-tree-cmt"
                innerHTML={
                  counts[f.path]
                    ? (icons.comment ?? "") + counts[f.path]
                    : ""
                }
              />
              <span class="pt-tree-stats">
                <span class="pt-adds">+{f.adds}</span> <span class="pt-dels">−{f.dels}</span>
              </span>
            </button>
          </div>
        )}
      </For>
    </>
  );
}

export function FileTree() {
  const root = createMemo(() => build(treeFiles()));

  // highlight the file under the viewport and keep it in view inside the nav;
  // one effect toggles the class imperatively so every row need not subscribe
  let marked: HTMLElement | null = null;
  createEffect(() => {
    const p = activeFile();
    const nav = document.getElementById("pt-tree");
    if (!nav) return;
    marked?.classList.remove("pt-active");
    const el = p
      ? (nav.querySelector(`.pt-tree-file[data-path="${CSS.escape(p)}"]`) as HTMLElement | null)
      : null;
    marked = el;
    if (!el?.offsetParent) return;
    el.classList.add("pt-active");
    // centre the active row in the scroll area below the sticky filter head
    const er = el.getBoundingClientRect();
    const nr = nav.getBoundingClientRect();
    const headH = document.getElementById("pt-tree-head")?.offsetHeight ?? 0;
    const desiredTop = nr.top + headH + (nr.height - headH - er.height) / 2;
    nav.scrollTop += er.top - desiredTop;
  });

  return <TreeNode node={root()} />;
}
