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

import type { Head } from "./inbox-actions";

type Vote = { id: number; state: string; user?: { id: number; login: string } };
type User = { id: number; login?: string; username?: string };
type Summary = { approved_by: { user: User }[]; user_can_approve?: boolean; approvals_left?: number };

export function latestVotes(rows: Vote[]) {
  const votes = new Map<number, Vote>();
  for (const row of rows) {
    if (row.user && ["APPROVED", "CHANGES_REQUESTED", "DISMISSED"].includes(row.state))
      votes.set(row.user.id, row);
  }
  return [...votes.values()];
}

export function approvalActions(
  gh: boolean, mr: string, initial: Head,
  get: <T>(path: string) => Promise<T>,
  send: (path: string, method: string, body: object) => Promise<unknown>,
  current: () => Promise<Head>,
) {
  async function load(row = initial) {
    const me = await get<User>("/user");
    if (!me.id) throw new Error("Cannot identify your account.");
    if (!gh) {
      const data = await get<Summary>(mr + "/approvals");
      return {
        names: data.approved_by.map(a => a.user.username),
        mine: data.approved_by.some(a => a.user.id === me.id),
        canApprove: row.state === "opened" && data.user_can_approve === true,
        left: data.approvals_left, review: 0, me: me.id, changes: false,
      };
    }
    let votes: Vote[] = [];
    for (let page = 1; ; page++) {
      const batch = await get<Vote[]>(mr + "/reviews?per_page=100&page=" + page);
      votes = latestVotes([...votes, ...batch]);
      if (batch.length < 100) break;
      if (page >= 100) throw new Error("Incomplete review history.");
    }
    const own = votes.find(v => v.user?.id === me.id);
    return {
      names: votes.filter(v => v.state === "APPROVED").map(v => v.user?.login),
      mine: own?.state === "APPROVED", changes: own?.state === "CHANGES_REQUESTED",
      canApprove: row.state === "open" && !!me.login && !!row.user?.login && row.user.login !== me.login,
      left: undefined, review: own?.id ?? 0, me: me.id,
    };
  }
  async function change(previous: Awaited<ReturnType<typeof load>>) {
    const row = await current();
    const before = await load(row);
    if (before.me !== previous.me || before.mine !== previous.mine || before.review !== previous.review ||
        (!before.mine && !before.canApprove) || !["open", "opened"].includes(row.state))
      throw new Error("Review changed. Refresh the overview.");
    if (gh && before.mine) {
      if (!before.review) throw new Error("Review unavailable.");
      await send(mr + "/reviews/" + before.review + "/dismissals", "PUT", { message: "Withdrawing my approval." });
    } else if (gh) {
      await send(mr + "/reviews", "POST", { event: "APPROVE", commit_id: row.head?.sha });
    } else {
      await send(mr + (before.mine ? "/unapprove" : "/approve"), "POST", before.mine ? {} : { sha: row.sha });
    }
    const saved = await load(await current());
    if (saved.me !== before.me || saved.mine === before.mine) throw new Error("Could not verify approval. Check the request on the server.");
    return saved;
  }
  return { load, change };
}

export type ApprovalState = Awaited<ReturnType<ReturnType<typeof approvalActions>["load"]>>;
