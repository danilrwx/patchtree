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

"use strict";

import { resolveLang, parseDiff, buildFileModel, renderPreambleHTML, treeOrder, type Gap } from "./diff";
import { flashCenter, mountDialog, makeDropdown, menuItem } from "./ui";
import { injectFonts } from "./fonts";
import { BASE16, applySettings, parseBase16Yaml } from "./theme";
import { embeddedDiff } from "./requests";
import { render } from "solid-js/web";
import { batch } from "solid-js";
import { unwrap, reconcile } from "solid-js/store";
import { FileTree } from "./components/FileTree";
import { FileFilter } from "./components/FileFilter";
import { DiffFile } from "./components/DiffFile";
import { Toolbar } from "./components/Toolbar";
import { Settings } from "./components/Settings";
import { GeneralThreads } from "./components/Thread";
import { TokensDialog } from "./components/TokensDialog";
import { KeymapDialog } from "./components/KeymapDialog";
import { ThemeGallery } from "./components/ThemeGallery";
import {
  viewMode,
  setAnyExpanded,
  setTreeFiles,
  setFilter,
  setViewed, setChangedFiles, changedFiles, onlyChanged,
  setCounts,
  viewed,
  setViewMode,
  setCanExpand,
  setViewedDone,
  setViewedTotal,
  settings,
  setSettings,
  setThemeOptions,
  setHighlights,
  hlKey,
  setCtxLines,
  ctxLines,
  setCtxHl,
  setGapFull,
  setGapErr,
  ctxKey,
  resetDiffState,
  setFileLines,
  setActiveFile,
  type FileStatus,
} from "./store";
import { keep, reviewKey } from "./offline";
import { connectViewed } from "./gitlab-viewed";
import { makeProvider } from "./providers";
import { credentialFor } from "./providers/shared";
import { credentialKey, oauthHostForDiff, readOAuth, type OAuthCredential } from "./oauth";
import { initReview, type PtView } from "./review";
import { installCodeNavigation } from "./code-index";
import { octicon, SVG_GEAR, icons } from "./icons";
import type { Provider } from "./types";

// Highlighting is skipped for sides bigger than this to keep the page responsive.
const MAX_HIGHLIGHT_CHARS = 300 * 1024;

let viewedSet = new Set<string>();
let saveViewed = () => {};
const pendingViewed = new Map<string, boolean>();
// resolved provider (null for a local/non-provider page) and the progress
// updater — module-scoped because top-level helpers reference them
let provider: Provider | null = null;
let updateProgress: () => void = () => {};
// user-added base16 palettes (name → space-joined hex), loaded in main()
let customThemes: Record<string, string> = {};

// Every file's rows are in the DOM from the start (no lazy mounting) so scroll
// and jump-to-thread are exact. Only syntax highlighting stays lazy — it just
// colours existing rows, so it never affects layout or scroll position.
const highlightSetters = new WeakMap<Element, () => void>();
const highlightObserver = new IntersectionObserver(
  (entries) => {
    for (const e of entries)
      if (e.isIntersecting) {
        highlightSetters.get(e.target)?.();
        highlightObserver.unobserve(e.target);
      }
  },
  { rootMargin: "1500px 0px" }
);

// Fetch the hidden lines a gap hides and publish them (plus their highlight)
// to the store; <DiffFile> renders the context rows and hides the now-redundant
// following hunk header when the gap is fully filled.
const expandingGaps = new WeakMap<Gap, Promise<void>>();
type ContextFile = { path: string; lang: string | null; section: HTMLElement };

async function loadGap(view: ContextFile, gap: Gap) {
  try {
    if (!provider?.fetchFile) throw new Error("file contents unavailable here");
    const lines = await provider.fetchFile(view.path);
    if (!view.section.isConnected) return;
    const to = Math.min(gap.newTo, lines.length);
    const arr: { o: number; n: number; text: string }[] = [];
    for (let n = gap.newFrom; n <= to; n++) {
      const o = gap.oldFrom + (n - gap.newFrom);
      arr.push({ o, n, text: lines[n - 1] ?? "" });
    }
    setCtxLines(gap.id, arr);
    // a fully expanded inter-hunk gap makes the following @@ header redundant
    if (to === gap.newTo) setGapFull(gap.id, true);
    if (view.lang && arr.length) {
      const resp: any = await chrome.runtime
        .sendMessage({ type: "highlight", lang: view.lang, text: arr.map((c) => c.text).join("\n") })
        .catch(() => null);
      if (view.section.isConnected && resp?.rows)
        for (const [row, ranges] of Object.entries(resp.rows)) setCtxHl(ctxKey(gap.id, +row), ranges as any);
    }
  } catch (e: any) {
    if (view.section.isConnected) setGapErr(gap.id, e.message);
  }
}

