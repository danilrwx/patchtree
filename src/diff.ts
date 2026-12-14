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

// Pure diff logic: parsing a unified diff, pairing hunk lines for the split
// view, intra-line word diff, language resolution and line HTML rendering.
// No DOM — safe to import from the worker, the components and the tests.

export type LineKind = "+" | "-" | " " | "\\";

export interface Line {
  t: LineKind;
  s: string;
}

export interface Hunk {
  oldStart: number;
  newStart: number;
  context: string;
  lines: Line[];
}

export interface DiffFile {
  header: string[];
  oldPath: string | null;
  newPath: string | null;
  hunks: Hunk[];
  binary: boolean;
  isNew?: boolean;
  isDeleted?: boolean;
  isRenamed?: boolean;
}

export interface ParsedDiff {
  preamble: string;
  files: DiffFile[];
}

export interface AlignSide {
  no: number;
  text: string;
  other?: number;
}

export interface AlignPair {
  old: AlignSide | null;
  new: AlignSide | null;
  ctx?: boolean;
}

// a highlight/word span: [s, e) tagged with a css-suffix class
export interface Range {
  s: number;
  e: number;
  c: string;
}

export interface WordDiff {
  a: Range[];
  b: Range[];
}

const LANG_BY_EXT: Record<string, string> = {
  go: "go",
  js: "javascript",
  mjs: "javascript",
  cjs: "javascript",
  jsx: "javascript",
  ts: "typescript",
  tsx: "typescript",
  py: "python",
  sh: "bash",
  bash: "bash",
  json: "json",
  yaml: "yaml",
  yml: "yaml",
  c: "c",
  h: "c",
  rs: "rust",
  css: "css",
  html: "html",
  cpp: "cpp",
  cc: "cpp",
  cxx: "cpp",
  hpp: "cpp",
  hh: "cpp",
  java: "java",
  rb: "ruby",
  php: "php",
  cs: "c_sharp",
  lua: "lua",
  toml: "toml",
  tf: "hcl",
  tfvars: "hcl",
  hcl: "hcl",
  dockerfile: "dockerfile",
  containerfile: "dockerfile",
  dart: "dart",
  groovy: "groovy",
  gradle: "groovy",
  zig: "zig",
  zon: "zig",
  ex: "elixir",
  exs: "elixir",
  kt: "kotlin",
  kts: "kotlin",
  scala: "scala",
  sbt: "scala",
  hs: "haskell",
  md: "markdown",
  markdown: "markdown",
};

export function langFor(path: string | null | undefined): string | null {
  if (!path) return null;
  const base = path.split("/").pop()!;
  // an extensionless name looks itself up, so Dockerfile/Containerfile hit
  // the "dockerfile" entry the same way app.dockerfile does
  const ext = base.split(".").pop()!.toLowerCase();
  return LANG_BY_EXT[ext] || null;
}

// image types we can preview old/new side by side (fetched from the provider)
const IMAGE_MIME: Record<string, string> = {
  png: "image/png",
  jpg: "image/jpeg",
  jpeg: "image/jpeg",
  gif: "image/gif",
  webp: "image/webp",
  bmp: "image/bmp",
  ico: "image/x-icon",
  avif: "image/avif",
  svg: "image/svg+xml",
};

export function imageMime(path: string | null | undefined): string | null {
  if (!path) return null;
  const ext = path.split(".").pop()?.toLowerCase() ?? "";
  return IMAGE_MIME[ext] ?? null;
}

export const isImagePath = (path: string | null | undefined): boolean => imageMime(path) !== null;

// languages the background highlights through highlight.js when no
// tree-sitter grammar exists; the "hljs:" prefix routes the request there
const HLJS_BY_EXT: Record<string, string> = {
  swift: "swift",
  erl: "erlang",
  hrl: "erlang",
  ml: "ocaml",
  mli: "ocaml",
  pl: "perl",
  pm: "perl",
  r: "r",
  sql: "sql",
  proto: "protobuf",
  clj: "clojure",
  cljs: "clojure",
  cljc: "clojure",
  edn: "clojure",
  jl: "julia",
  m: "objectivec",
  mm: "objectivec",
  ini: "ini",
  cfg: "ini",
  cmake: "cmake",
};

