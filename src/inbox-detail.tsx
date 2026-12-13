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

import { Reactions } from "./components/Reactions";
import { draftKey, draftPrefix, readDrafts, writeDraft } from "./local-drafts";
import { keep, reviewKey } from "./offline";
import { Pipelines, Reviewers, MilestoneEditor, Attributes } from "./inbox-controls";
import { toggleTask } from "./checklist";
import { marked, type Token } from "marked";
import { createEffect, onMount, createSignal, For, type JSX, onCleanup, Show } from "solid-js";
import { makeProvider } from "./providers";
import { applySettings } from "./theme";
import { renderLineHTML, resolveLang, type Range, parseDiff, discussionLines, type DiffFile } from "./diff";
import type { Commit, Thread } from "./types";
import { connect, type Stage, type Stats } from "./inbox-api";
import type { RequestRef } from "./requests";

export type Detail = Awaited<ReturnType<Awaited<ReturnType<typeof connect>>["detail"]>>;

const paths = {
  commit: "M2 12h5m10 0h5M17 12a5 5 0 1 1-10 0 5 5 0 1 1 10 0",
  review: "M3 5h18v14H3z M3 13h5l2 3h4l2-3h5",
  mine: "M16 8a4 4 0 1 1-8 0 4 4 0 0 1 8 0 M4 21a8 7 0 0 1 16 0",
  folder: "M3 6V4h7l3 3h8v13H3z M3 10h18",
  history: "M3 5v5h5 M3 10a9 9 0 1 1 1 7 M12 7v5l3 2",
  branch:
    "M7 8v8 M7 8a2.5 2.5 0 1 0 0-5 2.5 2.5 0 0 0 0 5 M7 21a2.5 2.5 0 1 0 0-5 2.5 2.5 0 0 0 0 5 M17 21a2.5 2.5 0 1 0 0-5 2.5 2.5 0 0 0 0 5 M17 16V9q0-4-5-4m3-3-3 3 3 3",
  diff: "M3 3h18v18H3z M9 9h6 M12 6v6 M9 16h6",
  chat: "M3 4h18v13H9l-5 4v-4H3z M7 9h10 M7 12h6",
  search: "M16 16l5 5 M18 10.5a7.5 7.5 0 1 1-15 0 7.5 7.5 0 1 1 15 0",
  external: "M13 4h7v7 M20 4 10 14 M10 5H4v15h15v-6",
  file: "M5 3h9l5 5v13H5z M14 3v6h5 M9 13h6 M9 16h5",
  expand: "M4 10V4h6 M14 4h6v6 M20 14v6h-6 M10 20H4v-6",
};
export function Icon(props: { name: keyof typeof paths }) {
  return (
    <svg
      aria-hidden="true"
      width="17"
      height="17"
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      stroke-width="1.75"
      stroke-linecap="round"
      stroke-linejoin="round"
    >
      <path d={paths[props.name]} />
    </svg>
  );
}
export function Avatar(props: { name?: string }) {
  const initials = () =>
    props.name
      ?.split(/[._-]/)
      .slice(0, 2)
      .map((p) => p.charAt(0))
      .join("")
      .toUpperCase() || "?";
  return (
    <span
      aria-hidden="true"
      class="avatar"
      style={{ "--h": String(((props.name?.charCodeAt(0) || 0) * 29) % 220) }}
    >
      {initials()}
    </span>
  );
}
export function Age(props: { date?: string }) {
  const stamp = Date.parse(props.date ?? "");
  if (!Number.isFinite(stamp)) return null;
  const mins = (stamp - Date.now()) / 60000;
  const unit = Math.abs(mins) < 60 ? "minute" : Math.abs(mins) < 1440 ? "hour" : "day";
  return (
    <time title={new Date(stamp).toLocaleString("ru")}>
      {new Intl.RelativeTimeFormat("ru", { numeric: "auto", style: "short" }).format(
        Math.round(mins / (unit === "minute" ? 1 : unit === "hour" ? 60 : 1440)),
        unit,
      )}
    </time>
  );
}
export function Counts(props: { n: Stats }) {
  return (
    <span class="counts">
      <span>+{props.n.additions}</span>
      <span>−{props.n.deletions}</span>
    </span>
  );
}
export function PipelineStatus(props: { status: string }) {
  const titles: Record<string, string> = {
    success: "Пройден",
    failed: "Ошибка",
    running: "Выполняется",
    pending: "В очереди",
    canceled: "Отменён",
    manual: "Вручную",
    skipped: "Пропущен",
  };
  return (
    <span class="ci" data-state={props.status}>
      <i />
      {titles[props.status] ?? props.status}
    </span>
  );
}

