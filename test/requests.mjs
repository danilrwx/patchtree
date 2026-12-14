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

import assert from "node:assert/strict";
import { build } from "esbuild";

const bundle = await build({ entryPoints: ["src/requests.ts"], bundle: true, write: false, format: "esm" });
const { parseRequest, rememberRequest, embeddedDiff } = await import(
  "data:text/javascript;base64," + Buffer.from(bundle.outputFiles[0].contents).toString("base64")
);
const mr = "https://gitlab.example.com/group/sub/repo/-/merge_requests/14";
const pr = "https://github.com/org/repo/pull/42";
for (const base of [mr, pr]) {
  for (const suffix of ["", "/files", "/diffs?x=3", "#thread", "?view=1"]) {
    assert.equal(parseRequest(base + suffix).url, base);
  }
  for (const suffix of [".diff", ".patch", "zz"]) assert.equal(parseRequest(base + suffix), undefined);
}
for (const url of [
  undefined,
  "chrome://newtab",
  "https://github.com/org/repo/pulls",
  "https://github.com/org/repo/commit/" + "a".repeat(40),
  mr.slice(0, -3),
  "https://example.com/?q=" + mr,
  "https://other.example.com/org/repo/pull/42",
]) {
  assert.equal(parseRequest(url), undefined);
}
const storage = {};
globalThis.chrome = {
  storage: { local: { get: async () => storage, set: async (values) => Object.assign(storage, values) } },
};
await rememberRequest({ ...parseRequest(mr), title: "First" });
await rememberRequest(parseRequest(pr));
await rememberRequest(parseRequest(mr));
assert.equal(storage["recentRequests:gitlab.example.com"].length, 1);
assert.equal(storage["recentRequests:gitlab.example.com"][0].title, "First");
assert.equal(storage["recentRequests:github.com"].length, 1);

const tasks = await build({ entryPoints: ["src/checklist.ts"], bundle: true, write: false, format: "esm" });
const { toggleTask } = await import(
  "data:text/javascript;base64," + Buffer.from(tasks.outputFiles[0].contents).toString("base64")
);
const body = ["~~~", "- [ ] same", "~~~", "", "- [ ] same", "  - [X] inner", "- [ ] same"].join("\r\n");
assert.equal(toggleTask(body, 2, true), body.slice(0, -10) + "- [x] same");
assert.equal(toggleTask(body, 1, false), body.replace("[X]", "[ ]"));
assert.equal(toggleTask("> * [ ] quoted", 0, true), "> * [x] quoted");
assert.throws(() => toggleTask(body, 3, true));
assert.throws(() => toggleTask(body, 1, true));

chrome.runtime = { getURL: (name) => "chrome-extension://test/" + name };
const viewer = chrome.runtime.getURL("viewer.html") + "?request=" + encodeURIComponent(mr);
assert.equal(embeddedDiff(viewer).href, mr + ".diff");
assert.equal(embeddedDiff(viewer.replace("chrome-extension://test", "https://example.com")), undefined);

async function moduleFor(entry) {
  const result = await build({ entryPoints: [entry], bundle: true, write: false, format: "esm" });
  return import("data:text/javascript;base64," + Buffer.from(result.outputFiles[0].contents).toString("base64"));
}
const { reviewActions } = await moduleFor("src/inbox-actions.ts");
const project = "/projects/a%2Fb",
  base = project + "/merge_requests/42";
let head = {
  sha: "abc",
  state: "opened",
  source_project_id: 1,
  target_project_id: 1,
  author: { username: "owner" },
  reviewers: [{ id: 10, username: "old" }],
};
const run = { id: 37, sha: "abc", status: "failed" };
const job = { id: 72, status: "manual", name: "deploy", stage: "build" };
let state = job.status;
const target = { id: 11, username: "new" };
const writes = [];
const actions = reviewActions(
  false,
  project,
  42,
  head,
  async (path) => {
    if (path === base) return head;
    if (path.startsWith(base + "/pipelines?")) return [run];
    if (path.startsWith(project + "/pipelines/37/jobs?")) return [{ ...job, status: state }];
    throw Error(path);
  },
  async (path, method, payload) => {
    writes.push([path, method, payload]);
    return { reviewers: [...head.reviewers, target] };
  },
);
await actions.start();
await actions.change(1, run);
await actions.change(1, run, job);
await actions.assign(target, true);
assert.deepEqual(writes, [
  [base + "/pipelines", "POST", undefined],
  [project + "/pipelines/37/retry", "POST", undefined],
  [project + "/jobs/72/play", "POST", undefined],
  [base, "PUT", { reviewer_ids: [10, 11] }],
]);
state = "running";
await assert.rejects(actions.change(1, run, job));
head = { ...head, sha: "new" };
await assert.rejects(actions.start());
assert.equal(writes.length, 4);