const HLJS_BY_BASENAME: Record<string, string> = {
  makefile: "makefile",
  gnumakefile: "makefile",
  "cmakelists.txt": "cmake",
};

function shebangLang(text: string | null | undefined): string | null {
  const first = (text || "").slice(0, 200).split("\n", 1)[0];
  if (!first.startsWith("#!")) return null;
  if (/python/.test(first)) return "python";
  if (/ruby/.test(first)) return "ruby";
  if (/\b(?:node|deno|bun)\b/.test(first)) return "javascript";
  if (/perl/.test(first)) return "hljs:perl";
  if (/\b(?:bash|zsh|dash|ksh|sh)\b/.test(first)) return "bash";
  return null;
}

// Helm/Go templates: .tpl is always a template; a .yaml/.yml carrying
// {{ … }} actions is highlighted as a template too (yaml text stays plain,
// the actions get colored), everything else keeps its yaml highlighting.
// Anything without a tree-sitter grammar falls back to highlight.js, and an
// extensionless file without a shebang goes to hljs auto-detection.
export function resolveLang(path: string | null | undefined, text: string | null | undefined): string | null {
  const p = path || "";
  const name = p.split("/").pop()!.toLowerCase();
  if (/\.tpl$/i.test(p) || name === "werf.yaml" || /\.?werf\.inc\.yaml$/.test(name)) return "gotmpl";
  const base = langFor(path);
  if (base === "yaml" && /\{\{.*?\}\}/s.test(text || "")) return "gotmpl";
  if (base) return base;
  const hl = HLJS_BY_BASENAME[name] || (name.includes(".") ? HLJS_BY_EXT[name.split(".").pop()!] : null);
  if (hl) return `hljs:${hl}`;
  const sb = shebangLang(text);
  if (sb) return sb;
  if (!name.includes(".") && (text || "").trim()) return "hljs:auto";
  return null;
}

// strip the tab-separated timestamp some diff tools append to a ---/+++ path
const diffPath = (s: string) => s.replace(/\t.*$/, "");

// One path order for both panes: folders before files at every level (the
// tree's shape), names in plain UTF-16 code unit order — matches git's byte
// order except for astral-plane names, unlike localeCompare which would flip
// e.g. dra_test.go before dra.go. Shared by the file tree and the diff body,
// which git interleaves (root files between directories).
export const cmpName = (a: string, b: string) => (a < b ? -1 : a > b ? 1 : 0);

export function treeOrder(a: string, b: string): number {
  const A = a.split("/");
  const B = b.split("/");
  for (let i = 0; i < Math.min(A.length, B.length); i++) {
    const dirA = i < A.length - 1;
    const dirB = i < B.length - 1;
    if (dirA !== dirB) return dirA ? -1 : 1;
    const c = cmpName(A[i], B[i]);
    if (c) return c;
  }
  return A.length - B.length;
}