function expandGap(view: ContextFile, gap: Gap) {
  if (ctxLines[gap.id]) return Promise.resolve();
  let expanding = expandingGaps.get(gap);
  if (!expanding) {
    expanding = loadGap(view, gap).finally(() => expandingGaps.delete(gap));
    expandingGaps.set(gap, expanding);
  }
  return expanding;
}

const GENERATED_RE =
  /(^|\/)(go\.sum|package-lock\.json|yarn\.lock|pnpm-lock\.yaml|Cargo\.lock|composer\.lock|Gemfile\.lock|poetry\.lock)$|\.pb\.go$|zz_generated|\.generated\.|\.min\.(js|css)$|\.map$|(^|\/)vendor\//;

function buildFileView(file: any) {
  const section = document.createElement("section");
  section.className = "pt-file";

  const path = file.newPath || file.oldPath || "(unknown)";
  section.dataset.path = path;
  let adds = 0;
  let dels = 0;
  for (const h of file.hunks)
    for (const l of h.lines) {
      if (l.t === "+") adds++;
      else if (l.t === "-") dels++;
    }

  const generated = GENERATED_RE.test(path);
  const model = buildFileModel(file);
  if (model.full) section.classList.add("pt-full");

  const status: FileStatus = file.isDeleted
    ? "deleted"
    : file.isNew
      ? "added"
      : file.isRenamed
        ? "renamed"
        : "modified";

  const view = {
    section,
    path,
    adds,
    dels,
    status,
    texts: { old: model.oldText, new: model.newText },
    lang: resolveLang(path, `${model.newText}\n${model.oldText}`),
    markViewed: (checked: boolean) => markViewed(checked),
    revealLine: async (line: number) => {
      const findRow = () => [...section.querySelectorAll<HTMLTableRowElement>(`tr[data-new="${line}"]`)]
        .find((row) => row.getClientRects().length > 0);
      const visible = findRow();
      if (visible) return visible;
      section.classList.remove("pt-exp-hide");
      const gap = gaps.find((item) => item.newFrom <= line && line <= item.newTo);
      if (gap) await expandGap(view, gap);
      return findRow();
    },
  };

  const setFolded = (f: boolean) => section.classList.toggle("pt-folded", f);
  const markViewed = (checked: boolean) => {
    if (checked) viewedSet.add(path);
    else viewedSet.delete(path);
    if (provider?.kind === "gitlab") pendingViewed.set(path, checked);
    saveViewed();
    if (checked) {
      delete section.dataset.changedSinceReview;
      if (changedFiles().has(path)) setChangedFiles(old=>{const next=new Set(old);next.delete(path);return next;});
    }
    if (!settings.keepViewedOpen) setFolded(checked);
    setViewed(path, checked);
    updateProgress();
  };
  const gaps = [...model.segments.map((s) => s.gap), model.trailingGap].filter((gap): gap is Gap => gap !== null);

  // rows render immediately; highlighting runs when the section nears the
  // viewport (colours existing rows, so no layout/scroll effect)
  highlightSetters.set(section, () => highlightFile(view));
  highlightObserver.observe(section);

  const initiallyViewed = viewedSet.has(path);
  render(
    () =>
      DiffFile({
        model,
        adds,
        dels,
        generated,
        binary: !!file.binary,
        renamed: status === "renamed",
        status,
        oldPath: file.oldPath,
        newPath: file.newPath,
        image: provider ? (side) => provider!.imageDataUrl(path, side) : undefined,
        viewed: () => !!viewed[path],
        onCopy: () => navigator.clipboard.writeText(path),
        onToggleFold: () => setFolded(!section.classList.contains("pt-folded")),
        onToggleFull: (checked) => {
          section.classList.toggle("pt-exp-hide", !checked);
          section.classList.toggle("pt-hunks-hidden", checked);
          if (checked) for (const g of gaps) expandGap(view, g);
        },
        onToggleViewed: (value) => {
          markViewed(value);
          if(value && settings.nextUnseen) section.dispatchEvent(new CustomEvent("pt-next-unseen",{bubbles:true}));
        },
        onExpand: (gap) => expandGap(view, gap),
      }),
    section
  );
  if (initiallyViewed || generated) setFolded(true);
  return view;
}

// Highlight both sides of a file in one round-trip, then write all rows in a
// single reactive batch so the mounted cells re-render once, not per line.
async function highlightFile(v: { lang: string | null; texts: { old: string; new: string }; path: string }) {
  if (!v.lang) return;
  const fits = (t: string) => t && t.length <= MAX_HIGHLIGHT_CHARS;
  const oldT = fits(v.texts.old) ? v.texts.old : "";
  const newT = fits(v.texts.new) ? v.texts.new : "";
  if (!oldT && !newT) return;
  let resp: any;
  try {
    resp = await chrome.runtime.sendMessage({ type: "highlight", lang: v.lang, old: oldT, new: newT });
  } catch {
    return;
  }
  if (!resp) return;
  batch(() => {
    for (const [row, ranges] of Object.entries(resp.new || {}))
      setHighlights(hlKey(v.path, "new", +row), ranges as any);
    for (const [row, ranges] of Object.entries(resp.old || {}))
      setHighlights(hlKey(v.path, "old", +row), ranges as any);
  });
}

