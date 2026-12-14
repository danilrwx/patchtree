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

import { relativeTime } from "./relative-time";
import type { PtView } from "./review";
import { icons } from "./icons";
import { makeDropdown, menuFilter, menuItem } from "./ui";
import type { Provider } from "./types";


export function buildCommitSelect(
  bar: HTMLElement, P: Provider, view: PtView,
  status: (text: string, isError?: boolean) => void, refreshThreads: () => void,
) {
  let currentCommit = "";
  // icon-only while inactive; picking a commit turns the summary into a
  // chip with the short sha and a reset ×
  const { dd, sum, menu } = makeDropdown(
    `${icons.commit || ""}<span class="pt-dd-label"></span>`
  );
  dd.id = "pt-commits";
  sum.title = "Filter by commit";
  const reset = document.createElement("button");
  reset.type = "button";
  reset.className = "pt-chip-clear";
  reset.title = "Show all commits";
  reset.textContent = "×";
  reset.hidden = true;
  sum.appendChild(reset);
  bar.prepend(dd);
  const items: any[] = [];

  let selection = 0;
  const choose = async (sha: string, label: string, item: any) => {
    dd.open = false;
    const request = ++selection;
    if (sha === currentCommit) return;
    try {
      const text = sha ? await P.commitDiff(sha) : view.initialRaw;
      if (request !== selection) return;
      currentCommit = sha;
      view.renderDiff(text);
      sum.querySelector(".pt-dd-label")!.textContent = sha ? label : "";
      sum.classList.toggle("pt-chip-active", !!sha);
      reset.hidden = !sha;
      for (const i of items) i.classList.toggle("pt-active", i === item);
      status("");
      if (!sha) refreshThreads();
    } catch (e: any) {
      if (request === selection) status(`commit diff failed: ${e.message}`, true);
    }
  };

  const all = menuItem(menu, "All commits", (it: any) => choose("", "", it));
  all.classList.add("pt-active", "pt-commit-all");
  all.dataset.filter = "keep";
  const filter = menuFilter(menu, "Filter by sha, message, author…");
  items.push(all);
  reset.addEventListener("click", (e) => {
    e.preventDefault();
    e.stopPropagation();
    choose("", "", all);
  });

  const iconBtn = (icon: string, title: string, fn: () => void) => {
    const b = document.createElement("button");
    b.type = "button";
    b.className = "pt-hbtn";
    b.title = title;
    b.innerHTML = icons[icon] || "";
    b.addEventListener("click", (e) => {
      e.preventDefault();
      e.stopPropagation();
      fn();
    });
    return b;
  };

  const addCommit = (c: any) => {
    const item = document.createElement("div");
    item.className = "pt-dd-item pt-commit";
    item.dataset.sha = c.sha;
    const sha = document.createElement("span");
    sha.className = "pt-sha";
    sha.textContent = c.short;
    const title = document.createElement("span");
    title.className = "pt-dd-title";
    title.textContent = c.title;
    title.title = c.title;
    item.append(sha, title);
    if (c.author || c.date) {
      const meta = document.createElement("span");
      meta.className = "pt-dd-meta";
      meta.textContent = [c.author, c.date && relativeTime(c.date)].filter(Boolean).join(" · ");
      if (c.date) meta.title = new Date(c.date).toLocaleString("en");
      item.appendChild(meta);
    }
    const acts = document.createElement("span");
    acts.className = "pt-dd-acts";
    const copy = iconBtn("copy", "Copy the full sha", () => {
      navigator.clipboard.writeText(c.sha);
      status(`${c.short} copied`);
    });
    acts.appendChild(copy);
    if (c.webUrl) {
      const open = document.createElement("a");
      open.className = "pt-hbtn";
      open.href = c.webUrl;
      open.target = "_blank";
      open.rel = "noreferrer";
      open.title = "Open the commit on the host";
      open.innerHTML = icons.external || "";
      open.addEventListener("click", (e) => e.stopPropagation());
      acts.appendChild(open);
    }
    item.appendChild(acts);
    item.addEventListener("click", () => choose(c.sha, c.short, item));
    menu.appendChild(item);
    items.push(item);
    return item;
  };

  P.commits()
    .then((commits: any[]) => {
      for (const c of commits) addCommit(c);
      all.firstChild!.textContent = `All commits (${commits.length})`;
      filter.refresh();
    })
    .catch((e: any) => status(`commits unavailable: ${e.message}`, true));
  return { select: dd, hasCommit: () => !!currentCommit };
}