export function parseDiff(text: string): ParsedDiff {
  const lines = text.split("\n");
  const files: DiffFile[] = [];
  const preamble: string[] = [];
  let file: DiffFile | null = null;
  let hunk: Hunk | null = null;

  for (let i = 0; i < lines.length; i++) {
    const line = lines[i];
    if (line.startsWith("diff --git ")) {
      // seed paths from the header so binary add/delete (no ---/+++ lines) still
      // get a name; explicit ---/+++ and rename lines refine below. Lazy so the
      // first " b/" splits old from new (a real "a b/…" dir is fixed by ---/+++).
      const m = /^diff --git a\/(.*?) b\/(.*)$/.exec(line);
      file = { header: [line], oldPath: m?.[1] ?? null, newPath: m?.[2] ?? null, hunks: [], binary: false };
      files.push(file);
      hunk = null;
      continue;
    }
    // A plain unified diff (diff -u, git --no-prefix) has no "diff --git" line;
    // the "--- \n+++ \n@@" triple is its file boundary. Guard on hunks>0 so the
    // "--- a/x" inside a git header isn't mistaken for a new file, and require
    // the @@ so hunk content that happens to start with "--- " is not.
    if (
      line.startsWith("--- ") &&
      lines[i + 1]?.startsWith("+++ ") &&
      lines[i + 2]?.startsWith("@@") &&
      (!file || file.hunks.length > 0)
    ) {
      file = { header: [], oldPath: null, newPath: null, hunks: [], binary: false };
      files.push(file);
      hunk = null;
    }
    if (!file) {
      preamble.push(line);
      continue;
    }
    if (line.startsWith("@@")) {
      const m = /^@@ -(\d+)(?:,\d+)? \+(\d+)(?:,\d+)? @@(.*)$/.exec(line);
      if (m) {
        hunk = { oldStart: +m[1], newStart: +m[2], context: m[3], lines: [] };
        file.hunks.push(hunk);
        continue;
      }
    }
    if (!hunk) {
      if (line.startsWith("--- ")) {
        const p = diffPath(line.slice(4)).replace(/^a\//, "");
        if (p === "/dev/null") file.isNew = true;
        else file.oldPath = p;
      } else if (line.startsWith("+++ ")) {
        const p = diffPath(line.slice(4)).replace(/^b\//, "");
        if (p === "/dev/null") file.isDeleted = true;
        else file.newPath = p;
      } else if (line.startsWith("rename from ")) {
        file.oldPath = line.slice(12);
        file.isRenamed = true;
      } else if (line.startsWith("rename to ")) {
        file.newPath = line.slice(10);
        file.isRenamed = true;
      }
      else if (line.startsWith("copy from ")) file.oldPath = line.slice(10);
      else if (line.startsWith("copy to ")) file.newPath = line.slice(8);
      else if (line.startsWith("new file mode")) file.isNew = true;
      else if (line.startsWith("deleted file mode")) file.isDeleted = true;
      else if (line.startsWith("Binary files") || line === "GIT binary patch") file.binary = true;
      file.header.push(line);
      continue;
    }
    if (line.startsWith("+")) hunk.lines.push({ t: "+", s: line.slice(1) });
    else if (line.startsWith("-")) hunk.lines.push({ t: "-", s: line.slice(1) });
    else if (line.startsWith(" ") || line === "") hunk.lines.push({ t: " ", s: line.slice(1) });
    else if (line.startsWith("\\")) hunk.lines.push({ t: "\\", s: line });
    else {
      hunk = null;
      file.header.push(line);
    }
  }
  // Plain unified diffs (no "new file mode" / "/dev/null") only reveal a wholly
  // added or removed file through its hunk headers: `@@ -0,0 +…` means no old
  // side (a new file), `@@ … +0,0 @@` means no new side (deleted). Reading the
  // starts — not the line kinds — avoids being fooled by the trailing empty
  // context line the final newline produces. Drives full-width rendering and
  // the tree's add/delete status.
  for (const f of files) {
    if (f.binary || f.hunks.length === 0 || f.isNew || f.isDeleted) continue;
    if (f.hunks.every((h) => h.oldStart === 0)) f.isNew = true;
    else if (f.hunks.every((h) => h.newStart === 0)) f.isDeleted = true;
  }

  return { preamble: preamble.join("\n").trim(), files };
}

// Pair up deletions with the additions that replaced them so the split view
// can show them side by side; context lines pair with themselves.
export function alignHunk(h: Hunk): AlignPair[] {
  const pairs: AlignPair[] = [];
  let dels: AlignSide[] = [];
  let adds: AlignSide[] = [];
  const flush = () => {
    const n = Math.max(dels.length, adds.length);
    for (let i = 0; i < n; i++) pairs.push({ old: dels[i] || null, new: adds[i] || null });
    dels = [];
    adds = [];
  };
  let oldNo = h.oldStart;
  let newNo = h.newStart;
  for (const l of h.lines) {
    if (l.t === "\\") continue;
    if (l.t === "-") dels.push({ no: oldNo++, text: l.s, other: newNo });
    else if (l.t === "+") adds.push({ no: newNo++, text: l.s, other: oldNo });
    else {
      flush();
      pairs.push({ old: { no: oldNo++, text: l.s }, new: { no: newNo++, text: l.s }, ctx: true });
    }
  }
  flush();
  return pairs;
}

// data-* attributes review.js reads off each row to anchor comments
export interface RowMeta {
  path: string;
  oldPath: string;
  old?: number;
  new?: number;
  ctx: boolean;
  codeOld: string | number;
  codeNew: string | number;
}

export interface PairModel {
  ctx: boolean;
  old: AlignSide | null;
  new: AlignSide | null;
  // index into the side's reconstructed text, for highlight lookup
  oldRow: number | null;
  newRow: number | null;
  // word-diff background ranges for the changed tokens
  wdA: Range[] | null;
  wdB: Range[] | null;
}

export interface Gap {
  id: string;
  oldFrom: number;
  newFrom: number;
  newTo: number;
}

export interface Segment {
  gap: Gap | null;
  header: { oldStart: number; newStart: number; context: string };
  pairs: PairModel[];
}

export interface FileModel {
  path: string;
  oldPath: string;
  segments: Segment[];
  trailingGap: Gap | null;
  oldText: string;
  newText: string;
  full: boolean;
}

export function rowMeta(m: FileModel, o: AlignSide | null, n: AlignSide | null, ctx: boolean): RowMeta {
  return {
    path: m.path,
    oldPath: m.oldPath,
    old: o ? o.no : undefined,
    new: n ? n.no : undefined,
    ctx,
    codeOld: o ? o.no : (n?.other ?? ""),
    codeNew: n ? n.no : (o?.other ?? ""),
  };
}

// Build the render model for one file: hunk segments with per-line row indices
// and word-diff ranges, inter-hunk gaps (for expanders) and the reconstructed
// old/new side texts. Pure — the component renders it, the tests assert it.
export function buildFileModel(file: DiffFile): FileModel {
  const path = file.newPath || file.oldPath || "(unknown)";
  const full = !!(file.isNew || file.isDeleted);
  const segments: Segment[] = [];
  const oldParts: string[] = [];
  const newParts: string[] = [];
  let oldRow = 0;
  let newRow = 0;
  let nextOld = 1;
  let nextNew = 1;

  file.hunks.forEach((h, hi) => {
    const gap =
      !full && h.newStart > nextNew
        ? { id: `${path}#${hi}`, oldFrom: nextOld, newFrom: nextNew, newTo: h.newStart - 1 }
        : null;
    let cntOld = 0;
    let cntNew = 0;
    for (const l of h.lines) {
      if (l.t !== "+" && l.t !== "\\") cntOld++;
      if (l.t !== "-" && l.t !== "\\") cntNew++;
    }
    nextOld = h.oldStart + cntOld;
    nextNew = h.newStart + cntNew;

    const pairs: PairModel[] = [];
    for (const pair of alignHunk(h)) {
      const p: PairModel = {
        ctx: !!pair.ctx,
        old: pair.old,
        new: pair.new,
        oldRow: null,
        newRow: null,
        wdA: null,
        wdB: null,
      };
      if (pair.ctx) {
        p.oldRow = oldRow++;
        p.newRow = newRow++;
        oldParts.push(pair.old!.text);
        newParts.push(pair.new!.text);
      } else {
        const wd = pair.old && pair.new ? wordDiff(pair.old.text, pair.new.text) : null;
        if (pair.old) {
          p.oldRow = oldRow++;
          oldParts.push(pair.old.text);
          if (wd?.a.length) p.wdA = wd.a;
        }
        if (pair.new) {
          p.newRow = newRow++;
          newParts.push(pair.new.text);
          if (wd?.b.length) p.wdB = wd.b;
        }
      }
      pairs.push(p);
    }
    segments.push({
      gap,
      header: { oldStart: h.oldStart, newStart: h.newStart, context: h.context },
      pairs,
    });
  });

  const trailingGap =
    !full && file.hunks.length
      ? { id: `${path}#tail`, oldFrom: nextOld, newFrom: nextNew, newTo: Infinity }
      : null;

  return {
    path,
    oldPath: file.oldPath || "",
    segments,
    trailingGap,
    oldText: oldParts.join("\n"),
    newText: newParts.join("\n"),
    full,
  };
}

export function esc(s: string): string {
  return s.replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;");
}


// A git-format patch carries its commit message ahead of the diff: mbox line,
// mail headers, the message body, then a diffstat. Colouring those parts makes
// the block scannable instead of a wall of grey, and URLs become clickable.
const AUTOLINK = /(https?:\/\/[^\s<>"')\]]+)/g;

function escLinked(text: string): string {
  return text
    .split(AUTOLINK)
    .map((part, i) =>
      i % 2
        ? `<a href="${esc(part)}" target="_blank" rel="noopener">${esc(part)}</a>`
        : esc(part)
    )
    .join("");
}

export function renderPreambleHTML(text: string): string {
  const span = (cls: string, s: string) => `<span class="pt-${cls}">${esc(s)}</span>`;
  let inStat = false;

  return text
    .split("\n")
    .map((line) => {
      // the mbox separator that opens a format-patch file
      const mbox = /^(From )([0-9a-f]{7,40})( .*)$/.exec(line);
      if (mbox) return span("keyword", mbox[1]) + span("constant", mbox[2]) + esc(mbox[3]);

      // mail headers: From:, Date:, Subject:, plus trailers like Signed-off-by:
      const header = /^([A-Za-z][A-Za-z-]*): (.*)$/.exec(line);
      if (header && !inStat) {
        const key = span("keyword", `${header[1]}:`);
        const value = header[1].toLowerCase() === "subject"
          ? span("strong", header[2])
          : escLinked(header[2]);
        return `${key} ${value}`;
      }

      // "---" ends the message and opens the diffstat
      if (line.trimEnd() === "---") {
        inStat = true;
        return span("punctuation", line);
      }

      // " path/to/file | 12 ++++----"
      const stat = /^(\s+)(\S.*?)(\s+\|\s+)(\d+|Bin.*?)( ?)(\+*)(-*)(\s*)$/.exec(line);
      if (inStat && stat)
        return (
          stat[1] +
          span("property", stat[2]) +
          span("punctuation", stat[3]) +
          span("constant", stat[4]) +
          stat[5] +
          span("adds", stat[6]) +
          span("dels", stat[7]) +
          stat[8]
        );

      // " 2 files changed, 103 insertions(+), 14 deletions(-)"
      const summary = /^(\s*\d+ files? changed)(.*)$/.exec(line);
      if (inStat && summary)
        return (
          span("constant", summary[1]) +
          summary[2]
            .replace(/(\d+ insertions?\(\+\))/, (m) => span("adds", m))
            .replace(/(\d+ deletions?\(-\))/, (m) => span("dels", m))
            .replace(/,/g, (m) => span("punctuation", m))
        );

      return escLinked(line);
    })
    .join("\n");
}

export function renderLineHTML(
  text: string,
  ranges: Range[] | null | undefined,
  bg: Range[] | null | undefined
): string {
  const colors: Range[] = [];
  if (ranges?.length) {
    // identical spans: keep the last capture (higher tree-sitter precedence),
    // e.g. a yaml key tagged both @string and @variable.other.member
    const bySpan = new Map<string, Range>();
    for (const r of ranges) bySpan.set(`${r.s}:${r.e}`, r);
    let pos = 0;
    for (const r of [...bySpan.values()].sort((a, b) => a.s - b.s || b.e - a.e)) {
      if (r.s < pos) continue;
      const s = Math.max(0, Math.min(r.s, text.length));
      const e = Math.max(s, Math.min(r.e, text.length));
      if (e > s) colors.push({ s, e, c: r.c });
      pos = e;
    }
  }
  if (!colors.length && !bg?.length) return esc(text);

  const cuts = new Set<number>([0, text.length]);
  for (const r of colors) {
    cuts.add(r.s);
    cuts.add(r.e);
  }
  for (const r of bg || []) {
    cuts.add(Math.max(0, Math.min(r.s, text.length)));
    cuts.add(Math.max(0, Math.min(r.e, text.length)));
  }
  const points = [...cuts].sort((a, b) => a - b);
  let out = "";
  for (let i = 0; i < points.length - 1; i++) {
    const s = points[i];
    const e = points[i + 1];
    if (e <= s) continue;
    const cls: string[] = [];
    const color = colors.find((r) => r.s <= s && r.e >= e);
    if (color) cls.push(`pt-${color.c}`);
    const bgr = bg?.find((r) => r.s <= s && r.e >= e);
    if (bgr) cls.push(`pt-${bgr.c}`);
    out += cls.length
      ? `<span class="${cls.join(" ")}">${esc(text.slice(s, e))}</span>`
      : esc(text.slice(s, e));
  }
  return out;
}

// intra-line diff: LCS over word tokens, changed spans get a stronger tint
export function wordDiff(a: string, b: string): WordDiff | null {
  const tokenize = (s: string) => {
    const out: { t: string; s: number }[] = [];
    for (const m of s.matchAll(/\w+|\s+|[^\w\s]/g)) out.push({ t: m[0], s: m.index! });
    return out;
  };
  const A = tokenize(a);
  const B = tokenize(b);
  if (!A.length || !B.length || A.length * B.length > 40000) return null;

  const dp = Array.from({ length: A.length + 1 }, () => new Uint16Array(B.length + 1));
  for (let i = A.length - 1; i >= 0; i--)
    for (let j = B.length - 1; j >= 0; j--)
      dp[i][j] = A[i].t === B[j].t ? dp[i + 1][j + 1] + 1 : Math.max(dp[i + 1][j], dp[i][j + 1]);

  const keepA = new Array(A.length).fill(false);
  const keepB = new Array(B.length).fill(false);
  let i = 0;
  let j = 0;
  let common = 0;
  while (i < A.length && j < B.length) {
    if (A[i].t === B[j].t) {
      keepA[i] = keepB[j] = true;
      common++;
      i++;
      j++;
    } else if (dp[i + 1][j] >= dp[i][j + 1]) i++;
    else j++;
  }
  if (common / Math.max(A.length, B.length) < 0.3) return null;

  const ranges = (toks: { t: string; s: number }[], keep: boolean[], cls: string): Range[] => {
    const out: Range[] = [];
    for (let k = 0; k < toks.length; k++) {
      if (keep[k]) continue;
      const s = toks[k].s;
      const e = s + toks[k].t.length;
      const last = out[out.length - 1];
      if (last && last.e === s) last.e = e;
      else out.push({ s, e, c: cls });
    }
    return out;
  };
  return { a: ranges(A, keepA, "word-del"), b: ranges(B, keepB, "word-add") };
}

export function discussionLines(file: DiffFile, left: boolean, end: number, start = end, extra = 0) {
  for (const hunk of file.hunks) {
    let old = hunk.oldStart, next = hunk.newStart;
    if ((left ? old : next) > end) continue;
    const rows = [];
    let target = 0;
    for (const line of hunk.lines) {
      if (line.t === "\\") continue;
      const before = line.t === "+" ? null : old++;
      const after = line.t === "-" ? null : next++;
      const n = left ? before : after;
      rows.push({ before, after, line, marked: n != null && n >= start && n <= end });
      if (n === end) target = rows.length;
      if (target && rows.length >= target + extra) break;
    }
    if (target) {
      const first = rows.findIndex(r => r.marked);
      return rows.slice(Math.max(0, first - 4 - extra, target - 10 - extra));
    }
  }
  return [];
}
