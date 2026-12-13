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

import { createEffect, createSignal, For, onCleanup, onMount, Show } from "solid-js";
import { keep, recover, reviewKey } from "./offline";
import type { Thread } from "./types";
import { Age, Avatar, Counts, type Detail, Icon, Overview, PipelineStatus } from "./inbox-detail";
import { render } from "solid-js/web";
import { connect, permission, type Route, type Tab, type ListPage, type Stats } from "./inbox-api";
import { oauthOrigin } from "./oauth";
import { readTokens } from "./providers/shared";
import { parseRequest, rememberRequest, type RequestRef } from "./requests";

const tabs: Tab[] = ["На ревью", "Мои", "Проекты", "Недавние"];
const start = (tab: Tab): Route => ({ tab, query: "", page: 1 });
const tabIcons = { "На ревью": "review", Мои: "mine", Проекты: "folder", Недавние: "history" } as const;

function ProjectStar(props: { host: string; repo: string }) {
  const [active, setActive] = createSignal<boolean>();
  const [busy, working] = createSignal(false);
  const [error, fail] = createSignal("");
  const controller = new AbortController();
  onCleanup(() => controller.abort());
  async function update() {
    if (busy()) return;
    working(true);
    fail("");
    try {
      const api = await connect(props.host, controller.signal);
      const state = active();
      if (state === undefined) setActive(await api.starred(props.repo));
      else {
        await api.star(props.repo, !state);
        setActive(!state);
      }
    } catch (e) {
      fail(e instanceof Error ? e.message : "Не удалось обновить избранное");
    } finally {
      working(false);
    }
  }
  onMount(update);
  const label = () =>
    active() === undefined
      ? "Проверить избранное"
      : active()
        ? "Убрать из избранного"
        : "Добавить в избранное";
  return (
    <>
      <button
        type="button"
        class="icon projectStar"
        aria-label={label()}
        aria-pressed={active()}
        title={label()}
        disabled={busy()}
        onClick={update}
      >
        {busy() ? "…" : active() === undefined ? "↻" : active() ? "★" : "☆"}
      </button>
      <Show when={error()}>
        <small role="alert">{error()}</small>
      </Show>
    </>
  );
}