storage.gitlabs = { "gitlab.example.com": { token: "mock" }, "github.com": { token: "mock" } };
const { connect } = await moduleFor("src/inbox-api.ts");
for (const host of Object.keys(storage.gitlabs)) {
  const gh = host === "github.com";
  const calls = [];
  globalThis.fetch = async (url) => {
    calls.push(new URL(url));
    const rows = Array.from({ length: 30 }, (_, i) => ({
      full_name: "org/r" + i,
      path_with_namespace: "org/r" + i,
    }));
    return { ok: true, json: async () => (gh && url.includes("/search/") ? { items: rows } : rows) };
  };
  const api = await connect(host, new AbortController().signal);
  const list = (query) => api.list({ tab: "Projects", query, page: 1 });
  const stars = await list(" ");
  assert.equal(calls.length, 1);
  assert.equal(gh ? calls[0].pathname : calls[0].searchParams.get("starred"), gh ? "/user/starred" : "true");
  assert.equal(stars.rows.at(-1).category, "Recent");
  assert.equal(stars.more, true);
  assert.equal((await list("test & repo")).rows.length, 30);
  assert.equal(calls.length, 2);
  assert.equal(calls[1].searchParams.get(gh ? "q" : "search"), "test & repo");
  const request = parseRequest(gh ? pr : mr);
  globalThis.fetch = async (url) => {
    assert.equal(
      new URL(url).pathname,
      gh ? "/repos/org/repo/pulls/42" : "/api/v4/projects/group%2Fsub%2Frepo/merge_requests/14",
    );
    return { ok: true, json: async () => ({ html_url: pr, web_url: mr, state: "closed", title: "closed" }) };
  };
  for (const prefix of ["", "!", "#"]) {
    const result = await api.list({ repo: request.repo, tab: "Projects", query: prefix + request.number, page: 1 });
    assert.equal(result.rows[0].number, request.number);
  }
  const changes = [];
  globalThis.fetch = async (url, opts) => {
    changes.push([new URL(url).pathname, opts.method]);
    return { ok: true, status: 204 };
  };
  await api.star(request.repo, true);
  await api.star(request.repo, false);
  assert.deepEqual(
    changes,
    gh
      ? [
          ["/user/starred/org/repo", "PUT"],
          ["/user/starred/org/repo", "DELETE"],
        ]
      : [
          ["/api/v4/projects/group%2Fsub%2Frepo/star", "POST"],
          ["/api/v4/projects/group%2Fsub%2Frepo/unstar", "POST"],
        ],
  );
  const sent = [];
  globalThis.fetch = async (url, opts) => {
    sent.push([new URL(url).pathname, opts.method, JSON.parse(opts.body)]);
    return { ok: true, json: async () => ({ id: 1 }) };
  };
  await assert.rejects(api.comment(request, " "));
  await assert.rejects(api.comment(parseRequest(gh ? mr : pr), "wrong host"));
  await api.comment(request, "hello");
  assert.deepEqual(sent, [
    [
      gh ? "/repos/org/repo/issues/42/comments" : "/api/v4/projects/group%2Fsub%2Frepo/merge_requests/14/notes",
      "POST",
      { body: "hello" },
    ],
  ]);
}

