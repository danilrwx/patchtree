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

import { ApprovalRow } from "./ApprovalRow";
import { Pipelines } from "./inbox-pipelines";
import { Reviewers, MilestoneEditor, Attributes } from "./inbox-controls";
import { toggleTask } from "./checklist";
import { onMount, createSignal, For, onCleanup, Show } from "solid-js";
import { makeProvider } from "./providers";
import type { Commit, Thread } from "./types";
import { connect, type Stage, type Stats } from "./inbox-api";
import type { RequestRef } from "./requests";

import { Icon, Age, Avatar, Counts, PipelineStatus, type Detail } from "./inbox-ui";
import { Markdown } from "./inbox-markdown";
import { Threads } from "./inbox-discussions";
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
          Could not load commits · Retry
        </button>
      </Show>
      <For each={rows()} fallback={!failed() && (rows() ? "No commits" : "Loading…")}>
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
        setFailure("Commit unavailable. Refresh the overview.");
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
        setFailure("Review form unavailable. Check permissions and refresh the overview.");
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
          : "Could not verify save. Refresh the overview.",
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
          Description
        </button>
        <button type="button" aria-pressed={tab() === "commits"} onClick={() => switchTab("commits")}>
          <Icon name="commit" />
          Commits
        </button>
        <button type="button" aria-pressed={tab() === "diff"} onClick={() => switchTab("diff")}>
          <Icon name="diff" />
          Diff
        </button>
      </div>
      <Show when={mounted()}>
        <iframe
          ref={frame}
          onLoad={watchDiff}
          title="Diff"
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
                  ? "Draft"
                  : item.state === "opened" || item.state === "open"
                    ? "Open"
                    : item.state}
              </span>
              <Avatar name={r.author} />@{r.author} · <Age date={r.updated} />
            </div>
            <div class="branches">
              <code>{item.source_branch ?? item.head?.ref}</code> →{" "}
              <code>{item.target_branch ?? item.base?.ref}</code>
            </div>
            <ApprovalRow item={item} changed={() => frame?.contentDocument?.dispatchEvent(new Event("pt-refresh-approval"))} />
            <div class="actions">
              <Show when={files}>
                <span>
                  <Icon name="file" />
                  {seen() > 0
                    ? Math.min(seen(), parseInt(String(files), 10)) + " of " + files + " viewed"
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
                Reviewers and details <span>{expanded() ? "−" : "+"}</span>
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
              <Markdown repo={repo} text={description || "No description"} toggle={toggle} busy={saving()} />
              <Show when={saving() || failure()}>
                <div class="taskMessage" role="status">
                  {failure() || "Saving…"}
                </div>
              </Show>
              <Show when={item.head_pipeline}>
                {(p) => (
                  <div class="pipeline">
                    <button type="button" class="linkBtn" onClick={() => setStage("")}>
                      Pipeline #{p().id}
                    </button>
                    <code>{p().sha.slice(0, 8)}</code>
                    {p().coverage && "Coverage " + p().coverage + "%"}
                    <StageChain request={r} id={p().id} choose={setStage} />
                    <PipelineStatus status={p().status} />
                    <a
                      href={repo + "-/pipelines/" + p().id}
                      target="_blank"
                      rel="noreferrer"
                      aria-label="Open in GitLab"
                    >
                      <Icon name="external" />
                    </a>
                  </div>
                )}
              </Show>
              {!item.head_pipeline && (
                <button type="button" class="outline" onClick={() => setStage("")}>
                  CI · All runs
                </button>
              )}
              <Show when={stage() !== undefined}>
                <Pipelines item={item} stage={stage()} close={() => setStage(undefined)} />
              </Show>
              {item.has_conflicts && <p class="conflicts">Merge conflicts</p>}
              <Threads
                head={item.sha ?? item.head?.sha}
                request={r}
                repo={repo}
                active={tab() === "overview"}
                jump={jumpThread}
                changed={() => frame?.contentDocument?.dispatchEvent(new Event("pt-refresh-threads"))}
              />
              <button type="button" class="finish" onClick={finishReview}>
                Finish review
              </button>
            </div>
          </div>
        </div>
      </div>
    </article>
  );
}