// Render Markdown as elements. Never inject server HTML or load embedded remote images.
function Markdown(props: {
  text: string;
  repo: string;
  toggle?: (index: number, checked: boolean) => Promise<void>;
  busy?: boolean;
}) {
  let index = 0;
  function checkbox(text: string, checked: boolean, id: number) {
    return (
      <input
        type="checkbox"
        aria-label={text.split("\n")[0]}
        disabled={!props.toggle}
        aria-disabled={props.busy || !props.toggle}
        checked={checked}
        onChange={async (event) => {
          const input = event.currentTarget;
          const value = input.checked;
          if (!props.toggle || props.busy) {
            input.checked = !value;
            return;
          }
          try {
            await props.toggle(id, value);
          } catch {
            input.checked = !value;
          }
        }}
      />
    );
  }
  function nodes(tokens: Token[]): JSX.Element {
    return tokens.map((t): JSX.Element => {
      const child = () => ("tokens" in t && t.tokens ? nodes(t.tokens) : "text" in t ? t.text : t.raw);
      switch (t.type) {
        case "space":
          return null;
        case "heading":
          return <h4>{child()}</h4>;
        case "paragraph":
          return <p>{child()}</p>;
        case "strong":
          return <strong>{child()}</strong>;
        case "em":
          return <em>{child()}</em>;
        case "del":
          return <del>{child()}</del>;
        case "hr":
          return <hr />;
        case "br":
          return <br />;
        case "blockquote":
          return <blockquote>{child()}</blockquote>;
        case "code":
          return (
            <pre>
              <code>{t.text}</code>
            </pre>
          );
        case "codespan":
          return <code>{t.text}</code>;
        case "list":
          return t.ordered ? <ol>{nodes(t.items)}</ol> : <ul>{nodes(t.items)}</ul>;
        case "list_item":
          return (
            <li classList={{ task: t.task }}>
              {t.task && checkbox(t.text, !!t.checked, index++)}
              {child()}
            </li>
          );
        case "table":
          return (
            <div class="table">
              <table>
                <thead>
                  <tr>
                    {t.header.map((c: { tokens: Token[] }) => (
                      <th>{nodes(c.tokens)}</th>
                    ))}
                  </tr>
                </thead>
                <tbody>
                  {t.rows.map((r: { tokens: Token[] }[]) => (
                    <tr>
                      {r.map((c) => (
                        <td>{nodes(c.tokens)}</td>
                      ))}
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          );
        case "link":
        case "image": {
          try {
            const u = new URL(t.href, props.repo);
            if (["https:", "http:"].includes(u.protocol))
              return (
                <a target="_blank" rel="noreferrer" href={u.href}>
                  {child() || u.host}
                </a>
              );
          } catch {}
          return child();
        }
        case "html":
          return t.raw.replace(/<!--[\s\S]*?-->/g, "");
        case "text":
          return child();
        default:
          return t.raw;
      }
    });
  }
  function content() {
    index = 0;
    try {
      return nodes(marked.lexer(props.text));
    } catch {
      return props.text;
    }
  }
  return <div class="markdown">{content()}</div>;
}

function Commits(props: { request: RequestRef; choose: (sha: string) => void }) {
  const [rows, setRows] = createSignal<Commit[]>();
  const [failed, setFailed] = createSignal(false);
  async function load() {
    setFailed(false);
    try {
      const provider = makeProvider(new URL(props.request.url + ".diff"))!;
      await provider.init();
      setRows(await provider.commits());
    } catch {
      setFailed(true);
    }
  }
  onMount(load);
  return (
    <div class="commitList">
      <Show when={failed()}>
        <button type="button" class="linkBtn" onClick={load}>
          Не удалось загрузить коммиты · Повторить
        </button>
      </Show>
      <For each={rows()} fallback={!failed() && (rows() ? "Нет коммитов" : "Загрузка…")}>
        {(c) => (
          <button type="button" class="threadPreview" onClick={() => props.choose(c.sha)}>
            <strong>{c.title}</strong>
            <span class="noteAuthor">
              <Avatar name={c.author} />
              {c.author} · <Age date={c.date} />
              <code>{c.short}</code>
            </span>
          </button>
        )}
      </For>
    </div>
  );
}

function NoteAuthor(props: { name: string; date: string }) {
  const match = /^(project|group)_(\d+)_bot(?:_\w+)?$/.exec(props.name);
  const name = match ? (match[1] === "project" ? "Бот проекта" : "Бот группы") + " #" + match[2] : props.name;
  return (
    <span class="noteAuthor" title={props.name}>
      <Avatar name={name} />
      {name} · <Age date={props.date} />
    </span>
  );
}

function threadLabel(t: Thread) {
  if (t.outdated)
    return t.outdated.path + (t.outdated.line ? " · " + t.outdated.line : "") + " · Устаревшая версия";
  const p = t.pos;
  return p
    ? p.path + " · " + (p.newLine ? "head " + p.newLine : "base " + p.oldLine)
    : "Общий или устаревший";
}

function DiscussionCode(props: {
  thread: Thread;
  syntax: boolean;
  head?: string;
  files: () => Promise<DiffFile[]>;
  jump: () => void;
}) {
  const pos = props.thread.pos!;
  const stale = !!pos.headSha && pos.headSha !== props.head;
  const left = pos.side === "old";
  const end = left ? pos.oldLine : pos.newLine;
  let root!: HTMLDivElement;
  const [rows, show] = createSignal<ReturnType<typeof discussionLines>>();
  const [extra, setExtra] = createSignal(0);
  const [more, setMore] = createSignal(false);
  let file: DiffFile | undefined;
  function expand(count: number) {
    if (!file || !end) return;
    const context = (n: number) => discussionLines(file!, left, end, pos.startLine ?? end, n);
    const lines = context(count);
    show(lines);
    setExtra(count);
    setMore(context(count + 10).length > lines.length);
  }
  const [tokens, setTokens] = createSignal<Range[][]>([]);
  createEffect(() => {
    const lines = rows();
    if (!props.syntax || !lines?.length) {
      setTokens([]);
      return;
    }
    const side = (skip: string) => lines.map((r) => (r.line.t === skip ? "" : r.line.s)).join("\n");
    const old = lines.some((r) => r.line.t === "-") ? side("+") : "";
    const next = side("-");
    const lang = resolveLang(pos.path, next || old);
    if (!lang || old.length + next.length > 300 * 1024) return;
    let active = true;
    onCleanup(() => {
      active = false;
    });
    void chrome.runtime
      .sendMessage({ type: "highlight", lang, old, new: next })
      .then((result) => {
        if (active && result)
          setTokens(lines.map((r, i) => result[r.line.t === "-" ? "old" : "new"]?.[i] ?? []));
      })
      .catch(() => {});
  });
  onMount(() => {
    if (stale || !end) return;
    const observer = new IntersectionObserver(
      (entries) => {
        if (!entries.some((e) => e.isIntersecting)) return;
        observer.disconnect();
        void props
          .files()
          .then((files) => {
            file = files.find((f) =>
              left ? f.oldPath === (pos.oldPath || pos.path) : f.newPath === pos.path,
            );
            if (file) expand(0);
            else show([]);
          })
          .catch(() => show([]));
      },
      { rootMargin: "400px" },
    );
    observer.observe(root);
    const resize = new ResizeObserver(() =>
      root.classList.toggle("scrollable", root.scrollWidth > root.clientWidth),
    );
    resize.observe(root);
    onCleanup(() => {
      observer.disconnect();
      resize.disconnect();
    });
  });
  return (
    <>
      <div ref={root} class="discussionCode">
        <Show
          when={rows()?.length}
          fallback={
            <small>
              {stale ? "Устаревшая версия" : rows() || !end ? "Фрагмент недоступен" : "Загрузка фрагмента…"}
            </small>
          }
        >
          <button type="button" aria-label="Перейти к строке в диффе" onClick={props.jump}>
            <For each={rows()}>
              {(r, i) => (
                <span class="codeRow" data-sign={r.line.t} data-marked={r.marked}>
                  <span>{r.before}</span>
                  <span>{r.after}</span>
                  <b>{r.line.t}</b>
                  <span innerHTML={renderLineHTML(r.line.s, tokens()[i()], null)} />
                </span>
              )}
            </For>
          </button>
        </Show>
      </div>
      <Show when={more()}>
        <button class="linkBtn" type="button" onClick={() => expand(extra() + 10)}>
          Ещё строки
        </button>
      </Show>
      <Show when={extra()}>
        <button class="linkBtn" type="button" onClick={() => expand(0)}>
          Свернуть код
        </button>
      </Show>
    </>
  );
}

function Threads(props: {
  head?: string;
  request: RequestRef;
  repo: string;
  active: boolean;

  jump: (t: Thread) => void;
  changed: () => void;
}) {
  const provider = makeProvider(new URL(props.request.url + ".diff"))!;
  const [syntax, setSyntax] = createSignal(false);
  onMount(() => {
    const loadStyle = async () => {
      const saved = await chrome.storage.sync.get(["settings", "customThemes"]);
      const settings = (saved.settings ?? {}) as { noSyntax?: boolean };
      applySettings(settings, (saved.customThemes ?? {}) as Record<string, string>);
      setSyntax(!settings.noSyntax);
    };
    const changed = (changes: Record<string, chrome.storage.StorageChange>) => {
      if (changes.settings || changes.customThemes) void loadStyle();
    };
    chrome.storage.sync.onChanged.addListener(changed);
    onCleanup(() => chrome.storage.sync.onChanged.removeListener(changed));
    void loadStyle();
  });
  let source: Promise<DiffFile[]> | undefined;
  async function files() {
    return (source ??= (async () => {
      const raw = await provider.rawDiff!("diff");
      if (!props.head || (await provider.info()).headSha !== props.head) throw new Error("Запрос изменился");
      return parseDiff(raw).files;
    })());
  }
  function context(t: Thread) {
    return (
      t.pos && (
        <DiscussionCode
          syntax={syntax()}
          thread={t}
          head={props.head}
          files={files}
          jump={() => props.jump(t)}
        />
      )
    );
  }
  const [threads, setThreads] = createSignal<Thread[]>([]);
  const [busy, working] = createSignal(false);
  const [error, fail] = createSignal("");
  const [resolved, showResolved] = createSignal(false);
  const [selected, select] = createSignal<Thread["id"]>();
  const [answer, edit] = createSignal("");
  const [confirm, ask] = createSignal<Thread["id"]>();
  const [queued, setQueued] = createSignal<Thread["id"]>();
  const current = () => threads().find((t) => t.id === selected());
  const unresolved = () => threads().filter((t) => t.resolvable && !t.resolved);
  const [events, showEvents] = createSignal(true);
  const [identity, identify] = createSignal<import("./types").Me | null>(null);
  const [scope, choose] = createSignal("Все");
  const visible = () =>
    threads().filter((t) => {
      if (t.event) return scope() === "Все" && events();
      const me = identity();
      if (scope() === "Нерешённые") return t.resolvable && !t.resolved;
      if (scope() === "Мои") return !!me && t.notes.some((n) => n.authorId === me.id);
      if (scope() === "Боты") return t.notes.some((n) => n.bot);
      if (scope() === "Упоминания")
        return (
          !!me?.login &&
          t.notes.some((n) =>
            [...n.body.matchAll(/(?:^|[^\w@])@([\w.-]+)/g)].some(
              (m) => m[1].replace(/\.+$/, "").toLowerCase() === me.login!.toLowerCase(),
            ),
          )
        );
      return resolved() || !t.resolved;
    });
  let root!: HTMLDivElement;
  const [comment, compose] = createSignal("");
  let generation = 0;
  const drafts = new Map<Thread["id"], string>();
  let prefix = "";
  function persistDraft(id: string, body: string) {
    if (!prefix || !props.head) return;
    void writeDraft(draftKey(prefix, props.head, id), body).catch(() =>
      fail("Не удалось сохранить черновик"),
    );
  }
  function restore(key: string, value: unknown) {
    if (!prefix || !key.startsWith(prefix)) return;
    const [sha, id] = JSON.parse(key.slice(prefix.length));
    if (sha !== props.head) return;
    const text = typeof value === "string" ? value : "";
    if (id === "general" && comment() !== text) compose(text);
    if (id.startsWith("reply:")) {
      const threadId = id.slice(6);
      if (text) drafts.set(threadId, text);
      else drafts.delete(threadId);
      if (String(replying() ?? selected()) === threadId) edit(text);
    }
  }
  onMount(() => {
    const sync = (changes: Record<string, chrome.storage.StorageChange>) => {
      for (const [key, change] of Object.entries(changes)) restore(key, change.newValue);
    };
    chrome.storage.local.onChanged.addListener(sync);
    onCleanup(() => chrome.storage.local.onChanged.removeListener(sync));
  });
  const [replying, replyTo] = createSignal<Thread["id"]>();
  function beginReply(t: Thread) {
    edit(drafts.get(String(t.id)) ?? "");
    replyTo(t.id);
    fail("");
  }
  function replyForm(t: Thread, inline: boolean) {
    return (
      <div class="replyForm">
        <textarea
          ref={(el) => {
            if (inline) queueMicrotask(() => el.focus());
          }}
          disabled={busy()}
          rows="3"
          placeholder="Ответить…"
          aria-label="Ответ"
          value={answer()}
          onInput={(e) => {
            edit(e.currentTarget.value);
            if (answer()) drafts.set(String(t.id), answer());
            else drafts.delete(String(t.id));
            persistDraft("reply:" + t.id, answer());
          }}
        />
        <Show when={provider.can.drafts && provider.postDraft}>
          <button
            type="button"
            class="outline"
            disabled={busy() || !answer().trim()}
            onClick={() => save(t, "draft")}
          >
            В ревью
          </button>
        </Show>
        <button
          type="button"
          class="primary"
          disabled={busy() || !answer().trim()}
          onClick={() => save(t, "reply")}
        >
          Отправить ответ
        </button>
        <Show when={inline}>
          <button type="button" disabled={busy()} onClick={() => replyTo(undefined)}>
            Свернуть
          </button>
          <Show when={error()}>
            <div role="alert">{error()}</div>
          </Show>
        </Show>
      </div>
    );
  }
  function controls(t: Thread) {
    return (
      <>
        <Show when={queued() === t.id}>
          <small role="status">Ответ добавлен в ревью</small>
        </Show>
        <Show when={t.resolvable}>
          <button
            type="button"
            class="linkBtn"
            disabled={busy()}
            onClick={() => (confirm() === t.id ? save(t, "resolve") : ask(t.id))}
          >
            {confirm() === t.id ? "Подтвердить" : t.resolved ? "Переоткрыть" : "Решить"}
          </button>
          <Show when={confirm() === t.id}>
            <button type="button" disabled={busy()} onClick={() => ask()}>
              Отмена
            </button>
          </Show>
        </Show>
      </>
    );
  }
  function open(t?: Thread) {
    replyTo(undefined);
    select(t?.id);
    ask();
    fail("");
    edit(t ? (drafts.get(String(t.id)) ?? "") : "");
    root.scrollIntoView({ block: "start" });
  }
  async function load() {
    const n = ++generation;
    working(true);
    fail("");
    try {
      await provider.init();
      const [rows, me] = await Promise.all([provider.threads(true, true), provider.me().catch(() => null)]);
      if (n !== generation) return;
      identify(me);
      if (!prefix && me?.id != null) {
        prefix = draftPrefix(props.request.url, me.id);
        const saved = await readDrafts(prefix).catch(() => ({}));
        if (n !== generation) return;
        for (const [key, value] of Object.entries(saved)) restore(key, value);
      }
      if (n !== generation) return;
      if (props.head)
        void reviewKey(props.request.url)
          .then((key) => (key ? keep(key + "/threads/" + props.head, rows) : undefined))
          .catch(() => {});
      setThreads(
        rows
          .filter((t) => t.notes.length)
          .sort((a, b) => Date.parse(a.notes[0].createdAt) - Date.parse(b.notes[0].createdAt)),
      );
    } catch {
      if (n === generation) fail("Не удалось загрузить обсуждения.");
    } finally {
      if (n === generation) working(false);
    }
  }
  let saving = false;
  createEffect(() => {
    if (props.active && !saving) void load();
  });
  async function save(t: Thread, action: "reply" | "draft" | "resolve") {
    const reply = action !== "resolve";
    if (busy() || (reply && !answer().trim())) return;
    saving = true;
    working(true);
    fail("");
    try {
      if (reply) {
        if (props.head && (await provider.info()).headSha !== props.head) {
          fail("HEAD изменился. Ответ сохранён локально. Обновите обзор.");
          return;
        }
        if (action === "draft") {
          await provider.postDraft!(null, answer(), String(t.id));
          setQueued(t.id);
        } else await provider.reply(t, answer());
        drafts.delete(String(t.id));
        persistDraft("reply:" + t.id, "");
        replyTo(undefined);
        edit("");
      } else await provider.resolveThread(t, !t.resolved);
      ask();
      props.changed();
      await load();
    } catch {
      fail("Не удалось подтвердить изменение. Проверьте обсуждение на сервере.");
    } finally {
      saving = false;
      working(false);
    }
  }
  async function post() {
    if (busy() || !comment().trim()) return;
    saving = true;
    working(true);
    fail("");
    try {
      const api = await connect(props.request.host, new AbortController().signal);
      await api.comment(props.request, comment());
      compose("");
      persistDraft("general", "");
      props.changed();
      await load();
    } catch {
      fail("Не удалось подтвердить отправку. Проверьте обсуждение на сервере.");
    } finally {
      saving = false;
      working(false);
    }
  }
  return (
    <div class="conversations" ref={root}>
      <h3>Обсуждения</h3>
      <Show when={error()}>
        <p role="alert">
          {error()}{" "}
          <button type="button" class="linkBtn" onClick={load}>
            Обновить
          </button>
        </p>
      </Show>
      <Show
        when={current()}
        keyed
        fallback={
          <>
            <div class="threadTotals">
              <select
                aria-label="Фильтр обсуждений"
                value={scope()}
                onChange={(e) => choose(e.currentTarget.value)}
              >
                <For each={["Все", "Мои", "Нерешённые", "Упоминания", "Боты"]}>
                  {(label) => <option>{label}</option>}
                </For>
              </select>
              <span>
                {busy()
                  ? "Загрузка…"
                  : "Всего " +
                    threads().filter((t) => !t.event).length +
                    " · Нерешённых " +
                    unresolved().length}
              </span>
              <label>
                События{" "}
                <input
                  type="checkbox"
                  disabled={scope() !== "Все"}
                  checked={events()}
                  onChange={(e) => showEvents(e.currentTarget.checked)}
                />
              </label>
              <label>
                Показать решённые
                <input
                  type="checkbox"
                  disabled={scope() !== "Все"}
                  checked={resolved()}
                  onChange={(e) => showResolved(e.currentTarget.checked)}
                />
              </label>
            </div>
            <For each={visible()} fallback={!busy() && !error() && <p>Здесь пока нет обсуждений</p>}>
              {(t) => {
                const note = t.notes[0];
                if (t.event)
                  return (
                    <div class="activityEvent">
                      <NoteAuthor name={note.author} date={note.createdAt} />
                      <Markdown repo={props.repo} text={note.body} />
                    </div>
                  );
                const [expanded, toggle] = createSignal(false);
                return (
                  <section class="threadPreview">
                    <span class="threadPath">
                      {t.resolved ? "✓" : "○"} {threadLabel(t)}
                    </span>
                    {context(t)}
                    <NoteAuthor name={note.author} date={note.createdAt} />
                    <Reactions note={note} react={provider.react} user={identity()?.id} />
                    <Markdown repo={props.repo} text={note.body} />
                    <Show when={expanded()}>
                      <For each={t.notes.slice(1)}>
                        {(reply) => (
                          <section class="conversationNote">
                            <NoteAuthor name={reply.author} date={reply.createdAt} />
                            <Reactions note={reply} react={provider.react} user={identity()?.id} />
                            <Markdown repo={props.repo} text={reply.body} />
                          </section>
                        )}
                      </For>
                    </Show>
                    <div class="threadActions">
                      <Show when={t.notes.length > 1}>
                        <button
                          type="button"
                          class="linkBtn"
                          aria-expanded={expanded()}
                          onClick={() => toggle(!expanded())}
                        >
                          {expanded() ? "Скрыть ответы" : "Ответы · " + (t.notes.length - 1)}
                        </button>
                      </Show>
                      <Show when={replying() !== t.id}>
                        <button type="button" class="linkBtn" disabled={busy()} onClick={() => beginReply(t)}>
                          Ответить
                        </button>
                      </Show>
                      <button type="button" class="linkBtn" disabled={busy()} onClick={() => open(t)}>
                        Открыть тред
                      </button>
                      <Show when={t.pos && (!t.pos.headSha || t.pos.headSha === props.head)}>
                        <button type="button" class="linkBtn" onClick={() => props.jump(t)}>
                          К строке
                        </button>
                      </Show>
                      {controls(t)}
                    </div>
                    <Show when={replying() === t.id}>{replyForm(t, true)}</Show>
                  </section>
                );
              }}
            </For>
          </>
        }
      >
        {(t) => (
          <>
            <div class="threadTotals">
              <button type="button" class="linkBtn" disabled={saving && busy()} onClick={() => open()}>
                ← Обсуждения
              </button>
              <span class="threadPath">{threadLabel(t)}</span>
              <Show when={t.pos && (!t.pos.headSha || t.pos.headSha === props.head)}>
                <button type="button" class="linkBtn" onClick={() => props.jump(t)}>
                  К строке
                </button>
              </Show>
            </div>
            {context(t)}
            <For each={t.notes}>
              {(note) => (
                <section class="conversationNote">
                  <NoteAuthor name={note.author} date={note.createdAt} />
                  <Reactions note={note} react={provider.react} user={identity()?.id} />
                  <Markdown text={note.body} repo={props.repo} />
                </section>
              )}
            </For>
            {controls(t)}
            {replyForm(t, false)}
          </>
        )}
      </Show>
      <Show when={!current()}>
        <textarea
          rows="3"
          aria-label="Новый комментарий"
          placeholder="Новый комментарий…"
          value={comment()}
          disabled={busy()}
          onInput={(e) => {
            compose(e.currentTarget.value);
            persistDraft("general", comment());
          }}
        />
        <button type="button" class="primary" disabled={busy() || !comment().trim()} onClick={post}>
          Отправить комментарий
        </button>
      </Show>
    </div>
  );
}

function StageChain(props: { request: RequestRef; id: number; choose: (name: string) => void }) {
  let element!: HTMLSpanElement;
  const [stages, setStages] = createSignal<Stage[]>([]);
  onMount(() => {
    const abort = new AbortController();
    const observer = new IntersectionObserver(
      (entries) => {
        if (!entries.some((e) => e.isIntersecting)) return;
        observer.disconnect();
        connect(props.request.host, abort.signal)
          .then((api) => api.stages(props.request, props.id))
          .then(setStages)
          .catch(() => {
            /* The pipeline link still works on older GitLab versions. */
          });
      },
      { rootMargin: "180px" },
    );
    observer.observe(element);
    onCleanup(() => {
      observer.disconnect();
      abort.abort();
    });
  });
  return (
    <span class="chain" ref={element}>
      <For each={stages()}>
        {(s) => (
          <button
            type="button"
            aria-label={s.name}
            onClick={() => props.choose(s.name)}
            title={s.name + " · " + s.status}
            data-state={s.status}
          >
            {s.status === "success"
              ? "✓"
              : s.status === "failed"
                ? "×"
                : s.status === "skipped"
                  ? "»"
                  : s.status === "running"
                    ? "◐"
                    : "−"}
          </button>
        )}
      </For>
    </span>
  );
}

export function Overview(props: { item: Detail; stats?: Stats }) {
  const item = props.item,
    r = item.ref;
  const [draft, setDraft] = createSignal(!!r.draft);
  const [title, setTitle] = createSignal(item.title);
  const gh = r.host === "github.com";
  const repo = "https://" + r.host + "/" + r.repo + "/";
  const [stage, setStage] = createSignal<string>();
  let frame: HTMLIFrameElement | undefined;
  let finishTimer: number | undefined;
  onCleanup(() => clearInterval(finishTimer));
  function chooseCommit(sha: string) {
    switchTab("diff");
    let tries = 0;
    finishTimer = window.setInterval(() => {
      const doc = frame?.contentDocument;
      const row = doc?.querySelector<HTMLElement>('.pt-commit[data-sha="' + CSS.escape(sha) + '"]');
      if (row) {
        clearInterval(finishTimer);
        row.click();
      } else if (++tries > 100) {
        clearInterval(finishTimer);
        switchTab("commits");
        setFailure("Коммит недоступен. Обновите обзор.");
      }
    }, 100);
  }
  function jumpThread(t: Thread) {
    switchTab("diff");
    let attempts = 0;
    finishTimer = window.setInterval(() => {
      const doc = frame?.contentDocument;
      if (doc?.documentElement.hasAttribute("data-review-ready")) {
        clearInterval(finishTimer);
        doc.dispatchEvent(new CustomEvent("pt-jump-thread", { detail: t.id }));
      } else if (++attempts > 100) clearInterval(finishTimer);
    }, 100);
  }
  function finishReview() {
    switchTab("diff");
    clearInterval(finishTimer);
    let attempts = 0;
    finishTimer = window.setInterval(() => {
      const panel = frame?.contentDocument?.querySelector<HTMLDetailsElement>("#pt-review");
      if (panel) {
        clearInterval(finishTimer);
        panel.open = true;
        panel.scrollIntoView({ block: "center" });
        panel.querySelector("textarea")?.focus({ preventScroll: true });
      } else if (++attempts > 100) {
        clearInterval(finishTimer);
        setFailure("Форма ревью недоступна. Проверьте права и обновите обзор.");
        switchTab("overview");
      }
    }, 100);
  }
  const [tab, setTab] = createSignal<"overview" | "diff" | "commits">("overview");
  const [mounted, mount] = createSignal(false);
  const [opened, openCommits] = createSignal(false);
  let panel!: HTMLDivElement;
  const [compact, setCompact] = createSignal(false);
  const header = document.querySelector("main > header");
  let anchor = 0;
  function trackScroll(y: number, range: number) {
    // Keep short reviews stable and leave room for the viewport to grow
    // without the browser having to move the scroll position.
    const height = header?.clientHeight ?? 48;
    const atEnd = y >= range - 1;
    if (y <= 0) setCompact(false);
    else if (!compact() && y - anchor >= 24 && range >= 3 * height && range - y > height) setCompact(true);
    // Expanding the viewport can clamp scrollTop at the end of a file.
    else if (compact() && !atEnd && anchor - y >= 12) setCompact(false);
    else {
      anchor = compact() ? Math.max(anchor, y) : Math.min(anchor, y);
      if (atEnd) anchor = y;
      return;
    }
    anchor = y;
  }
  function watchDiff() {
    const win = frame?.contentWindow;
    if (!win) return;
    win.addEventListener(
      "scroll",
      () => {
        if (tab() !== "diff") return;
        trackScroll(win.scrollY, win.document.documentElement.scrollHeight - win.innerHeight);
      },
      { passive: true },
    );
  }
  const positions = { overview: 0, commits: 0, diff: 0 };
  function switchTab(next: keyof typeof positions) {
    if (tab() === next) return;
    clearInterval(finishTimer);
    if (tab() !== "diff") positions[tab()] = panel.scrollTop;
    if (next === "diff") mount(true);
    if (next === "commits") openCommits(true);
    if (tab() === "diff") frame?.contentDocument?.querySelector<HTMLElement>(".pt-commit-all")?.click();
    setCompact(false);
    setTab(next);
    if (next !== "diff") panel.scrollTop = positions[next];
    anchor = next === "diff" ? (frame?.contentWindow?.scrollY ?? 0) : panel.scrollTop;
  }
  const [saving, setSaving] = createSignal(false);
  const [failure, setFailure] = createSignal("");
  let description = item.description || item.body || "";
  async function toggle(index: number, checked: boolean) {
    setSaving(true);
    setFailure("");
    try {
      const next = toggleTask(description, index, checked);
      const api = await connect(r.host, new AbortController().signal);
      await api.saveDescription(r, description, next);
      description = next;
    } catch (e) {
      setFailure(
        e instanceof Error && !(e instanceof TypeError)
          ? e.message
          : "Не удалось проверить сохранение. Обновите обзор.",
      );
      throw e;
    } finally {
      setSaving(false);
    }
  }
  const files = item.changes_count ?? item.changed_files;
  const [seen, setSeen] = createSignal(0);
  onMount(() => {
    const key = "viewed:" + r.host + new URL(r.url).pathname + ".diff";
    const update = (value: unknown) => setSeen(Array.isArray(value) ? value.length : 0);
    void chrome.storage.local.get(key).then((values) => update(values[key]));
    const changed = (changes: Record<string, chrome.storage.StorageChange>) => {
      if (key in changes) update(changes[key].newValue);
    };
    chrome.storage.local.onChanged.addListener(changed);
    onCleanup(() => chrome.storage.local.onChanged.removeListener(changed));
  });
  const [expanded, setExpanded] = createSignal(false);
  return (
    <article classList={{ compactHeader: compact() }}>
      <div class="switcher">
        <button type="button" aria-pressed={tab() === "overview"} onClick={() => switchTab("overview")}>
          <Icon name="file" />
          Описание
        </button>
        <button type="button" aria-pressed={tab() === "commits"} onClick={() => switchTab("commits")}>
          <Icon name="commit" />
          Коммиты
        </button>
        <button type="button" aria-pressed={tab() === "diff"} onClick={() => switchTab("diff")}>
          <Icon name="diff" />
          Дифф
        </button>
      </div>
      <Show when={mounted()}>
        <iframe
          ref={frame}
          onLoad={watchDiff}
          title="Дифф"
          aria-hidden={tab() !== "diff"}
          class="diffFrame"
          src={
            "viewer.html?request=" +
            encodeURIComponent(r.url) +
            "&head=" +
            encodeURIComponent(item.sha ?? item.head?.sha ?? "")
          }
        />
      </Show>
      <div
        ref={panel}
        onScroll={() => {
          if (tab() !== "diff") trackScroll(panel.scrollTop, panel.scrollHeight - panel.clientHeight);
        }}
        class="requestPanel"
        hidden={tab() === "diff"}
      >
        <Show when={tab() === "overview"}>
          <div class="requestHead">
            <a class="repo" href={r.url} target="_blank" rel="noreferrer">
              <Icon name="branch" />
              {r.repo} {gh ? "#" : "!"}
              {r.number}
              <Icon name="external" />
            </a>
            <h2>{title()}</h2>
            <div class="by">
              <span class="state" data-draft={draft()}>
                {draft()
                  ? "Черновик"
                  : item.state === "opened" || item.state === "open"
                    ? "Открыт"
                    : item.state}
              </span>
              <Avatar name={r.author} />@{r.author} · <Age date={r.updated} />
            </div>
            <div class="branches">
              <code>{item.source_branch ?? item.head?.ref}</code> →{" "}
              <code>{item.target_branch ?? item.base?.ref}</code>
            </div>
            <div class="actions">
              <Show when={files}>
                <span>
                  <Icon name="file" />
                  {seen() > 0
                    ? Math.min(seen(), parseInt(String(files), 10)) + " из " + files + " просмотрено"
                    : files}
                </span>
              </Show>
              <Show when={props.stats}>{(n) => <Counts n={n()} />}</Show>
            </div>
          </div>
        </Show>
        <Show when={opened()}>
          <div hidden={tab() !== "commits"}>
            <Show when={failure()}>
              <p role="alert">{failure()}</p>
            </Show>
            <Commits request={r} choose={chooseCommit} />
          </div>
        </Show>
        <div hidden={tab() !== "overview"}>
          <div class="overviewGrid">
            <div class="attributes">
              <button
                type="button"
                class="attributeToggle"
                aria-expanded={expanded()}
                onClick={() => setExpanded(!expanded())}
              >
                Ревьюеры и детали <span>{expanded() ? "−" : "+"}</span>
              </button>
              <div class="attributeBody">
                <Reviewers item={item} />
                <Attributes
                  item={item}
                  changed={(row) => {
                    setDraft(!!row.draft);
                    if (row.title) setTitle(row.title);
                  }}
                />
                <MilestoneEditor item={item} />
              </div>
            </div>
            <div class="requestText">
              <Markdown repo={repo} text={description || "Нет описания"} toggle={toggle} busy={saving()} />
              <Show when={saving() || failure()}>
                <div class="taskMessage" role="status">
                  {failure() || "Сохранение…"}
                </div>
              </Show>
              <Show when={item.head_pipeline}>
                {(p) => (
                  <div class="pipeline">
                    <button type="button" class="linkBtn" onClick={() => setStage("")}>
                      Пайплайн #{p().id}
                    </button>
                    <code>{p().sha.slice(0, 8)}</code>
                    {p().coverage && "Покрытие " + p().coverage + "%"}
                    <StageChain request={r} id={p().id} choose={setStage} />
                    <PipelineStatus status={p().status} />
                    <a
                      href={repo + "-/pipelines/" + p().id}
                      target="_blank"
                      rel="noreferrer"
                      aria-label="Открыть в GitLab"
                    >
                      <Icon name="external" />
                    </a>
                  </div>
                )}
              </Show>
              {!item.head_pipeline && (
                <button type="button" class="outline" onClick={() => setStage("")}>
                  CI · Все запуски
                </button>
              )}
              <Show when={stage() !== undefined}>
                <Pipelines item={item} stage={stage()} close={() => setStage(undefined)} />
              </Show>
              {item.has_conflicts && <p class="conflicts">Есть конфликты слияния</p>}
              <Threads
                head={item.sha ?? item.head?.sha}
                request={r}
                repo={repo}
                active={tab() === "overview"}
                jump={jumpThread}
                changed={() => frame?.contentDocument?.dispatchEvent(new Event("pt-refresh-threads"))}
              />
              <button type="button" class="finish" onClick={finishReview}>
                Завершить ревью
              </button>
            </div>
          </div>
        </div>
      </div>
    </article>
  );
}
