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

import { createEffect, createSignal, For, onCleanup, Show } from "solid-js";
import { connect } from "./inbox-api";
import { Avatar, type Detail, PipelineStatus } from "./inbox-detail";
import {
  type Milestone,
  type Run,
  type Job,
  type Member,
  jobCommand,
  runCommand,
  reviewersOf,
} from "./inbox-actions";

function message(error: unknown) {
  return error instanceof TypeError
    ? "Ответ не получен. Проверьте состояние на сервере."
    : String((error as Error).message);
}
export function Reviewers(props: { item: Detail }) {
  const item = props.item;
  const [users, setUsers] = createSignal(reviewersOf(item));
  const [open, toggle] = createSignal(false);
  const [query, search] = createSignal("");
  const [results, setResults] = createSignal<Member[]>([]);
  const [busy, working] = createSignal(false);
  const [error, setError] = createSignal("");
  const [pending, ask] = createSignal<{ user: Member; add: boolean }>();
  const gh = item.ref.host === "github.com";
  createEffect(() => {
    const text = query();
    if (!open() || pending()) return;
    setResults([]);
    setError("");
    if (!text.trim()) return;
    const c = new AbortController();
    const timer = setTimeout(async () => {
      try {
        const api = await connect(item.ref.host, c.signal);
        const members = await api.actions(item).members(text);
        if (c.signal.aborted) return;
        const rows = members.filter(
          (u) => u.username !== item.ref.author && !users().some((old) => old.id === u.id),
        );
        setResults(rows);
        if (!rows.length) setError("Нет подходящих участников");
      } catch (e) {
        if (!c.signal.aborted) setError(message(e));
      }
    }, 300);
    onCleanup(() => {
      c.abort();
      clearTimeout(timer);
    });
  });
  async function submit() {
    const op = pending();
    if (!op || busy()) return;
    working(true);
    setError("");
    try {
      const api = await connect(item.ref.host, new AbortController().signal);
      setUsers(await api.actions(item).assign(op.user, op.add));
      search("");
      ask(undefined);
    } catch (e) {
      setError(message(e));
    } finally {
      working(false);
    }
  }
  return (
    <>
      <div class="people">
        <strong>Ревьюеры</strong>
        <For each={users()} fallback={<span>Не назначены</span>}>
          {(u) => (
            <span>
              <Avatar name={u.username} />@{u.username}
            </span>
          )}
        </For>
        <Show when={["opened", "open"].includes(item.state)}>
          <button
            type="button"
            class="linkBtn"
            disabled={busy()}
            onClick={() => {
              ask(undefined);
              toggle(!open());
            }}
          >
            {open() ? "Закрыть" : "Изменить"}
          </button>
        </Show>
      </div>
      <Show when={open()}>
        <section class="manage">
          <Show
            when={!pending()}
            fallback={
              <>
                <p>
                  {pending()?.add ? "Назначить" : "Снять"} @{pending()?.user.username} · {item.ref.repo}{" "}
                  {gh ? "#" : "!"}
                  {item.ref.number}?
                </p>
                <button type="button" disabled={busy()} onClick={() => ask(undefined)}>
                  Отмена
                </button>
                <button type="button" disabled={busy()} class="primary" onClick={submit}>
                  Подтвердить
                </button>
              </>
            }
          >
            <For each={users()}>
              {(user) => (
                <div class="manageRow">
                  @{user.username}
                  <button type="button" onClick={() => ask({ user, add: false })}>
                    Снять
                  </button>
                </div>
              )}
            </For>
            <input
              type="search"
              value={query()}
              placeholder={gh ? "Точный логин GitHub" : "Имя или логин участника"}
              onInput={(e) => search(e.currentTarget.value)}
            />
            <For each={results()}>
              {(user) => (
                <div class="manageRow">
                  @{user.username} {user.name}
                  <button type="button" onClick={() => ask({ user, add: true })}>
                    Назначить
                  </button>
                </div>
              )}
            </For>
          </Show>
          {error() && <p role="alert">{error()}</p>}
        </section>
      </Show>
    </>
  );
}