function looksLikeDiff(text: string) {
  return /^(diff --git |From [0-9a-f]{40} |--- )/m.test(text.slice(0, 4096));
}


async function main() {
  const embedded=embeddedDiff(location.href);
  const page=embedded??location;
  provider = makeProvider(page);
  const oauthHost = oauthHostForDiff(page.href);
  let raw = document.contentType === "text/plain" ? document.body.innerText : "";
  if(embedded && provider?.rawDiff){
    try{
      raw=await provider.rawDiff("diff");
      if(!looksLikeDiff(raw)||!parseDiff(raw).files.length)throw new Error("empty");
    }catch{
      document.body.textContent="Не удалось загрузить дифф через API. Откройте его в отдельной вкладке.";
      return;
    }
  }else if (provider?.rawDiff && oauthHost === "github.com" &&
      (await credentialFor(oauthHost).catch(() => null))?.oauth) {
    const format = page.pathname.endsWith(".patch") ? "patch" : "diff";
    const authenticated = await provider.rawDiff(format).catch(() => "");
    if (looksLikeDiff(authenticated) && parseDiff(authenticated).files.length > 0) raw = authenticated;
  }
  if (!looksLikeDiff(raw)) return;
  if (parseDiff(raw).files.length === 0) return;

  injectFonts();

  const viewedKey = `viewed:${page.host}${page.pathname}`;
  const revisionsKey = viewedKey + ":patches";
  const signatures = new Map<string,string>();
  const changedKey = viewedKey + ":changed";
  const changed = new Set<string>();
  const scrollKey = `scroll:${page.host}${page.pathname}`;
  // Start every persisted-state read up front and in parallel. The UI paints
  // without awaiting them, so the raw diff is replaced immediately instead of
  // after a chain of storage round-trips; state is layered on as it arrives.
  const localP = chrome.storage.local.get([viewedKey, scrollKey, revisionsKey, changedKey]);
  const syncP = chrome.storage.sync.get([
    "treeWidth",
    "sidebarHidden",
    "view",
    "settings",
    "customThemes",
  ]);
  // reloading the extension (dev rebuilds, store updates) invalidates this
  // tab's chrome.* context while scroll/viewed handlers keep firing; those
  // writes are best-effort, so go quiet instead of spamming the error log
  const persist = (write: () => void) => {
    try {
      if (chrome.runtime?.id) write();
    } catch {}
  };
  // marking a folder viewed touches every file in it, so coalesce the writes
  // into one per tick instead of one per file
  let writeMarks: ((changes: Map<string, boolean>) => void) | undefined;
  let savePending = false;
  saveViewed = () => {
    if (savePending) return;
    savePending = true;
    queueMicrotask(() => {
      savePending = false;
      if (writeMarks && pendingViewed.size) {
        try {
          writeMarks(pendingViewed);
          pendingViewed.clear();
        } catch { writeMarks = undefined; }
      }
      persist(() => chrome.storage.local.set({ [viewedKey]: [...viewedSet], [changedKey]: [...changedFiles()], [revisionsKey]: Object.fromEntries([...viewedSet].map(path => [path, signatures.get(path)])) }));
    });
  };
  let lastActive = "";
  const saveActive = (p: string) => {
    if (p && p !== lastActive) {
      lastActive = p;
      persist(() => chrome.storage.local.set({ [scrollKey]: p }));
    }
  };

  const root = document.createElement("div");
  root.id = "pt-root";

  const bar = document.createElement("div");
  bar.id = "pt-bar";
  root.appendChild(bar);

  const tree = document.createElement("nav");
  tree.id = "pt-tree";
  const filter = document.createElement("input");
  filter.id = "pt-filter";
  filter.type = "search";
  filter.placeholder = "Filter files…";
  const treeList = document.createElement("div");
  treeList.id = "pt-tree-list";
  const head = document.createElement("div");
  head.id = "pt-tree-head";
  const filterHost = document.createElement("span");
  filterHost.id = "pt-filter-host";
  head.append(filter, filterHost);
  tree.append(head, treeList);
  root.appendChild(tree);
  filter.addEventListener("input", () => setFilter(filter.value));
  render(FileTree, treeList);
  render(FileFilter, filterHost);

  const splitter = document.createElement("div");
  splitter.id = "pt-splitter";
  root.appendChild(splitter);

  const main = document.createElement("div");
  main.id = "pt-main";
  root.appendChild(main);

  const collapse = document.createElement("button");
  collapse.id = "pt-collapse";
  collapse.type = "button";
  collapse.title = "Toggle file tree";
  collapse.innerHTML = icons.sidebar;
  const syncCollapse = () =>
    collapse.classList.toggle("pt-active", !root.classList.contains("pt-tree-hidden"));
  collapse.addEventListener("click", () => {
    const h = !root.classList.contains("pt-tree-hidden");
    root.classList.toggle("pt-tree-hidden", h);
    syncCollapse();
    persist(() => chrome.storage.sync.set({ sidebarHidden: h }));
  });
  syncCollapse();
  bar.insertBefore(collapse, bar.firstChild);
  splitter.addEventListener("mousedown", (e) => {
    e.preventDefault();
    const left = tree.getBoundingClientRect().left;
    document.body.style.userSelect = "none";
    let pending = 0;
    const move = (ev: MouseEvent) => {
      const w = Math.max(160, Math.min(800, ev.clientX - left));
      if (pending) return;
      pending = requestAnimationFrame(() => {
        pending = 0;
        tree.style.width = `${w}px`;
      });
    };
    const up = () => {
      document.removeEventListener("mousemove", move);
      document.removeEventListener("mouseup", up);
      document.body.style.userSelect = "";
      persist(() => chrome.storage.sync.set({ treeWidth: tree.getBoundingClientRect().width }));
    };
    document.addEventListener("mousemove", move);
    document.addEventListener("mouseup", up);
  });

  const rawPre = document.createElement("pre");
  rawPre.id = "pt-raw";
  rawPre.style.display = "none";

  let views: any[] = [];
  let chosen = "";
  const showFile = (path: string) => {
    chosen = views.some(v=>v.path===path) ? path : views[0]?.path || "";
    for(const v of views) v.section.classList.toggle("pt-other-file", !!settings.singleFile && v.path!==chosen);
  };
  const reveal = (path: string) => {
    if(settings.singleFile) showFile(path);
  };

  // The request's own title and description, in the slot a patch's preamble
  // takes — review.ts fills it once the provider answers. Like the discussion
  // box it lives outside renderDiff, which clears main.
  const finish = embedded ? document.createElement("div") : undefined;
  if(finish)finish.className="pt-finish";
  const descBox = document.createElement("div");
  descBox.id = "pt-desc";

  // general (non-line) discussion, rendered reactively from the threads store;
  // review.js fills the store. The box survives renderDiff, which clears main.
  const gthreadsBox = document.createElement("div");
  render(() => GeneralThreads(!!embedded), gthreadsBox);

  function renderDiff(text: string) {
    const parsed = parseDiff(text);
    // In a multi-commit mbox (a GitHub PR .patch) file order is the only
    // commit boundary parseDiff keeps — sorting would interleave commits
    const multiCommit = (text.match(/^From [0-9a-f]{7,40} /gm)?.length ?? 0) > 1;
    if (!multiCommit)
      parsed.files.sort((a, b) =>
        treeOrder(a.newPath || a.oldPath || "(unknown)", b.newPath || b.oldPath || "(unknown)")
      );
    rawPre.textContent = text;
    main.textContent = "";
    resetDiffState();
    main.append(descBox, gthreadsBox);
    if(finish)main.appendChild(finish);

    if (parsed.preamble) {
      const pre = document.createElement("pre");
      pre.id = "pt-preamble";
      pre.innerHTML = renderPreambleHTML(parsed.preamble);
      main.appendChild(pre);
    }

    views = parsed.files.map(buildFileView);

    // new-side line text by number, for <Suggestion> to show replaced lines
    const fl: Record<string, Record<number, string>> = {};
    for (const f of parsed.files) {
      const p = f.newPath || f.oldPath || "(unknown)";
      const map: Record<number, string> = {};
      for (const h of f.hunks) {
        let n = h.newStart;
        for (const l of h.lines)
          if (l.t === "+" || l.t === " ") map[n++] = l.s;
      }
      fl[p] = map;
    }
    setFileLines(fl);

    setTreeFiles(
      views.map((v) => ({
        path: v.path,
        adds: v.adds,
        dels: v.dels,
        status: v.status,
        select: () => { reveal(v.path); v.section.scrollIntoView(); },
        selectComment: () => {
          reveal(v.path);
          const row = [...v.section.querySelectorAll(".pt-comments-row")].find((r) => (r as HTMLElement).offsetParent);
          if (row) flashCenter(row);
          else v.section.scrollIntoView();
        },
        textLower: () => (`${v.texts?.new || ""}\n${v.texts?.old || ""}`).toLowerCase(),
        markViewed: v.markViewed,
      }))
    );
    for (const v of views) setViewed(v.path, viewedSet.has(v.path));
    for (const v of views) main.appendChild(v.section);
    showFile(chosen);
    updateProgress();
    pinIntrinsicSizes();
    // highlighting is kicked off per file when it mounts (see buildFileView)
  }

  // With the whole diff in the DOM, window/splitter resize would re-wrap every
  // file. Enable content-visibility to skip off-screen files — but only after
  // pinning each file's real rendered height as contain-intrinsic-size, so the
  // skipped placeholder matches reality and scroll/jump offsets stay exact.
  const pinIntrinsicSizes = () => {
    main.classList.remove("pt-cv");
    const measure = () => {
      const hs = views.map((v) => v.section.offsetHeight);
      views.forEach((v, i) => {
        if (hs[i]) v.section.style.containIntrinsicSize = `auto ${hs[i]}px`;
      });
      main.classList.add("pt-cv");
    };
    // measure after the web font swaps line metrics, so heights are final
    (document.fonts?.ready ?? Promise.resolve()).then(() => requestAnimationFrame(measure));
  };

  updateProgress = () => {
    setViewedDone(views.filter((v) => viewedSet.has(v.path)).length);
    setViewedTotal(views.length);
  };

  const applyMode = (mode: string) => {
    setViewMode(mode as "unified" | "split");
    root.classList.toggle("pt-mode-split", mode === "split");
    root.classList.toggle("pt-mode-unified", mode !== "split");
  };
  const setMode = (m: string) => {
    applyMode(m);
    persist(() => chrome.storage.sync.set({ view: m }));
  };
  const refreshAnyExpanded = () =>
    setAnyExpanded(!!main.querySelector("section.pt-file:not(.pt-folded)"));
  new MutationObserver(refreshAnyExpanded).observe(main, {
    subtree: true,
    childList: true,
    attributes: true,
    attributeFilter: ["class"],
  });
  refreshAnyExpanded();

  function nextUnseen(from: string){
    const at=views.findIndex(v=>v.path===from);
    for(let i=1;i<=views.length;i++){
      const v=views[(at+i)%views.length];
      if(viewedSet.has(v.path) || (onlyChanged() && !changedFiles().has(v.path))) continue;
      reveal(v.path);
      v.section.classList.remove("pt-folded");
      v.section.scrollIntoView();
      return;
    }
  }
  main.addEventListener("pt-next-unseen",e=>nextUnseen((e.target as HTMLElement).dataset.path||""));
  const clearViewed = () => {
    for(const v of views) if(viewedSet.has(v.path))v.markViewed(false);
    updateProgress();
  };
  render(
    () => Toolbar({ onSetMode: setMode, onFoldAll: (f) => foldAll(f), onClearViewed: clearViewed }),
    bar
  );
  const advance = document.createElement("button");
  advance.type="button";advance.className="pt-hbtn";advance.textContent="↓";
  advance.title="Следующий непросмотренный файл";
  advance.setAttribute("aria-label",advance.title);
  advance.onclick=()=>nextUnseen(lastActive || chosen);
  bar.querySelector("#pt-progress")?.after(advance);
  applyMode("unified");

  // Paint now: swap the raw text for our shell + diff before any storage read
  // resolves. Appearance falls back to the CSS default theme until settings
  // arrive a moment later — a brief default frame beats a long raw diff.
  history.scrollRestoration = "manual";
  const oldBody = document.body;
  oldBody.textContent = "";
  oldBody.appendChild(rawPre);
  oldBody.appendChild(root);
  document.documentElement.classList.add("pt-on");
  setCanExpand(!!provider);
  renderDiff(raw);

  // The bar is a sticky top:0 header; publish its measured height so the
  // sticky file headers / tree stick flush under it (no gap that leaks the
  // diff below, no overlap that clips the header) at any font size.
  let barHeight = 44;
  const setBarH = () => {
    barHeight = Math.round(bar.getBoundingClientRect().height);
    document.documentElement.style.setProperty("--pt-bar-h", `${barHeight}px`);
  };
  requestAnimationFrame(setBarH);
  document.fonts?.ready.then(setBarH);
  addEventListener("resize", () => requestAnimationFrame(setBarH));

  // ---- viewed state + reload scroll restore (chrome.storage.local) ----
  const stored = await localP;
  const sync = await syncP;
  setSettings(sync.settings || {});
  const previous = stored[revisionsKey] as Record<string,string> | undefined;
  const marked = new Set((stored[viewedKey] as string[]) || []);
  await Promise.all(parseDiff(raw).files.map(async file => {
    const path = file.newPath || file.oldPath || "(unknown)";
    const bytes = new TextEncoder().encode(JSON.stringify(file));
    const hash = await crypto.subtle.digest("SHA-256", bytes);
    const signature = btoa(String.fromCharCode(...new Uint8Array(hash)));
    signatures.set(path, signature);
    if (marked.has(path) && previous?.[path] && previous[path] !== signature) {
      marked.delete(path);
      changed.add(path);
    }
  }));
  for(const path of (stored[changedKey] as string[] || [])) if(signatures.has(path) && !marked.has(path))changed.add(path);
  setChangedFiles(changed);
  viewedSet = marked;
  if (changed.size || (!previous && marked.size)) saveViewed();
  for (const v of views) if (changed.has(v.path)) {
    v.section.classList.remove("pt-folded");
    v.section.dataset.changedSinceReview = "true";
    pendingViewed.set(v.path, false);
  }
  const restoreTo = (stored[scrollKey] as string) || "";
  showFile(restoreTo);
  for (const v of views)
    if (viewedSet.has(v.path)) {
      if (!settings.keepViewedOpen) v.section.classList.add("pt-folded");
      setViewed(v.path, true);
    }
  updateProgress();

  if (!embedded && provider?.kind === "gitlab") {
    void connectViewed(page.pathname, (marks) => {
      batch(() => {
        for (const v of views) {
          const checked = marks.get(v.path);
          if (checked === undefined || pendingViewed.has(v.path) || viewedSet.has(v.path) === checked) continue;
          if (checked) viewedSet.add(v.path);
          else viewedSet.delete(v.path);
          if (!settings.keepViewedOpen) v.section.classList.toggle("pt-folded", checked);
          setViewed(v.path, checked);
        }
        updateProgress();
      });
      saveViewed();
    }).then((write) => {
      writeMarks = write;
      if (pendingViewed.size) saveViewed();
    }).catch(() => { /* Private sessions and older GitLab versions can lack metadata. */ });
  }

  // Return to the file the user was on before a reload. Drive it off the last
  // active file rather than the browser's remembered scrollY, which it restores
  // before our body is rebuilt. All rows are in the DOM, so the offset is exact.
  {
    const idx = restoreTo ? views.findIndex((v) => v.path === restoreTo) : -1;
    if (idx > 0) {
      const goTo = () => {
        const want = Math.max(0, views[idx].section.getBoundingClientRect().top + window.scrollY - 52);
        window.scrollTo({ top: want });
      };
      goTo();
      // the web font swaps line metrics after load — re-pin once it's ready
      document.fonts?.ready.then(goTo);
    }
  }

  // ---- appearance + layout (chrome.storage.sync) ----
  if (sync.treeWidth) tree.style.width = `${sync.treeWidth}px`;
  root.classList.toggle("pt-tree-hidden", !!sync.sidebarHidden);
  syncCollapse();
  applyMode((sync.view as string) || "unified");
  customThemes = (sync.customThemes as Record<string, string>) || {};
  setSettings(sync.settings || {});
  applySettings(sync.settings || {}, customThemes);

  const gear = makeDropdown(SVG_GEAR);
  gear.dd.classList.add("pt-dd-right");
  gear.dd.id = "pt-settings";
  gear.sum.title = "Settings";
  bar.appendChild(gear.dd);

  const saveSettings = () => persist(() => chrome.storage.sync.set({ settings: unwrap(settings) }));
  chrome.storage.onChanged.addListener((ch, area) => {
    if (area === "sync" && ch.settings) {
      setSettings(reconcile(ch.settings.newValue || {}));
      showFile(lastActive || chosen);
      applySettings(ch.settings.newValue || {}, customThemes);
    }
  });

  const buildRow = (labelText: string, control: HTMLElement) => {
    const row = document.createElement(control instanceof HTMLInputElement ? "label" : "div");
    row.className = "pt-set-row";
    const span = document.createElement("span");
    span.textContent = labelText;
    row.append(span, control);
    return row;
  };

  const computeThemeOptions = () => {
    const names = ["GitHub", ...Object.keys(BASE16), ...Object.keys(customThemes)];
    if (settings.theme && settings.themePalette && !names.includes(settings.theme))
      names.push(settings.theme);
    return names.map((n) => ({ value: n === "GitHub" ? "" : n, label: n }));
  };
  setThemeOptions(computeThemeOptions());

  const patch = (key: string, value: unknown) => {
    setSettings(key, value);
    if (key === "singleFile") showFile(lastActive || chosen);
    applySettings(unwrap(settings), customThemes);
    saveSettings();
  };

  const applyTheme = (name: string, palette: string) => {
    setSettings("theme", name);
    setSettings("themePalette", palette);
    applySettings(unwrap(settings), customThemes);
    saveSettings();
    setThemeOptions(computeThemeOptions());
  };

  const openThemesDialog = () =>
    mountDialog("pt-themes-host", (close) =>
      ThemeGallery({
        current: () => settings.theme || "",
        onApply: (name, palette) => applyTheme(name, palette),
        onAddCustom: async (yaml) => {
          const parsed = parseBase16Yaml(yaml);
          if (!parsed) return "could not find all base00…base0F colors";
          customThemes[parsed.name] = parsed.colors;
          await chrome.storage.sync.set({ customThemes });
          applyTheme(parsed.name, parsed.colors);
          return null;
        },
        onClose: close,
      })
    );

  render(
    () =>
      Settings({
        patch,
        onPickTheme: (v) => {
          setSettings("themePalette", "");
          patch("theme", v);
        },
        onOpenGallery: () => {
          gear.dd.open = false;
          openThemesDialog();
        },
      }),
    gear.menu
  );

  const addSep = () => {
    const s = document.createElement("div");
    s.className = "pt-dd-sep";
    gear.menu.appendChild(s);
  };
  addSep();

  const foldAll = (folded: boolean) => {
    for (const v of views) v.section.classList.toggle("pt-folded", folded);
  };

  let showingRaw = false;
  const rawItem = menuItem(gear.menu, "Raw view", () => {
    showingRaw = !showingRaw;
    rawItem.classList.toggle("pt-active", showingRaw);
    rawPre.style.display = showingRaw ? "" : "none";
    main.style.display = showingRaw ? "none" : "";
    tree.style.display = showingRaw ? "none" : "";
    splitter.style.display = showingRaw ? "none" : "";
    gear.dd.open = false;
  });
  const openTokensDialog = () =>
    mountDialog("pt-tokens-host", (close) => TokensDialog({ onClose: close }));
  const openKeymapDialog = () =>
    mountDialog("pt-keymap-host", (close) => KeymapDialog({ onClose: close }));

  menuItem(gear.menu, "Keyboard shortcuts…", () => {
    gear.dd.open = false;
    openKeymapDialog();
  });
  if (oauthHost) {
    const signIn = "Sign in with OAuth…";
    const item = menuItem(gear.menu, signIn, () => {
      gear.dd.open = false;
      void chrome.runtime.sendMessage({ type: "openOAuth" }).catch(() => {});
    });
    const account = provider?.kind === "github" ? "GitHub" : oauthHost;
    const showSession = (credential: OAuthCredential | undefined) => {
      const connected = credential?.token &&
        (credential.expiresAt === undefined || credential.expiresAt > Date.now() || credential.refreshToken);
      item.textContent = connected ? `Signed in to ${account}` : signIn;
    };
    const key = credentialKey(oauthHost);
    let changed = false;
    chrome.storage.onChanged.addListener((changes, area) => {
      if (area === "local" && changes[key]) {
        changed = true;
        showSession(changes[key].newValue as OAuthCredential | undefined);
      }
    });
    void readOAuth(oauthHost).then((credential) => {
      if (!changed) showSession(credential);
    }).catch(() => {});
  }
  menuItem(gear.menu, "Access tokens…", () => {
    gear.dd.open = false;
    openTokensDialog();
  });

  addSep();
  const star = octicon(
    "M8 .25a.75.75 0 0 1 .673.418l1.882 3.815 4.21.612a.75.75 0 0 1 .416 1.279l-3.046 2.97.719 4.192a.751.751 0 0 1-1.088.791L8 12.347l-3.766 1.98a.75.75 0 0 1-1.088-.79l.72-4.194L.818 6.374a.75.75 0 0 1 .416-1.28l4.21-.611L7.327.668A.75.75 0 0 1 8 .25Zm0 2.445L6.615 5.5a.75.75 0 0 1-.564.41l-3.097.45 2.24 2.184a.75.75 0 0 1 .216.664l-.528 3.084 2.769-1.456a.75.75 0 0 1 .698 0l2.77 1.456-.53-3.084a.75.75 0 0 1 .216-.664l2.24-2.183-3.096-.45a.75.75 0 0 1-.564-.41L8 2.694Z",
    13
  );
  menuItem(gear.menu, `${star}<span>Enjoying it? Star patchtree on GitHub</span>`, () => {
    gear.dd.open = false;
    window.open("https://github.com/danilrwx/patchtree", "_blank", "noopener");
  }).classList.add("pt-star-item");

  document.addEventListener("click", (e) => {
    // menus can be portaled to <body> while open (see Select.tsx), so a click
    // inside any menu is never "outside"
    if ((e.target as Element).closest?.(".pt-dd-menu")) return;
    for (const d of document.querySelectorAll("details.pt-dd[open], details#pt-review[open]"))
      if (!e.composedPath().includes(d)) (d as HTMLDetailsElement).open = false;
  });

  // scroll-spy: mark the file whose section sits at the top of the viewport so
  // the tree can highlight it and follow along; also flag the file whose sticky
  // header is currently pinned so its top corners go square — a rounded corner
  // would leak the diff scrolling behind it (see .pt-stuck in the CSS)
  let spyPending = 0;
  let stuckSection: HTMLElement | null = null;
  const updateActive = () => {
    spyPending = 0;
    let cur = "";
    let curSection: HTMLElement | null = null;
    for (const v of views) {
      if (!v.section.offsetParent) continue;
      if (v.section.getBoundingClientRect().top <= 70) {
        cur = v.path;
        curSection = v.section;
      } else break;
    }
    const active = cur || (settings.singleFile ? chosen : views[0]?.path) || "";
    setActiveFile(active);
    saveActive(active);

    const stuck = curSection && curSection.getBoundingClientRect().top < barHeight ? curSection : null;
    if (stuck !== stuckSection) {
      stuckSection?.classList.remove("pt-stuck");
      stuck?.classList.add("pt-stuck");
      stuckSection = stuck;
    }
  };
  document.addEventListener(
    "scroll",
    () => {
      if (!spyPending) spyPending = requestAnimationFrame(updateActive);
    },
    { passive: true }
  );
  updateActive();

  document.addEventListener("keydown", (e) => {
    if (e.metaKey || e.ctrlKey || e.altKey) return;
    if ((e.target as HTMLElement).closest("input, textarea, select, [contenteditable], dialog")) return;
    const sections = views.map((v) => v.section).filter((s) => s.offsetParent);
    const threads = [...document.querySelectorAll(".pt-comments-row")].filter((r) => (r as HTMLElement).offsetParent);
    const top = (el: any) => el.getBoundingClientRect().top;
    const currentIdx = (els: any[], limit = 61) => {
      let idx = -1;
      for (let i = 0; i < els.length; i++) if (top(els[i]) <= limit) idx = i;
      return idx;
    };
    const go = (el: any) => el && window.scrollTo({ top: window.scrollY + top(el) - 56 });
    const goCenter = flashCenter;
    const mid = window.innerHeight / 2;
    const cur = () => sections[Math.max(0, currentIdx(sections))];
    // key off the physical key (e.code), not e.key, so the shortcuts work on
    // non-Latin layouts (e.g. Cyrillic) where the same key yields another char
    const key = /^Key[A-Z]$/.test(e.code)
      ? e.code.slice(3).toLowerCase()
      : e.code === "Slash"
        ? e.shiftKey
          ? "?"
          : "/"
        : e.key;
    if (settings.paging && (key === "PageDown" || key === "PageUp")) {
      e.preventDefault();
      window.scrollBy(0, Math.round((window.innerHeight - barHeight) * (1 - (settings.overlap ?? 25)/100)) * (key === "PageDown" ? 1 : -1));
      return;
    }
    if(settings.singleFile && (key === "j" || key === "k")) {
      const next = views[views.findIndex(v=>v.path===chosen) + (key==="j"?1:-1)];
      if(next){showFile(next.path);go(next.section);}
      e.preventDefault();
      return;
    }
    switch (key) {
      case "j":
        go(sections[Math.min(sections.length - 1, currentIdx(sections) + 1)]);
        break;
      case "k":
        go(sections[Math.max(0, currentIdx(sections) - 1)]);
        break;
      case "n":
        goCenter(threads[Math.min(threads.length - 1, currentIdx(threads, mid) + 1)]);
        break;
      case "p":
        goCenter(threads[Math.max(0, currentIdx(threads, mid) - 1)]);
        break;
      case "v":
        cur()?.querySelector(".pt-viewed:not(.pt-fullfile) input")?.click();
        break;
      case "x":
        cur()?.classList.toggle("pt-folded");
        break;
      case "e":
        collapse.click();
        break;
      case "s":
        setMode(viewMode() === "split" ? "unified" : "split");
        break;
      case "?":
        openKeymapDialog();
        break;
      case "/":
        e.preventDefault();
        filter.focus();
        break;
    }
  });

  const view: PtView = {
    reveal,
    requestUrl: page.origin + page.pathname.replace(/\.(diff|patch)$/, ""),
    bar,
    desc: descBox,
    finish,
    root,
    renderDiff,
    initialRaw: raw,
    revealDefinition: (cell, line) =>
      views.find((file) => file.section === cell.closest("section.pt-file"))?.revealLine(line),
    addSettingRow: (labelText: string, control: HTMLElement) => {
      const row = buildRow(labelText, control);
      const sep = gear.menu.querySelector(".pt-dd-sep");
      if (sep) gear.menu.insertBefore(row, sep);
      else gear.menu.appendChild(row);
      return row;
    },
    markCommented: (counts: Map<string, number>) => {
      for (const v of views) setCounts(v.path, counts.get(v.path) || 0);
    },
  };

  // start the review layer after the diff has painted (a macrotask), so no
  // network request blocks the first paint; skipped without a provider
  if (embedded && provider && !provider.standaloneCommit) {
    const requestUrl = view.requestUrl;
    void reviewKey(requestUrl).then(async key=>{
      if(!key) return;
      const sha = new URL(location.href).searchParams.get("head");
      if (sha && (await provider!.info()).headSha===sha) await keep(key+"/diff/"+sha,raw);
    }).catch(()=>{});
  }
  if (provider?.standaloneCommit) {
    const sha = provider.standaloneCommit;
    void installCodeNavigation(provider, view, sha, undefined, () => true);
  } else if (provider) {
    setTimeout(() => initReview(provider!, view), 0);
  }
}

main();
