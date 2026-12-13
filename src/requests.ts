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

export interface RequestRef {
  host: string;
  repo: string;
  number: number;
  url: string;
  title?: string;
  author?: string;
  draft?: boolean;
  updated?: string;
  comments?: number;
}

export function parseRequest(raw?: string): RequestRef | undefined {
  if (!raw) return;
  let url: URL;
  try {
    url = new URL(raw);
  } catch {
    return;
  }
  if (!/^https?:$/.test(url.protocol) || url.username || url.password) return;
  const match =
    url.origin === "https://github.com"
      ? /^\/([\w.-]+\/[\w.-]+)\/pull\/(\d+)(?:\/|$)/.exec(url.pathname)
      : /^\/(.+)\/-\/merge_requests\/(\d+)(?:\/|$)/.exec(url.pathname);
  if (!match) return;
  return {
    host: url.host,
    repo: match[1],
    number: Number(match[2]),
    url: url.origin + match[0].replace(/\/$/, ""),
  };
}

export async function rememberRequest(request: RequestRef) {
  const key = "recentRequests:" + request.host;
  const recent: RequestRef[] = ((await chrome.storage.local.get(key))[key] as RequestRef[]) ?? [];
  const previous = recent.find((r) => r.url === request.url);
  await chrome.storage.local.set({
    [key]: [{ ...previous, ...request }, ...recent.filter((r) => r.url !== request.url)].slice(0, 60),
  });
}

// Only our private viewer document may substitute an MR for the browser URL.
export function embeddedDiff(raw: string) {
  if (!/^(?:chrome|moz)-extension:/.test(raw)) return;
  const prefix = chrome.runtime.getURL("viewer.html") + "?";
  if (!raw.startsWith(prefix)) return;
  const target = new URL(raw).searchParams.get("request");
  if (!target?.startsWith("https://")) return;
  const ref = parseRequest(target);
  if (ref?.url === target) return new URL(target + ".diff");
}