const label: Record<string, string> = { play: "Запустить", retry: "Повторить", cancel: "Остановить" };
export function Pipelines(props: { item: Detail; stage?: string; close: () => void }) {
  const item = props.item;
  const [page, setPage] = createSignal(1);
  const github = item.ref.host === "github.com";
  const [log, openLog] = createSignal<Job>();
  const [text, output] = createSignal("");
  createEffect(() => {
    const job = log();
    if (!job) return;
    const controller = new AbortController();
    onCleanup(() => controller.abort());
    output("Загрузка…");
    void connect(item.ref.host, controller.signal)
      .then((api) => api.trace(item.ref, job.id))
      .then((value) => {
        if (!controller.signal.aborted) output(value);
      })
      .catch((e) => {
        if (!controller.signal.aborted) output(message(e));
      });
  });
  const [history, setHistory] = createSignal(false);
  const [runs, setRuns] = createSignal<Run[]>([]);
  const [run, select] = createSignal<Run>();
  const [jobs, setJobs] = createSignal<Job[]>([]);
  const [filter, setFilter] = createSignal(props.stage ?? "");
  createEffect(() => setFilter(props.stage ?? ""));
  const [busy, working] = createSignal(false);
  const [error, setError] = createSignal("");
  const [revision, reload] = createSignal(0);
  const [pending, ask] = createSignal<{ action: string; run?: Run; job?: Job }>();
  const api = async (signal: AbortSignal) => (await connect(item.ref.host, signal)).actions(item);
  createEffect(() => {
    revision();
    const n = page(),
      target = run(),
      list = history();
    const c = new AbortController();
    onCleanup(() => c.abort());
    working(true);
    setError("");
    setJobs([]);
    (async () => {
      const tools = await api(c.signal);
      const data = await tools.pipelines(n);
      if (c.signal.aborted) return;
      setRuns(data);
      if (list) return;
      const chosen = data.find((r) => r.id === (target?.id ?? item.head_pipeline?.id)) ?? data[0];
      if (!chosen) return;
      const rows = await tools.jobs(chosen);
      if (c.signal.aborted) return;
      setJobs(rows);
    })()
      .catch((e) => {
        if (!c.signal.aborted) setError(message(e));
      })
      .finally(() => {
        if (!c.signal.aborted) working(false);
      });
  });
  const active = () => runs().find((r) => r.id === (run()?.id ?? item.head_pipeline?.id)) ?? runs()[0];
  async function confirm() {
    const op = pending();
    if (!op || busy()) return;
    working(true);
    setError("");
    try {
      const tools = await api(new AbortController().signal);
      if (op.run) await tools.change(page(), op.run, op.job);
      else await tools.start();
      ask(undefined);
      if (!op.run) {
        setPage(1);
        setHistory(true);
      }
      reload((v) => v + 1);
    } catch (e) {
      setError(message(e));
      working(false);
    }
  }
  return (
    <section class="manage">
      <div class="manageRow">
        <strong>CI {history() ? "· Запуски" : active() ? "#" + active().id : ""}</strong>
        <button type="button" disabled={busy()} onClick={() => reload((v) => v + 1)}>
          Обновить
        </button>
        <button type="button" disabled={busy()} onClick={props.close}>
          Закрыть
        </button>
      </div>
      {error() && <p role="alert">{error()}</p>}
      <Show when={log()} keyed>
        {(job) => (
          <div>
            <div class="manageRow">
              <strong>{job.name}</strong>
              <button type="button" onClick={() => openLog(undefined)}>
                Закрыть лог
              </button>
            </div>
            <pre
              class="jobLog"
              ref={(el) =>
                createEffect(() => {
                  text();
                  queueMicrotask(() => (el.scrollTop = el.scrollHeight));
                })
              }
            >
              {text()}
            </pre>
          </div>
        )}
      </Show>
      <Show when={pending()} keyed>
        {(op) => (
          <div>
            <p>
              {op.action} · {op.job?.name}{" "}
              {op.run ? "#" + op.run.id + " · " + op.run.sha.slice(0, 8) : item.source_branch} · !
              {item.ref.number}?
            </p>
            <button type="button" disabled={busy()} onClick={() => ask(undefined)}>
              Отмена
            </button>
            <button type="button" class="primary" disabled={busy()} onClick={confirm}>
              Подтвердить
            </button>
          </div>
        )}
      </Show>
      <Show when={!busy() && !pending()} fallback={busy() ? "Загрузка…" : null}>
        <Show
          when={!history()}
          fallback={
            <>
              <For each={runs()}>
                {(r) => (
                  <button
                    type="button"
                    class="row"
                    onClick={() => {
                      select(r);
                      setHistory(false);
                      setFilter("");
                    }}
                  >
                    #{r.id} · {r.sha.slice(0, 8)} <PipelineStatus status={r.status} />
                  </button>
                )}
              </For>
              {page() > 1 && (
                <button type="button" onClick={() => setPage(page() - 1)}>
                  ← Назад
                </button>
              )}
              {runs().length === 20 && (
                <button type="button" onClick={() => setPage(page() + 1)}>
                  Далее →
                </button>
              )}
            </>
          }
        >
          <button type="button" onClick={() => setHistory(true)}>
            Все запуски
          </button>
          <Show when={active()} keyed>
            {(r) => (
              <>
                <Show when={!github && runCommand(r.status)}>
                  {(action) => (
                    <button
                      type="button"
                      onClick={() => ask({ action: label[action()] + " пайплайн", run: r })}
                    >
                      {label[action()]} пайплайн
                    </button>
                  )}
                </Show>
                <div class="manageRow">
                  <code>{r.sha.slice(0, 8)}</code>
                  <PipelineStatus status={r.status} />
                </div>
                {filter() && (
                  <button type="button" onClick={() => setFilter("")}>
                    Все стадии
                  </button>
                )}
                <For
                  each={[...new Set(jobs().map((j) => j.stage))].filter(
                    (stage) => !filter() || filter() === stage,
                  )}
                >
                  {(stage) => (
                    <>
                      <h4>{stage}</h4>
                      <For each={jobs().filter((job) => job.stage === stage)}>
                        {(job) => (
                          <div class="manageRow">
                            <a
                              target="_blank"
                              rel="noreferrer"
                              href={
                                "https://" +
                                item.ref.host +
                                "/" +
                                item.ref.repo +
                                (github ? "/actions/runs/" + r.id + "/job/" : "/-/jobs/") +
                                job.id
                              }
                            >
                              {job.name}
                            </a>
                            <PipelineStatus status={job.status} />
                            <button
                              type="button"
                              onClick={(e) => {
                                openLog(job);
                                e.currentTarget.closest(".manage")?.scrollIntoView({ block: "start" });
                              }}
                            >
                              Лог
                            </button>
                            <Show when={!github && jobCommand(job.status)}>
                              {(command) => (
                                <button
                                  type="button"
                                  onClick={() => ask({ action: label[command()] + " задание", run: r, job })}
                                >
                                  {label[command()]}
                                </button>
                              )}
                            </Show>
                          </div>
                        )}
                      </For>
                    </>
                  )}
                </For>
              </>
            )}
          </Show>
        </Show>
        {item.state === "opened" &&
          item.source_project_id &&
          item.source_project_id === item.target_project_id && (
            <button type="button" class="outline" onClick={() => ask({ action: "Запустить CI" })}>
              Запустить CI
            </button>
          )}
      </Show>
    </section>
  );
}

