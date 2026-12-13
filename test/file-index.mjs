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

const bundle = await build({ entryPoints: ["src/file-index.ts"], bundle: true, write: false, format: "esm" });
const { expandSnapshot } = await import("data:text/javascript;base64," + Buffer.from(bundle.outputFiles[0].contents).toString("base64"));
const sources = {
  "go.mod": "module example.org/project",
  "main.go": 'package main\nimport "example.org/project/lib"\nfunc main(){ lib.Start() }',
  "lib/start.go": "package lib\nfunc Start(){ Next() }",
  "lib/next.go": "package lib\nfunc Next(){}",
  "src/view.ts": 'import { show } from "./show";\nshow()',
  "src/show.ts": "export function show() {}",
  "src/view.c": '#include "view.h"\nvoid view(){ show(); }',
  "src/view.h": "void show();",
};
const calls = [];
const provider = {
  async fetchFile(path) {
    calls.push(path);
    return sources[path].split("\n");
  },
  async packageFiles(dir) {
    assert.equal(dir, "lib");
    return ["lib/next.go", "lib/start.go", "lib/start_test.go", "elsewhere/file.go"];
  },
};
async function follow(path, name) {
  const snapshot = { path, sources: { [path]: sources[path] }, imports: {} };
  const lines = sources[path].split("\n");
  const text = lines.at(-1);
  await expandSnapshot(provider, snapshot, { line: lines.length, text, column: text.indexOf(name) });
  return snapshot;
}
const main = await follow("main.go", "Start");
assert.deepEqual(main.imports, { "example.org/project/lib": "lib" });
assert.deepEqual(calls, ["go.mod", "lib/start.go"]);
await follow("lib/start.go", "Next");
await follow("src/view.ts", "show");
await follow("src/view.c", "show");
assert.deepEqual(calls.slice(2), ["lib/next.go", "src/show.ts", "compile_commands.json", "src/view.h"]);
sources["src/config.cpp"] = '#include <pick.hpp>\nint run() { return pick(); }';
sources["include/pick.hpp"] = "int pick();";
sources["compile_commands.json"] = JSON.stringify([{ directory:"/work/project",file:"src/config.cpp",arguments:["clang++","-Iinclude","-DDEMO"] }]);
const configured=await follow("src/config.cpp","pick");
assert.equal(configured.sources["include/pick.hpp"], "int pick();");
assert.deepEqual(JSON.parse(configured.sources["compile_commands.json"])[0].arguments,["clang","-I","/repo/include","-DDEMO"]);
console.log("File navigation checks passed");

// Exercise cache keys and worker dispatch without a live provider.
const background = await build({
  entryPoints: ["src/repository-index.ts"], bundle: true, write: false, format: "esm",
  define: { PATCHTREE_INDEX_VERSION: '"test"' },
});
globalThis.crypto ??= (await import("node:crypto")).webcrypto;
globalThis.chrome = { storage: { local: { get: async () => ({}) } } };
globalThis.location = new URL("https://example.org/");
globalThis.fetch = () => assert.fail("Unexpected network request");
const entries = new Map();
const cache = {
  keys: async () => [...entries.keys()].map((url) => ({ url })),
  put: async (url, response) => entries.set(url, response),
  match: async (key) => entries.get(key.url ?? key)?.clone(),
  delete: async (key) => entries.delete(key.url ?? key),
};
globalThis.caches = { open: async () => cache, keys: async () => [] };
let builds = 0;
globalThis.Worker = class {
  terminate() {}
  postMessage(request) {
    assert.equal(request.focused, true);
    builds++;
    this.onmessage({ data: { index: new TextDecoder().decode(request.archive) } });
  }
};
const { focusedIndex } = await import("data:text/javascript;base64," + Buffer.from(background.outputFiles[0].contents).toString("base64"));
const lookup = (revision, input) => focusedIndex("https://gitlab.example.org/group/project/-/merge_requests/1.diff",
  revision.repeat(40), "123", "go", JSON.stringify(input));
const first = await lookup("a", main);
for (let i = 0; i < 10; i++) await lookup("a", { path: i + ".go", sources: {} });
assert.equal((await lookup("a", main)).index, first.index);
assert.equal(builds, 11);
await lookup("b", main);
assert.equal(builds, 12);
console.log("File index cache checks passed");
