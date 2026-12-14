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
import { Avatar, type Detail } from "./inbox-ui";
import {
  type Milestone,
  type Member,
  reviewersOf,
} from "./inbox-actions";

export function message(error: unknown) {
  return error instanceof TypeError
    ? "No response. Check status on the server."
    : String((error as Error).message);
}
export function Reviewers(props: { item: Detail }) {
  const item = props.item;
  const [users, setUsers] = createSignal(reviewersOf(item));
  const refresh = (event: Event) => {
    const { repository, number, reviewers } = (event as CustomEvent).detail;
    if (number === item.ref.number && repository === "https://" + item.ref.host + "/" + item.ref.repo)
      setUsers(reviewers);
  };
  document.addEventListener("pt-reviewers", refresh);
  onCleanup(() => document.removeEventListener("pt-reviewers", refresh));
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
        if (!rows.length) setError("No matching members");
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
        <strong>Reviewers</strong>
        <For each={users()} fallback={<span>None</span>}>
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
            {open() ? "Close" : "Edit"}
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
                  {pending()?.add ? "Assign" : "Remove"} @{pending()?.user.username} · {item.ref.repo}{" "}
                  {gh ? "#" : "!"}
                  {item.ref.number}?
                </p>
                <button type="button" disabled={busy()} onClick={() => ask(undefined)}>
                  Cancel
                </button>
                <button type="button" disabled={busy()} class="primary" onClick={submit}>
                  Confirm
                </button>
              </>
            }
          >
            <For each={users()}>
              {(user) => (
                <div class="manageRow">
                  @{user.username}
                  <button type="button" onClick={() => ask({ user, add: false })}>
                    Remove
                  </button>
                </div>
              )}
            </For>
            <input
              type="search"
              value={query()}
              placeholder={gh ? "Exact GitHub username" : "Member name or username"}
              onInput={(e) => search(e.currentTarget.value)}
            />
            <For each={results()}>
              {(user) => (
                <div class="manageRow">
                  @{user.username} {user.name}
                  <button type="button" onClick={() => ask({ user, add: true })}>
                    Assign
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
        <strong>Revision</strong>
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
          {open() ? "Cancel" : "Edit"}
        </button>
      </div>
      {current()?.title ?? "None"}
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
                <span>{choice() ? "Assign " + choice()?.title + "?" : "Remove milestone?"}</span>
                <button type="button" disabled={busy()} onClick={() => run()}>
                  Save
                </button>
              </>
            }
          >
            <Show when={current()}>
              <button type="button" disabled={busy()} onClick={() => select(null)}>
                Remove milestone
              </button>
            </Show>
            <For each={rows()} fallback="No active revisions">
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
                Back
              </button>
            </Show>
            <Show when={rows().length === 20}>
              <button type="button" disabled={busy()} onClick={() => run(page() + 1)}>
                Next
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
      <strong>Assignees</strong>
      <div class="labels">
        <For each={assigned()} fallback="None">
          {(u) => <span>@{u.value}</span>}
        </For>
      </div>
      <strong>Labels</strong>
      <div class="labels">
        <For each={labels()} fallback="No labels">
          {(name) => <span>{name}</span>}
        </For>
      </div>
      <Show when={writable()}>
        <div class="threadActions">
          <button type="button" disabled={saving()} onClick={() => toggle("assignees")}>
            Assignees
          </button>
          <button type="button" disabled={saving()} onClick={() => toggle("labels")}>
            Labels
          </button>
          <button
            type="button"
            disabled={saving()}
            onClick={() =>
              ask({ kind: "draft", value: row().draft ? "Ready for review" : "Save draft", add: !row().draft })
            }
          >
            {row().draft ? "Ready for review" : "Save draft"}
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
                        props.item.ref.host === "github.com" ? "Exact GitHub username" : "Name or username"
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
                      Back
                    </button>
                  )}
                  {kind === "labels" && list().length === 30 && (
                    <button type="button" onClick={() => go(page() + 1)}>
                      Next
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
                {op.kind === "draft" ? "" : op.add ? "Add " : "Remove "}
                {op.value}?
              </p>
              <button type="button" disabled={saving()} onClick={submit}>
                Confirm
              </button>
              <button type="button" disabled={saving()} onClick={() => ask(undefined)}>
                Cancel
              </button>
            </div>
          )}
        </Show>
      </Show>
      {error() && <p role="alert">{error()}</p>}
    </section>
  );
}
