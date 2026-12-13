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

import type TS from "typescript-compiler-api";
import { indexClang, type ClangFactory } from "./clang-index";
import { readSnapshot } from "./snapshot";
import { indexTypeScript } from "./typescript-index";

const directory = new URL("assets/code-index/", self.location.href);
export const asset = (path: string) => new URL(path, directory).href;

export async function readAsset(path: string) {
  const response = await fetch(asset(path));
  if (!response.ok) throw new Error(`Bundled indexer asset is unavailable: ${path}`);
  return new Uint8Array(await response.arrayBuffer());
}

export function sourceSnapshot(sources: Record<string, string>) {
  const encoder = new TextEncoder();
  return new Map(Object.entries(sources).map(([path, text]) => [path, encoder.encode(text)]));
}

export async function analyze(language: "typescript" | "clang", snapshot: ReturnType<typeof readSnapshot>) {
  if (language === "typescript") {
    const [{ default: ts }, files, libraries] = await Promise.all([
      import(asset("typescript.js")) as Promise<{ default: typeof TS }>,
      snapshot,
      readAsset("typescript-libs.tar.gz").then((bytes) => readSnapshot(bytes, false)),
    ]);
    return indexTypeScript(ts, files, libraries);
  }
  const [factory, files, headers] = await clangInputs(snapshot);
  return indexClang(factory, asset, files, headers);
}

export async function clangInputs(snapshot: ReturnType<typeof readSnapshot>) {
  const [{ default: factory }, files, headers] = await Promise.all([
    import(asset("patchtree-clang.js")) as Promise<{ default: ClangFactory }>,
    snapshot,
    readAsset("clang-headers.tar.gz").then((bytes) => readSnapshot(bytes, false)),
  ]);
  return [factory, files, headers] as const;
}
