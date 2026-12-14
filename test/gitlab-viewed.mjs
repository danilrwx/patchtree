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

import assert from "node:assert/strict";
import { build } from "esbuild";

const bundle = await build({ entryPoints: ["src/gitlab-viewed.ts"], bundle: true, write: false, format: "esm" });
const { connectViewed } = await import("data:text/javascript;base64," + Buffer.from(bundle.outputFiles[0].contents).toString("base64"));
const mr = "/group/sub/project/-/merge_requests/12";
const key = "code-review-" + mr;
const id = "a".repeat(40);
const other = "b".repeat(40);
const data = new Map([[key, JSON.stringify([id, other])]]);
globalThis.localStorage = {
  getItem: (k) => data.get(k),
  setItem: (k, value) => data.set(k, value),
  removeItem: (k) => data.delete(k),
};
let onStorage;
globalThis.window = { addEventListener: (_, fn) => { onStorage = fn; } };
globalThis.fetch = async (url) => {
  assert.equal(url, mr + "/diffs_metadata.json?diff_head=true");
  return Response.json({ diff_files: [{ new_path: "name.go", code_review_id: id }] });
};
let marks;
const write = await connectViewed(mr + ".diff", (m) => { marks = m; });
assert.equal(marks.get("name.go"), true);
write(new Map([["name.go", false]]));
assert.deepEqual(JSON.parse(data.get(key)), [other]);
data.delete(key);
onStorage({ key });
assert.equal(marks.get("name.go"), false);
write(new Map([["name.go", true]]));
assert.deepEqual(JSON.parse(data.get(key)), [id]);
write(new Map([["name.go", false]]));
assert.equal(data.has(key), false);
globalThis.fetch = async () => new Response(null, { status: 403 });
assert.equal(await connectViewed(mr + ".patch", assert.fail), undefined);
console.log("GitLab viewed checks passed");
