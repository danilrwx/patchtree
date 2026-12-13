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

import { clangJobs } from "./clang-index";
import { indexLanguage } from "./index-language";
import { snapshotPath } from "./snapshot";
import type { Provider } from "./types";

export type FileSnapshot = { path: string; sources: Record<string, string>; imports: Record<string, string> };
type SourceProvider = Pick<Provider, "fetchFile" | "packageFiles"> & {
  external?(mod: string, pkg: string): Promise<string | undefined>;
};
export type Lookup = { text: string; line: number; column: number };
const encoder = new TextEncoder();
const decoder = new TextDecoder();
const folder = (path: string) => path.slice(0, Math.max(0, path.lastIndexOf("/")));
const join = (dir: string, name: string) => (dir ? `${dir}/${name}` : name);

function relative(dir: string, spec: string) {
  const parts = dir ? dir.split("/") : [];
  for (const part of spec.split("/")) {
    if (part === "..") {
      if (!parts.pop()) return;
    } else if (part !== ".") parts.push(part);
  }
  const path = parts.join("/");
  return snapshotPath(path) ? path : undefined;
}

async function goDirectory(P: SourceProvider, file: string, pkg: string) {
  if (!snapshotPath(pkg)) return;
  if (file.startsWith("/@go/")) {
    const root = file.slice(5).match(/^(.+?)@([^/]+)\//);
    if (!root) return;
    const [, module, version] = root;
    const mod = module === "go" ? "go " + version.slice(2) : "require " + module + " " + version;
    return P.external?.(mod + "\n", pkg);
  }
  let dir = folder(file);
  for (;;) {
    const lines = await P.fetchFile(join(dir, "go.mod")).catch(() => []);
    const mod = lines.join("\n").match(/^module\s+"?([^"\s]+)/m)?.[1];
    if (mod) {
      if (pkg === mod) return dir;
      if (pkg.startsWith(mod + "/")) return join(dir, pkg.slice(mod.length + 1));
      if (dir && mod.endsWith("/" + dir)) {
        const root = mod.slice(0, -dir.length);
        if (pkg.startsWith(root)) {
          const sub = pkg.slice(root.length);
          const sibling = sub.split("/")[0];
          const other = await P.fetchFile(sibling + "/go.mod").catch(() => []);
          if (other.some((line) => line.trim() === "module " + root + sibling)) return sub;
        }
      }
      return P.external?.(lines.join("\n"), pkg);
    }
    if (!dir) return;
    dir = folder(dir);
  }
}

