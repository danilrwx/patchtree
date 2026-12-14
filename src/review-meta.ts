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

import { esc } from "./diff";
import { makeDropdown, menuItem } from "./ui";
import type { Provider } from "./types";

import type { PtView } from "./review";
export const STATE_LABEL: Record<string, string> = {
  open: "Open",
  draft: "Draft",
  merged: "Merged",
  closed: "Closed",
};

// The request's title and description, shown where a git-format patch shows
// its commit message — same place, same purpose: what this change is about,
// before the diff itself. The body goes through the platform's markdown API,
// so checklists, links and code fences render as the author wrote them.
export async function renderDescription(P: Provider, view: PtView, info: any, renderMarkdown: (text: string) => Promise<string>) {
  const host = view.desc;
  if (!host) return;
  host.textContent = "";
  if (!info.title) return;

  const title = document.createElement(info.webUrl ? "a" : "h1") as HTMLAnchorElement;
  title.className = "pt-desc-title";
  if (info.webUrl) {
    title.href = info.webUrl;
    title.title = `Open the ${P.kind === "gitlab" ? "merge" : "pull"} request`;
  }
  title.textContent = info.title;
  host.appendChild(title);

  const body = (info.description || "").trim();
  if (!body) return;

  const md = document.createElement("div");
  md.className = "pt-md pt-desc-body";
  md.innerHTML = await renderMarkdown(body);
  host.appendChild(md);

  // a long description would push the diff off-screen; clamp it and offer the
  // rest behind one click, measuring after layout so short bodies stay open
  requestAnimationFrame(() => {
    if (md.scrollHeight <= 340) return;
    md.classList.add("pt-desc-clamped");
    const more = document.createElement("button");
    more.type = "button";
    more.className = "pt-desc-more";
    more.textContent = "Show more";
    more.addEventListener("click", () => {
      const clamped = md.classList.toggle("pt-desc-clamped");
      more.textContent = clamped ? "Show more" : "Show less";
    });
    host.appendChild(more);
  });
}

// Job states differ per platform; these are the buckets the UI colours by.
const CI_BAD = new Set(["failed", "failure", "canceled", "cancelled", "timed_out", "error"]);
const CI_RUNNING = new Set(["running", "pending", "queued", "in_progress", "created", "waiting_for_resource", "preparing"]);
export const ciClass = (state: string) =>
  CI_BAD.has(state) ? "failed" : CI_RUNNING.has(state) ? "running" : state === "success" ? "success" : "other";

// The pipeline badge opens into its jobs, so a red pipeline can be inspected
// (and understood) without leaving the diff — the point being not to approve
// something that is broken.
export function buildCiDropdown(P: Provider, ci: any, anchor: HTMLElement) {
  const { dd, sum, menu } = makeDropdown(
    `<span class="pt-dd-label">●<span class="pt-ci-text"> ${esc(ci.state)}</span></span>`
  );
  dd.id = "pt-ci";
  dd.dataset.state = ciClass(ci.state);
  sum.title = `Pipeline ${ci.state} — open the jobs`;
  anchor.after(dd);

  let loaded = false;
  dd.addEventListener("toggle", async () => {
    if (!dd.open || loaded) return;
    loaded = true;
    menu.textContent = "Loading jobs…";
    try {
      const jobs = await P.ciJobs(ci);
      menu.textContent = "";
      if (!jobs.length) {
        menu.textContent = "no jobs reported";
      } else {
        for (const j of jobs) {
          const row = menuItem(
            menu,
            `<span class="pt-job-dot" data-state="${ciClass(j.state)}">●</span>` +
              `<span class="pt-job-name">${esc(j.name)}</span>` +
              (j.stage ? `<span class="pt-sha">${esc(j.stage)}</span>` : "") +
              `<span class="pt-job-state">${esc(j.state)}</span>`,
            () => {
              dd.open = false;
              if (j.url) window.open(j.url, "_blank", "noopener");
            }
          );
          row.classList.add("pt-job");
        }
      }
      const open = menuItem(menu, "Open the full pipeline ↗", () => {
        dd.open = false;
        window.open(ci.url, "_blank", "noopener");
      });
      open.classList.add("pt-job-all");
    } catch (e: any) {
      menu.textContent = `jobs unavailable: ${e.message}`;
      loaded = false;
    }
  });
}
