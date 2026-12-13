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

export interface Run {
  id: number;
  sha: string;
  status: string;
  ref?: string;
}
export interface Job extends Run {
  stage: string;
  name: string;
}
export interface Member {
  id: number;
  username: string;
  name?: string;
}
export interface Milestone {
  id: number;
  number?: number;
  title: string;
}
export interface Head {
  draft?: boolean;
  title?: string;
  node_id?: string;
  labels?: (string | { name: string })[];
  assignees?: { id: number; username?: string; login?: string }[];
  milestone?: Milestone | null;
  sha?: string;
  state: string;
  head?: { sha?: string };
  reviewers?: Member[];
  requested_reviewers?: { login: string; id: number }[];
  source_project_id?: number;
  target_project_id?: number;
  source_branch?: string;
  author?: { username: string };
  user?: { login: string };
}
type Get = <T>(path: string) => Promise<T>;
type Send = (path: string, method: string, body?: object) => Promise<unknown>;

export function jobCommand(status: string) {
  if (status === "manual") return "play";
  if (["success", "failed", "canceled"].includes(status)) return "retry";
  if (["running", "pending"].includes(status)) return "cancel";
}
export function runCommand(status: string) {
  if (["running", "pending", "created", "waiting_for_resource", "preparing"].includes(status))
    return "cancel";
  if (["failed", "canceled"].includes(status)) return "retry";
}
export const reviewersOf = (head: Head): Member[] =>
  head.reviewers ?? head.requested_reviewers?.map((u) => ({ username: u.login, id: u.id })) ?? [];