for (const gh of [false, true]) {
  const version = { id: 81, number: 4, title: "v1" };
  const record = { sha: "abc", head: { sha: "abc" }, milestone: null };
  const updates = [];
  const api = reviewActions(
    gh,
    project,
    42,
    record,
    async (path) => (path.includes("/milestones?") ? [version] : record),
    async (...args) => {
      updates.push(args);
      record.milestone = updates.length === 1 ? version : null;
      return record;
    },
  );
  const [chosen] = await api.milestones(1);
  assert.equal(await api.setMilestone(null, chosen), version);
  await assert.rejects(api.setMilestone(null, null));
  assert.equal(await api.setMilestone(chosen, null), null);
  assert.deepEqual(
    updates,
    gh
      ? [
          [project + "/issues/42", "PATCH", { milestone: 4 }],
          [project + "/issues/42", "PATCH", { milestone: null }],
        ]
      : [
          [base, "PUT", { milestone_id: 81 }],
          [base, "PUT", { milestone_id: 0 }],
        ],
  );
}

for(const gh of [false,true]){
  let row={title:"Draft: title",state:gh?"open":"opened",head:{sha:"a"},sha:"a",draft:true,node_id:"pr",labels:[],assignees:[{id:1,login:"me",username:"me"}]};
  const edits=[];
  const api=reviewActions(gh,project,42,row,async()=>row,async(path,method,payload)=>{
    edits.push({path,method,payload});
    if(path==="/graphql"||payload?.title){
      row={...row,draft:false};
      if(gh){
        assert.match(payload.query,/markPullRequestReadyForReview/);
        return {data:{markPullRequestReadyForReview:{pullRequest:{isDraft:false}}}};
      }
      assert.equal(payload.title,"title");
    }else if(payload.add_labels||payload.labels){
      assert.equal(payload.add_labels??payload.labels[0],"test");
      row={...row,labels:["test"]};
    }else{
      assert.deepEqual(gh?payload.assignees:payload.assignee_ids,gh?["alice"]:[1,2]);
      row={...row,assignees:[...row.assignees,{id:2}]};
    }
  });
  await api.update("draft","",false);
  await api.update("labels","test",true);
  await api.update("assignees","alice",true,2);
  row={...row,sha:"b",head:{sha:"b"}};
  await assert.rejects(api.update("labels","test",false));
  assert.equal(edits.length,3);
}

for (const gh of [true, false]) {
  const root = gh ? "/repos/org/repo" : project;
  const path = root + (gh ? "/pulls/" : "/merge_requests/") + 42;
  const row = gh ? { state: "open", head: { sha: "abc" }, user: { login: "author" } } : { ...head, sha: "abc" };
  let live = row;
  let approved = false;
  const me = { login: "me", username: "me", id: 7 };
  const other = { login: "other", username: "other", id: 8 };
  const writes = [];
  const api = reviewActions(gh, root, 42, row, async url => {
    if (url === "/user") return me;
    if (url === path) return live;
    if (url === path + "/approvals") return {
      approved_by: (approved ? [other, me] : [other]).map(user => ({ user })),
      user_can_approve: !approved, approvals_left: approved ? 0 : 1,
    };
    if (url.startsWith(path + "/reviews?")) return [
      { id: 1, user: me, state: "APPROVED" },
      { id: 2, user: other, state: "APPROVED" },
      { id: 3, user: me, state: approved ? "APPROVED" : "CHANGES_REQUESTED" },
      { id: 4, user: me, state: "COMMENTED" },
    ];
    throw Error(url);
  }, async (url, method, data) => {
    writes.push(url);
    if (!approved) assert.equal(gh ? data.commit_id : data.sha, "abc");
    assert.equal(method, approved && gh ? "PUT" : "POST");
    approved = !approved;
  }).approvals;
  const initial = await api.load();
  assert.deepEqual(initial.names, ["other"]);
  const mine = await api.change(initial);
  assert.equal(mine.mine, true);
  await assert.rejects(api.change(initial), /changed/);
  const revoked = await api.change(mine);
  assert.deepEqual(revoked.names, ["other"]);
  live = { ...row, head: { sha: "new" }, sha: "new" };
  await assert.rejects(api.change(revoked), /Revision changed/);
  assert.deepEqual(writes, [path + (gh ? "/reviews" : "/approve"), path + (gh ? "/reviews/3/dismissals" : "/unapprove")]);
}
