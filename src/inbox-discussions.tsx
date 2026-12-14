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
import { createEffect, onMount, createSignal, For, onCleanup, Show } from "solid-js";
import { joinReview } from "./join-review";
import { makeProvider } from "./providers";
import { applySettings } from "./theme";
import { parseDiff, type DiffFile } from "./diff";
import type { Thread } from "./types";
import { connect } from "./inbox-api";
import type { RequestRef } from "./requests";

import { Age, Avatar } from "./inbox-ui";
import { Markdown } from "./inbox-markdown";
import { DiscussionCode } from "./discussion-code";
function NoteAuthor(props: { name: string; date: string }) {
  const match = /^(project|group)_(\d+)_bot(?:_\w+)?$/.exec(props.name);
  const name = match ? (match[1] === "project" ? "Project bot" : "Group bot") + " #" + match[2] : props.name;
  return (
    <span class="noteAuthor" title={props.name}>
      <Avatar name={name} />
      {name} · <Age date={props.date} />
    </span>
  );
}

function threadLabel(t: Thread) {
  if (t.outdated)
    return t.outdated.path + (t.outdated.line ? " · " + t.outdated.line : "") + " · Outdated";
  const p = t.pos;
  return p
    ? p.path + " · " + (p.newLine ? "head " + p.newLine : "base " + p.oldLine)
    : "General or outdated";
}

export function Threads(props: {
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
      if (!props.head || (await provider.info()).headSha !== props.head) throw new Error("Request changed");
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
  const [scope, choose] = createSignal("All");
  const visible = () =>
    threads().filter((t) => {
      if (t.event) return scope() === "All" && events();
      const me = identity();
      if (scope() === "Unresolved") return t.resolvable && !t.resolved;
      if (scope() === "Mine") return !!me && t.notes.some((n) => n.authorId === me.id);
      if (scope() === "Bots") return t.notes.some((n) => n.bot);
      if (scope() === "Mentions")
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
      fail("Could not save draft"),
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
          placeholder="Reply…"
          aria-label="Reply"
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
            Add to review
          </button>
        </Show>
        <button
          type="button"
          class="primary"
          disabled={busy() || !answer().trim()}
          onClick={() => save(t, "reply")}
        >
          Send reply
        </button>
        <Show when={inline}>
          <button type="button" disabled={busy()} onClick={() => replyTo(undefined)}>
            Collapse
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
          <small role="status">Reply added to review</small>
        </Show>
        <Show when={t.resolvable}>
          <button
            type="button"
            class="linkBtn"
            disabled={busy()}
            onClick={() => (confirm() === t.id ? save(t, "resolve") : ask(t.id))}
          >
            {confirm() === t.id ? "Confirm" : t.resolved ? "Reopen" : "Resolve"}
          </button>
          <Show when={confirm() === t.id}>
            <button type="button" disabled={busy()} onClick={() => ask()}>
              Cancel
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
      if (n === generation) fail("Could not load discussions.");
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
          fail("HEAD changed. Reply saved locally. Refresh the overview.");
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
      if (action === "reply") await joinReview(provider, fail);
    } catch {
      fail("Could not verify change. Check the discussion on the server.");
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
      await joinReview(provider, fail);
    } catch {
      fail("Could not confirm submission. Check the discussion on the server.");
    } finally {
      saving = false;
      working(false);
    }
  }
  return (
    <div class="conversations" ref={root}>
      <h3>Discussions</h3>
      <Show when={error()}>
        <p role="alert">
          {error()}{" "}
          <button type="button" class="linkBtn" onClick={load}>
            Refresh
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
                aria-label="Filter discussions"
                value={scope()}
                onChange={(e) => choose(e.currentTarget.value)}
              >
                <For each={["All", "Mine", "Unresolved", "Mentions", "Bots"]}>
                  {(label) => <option>{label}</option>}
                </For>
              </select>
              <span>
                {busy()
                  ? "Loading…"
                  : "Total " +
                    threads().filter((t) => !t.event).length +
                    " · Unresolved " +
                    unresolved().length}
              </span>
              <label>
                Events{" "}
                <input
                  type="checkbox"
                  disabled={scope() !== "All"}
                  checked={events()}
                  onChange={(e) => showEvents(e.currentTarget.checked)}
                />
              </label>
              <label>
                Show resolved
                <input
                  type="checkbox"
                  disabled={scope() !== "All"}
                  checked={resolved()}
                  onChange={(e) => showResolved(e.currentTarget.checked)}
                />
              </label>
            </div>
            <For each={visible()} fallback={!busy() && !error() && <p>No discussions yet</p>}>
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
                          {expanded() ? "Hide replies" : "Replies · " + (t.notes.length - 1)}
                        </button>
                      </Show>
                      <Show when={replying() !== t.id}>
                        <button type="button" class="linkBtn" disabled={busy()} onClick={() => beginReply(t)}>
                          Reply
                        </button>
                      </Show>
                      <button type="button" class="linkBtn" disabled={busy()} onClick={() => open(t)}>
                        Open thread
                      </button>
                      <Show when={t.pos && (!t.pos.headSha || t.pos.headSha === props.head)}>
                        <button type="button" class="linkBtn" onClick={() => props.jump(t)}>
                          Go to line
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
                ← Discussions
              </button>
              <span class="threadPath">{threadLabel(t)}</span>
              <Show when={t.pos && (!t.pos.headSha || t.pos.headSha === props.head)}>
                <button type="button" class="linkBtn" onClick={() => props.jump(t)}>
                  Go to line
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
          aria-label="New comment"
          placeholder="New comment…"
          value={comment()}
          disabled={busy()}
          onInput={(e) => {
            compose(e.currentTarget.value);
            persistDraft("general", comment());
          }}
        />
        <button type="button" class="primary" disabled={busy() || !comment().trim()} onClick={post}>
          Post comment
        </button>
      </Show>
    </div>
  );
}