export function MilestoneEditor(props: { item: Detail }) {
  const item = props.item;
  const [current, setCurrent] = createSignal(item.milestone ?? null);
  const [open, toggle] = createSignal(false);
  const [rows, setRows] = createSignal<Milestone[]>([]);
  const [page, setPage] = createSignal(1);
  const [choice, select] = createSignal<Milestone | null>();
  const [busy, working] = createSignal(false);
  const [error, setError] = createSignal("");
  const controller = new AbortController();
  onCleanup(() => controller.abort());
  async function run(n?: number) {
    if (busy()) return;
    working(true);
    setError("");
    try {
      const actions = (await connect(item.ref.host, controller.signal)).actions(item);
      if (n) {
        setRows(await actions.milestones(n));
        setPage(n);
        toggle(true);
      } else {
        const selected = choice();
        if (selected === undefined) return;
        setCurrent(await actions.setMilestone(current(), selected));
        toggle(false);
        select(undefined);
      }
    } catch (e) {
      setError(message(e));
    } finally {
      working(false);
    }
  }
  return (
    <div class="attributeGroup version">
      <div class="people">
        <strong>Версия</strong>
        <button
          type="button"
          class="linkBtn"
          disabled={busy()}
          onClick={() => {
            if (!open()) void run(1);
            else {
              toggle(false);
              select(undefined);
              setError("");
            }
          }}
        >
          {open() ? "Отмена" : "Изменить"}
        </button>
      </div>
      {current()?.title ?? "Не назначена"}
      <Show when={busy()}> …</Show>
      <Show when={error()}>
        <p role="alert">{error()}</p>
      </Show>
      <Show when={open()}>
        <div class="versions">
          <Show
            when={choice() === undefined}
            fallback={
              <>
                <span>{choice() ? "Назначить " + choice()?.title + "?" : "Снять версию?"}</span>
                <button type="button" disabled={busy()} onClick={() => run()}>
                  Сохранить
                </button>
              </>
            }
          >
            <Show when={current()}>
              <button type="button" disabled={busy()} onClick={() => select(null)}>
                Снять версию
              </button>
            </Show>
            <For each={rows()} fallback="Нет активных версий">
              {(row) => (
                <button
                  type="button"
                  disabled={busy() || current()?.id === row.id}
                  onClick={() => select(row)}
                >
                  {row.title}
                </button>
              )}
            </For>
            <Show when={page() > 1}>
              <button type="button" disabled={busy()} onClick={() => run(page() - 1)}>
                Назад
              </button>
            </Show>
            <Show when={rows().length === 20}>
              <button type="button" disabled={busy()} onClick={() => run(page() + 1)}>
                Далее
              </button>
            </Show>
          </Show>
        </div>
      </Show>
    </div>
  );
}