function Inbox() {
  const [hosts, setHosts] = createSignal<string[]>([]);
  const [host, setHost] = createSignal("");
  const [route, setRoute] = createSignal(start(tabs[0]));
  const [list, setList] = createSignal<ListPage>({ rows: [], more: false });
  const [totals, setTotals] = createSignal<Record<string, Stats>>({});
  const [snapshot, offline] = createSignal<{
    title: string;
    description: string;
    threads: Thread[];
    diff?: string;
    sha: string;
  }>();
  const [detail, setDetail] = createSignal<Detail>();
  const [loading, setLoading] = createSignal(false);
  const [error, setError] = createSignal("");
  const [grant, setGrant] = createSignal(false);
  const [login, setLogin] = createSignal(false);
  const [revision, refresh] = createSignal(0);
  const reload = () => refresh((v) => v + 1);
  let search!: HTMLInputElement;
  let timer: number | undefined;
  const navigate = (next: Route, replace = false) => {
    clearTimeout(timer);
    delete next.scrollY;
    if (replace) history.replaceState(next, "");
    else {
      history.replaceState({ ...route(), scrollY: window.scrollY }, "");
      history.pushState(next, "");
    }
    setRoute(next);
    window.scrollTo(0, 0);
  };
  function choose(value: string) {
    setLogin(false);
    setHost(value);
    void chrome.storage.local.set({ inboxHost: value });
    navigate(start(tabs[0]), true);
  }
  async function accounts() {
    const tokens = await readTokens();
    const keys = chrome.storage.local.getKeys
      ? await chrome.storage.local.getKeys()
      : Object.keys(await chrome.storage.local.get(null));
    const known = [
      ...new Set([
        ...Object.keys(tokens),
        ...keys.filter((k) => k.startsWith("oauthCredential:")).map((k) => k.slice(16)),
      ]),
    ].filter((h) => {
      try {
        return !!oauthOrigin(h);
      } catch {
        return false;
      }
    });
    const preferred = (await chrome.storage.local.get("inboxHost")).inboxHost;
    setHosts(known);
    const next = typeof preferred === "string" && known.includes(preferred) ? preferred : known[0];
    setHost(next ?? "");
    setLogin(!next);
    reload();
  }
  onMount(() => {
    history.scrollRestoration = "manual";
    history.replaceState(route(), "");
    const back = (event: PopStateEvent) => {
      clearTimeout(timer);
      setRoute(event.state ?? start(tabs[0]));
    };
    window.addEventListener("popstate", back);
    const changed = (changes: Record<string, unknown>) => {
      if (Object.keys(changes).some((k) => k === "gitlabs" || k.startsWith("oauthCredential:")))
        void accounts();
    };
    chrome.storage.local.onChanged.addListener(changed);
    onCleanup(() => {
      window.removeEventListener("popstate", back);
      chrome.storage.local.onChanged.removeListener(changed);
    });
    void accounts();
  });
  createEffect(() => {
    revision();
    const h = host(),
      r = route();
    const abort = new AbortController();
    onCleanup(() => abort.abort());

    setTotals({});
    setError("");
    setGrant(false);
    setDetail(undefined);
    offline(undefined);
    setLoading(!!h);
    setList({ rows: [], more: false });
    if (!h) return;
    function showPage(page: ListPage) {
      setList(page);
      if (r.scrollY)
        requestAnimationFrame(() => {
          if (!abort.signal.aborted) window.scrollTo(0, r.scrollY ?? 0);
        });
    }
    async function load() {
      if (r.tab === "Недавние" && !r.request) {
        const key = "recentRequests:" + h;
        const recent: RequestRef[] = ((await chrome.storage.local.get(key))[key] as RequestRef[]) ?? [];
        const rows = recent.filter(
          (row) =>
            parseRequest(row.url)?.host === h &&
            [row.repo, row.title, row.author, row.number]
              .join(" ")
              .toLowerCase()
              .includes(r.query.toLowerCase()),
        );
        if (!abort.signal.aborted) showPage({ rows, more: false });
        return;
      }
      if (!(await chrome.permissions.contains(permission(h)))) {
        if (!abort.signal.aborted) setGrant(true);
        return;
      }
      const api = await connect(h, abort.signal);
      if (r.request) {
        if (r.request.host !== h) throw new Error("Выберите сервер " + r.request.host);
        const item = await api.detail(r.request);
        if (abort.signal.aborted) return;
        setDetail(item);
        void reviewKey(r.request.url)
          .then((k) =>
            keep(k, {
              title: item.ref.title,
              description: item.description || item.body || "",
              sha: item.sha ?? item.head?.sha ?? "",
            }),
          )
          .catch(() => {});
        void api
          .stats([item.ref])
          .then((values) => {
            if (!abort.signal.aborted) setTotals(values);
          })
          .catch(() => {});
        if (!chrome.extension.inIncognitoContext) await rememberRequest(item.ref);
      } else {
        const page = await api.list(r);
        if (!abort.signal.aborted) {
          showPage(page);
          void api
            .stats(page.rows)
            .then((values) => {
              if (!abort.signal.aborted) setTotals(values);
            })
            .catch(() => {
              /* Stats are optional on older servers. */
            });
        }
      }
    }
    load()
      .catch(async (e) => {
        if (r.request && !abort.signal.aborted && e instanceof TypeError) {
          const key = await reviewKey(r.request.url).catch(() => "");
          const info = await recover<{ title: string; description: string; sha: string }>(key).catch(
            () => undefined,
          );
          if (info) {
            const [diff, threads] = await Promise.all([
              recover<string>(key + "/diff/" + info.sha).catch(() => undefined),
              recover<Thread[]>(key + "/threads/" + info.sha).catch(() => undefined),
            ]);
            if (!abort.signal.aborted) offline({ ...info, diff, threads: threads || [] });
            return;
          }
        }
        if (!abort.signal.aborted)
          setError(
            e.message === "Failed to fetch" ? "Нет связи с сервером. Проверьте сеть и VPN." : e.message,
          );
      })
      .finally(() => {
        if (!abort.signal.aborted) setLoading(false);
      });
  });
  const symbol = () => (host() === "github.com" ? "#" : "!");
  const back = () => history.back();
  const sub = () => !!route().request || !!route().repo;
  const title = () =>
    route().request ? "Обзор " + symbol() + route().request?.number : route().repo || "Входящие";
  return (
    <>
      <header>
        <Show when={sub()} fallback={<img alt="Patchtree" src="assets/icons/icon48.png" width="30" />}>
          <button type="button" class="icon" aria-label="Назад" onClick={back}>
            ←
          </button>
        </Show>
        <Show when={!sub()}>
          <span class="brand">patchtree</span>
        </Show>
        <h1>{title()}</h1>
        <Show when={!route().request && route().repo && !grant() && host() + " " + route().repo} keyed>
          {(_key) => <ProjectStar host={host()} repo={route().repo!} />}
        </Show>
        <Show when={route().request}>
          {(request) => (
            <a
              class="openDiff"
              href={request().url + ".diff"}
              title="Дифф в новой вкладке"
              aria-label="Дифф в новой вкладке"
              target="_blank"
              rel="noreferrer"
            >
              <Icon name="external" />
            </a>
          )}
        </Show>
        <Show when={hosts().length}>
          <select aria-label="Сервер" onChange={(e) => choose(e.currentTarget.value)}>
            <For each={hosts()}>{(h) => <option selected={host() === h}>{h}</option>}</For>
          </select>
        </Show>
        <button type="button" class="icon" aria-label="Обновить" title="Обновить" onClick={reload}>
          ↻
        </button>
        <button
          type="button"
          class="icon"
          aria-label="Подключения"
          title="Подключения"
          onClick={() => setLogin(!login())}
        >
          ＋
        </button>
      </header>
      <Show when={login()}>
        <form
          class="card"
          onSubmit={async (e) => {
            e.preventDefault();
            try {
              const data = new FormData(e.currentTarget);
              const h = String(data.get("host"))
                .trim()
                .replace(/^https:\/\//, "")
                .replace(/\/$/, "")
                .toLowerCase();
              oauthOrigin(h);
              const token = String(data.get("token")).trim();
              if (!token) {
                await chrome.tabs.create({
                  url: chrome.runtime.getURL("oauth.html?host=" + encodeURIComponent(h)),
                });
                return;
              }
              if (!(await chrome.permissions.request(permission(h)))) return;
              const all = await readTokens();
              await chrome.storage.local.set({ gitlabs: { ...all, [h]: { token } }, inboxHost: h });
              await accounts();
              setLogin(false);
            } catch {
              setError("Проверьте адрес сервера и разрешения.");
            }
          }}
        >
          <h2>Подключить GitLab или GitHub</h2>
          <input required name="host" aria-label="Адрес сервера" placeholder="gitlab.com или github.com" />
          <input
            type="password"
            name="token"
            autocomplete="off"
            placeholder="Токен доступа или оставьте пустым для OAuth"
          />
          <button type="submit" class="primary">
            Подключить
          </button>
        </form>
      </Show>
      <Show when={host()}>
        <Show when={!route().request}>
          <nav>
            <For each={tabs}>
              {(tab) => (
                <button type="button" aria-pressed={tab === route().tab} onClick={() => navigate(start(tab))}>
                  <Icon name={tabIcons[tab]} />
                  {tab}
                </button>
              )}
            </For>
          </nav>
        </Show>
        <div class="workspace">
          <div class="listing">
            <Show when={!route().request}>
              <div class="tools">
                <Icon name="search" />
                <input
                  ref={search}
                  type="search"
                  aria-label="Поиск"
                  placeholder={
                    route().repo
                      ? "Поиск по названию или номеру " + symbol() + "123"
                      : route().tab === "Проекты" && !route().repo
                        ? "Поиск проектов"
                        : "Поиск запросов"
                  }
                  value={route().query}
                  onInput={() => {
                    clearTimeout(timer);
                    timer = window.setTimeout(
                      () => navigate({ ...route(), query: search.value, page: 1 }, true),
                      350,
                    );
                  }}
                />
              </div>
            </Show>
            <Show when={grant()}>
              <section class="card">
                <h2>Доступ к {host()}</h2>
                <p>Разрешите Patchtree загружать запросы и проекты с этого сервера.</p>
                <button
                  type="button"
                  class="primary"
                  onClick={async () => {
                    if (await chrome.permissions.request(permission(host()))) reload();
                  }}
                >
                  Разрешить доступ
                </button>
              </section>
            </Show>
            <div role="status">{loading() ? "Загрузка…" : error()}</div>
            <Show when={!loading() && !error() && !grant() && !route().request}>
              <For
                each={list().rows}
                fallback={
                  <p class="empty">
                    {route().tab === "Недавние"
                      ? "Здесь появятся открытые запросы"
                      : route().tab === "Проекты" &&
                          !route().repo &&
                          !route().query.trim() &&
                          route().page === 1
                        ? "В избранном пока пусто. Найдите проект через поиск."
                        : "Ничего не найдено"}
                  </p>
                }
              >
                {(row) =>
                  "url" in row ? (
                    <button
                      type="button"
                      class="row request"
                      onClick={() => navigate({ ...route(), request: row })}
                    >
                      <span class="rowBody">
                        <small class="project">
                          <Icon name="branch" />
                          {row.repo} {symbol()}
                          {row.number}
                          <Age date={row.updated} />
                        </small>
                        <strong>{row.title || row.repo}</strong>
                        <small class="by">
                          <Avatar name={row.author} />
                          {row.author ? "@" + row.author : row.repo}
                          <Show when={row.comments != null}>
                            <span class="comments">
                              <Icon name="chat" />
                              {row.comments}
                            </span>
                          </Show>
                        </small>
                        <small class="metrics">
                          <Show when={row.draft}>
                            <span class="state" data-draft="true">
                              Черновик
                            </span>
                          </Show>
                          <Show when={totals()[row.url]}>
                            {(n) => (
                              <>
                                <Counts n={n()} />
                                <Show when={n().ci}>{(state) => <PipelineStatus status={state()} />}</Show>
                              </>
                            )}
                          </Show>
                        </small>
                      </span>
                    </button>
                  ) : (
                    <button
                      type="button"
                      class="row"
                      onClick={() =>
                        navigate({
                          ...start("Проекты"),
                          repo: row.name,
                        })
                      }
                    >
                      <Icon name="branch" />
                      <span class="rowBody">
                        <strong>{row.name}</strong>
                        <small>{row.category}</small>
                      </span>
                      <b>›</b>
                    </button>
                  )
                }
              </For>
              <Show when={route().page > 1 || list().more}>
                <footer>
                  <button
                    type="button"
                    disabled={route().page === 1}
                    onClick={() => navigate({ ...route(), page: route().page - 1 }, true)}
                  >
                    ← Назад
                  </button>
                  <span>{route().page}</span>
                  <button
                    type="button"
                    disabled={!list().more}
                    onClick={() => navigate({ ...route(), page: route().page + 1 }, true)}
                  >
                    Далее →
                  </button>
                </footer>
              </Show>
            </Show>
          </div>
          <Show when={snapshot()} keyed>
            {(s) => (
              <article class="offlineReview">
                <strong>Без сети · Только чтение · {s.sha.slice(0, 8)}</strong>
                <h2>{s.title}</h2>
                <p>{s.description}</p>
                <Show when={s.diff}>
                  <details>
                    <summary>Дифф</summary>
                    <pre>{s.diff}</pre>
                  </details>
                </Show>
                <For each={s.threads}>
                  {(t) => (
                    <section>
                      <For each={t.notes}>
                        {(n) => (
                          <p>
                            <strong>{n.author}</strong> · {n.body}
                          </p>
                        )}
                      </For>
                    </section>
                  )}
                </For>
              </article>
            )}
          </Show>
          <Show when={detail()} keyed>
            {(item) => <Overview item={item} stats={totals()[item.ref.url]} />}
          </Show>
        </div>
      </Show>
    </>
  );
}

render(Inbox, document.getElementById("app")!);
