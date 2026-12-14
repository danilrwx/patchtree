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

// GitLab's codeReview store persists code_review_id values in origin storage.
// The metadata endpoint gives us those IDs even for renames and binary diffs.
export async function connectViewed(pathname: string, apply: (marks: Map<string, boolean>) => void) {
  const mr = pathname.replace(/\.(diff|patch)$/, "");
  const key = "code-review-" + mr;
  const response = await fetch(mr + "/diffs_metadata.json?diff_head=true", {
    mode: "same-origin", cache: "no-store", headers: { Accept: "application/json" },
  });
  if (!response.ok) return;
  const ids = new Map<string, string>();
  for (const file of (await response.json()).diff_files) {
    const path = file.new_path || file.old_path;
    if (typeof path === "string" && /^[a-f0-9]{40}$/.test(file.code_review_id)) ids.set(path, file.code_review_id);
  }
  if (!ids.size) return;

  function read() {
    const value = JSON.parse(localStorage.getItem(key) ?? "[]");
    if (!Array.isArray(value) || !value.every((id) => typeof id === "string")) throw new Error("Invalid viewed state");
    return new Set<string>(value);
  }
  function refresh() {
    const saved = read();
    apply(new Map(Array.from(ids, ([path, id]) => [path, saved.has(id)])));
  }
  refresh();
  window.addEventListener("storage", (event) => {
    if (event.key === key || event.key === null) {
      try { refresh(); } catch { /* Keep extension-local progress. */ }
    }
  });
  return (changes: Map<string, boolean>) => {
    const saved = read();
    for (const [path, checked] of changes) {
      const id = ids.get(path);
      if (!id) continue;
      if (checked) saved.add(id);
      else saved.delete(id);
    }
    if (saved.size) localStorage.setItem(key, JSON.stringify([...saved]));
    else localStorage.removeItem(key);
  };
}
