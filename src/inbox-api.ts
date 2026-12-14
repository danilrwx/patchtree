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

import { reviewActions, type Head } from "./inbox-actions";
import { oauthOrigin, refreshOAuthToken } from "./oauth";
import { credentialFor, gitlabHeaders } from "./providers/shared";
import { parseRequest, type RequestRef } from "./requests";

export type Tab = "Review requested" | "Mine" | "Projects" | "Recent";
export interface Route {
  tab: Tab;
  repo?: string;
  request?: RequestRef;
  scrollY?: number;
  query: string;
  page: number;
}
export interface Stage {
  name: string;
  status: string;
}
export interface Stats {
  additions: number;
  deletions: number;
  ci?: string;
}
export interface ProjectRow {
  name: string;
  category: string;
}
export interface ListPage {
  rows: (RequestRef | ProjectRow)[];
  more: boolean;
}
interface Item extends Head {
  draft?: boolean;
  state: string;
  updated_at: string;
  user_notes_count?: number;
  comments?: number;
  source_branch?: string;
  target_branch?: string;
  head?: { ref: string; sha?: string };
  base?: { ref: string };
  has_conflicts?: boolean;
  labels?: (string | { name: string })[];
  changed_files?: number;
  number: number;
  iid: number;
  title: string;
  web_url: string;
  html_url: string;
  author?: { username: string };
  user?: { login: string };
  description?: string;
  body?: string;
  additions?: number;
  deletions?: number;
  changes_count?: string;
  head_pipeline?: { id: number; status: string; sha: string; web_url: string; coverage?: string };
}
export const permission = (host: string) => ({ origins: ["https://" + oauthOrigin(host).hostname + "/*"] });
export const pageSize = 30;