// Resolve one selected Go package, never every transitive import.
async function goPeers(P: SourceProvider, snapshot: FileSnapshot, prefix: string, name: string) {
  if (!P.packageFiles) return [];
  let dir = folder(snapshot.path);
  const alias = prefix.match(/([\w]+)\s*\.\s*$/)?.[1];
  if (alias) {
    for (const spec of snapshot.sources[snapshot.path].matchAll(
      /^[ \t]*(?:import[ \t]+)?(?:(\w+)[ \t]+)?["`]([\w./~-]+)["`]/gm,
    )) {
      const pkg = spec[2];
      if (
        (spec[1] ??
          pkg
            .replace(/\/v\d+$/, "")
            .split("/")
            .pop()) !== alias
      )
        continue;
      const resolved = await goDirectory(P, snapshot.path, pkg);
      if (resolved === undefined) return [];
      dir = resolved;
      snapshot.imports[pkg] = dir || ".";
      break;
    }
  }
  if (
    !alias &&
    /^(?:bool|byte|complex64|complex128|error|float32|float64|int(?:8|16|32|64)?|rune|string|uint(?:8|16|32|64|ptr)?|any|comparable|append|cap|clear|close|complex|copy|delete|imag|len|make|max|min|new|panic|print|println|real|recover|true|false|iota|nil)$/.test(
      name,
    )
  ) {
    const builtin = await goDirectory(P, snapshot.path, "builtin");
    if (builtin) snapshot.imports.builtin = dir = builtin;
  }
  const paths = await P.packageFiles(dir);
  const rank = (path: string) => {
    const stem = path
      .slice(path.lastIndexOf("/") + 1, -3)
      .replaceAll("_", "")
      .toLowerCase();
    if (dir.startsWith("/@go/") && (stem === "builtin" || (stem === "print" && name.startsWith("Print"))))
      return -1;
    return stem === name.toLowerCase() ? 0 : stem === "types" || stem === alias ? 1 : 2;
  };
  return paths
    .filter(
      (p) =>
        p !== snapshot.path &&
        snapshotPath(p.startsWith("/@go/") ? p.slice(1) : p) &&
        folder(p) === dir &&
        p.endsWith(".go") &&
        (!p.endsWith("_test.go") || snapshot.path.endsWith("_test.go")),
    )
    .sort((a, b) => rank(a) - rank(b))
    .slice(0, 32);
}

function localImports(snapshot: FileSnapshot, name: string) {
  const text = snapshot.sources[snapshot.path];
  const clang = indexLanguage(snapshot.path) === "clang";
  const pattern = clang
    ? /^\s*#\s*include\s+"([^"]+)"/gm
    : /\b(?:from\s*|require\s*\(\s*)["'](\.[^"']+)["']/g;
  return [...text.matchAll(pattern)]
    .sort((a, b) => {
      const rank = (match: RegExpMatchArray) =>
        text.slice(text.lastIndexOf("\n", match.index) + 1, match.index).includes(name) ? 0 : 1;
      return rank(a) - rank(b);
    })
    .map((match) => relative(folder(snapshot.path), match[1]))
    .filter((p): p is string => !!p)
    .slice(0, 8);
}

// Read flags only for the active translation unit. Never execute commands.
async function clangPaths(P: SourceProvider, snapshot: FileSnapshot, local: string[]) {
  const database = "compile_commands.json";
  const lines = await P.fetchFile(database).catch(() => null);
  if (!lines) return local;
  const text = lines.join("\n");
  if (text.length > 2000000) return local;
  const files = new Map([
    [snapshot.path, new Uint8Array()],
    [database, encoder.encode(text)],
  ]);
  const job = clangJobs(files, []).find((j) => j.path === snapshot.path && j.flags.length);
  if (!job) return local;
  // Keep the sanitized flags only, avoiding unrelated entries and absolute host paths.
  snapshot.sources[database] = JSON.stringify([
    { file: snapshot.path, directory: "/repo", arguments: ["clang", ...job.flags] },
  ]);
  const headers = [...snapshot.sources[snapshot.path].matchAll(/^\s*#\s*include\s*["<]([^">]+)[">]/gm)];
  const paths = new Set(local);
  job.flags.forEach((flag, i) => {
    const value = job.flags[i + 1];
    if (!value?.startsWith("/repo/")) return;
    if (flag === "-include" || flag === "-imacros") {
      const file = value.slice(6);
      if (snapshotPath(file)) paths.add(file);
    }
    if (!["-I", "-isystem", "-iquote", "-idirafter"].includes(flag)) return;
    for (const header of headers.slice(0, 8)) {
      const path = relative(value.slice(6), header[1]);
      if (path) paths.add(path);
    }
  });
  return [...paths].slice(0, 16);
}

export async function expandSnapshot(P: SourceProvider, snapshot: FileSnapshot, point: Lookup) {
  const bytes = encoder.encode(point.text);
  const name = decoder.decode(bytes.subarray(point.column)).match(/^[\p{L}\p{Nd}_]+/u)?.[0];
  if (!name) return;
  const go = indexLanguage(snapshot.path) === "go";
  let paths = go
    ? await goPeers(P, snapshot, decoder.decode(bytes.subarray(0, point.column)), name)
    : localImports(snapshot, name);
  if (indexLanguage(snapshot.path) === "clang") paths = await clangPaths(P, snapshot, paths);
  const declaration =
    /^[ \t]*(?:func(?:\s*\([^)]*\))?|type|const|var|export\s+(?:default\s+)?(?:function|class|const|interface|type))\s+([\w]+)/;
  let size = Object.values(snapshot.sources).reduce((total, src) => total + src.length, 0);
  for (const path of paths) {
    const candidates = indexLanguage(path)
      ? [path]
      : [path + ".ts", path + ".tsx", path + ".js", path + "/index.ts"];
    for (const file of candidates) {
      if (Object.hasOwn(snapshot.sources, file)) break;
      const lines = await P.fetchFile(file).catch(() => null);
      if (!lines) continue;
      const source = lines.join("\n");
      size += source.length;
      if (size > 4_000_000) return;
      snapshot.sources[file] = source;
      if (lines.some((line) => line.match(declaration)?.[1] === name)) return;
      break;
    }
  }
}
