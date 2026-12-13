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

import type { Provider } from "./types";
import { snapshotPath } from "./snapshot";

// Virtual package paths never go to the repository's API.
export function goSources(provider: Provider, revision: string, sourceProject?: string) {
  const sources = new Map<string, string>();
  const packages = new Map<string, string[]>();
  const roots = new Map<string, string>();
  const request = async (mod: string, pkg: string, approved?: string, file?: string) => {
    const reply = await chrome.runtime.sendMessage({
      type: "goPackage",
      revision,
      sourceProject,
      mod,
      pkg,
      approved,
      file,
    });
    if (reply?.error) throw new Error(reply.error);
    return reply;
  };
  async function external(mod: string, pkg: string): Promise<string | undefined> {
    const key = mod + "\n" + pkg;
    if (roots.has(key)) return roots.get(key);
    let response = await request(mod, pkg);
    if (response.approval) {
      if (
        !window.confirm(
          `Загрузить ${response.approval} с proxy.golang.org? Имя и версия модуля будут переданы сервису.`,
        )
      )
        return;
      response = await request(mod, pkg, response.approval);
    }
    const { dir, names, files } = response;
    if (!dir?.startsWith("/@go/") || !snapshotPath(dir.slice(1))) return;
    const paths: string[] = [];
    for (const name of names ?? Object.keys(files)) {
      if (
        !/^[\w.-]+\.go$/.test(name) ||
        name.endsWith("_test.go") ||
        /_(windows|plan9|js|wasip1|aix|darwin|dragonfly|freebsd|netbsd|openbsd|solaris|android|ios|386|arm|arm64|loong64|mips\w*|ppc\w*|riscv64|s390x|wasm)(_|\.)/.test(
          name,
        )
      )
        continue;
      const path = dir + "/" + name;
      paths.push(path);
      if (files) sources.set(path, files[name]);
    }
    packages.set(dir, paths);
    roots.set(key, dir);
    return dir;
  }
  async function fetchFile(path: string) {
    if (!path.startsWith("/@go/")) return provider.fetchFile(path);
    if (!sources.has(path)) {
      const match = path.match(/^\/@go\/go@go([\d.]+)\/(.+)\/([^/]+)$/);
      if (!match || !packages.get(path.slice(0, path.lastIndexOf("/")))?.includes(path))
        throw new Error("Missing public source");
      const reply = await request("go " + match[1] + "\n", match[2], undefined, match[3]);
      sources.set(path, reply.text);
    }
    return sources.get(path)!.split("\n");
  }
  return {
    external,
    fetchFile,
    packageFiles: (dir: string) =>
      dir.startsWith("/@go/") ? Promise.resolve(packages.get(dir) ?? []) : provider.packageFiles!(dir),
    valid: (path: string) => sources.has(path),
    permalink(path: string, line: number) {
      if (!path.startsWith("/@go/")) return provider.permalink(path, "new", line);
      const std = path.match(/^\/@go\/go@(go[\d.]+)\/(.+)$/);
      if (std) return `https://github.com/golang/go/blob/${std[1]}/src/${std[2]}#L${line}`;
      return "https://pkg.go.dev/" + path.slice(5, path.lastIndexOf("/"));
    },
    clear() {
      packages.clear();
      roots.clear();
      sources.clear();
    },
  };
}