export async function connect(host: string, signal: AbortSignal) {
  const origin = oauthOrigin(host).origin;
  const gh = host === "github.com";
  const credential = await credentialFor(host, true, () => refreshOAuthToken(host));
  if (!credential) throw new Error("Connect an account to see requests.");
  const headers = gh ? { Authorization: "Bearer " + credential.token } : gitlabHeaders(credential);
  class Missing extends Error {}
  async function get<T>(path: string): Promise<T> {
    const response = await fetch((gh ? "https://api.github.com" : origin + "/api/v4") + path, {
      headers,
      signal,
      credentials: "omit",
      redirect: "error",
      cache: "no-store",
    });
    if (response.status === 404) throw new Missing("Resource not found or unavailable");
    if (!response.ok)
      throw new Error(
        response.status === 401 ? "Sign in again to." : "Error API · HTTP " + response.status,
      );
    return response.json();
  }
  function ref(item: Item): RequestRef {
    const parsed = parseRequest(gh ? item.html_url : item.web_url);
    if (!parsed || parsed.host !== host || !parsed.url.startsWith(origin + "/"))
      throw new Error("Invalid request URL.");
    return {
      ...parsed,
      title: item.title,
      draft: item.draft,
      updated: item.updated_at,
      comments: item.user_notes_count ?? item.comments,
      author: item.author?.username ?? item.user?.login,
    };
  }
  const project = (repo: string) =>
    gh
      ? "/repos/" + repo.split("/").map(encodeURIComponent).join("/")
      : "/projects/" + encodeURIComponent(repo);
  const enc = encodeURIComponent;
  async function list(route: Route): Promise<ListPage> {
    const { tab, repo, query, page } = route;
    const paging = "per_page=" + pageSize + "&page=" + page;
    const pageOf = (rows: ListPage["rows"]) => ({ rows, more: rows.length === pageSize });
    if (tab === "Projects" && !repo) {
      const term = query.trim();
      let names: string[];
      if (gh) {
        const repos = term
          ? (
              await get<{ items: { full_name: string }[] }>(
                "/search/repositories?q=" + enc(term) + "&" + paging,
              )
            ).items
          : await get<{ full_name: string }[]>("/user/starred?" + paging);
        names = repos.map((r) => r.full_name);
      } else {
        const scope = term
          ? "search_namespaces=true&search=" + enc(term)
          : "starred=true&order_by=last_activity_at";
        names = (await get<{ path_with_namespace: string }[]>("/projects?" + scope + "&" + paging)).map(
          (r) => r.path_with_namespace,
        );
      }
      const result = pageOf(
        names.map((name) => ({ name, category: term ? "Search results" : "Starred" })),
      );
      if (!term && page === 1) {
        const key = "recentRequests:" + host;
        const recent: RequestRef[] = ((await chrome.storage.local.get(key))[key] as RequestRef[]) ?? [];
        const seen = new Set(names);
        for (const row of recent) {
          const ref = parseRequest(row.url);
          if (ref?.host !== host || seen.has(ref.repo)) continue;
          seen.add(ref.repo);
          result.rows.push({ name: ref.repo, category: "Recent" });
          if (seen.size >= names.length + 5) break;
        }
      }
      return result;
    }
    const number =
      repo && /^[!#]?\d+$/.test(query.trim()) ? Number(query.trim().replace(/^[!#]/, "")) : undefined;
    if (repo && number !== undefined) {
      if (!Number.isSafeInteger(number) || number < 1) return pageOf([]);
      try {
        const item = await get<Item>(project(repo) + (gh ? "/pulls/" : "/merge_requests/") + number);
        return pageOf([ref(item)]);
      } catch (e) {
        if (e instanceof Missing) return pageOf([]);
        throw e;
      }
    }
    if (gh) {
      const scope = repo ? "repo:" + repo : tab === "Mine" ? "author:@me" : "review-requested:@me";
      const data = await get<{ items: Item[] }>(
        "/search/issues?sort=updated&q=" + enc("is:pr is:open " + scope + " " + query) + "&" + paging,
      );
      return pageOf(data.items.map(ref));
    }
    const scope = repo
      ? "scope=all"
      : tab === "Mine"
        ? "scope=created_by_me"
        : "scope=all&reviewer_username=" + enc((await get<{ username: string }>("/user")).username);
    const data = await get<Item[]>(
      (repo ? project(repo) : "") +
        "/merge_requests?state=opened&order_by=updated_at&" +
        scope +
        "&search=" +
        enc(query) +
        "&" +
        paging,
    );
    return pageOf(data.map(ref));
  }
  async function detail(r: RequestRef) {
    const item = await get<Item>(project(r.repo) + (gh ? "/pulls/" : "/merge_requests/") + r.number);
    return { ...item, ref: ref(item) };
  }
  async function saveDescription(r: RequestRef, original: string, next: string) {
    if (r.host !== host) throw new Error("Server changed. Refresh the overview.");
    const path = project(r.repo) + (gh ? "/pulls/" : "/merge_requests/") + r.number;
    const field = gh ? "body" : "description";
    const current = await get<Item>(path);
    if (current[field] !== original)
      throw new Error("Description already changed. Refresh the overview and try again.");
    const response = await fetch((gh ? "https://api.github.com" : origin + "/api/v4") + path, {
      method: gh ? "PATCH" : "PUT",
      signal,
      credentials: "omit",
      redirect: "error",
      headers: { ...headers, "Content-Type": "application/json" },
      body: JSON.stringify({ [field]: next }),
    });
    if (response.status === 403 || response.status === 401)
      throw new Error("Cannot edit description.");
    if (!response.ok) throw new Error("Could not save checkbox state · HTTP " + response.status);
    const saved: Item = await response.json();
    if (saved[field] !== next) throw new Error("Server returned a different description. Refresh the overview.");
  }
  async function stages(r: RequestRef, id: number): Promise<Stage[]> {
    if (gh) return [];
    const query =
      "query Stages($path: ID!, $iid: String!) { project(fullPath:$path){ mergeRequest(iid:$iid){ headPipeline { id stages { nodes { name detailedStatus { group } } } } } } }";
    const res = await fetch(origin + "/api/graphql", {
      method: "POST",
      signal,
      credentials: "omit",
      redirect: "error",
      headers: { ...headers, "Content-Type": "application/json" },
      body: JSON.stringify({ query, variables: { path: r.repo, iid: String(r.number) } }),
    });
    if (!res.ok) return [];
    const pipeline = (await res.json()).data?.project?.mergeRequest?.headPipeline;
    if (!pipeline?.id?.endsWith("/" + id)) return [];
    return pipeline.stages.nodes.map((s: { name: string; detailedStatus: { group: string } }) => ({
      name: s.name,
      status: s.detailedStatus.group,
    }));
  }
  async function stats(rows: ListPage["rows"]) {
    const refs = rows.filter((row): row is RequestRef => "url" in row);
    if (!refs.length) return {};
    const fields = refs.map((r, i) => {
      const [owner, name] = r.repo.split("/");
      return gh
        ? `p${i}: repository(owner:${JSON.stringify(owner)},name:${JSON.stringify(name)}){mr:pullRequest(number:${r.number}){additions deletions}}`
        : `p${i}: project(fullPath:${JSON.stringify(r.repo)}){mr:mergeRequest(iid:"${r.number}"){headPipeline{status} diffStatsSummary{additions deletions}}}`;
    });
    const res = await fetch(gh ? "https://api.github.com/graphql" : origin + "/api/graphql", {
      method: "POST",
      signal,
      credentials: "omit",
      redirect: "error",
      headers: { ...headers, "Content-Type": "application/json" },
      body: JSON.stringify({ query: "query ReviewStats { " + fields.join(" ") + " }" }),
    });
    const totals: Record<string, Stats> = {};
    if (!res.ok) return totals;
    const { data } = await res.json();
    refs.forEach((r, i) => {
      const mr = data?.["p" + i]?.mr;
      const values = gh ? mr : mr?.diffStatsSummary;
      if (Number.isInteger(values?.additions) && Number.isInteger(values?.deletions))
        totals[r.url] = { ...values, ci: mr.headPipeline?.status?.toLowerCase() };
    });
    return totals;
  }
  async function send(path: string, method: string, body?: object) {
    const response = await fetch((gh ? "https://api.github.com" : origin + "/api/v4") + path, {
      method,
      signal,
      credentials: "omit",
      redirect: "error",
      headers: { ...headers, "Content-Type": "application/json" },
      body: body ? JSON.stringify(body) : undefined,
    });
    if (!response.ok)
      throw new Error(
        response.status === 403 ? "Insufficient permissions." : "Error API · HTTP " + response.status,
      );
    return response.status === 204 ? null : response.json();
  }
  const githubStar = (repo: string) => "/user/starred/" + repo.split("/").map(enc).join("/");
  async function starred(repo: string) {
    if (gh) {
      const res = await fetch("https://api.github.com" + githubStar(repo), {
        headers,
        signal,
        credentials: "omit",
        redirect: "error",
        cache: "no-store",
      });
      if (res.status === 404) return false;
      if (!res.ok) throw new Error("Could not check star status");
      return true;
    }
    const filter = "/projects?starred=true&search=" + enc(repo.split("/").at(-1)!) + "&per_page=100&page=";
    for (let page = 1; ; page++) {
      const rows = await get<{ path_with_namespace: string }[]>(filter + page);
      if (rows.some((r) => r.path_with_namespace === repo)) return true;
      if (rows.length < 100) return false;
    }
  }
  async function star(repo: string, add: boolean) {
    await send(
      gh ? githubStar(repo) : project(repo) + (add ? "/star" : "/unstar"),
      gh ? (add ? "PUT" : "DELETE") : "POST",
    );
  }
  function actions(item: Item & { ref: RequestRef }) {
    if (item.ref.host !== host) throw new Error("Refresh the overview.");
    return reviewActions(gh, project(item.ref.repo), item.ref.number, item, get, send);
  }
  async function comment(r: RequestRef, body: string) {
    if (r.host !== host || !body.trim()) throw new Error("Check the comment");
    const path =
      project(r.repo) + (gh ? "/issues/" + r.number + "/comments" : "/merge_requests/" + r.number + "/notes");
    await send(path, "POST", { body });
  }
  async function trace(r: RequestRef, id: number) {
    if (r.host !== host || !Number.isSafeInteger(id)) throw new Error("Invalid job");
    const url =
      (gh ? "https://api.github.com" : origin + "/api/v4") +
      project(r.repo) +
      (gh ? "/actions/jobs/" + id + "/logs" : "/jobs/" + id + "/trace");
    const response = await fetch(url, {
      signal,
      headers,
      cache: "no-store",
      credentials: "omit",
      redirect: gh ? "follow" : "error",
      referrerPolicy: "no-referrer",
    });
    if (!response.ok || !response.body) throw new Error("Log unavailable. Check permissions and retention period.");
    const reader = response.body.getReader();
    const decoder = new TextDecoder();
    let size = 0,
      text = "";
    for (;;) {
      const { done, value } = await reader.read();
      if (done) break;
      size += value.length;
      if (size > 32 * 1024 * 1024) {
        await reader.cancel();
        throw new Error("Log exceeds 32 MB. Open the job in a browser.");
      }
      text = (text + decoder.decode(value, { stream: true })).slice(-131072);
    }
    return (
      ((size > 131072 ? "… last lines\n" : "") + text + decoder.decode())
        // biome-ignore lint/suspicious/noControlCharactersInRegex: strip ANSI escapes from CI logs
        .replace(/\x1b\[[0-9;?]*[a-zA-Z]/g, "")
        .replaceAll("\r", "") || "Log is empty"
    );
  }
  return { list, detail, stats, stages, saveDescription, actions, comment, starred, star, trace };
}
