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
import { type Detail, PipelineStatus } from "./inbox-ui";
import {
  type Run,
  type Job,
  jobCommand,
  runCommand,
} from "./inbox-actions";

import { message } from "./inbox-controls";
const label: Record<string, string> = { play: "Run", retry: "Retry", cancel: "Stop" };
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
    output("Loading…");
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
        <strong>CI {history() ? "· Runs" : active() ? "#" + active().id : ""}</strong>
        <button type="button" disabled={busy()} onClick={() => reload((v) => v + 1)}>
          Refresh
        </button>
        <button type="button" disabled={busy()} onClick={props.close}>
          Close
        </button>
      </div>
      {error() && <p role="alert">{error()}</p>}
      <Show when={log()} keyed>
        {(job) => (
          <div>
            <div class="manageRow">
              <strong>{job.name}</strong>
              <button type="button" onClick={() => openLog(undefined)}>
                Close log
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
              Cancel
            </button>
            <button type="button" class="primary" disabled={busy()} onClick={confirm}>
              Confirm
            </button>
          </div>
        )}
      </Show>
      <Show when={!busy() && !pending()} fallback={busy() ? "Loading…" : null}>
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
                  ← Back
                </button>
              )}
              {runs().length === 20 && (
                <button type="button" onClick={() => setPage(page() + 1)}>
                  Next →
                </button>
              )}
            </>
          }
        >
          <button type="button" onClick={() => setHistory(true)}>
            All runs
          </button>
          <Show when={active()} keyed>
            {(r) => (
              <>
                <Show when={!github && runCommand(r.status)}>
                  {(action) => (
                    <button
                      type="button"
                      onClick={() => ask({ action: label[action()] + " pipeline", run: r })}
                    >
                      {label[action()]} pipeline
                    </button>
                  )}
                </Show>
                <div class="manageRow">
                  <code>{r.sha.slice(0, 8)}</code>
                  <PipelineStatus status={r.status} />
                </div>
                {filter() && (
                  <button type="button" onClick={() => setFilter("")}>
                    All stages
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
                              Log
                            </button>
                            <Show when={!github && jobCommand(job.status)}>
                              {(command) => (
                                <button
                                  type="button"
                                  onClick={() => ask({ action: label[command()] + " job", run: r, job })}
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
            <button type="button" class="outline" onClick={() => ask({ action: "Run CI" })}>
              Run CI
            </button>
          )}
      </Show>
    </section>
  );
}