type AttributesRow = import("./inbox-actions").Head;
type Change = { kind: "draft" | "assignees" | "labels"; value: string; add: boolean; id?: number };
export function Attributes(props: { item: Detail; changed: (head: AttributesRow) => void }) {
  const [row, set] = createSignal<AttributesRow>(props.item);
  const [mode, show] = createSignal<"labels" | "assignees">();
  const [filter, search] = createSignal("");
  const [page, go] = createSignal(1);
  const [list, options] = createSignal<Change[]>([]);
  const [pending, ask] = createSignal<Change>();
  const [error, fail] = createSignal("");
  const [saving, save] = createSignal(false);
  const writable = () => ["open", "opened"].includes(row().state);
  const assigned = () =>
    row().assignees?.map((u) => ({ value: u.username || u.login || "", id: u.id })) ?? [];
  const labels = () => row().labels?.map((l) => (typeof l === "string" ? l : l.name)) ?? [];
  async function actions(signal: AbortSignal) {
    return (await connect(props.item.ref.host, signal)).actions({
      ...props.item,
      title: row().title ?? props.item.title,
    });
  }
  function toggle(kind: "labels" | "assignees") {
    ask(undefined);
    fail("");
    search("");
    go(1);
    show(mode() === kind ? undefined : kind);
  }
  createEffect(() => {
    const kind = mode(),
      q = filter(),
      n = page();
    options([]);
    if (!kind) return;
    const c = new AbortController();
    const timer = setTimeout(
      async () => {
        try {
          const api = await actions(c.signal);
          const data =
            kind === "labels"
              ? (await api.labels(n)).map((l) => ({ kind, value: l.name, add: true }))
              : (await api.members(q)).map((u) => ({ kind, value: u.username, id: u.id, add: true }));
          if (!c.signal.aborted) options(data);
        } catch (e) {
          if (!c.signal.aborted) fail(message(e));
        }
      },
      kind === "labels" ? 0 : 250,
    );
    onCleanup(() => {
      c.abort();
      clearTimeout(timer);
    });
  });
  async function submit() {
    const op = pending();
    if (!op || saving()) return;
    save(true);
    fail("");
    try {
      const api = await actions(new AbortController().signal);
      const next = await api.update(op.kind, op.value, op.add, op.id);
      set(next);
      props.changed(next);
      show(undefined);
    } catch (e) {
      fail(message(e));
    } finally {
      save(false);
      ask(undefined);
    }
  }
  return (
    <section class="attributeGroup">
      <strong>Исполнители</strong>
      <div class="labels">
        <For each={assigned()} fallback="Не назначены">
          {(u) => <span>@{u.value}</span>}
        </For>
      </div>
      <strong>Метки</strong>
      <div class="labels">
        <For each={labels()} fallback="Нет меток">
          {(name) => <span>{name}</span>}
        </For>
      </div>
      <Show when={writable()}>
        <div class="threadActions">
          <button type="button" disabled={saving()} onClick={() => toggle("assignees")}>
            Исполнители
          </button>
          <button type="button" disabled={saving()} onClick={() => toggle("labels")}>
            Метки
          </button>
          <button
            type="button"
            disabled={saving()}
            onClick={() =>
              ask({ kind: "draft", value: row().draft ? "Готов к ревью" : "В черновики", add: !row().draft })
            }
          >
            {row().draft ? "Готов к ревью" : "В черновики"}
          </button>
        </div>
        <Show
          when={pending()}
          keyed
          fallback={
            <Show when={mode()} keyed>
              {(kind) => (
                <div class="manage">
                  {kind === "assignees" && (
                    <input
                      placeholder={
                        props.item.ref.host === "github.com" ? "Точный логин GitHub" : "Имя или логин"
                      }
                      onInput={(e) => search(e.currentTarget.value)}
                    />
                  )}
                  <For
                    each={
                      kind === "labels" ? labels().map((value) => ({ value, id: undefined })) : assigned()
                    }
                  >
                    {(v) => (
                      <button type="button" onClick={() => ask({ ...v, kind, add: false })}>
                        − {v.value}
                      </button>
                    )}
                  </For>
                  <For
                    each={list().filter((v) =>
                      kind === "labels"
                        ? !labels().includes(v.value)
                        : !assigned().some((a) => a.id === v.id),
                    )}
                  >
                    {(v) => (
                      <button type="button" onClick={() => ask(v)}>
                        ＋ {v.value}
                      </button>
                    )}
                  </For>
                  {page() > 1 && (
                    <button type="button" onClick={() => go(page() - 1)}>
                      Назад
                    </button>
                  )}
                  {kind === "labels" && list().length === 30 && (
                    <button type="button" onClick={() => go(page() + 1)}>
                      Далее
                    </button>
                  )}
                </div>
              )}
            </Show>
          }
        >
          {(op) => (
            <div>
              <p>
                {op.kind === "draft" ? "" : op.add ? "Добавить " : "Снять "}
                {op.value}?
              </p>
              <button type="button" disabled={saving()} onClick={submit}>
                Подтвердить
              </button>
              <button type="button" disabled={saving()} onClick={() => ask(undefined)}>
                Отмена
              </button>
            </div>
          )}
        </Show>
      </Show>
      {error() && <p role="alert">{error()}</p>}
    </section>
  );
}