export function reviewActions(
  gh: boolean,
  project: string,
  number: number,
  head: Head,
  get: Get,
  send: Send,
) {
  const mr = project + (gh ? "/pulls/" : "/merge_requests/") + number;
  const sha = (r: Head) => (gh ? r.head?.sha : r.sha);
  async function current() {
    const latest = await get<Head>(mr);
    if (!sha(head) || sha(head) !== sha(latest)) throw new Error("Версия изменилась. Обновите обзор.");
    return latest;
  }
  async function members(query: string) {
    const q = query.trim();
    if (gh) {
      if (!/^[a-zA-Z0-9-]+$/.test(q)) return [];
      const user = await get<{ id: number; login: string }>("/users/" + encodeURIComponent(q));
      return [{ id: user.id, username: user.login }];
    }
    return get<Member[]>(project + "/members/all?per_page=20&query=" + encodeURIComponent(q));
  }
  async function assign(person: Member, add: boolean) {
    const fresh = await current();
    if (
      !["open", "opened"].includes(fresh.state) ||
      person.username === (fresh.author?.username ?? fresh.user?.login)
    )
      throw new Error("Проверьте автора и статус запроса.");
    const ids = new Set(reviewersOf(fresh).map((u) => u.id));
    if (ids.has(person.id) === add) throw new Error("Список ревьюеров изменился. Обновите обзор.");
    if (add) ids.add(person.id);
    else ids.delete(person.id);
    const updated = (await send(
      gh ? mr + "/requested_reviewers" : mr,
      gh ? (add ? "POST" : "DELETE") : "PUT",
      gh ? { reviewers: [person.username] } : { reviewer_ids: [...ids] },
    )) as Head;
    const users = reviewersOf(updated);
    if (users.some((u) => u.id === person.id) !== add)
      throw new Error("Проверьте список ревьюеров на сервере.");
    return users;
  }
  async function pipelines(page: number) {
    if (!gh) return get<Run[]>(mr + "/pipelines?per_page=20&page=" + page);
    if (!sha(head)) throw new Error("Нет SHA запроса");
    const result = await get<{ workflow_runs: (Run & { head_sha: string; conclusion?: string })[] }>(
      project + "/actions/runs?head_sha=" + encodeURIComponent(sha(head)!) + "&per_page=20&page=" + page,
    );
    return result.workflow_runs.map((r) => ({ ...r, sha: r.head_sha, status: r.conclusion || r.status }));
  }
  async function jobs(run: Run) {
    const rows: Job[] = [];
    for (let page = 1; ; page++) {
      const path =
        project + (gh ? "/actions/runs/" : "/pipelines/") + run.id + "/jobs?per_page=100&page=" + page;
      const batch = gh
        ? (await get<{ jobs: (Job & { conclusion?: string })[] }>(path)).jobs.map((j) => ({
            ...j,
            status: j.conclusion || j.status,
            stage: "GitHub Actions",
          }))
        : await get<Job[]>(path);
      if (batch.length && rows.at(-1)?.id === batch.at(-1)?.id)
        throw new Error("Сервер повторил страницу заданий.");
      rows.push(...batch);
      if (batch.length < 100) return rows.sort((a, b) => a.id - b.id);
    }
  }
  async function start() {
    const fresh = await current();
    if (
      gh ||
      fresh.state !== "opened" ||
      !fresh.source_project_id ||
      fresh.source_project_id !== fresh.target_project_id
    )
      throw new Error("Для этого MR запуск недоступен.");
    await send(mr + "/pipelines", "POST");
  }
  async function change(page: number, run: Run, job?: Job) {
    if (gh) throw new Error("Действие доступно в GitLab.");
    await current();
    const actual = (await pipelines(page)).find((r) => r.id === run.id && r.sha === run.sha);
    if (!actual) throw new Error("Обновите список пайплайнов.");
    const command = job ? jobCommand(job.status) : runCommand(run.status);
    if (
      !command ||
      (job
        ? !(await jobs(run)).some((j) => j.id === job.id && j.status === job.status)
        : actual.status !== run.status)
    )
      throw new Error("Статус изменился. Обновите CI.");
    await send(project + (job ? "/jobs/" + job.id : "/pipelines/" + run.id) + "/" + command, "POST");
  }
  function milestones(page: number) {
    const filter = gh ? "state=open" : "state=active&include_ancestors=true";
    return get<Milestone[]>(project + "/milestones?" + filter + "&per_page=20&page=" + page);
  }
  async function setMilestone(previous: Milestone | null, choice: Milestone | null) {
    const fresh = await current();
    if (previous?.id !== fresh.milestone?.id) throw new Error("Версия изменилась. Обновите обзор.");
    if (gh && choice && !choice.number) throw new Error("Нет номера версии.");
    const updated = (await send(
      gh ? project + "/issues/" + number : mr,
      gh ? "PATCH" : "PUT",
      gh ? { milestone: choice?.number ?? null } : { milestone_id: choice?.id ?? 0 },
    )) as Head;
    if (!updated || !("milestone" in updated) || updated.milestone?.id !== choice?.id)
      throw new Error("Не удалось подтвердить версию. Обновите обзор.");
    return updated.milestone ?? null;
  }
  const labels = (page: number) =>
    get<{ name: string }[]>(
      project + "/labels?per_page=30&page=" + page + (gh ? "" : "&include_ancestor_groups=true"),
    );
  async function update(kind: "labels" | "assignees" | "draft", value: string, add: boolean, id?: number) {
    const row = await current();
    if (!["open", "opened"].includes(row.state)) throw new Error("Запрос закрыт.");
    const issue = project + "/issues/" + number;
    const stale = () => new Error("Данные изменились. Обновите обзор.");
    if (kind === "draft") {
      if (!!row.draft === add) throw stale();
      if (gh) {
        const op = add ? "convertPullRequestToDraft" : "markPullRequestReadyForReview";
        const query = `mutation($id:ID!){${op}(input:{pullRequestId:$id}){pullRequest{isDraft}}}`;
        const result = (await send("/graphql", "POST", { query, variables: { id: row.node_id } })) as {
          data?: Record<string, { pullRequest: { isDraft: boolean } }>;
        };
        if (result.data?.[op]?.pullRequest.isDraft !== add) throw new Error("Проверьте статус PR.");
      } else {
        if (!row.title || row.title !== head.title) throw stale();
        const title = add
          ? "Draft: " + row.title
          : row.title.replace(/^(?:\[(?:draft|wip)\]|\((?:draft|wip)\)|(?:draft|wip):)\s*/i, "");
        if (!title || title === row.title) throw stale();
        await send(mr, "PUT", { title });
      }
    } else if (kind === "labels") {
      if (row.labels?.some((l) => (typeof l === "string" ? l : l.name) === value) === add) throw stale();
      if (gh)
        await send(
          issue + "/labels" + (add ? "" : "/" + encodeURIComponent(value)),
          add ? "POST" : "DELETE",
          add ? { labels: [value] } : undefined,
        );
      else {
        if (value.includes(",")) throw new Error("Метки с запятой можно изменить в GitLab.");
        await send(mr, "PUT", { [add ? "add_labels" : "remove_labels"]: value });
      }
    } else {
      if (!id || !row.assignees || row.assignees.some((a) => a.id === id) === add) throw stale();
      if (gh) await send(issue + "/assignees", add ? "POST" : "DELETE", { assignees: [value] });
      else {
        const ids = row.assignees.map((a) => a.id).filter((n) => n !== id);
        if (add) ids.push(id);
        await send(mr, "PUT", { assignee_ids: ids.length ? ids : [0] });
      }
    }
    const saved = await current();
    const actual =
      kind === "draft"
        ? saved.draft
        : kind === "labels"
          ? saved.labels?.some((l) => (typeof l === "string" ? l : l.name) === value)
          : saved.assignees?.some((a) => a.id === id);
    if (actual !== add) throw new Error("Изменение не подтверждено. Проверьте запрос на сервере.");
    return saved;
  }
  return { members, assign, pipelines, jobs, start, change, milestones, setMilestone, labels, update };
}
