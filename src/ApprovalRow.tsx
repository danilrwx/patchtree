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

import { createSignal, onCleanup, onMount, Show } from "solid-js";
import { makeProvider } from "./providers";
import { joinReview } from "./join-review";
import { connect } from "./inbox-api";
import type { ApprovalState } from "./approvals";
import type { Detail } from "./inbox-ui";

export function ApprovalRow(props: { item: Detail; changed: () => void }) {
  const [state, setState] = createSignal<ApprovalState>();
  const [error, fail] = createSignal("");
  const [busy, setBusy] = createSignal(false);
  const controller = new AbortController();
  onCleanup(() => controller.abort());
  async function sync(previous?: ApprovalState) {
    if (busy()) return;
    setBusy(true);
    fail("");
    try {
      const api = (await connect(props.item.ref.host, controller.signal)).actions(props.item).approvals;
      setState(previous ? await api.change(previous) : await api.load());
      if (previous) {
        props.changed();
        if (!previous.mine) {
          const provider = makeProvider(new URL(props.item.ref.url + ".diff"));
          if (provider) await joinReview(provider, fail);
        }
      }
    } catch (e) {
      setState(undefined);
      fail(e instanceof TypeError ? "Could not verify approvals." : (e as Error).message);
    } finally { setBusy(false); }
  }
  onMount(() => void sync());
  return <div class="approvalRow" aria-live="polite">
    <Show when={state() && error()}><span role="alert">{error()}</span></Show>
    <Show when={state()} fallback={error() ?
      <><span role="alert">{error()}</span><button type="button" onClick={() => sync()}>Retry</button></> :
      "Checking approvals…"}>
      {row => <>
        <strong>{row().mine ? "✓ Approved by you" : row().changes ? "You requested changes" : "Approvals"}</strong>
        <span>{row().names.length ? row().names.map(name => "@" + name).join(", ") : "No approvals yet"}
          {row().left ? " · " + row().left + " required" : ""}</span>
        <Show when={row().canApprove || (row().mine && ["open", "opened"].includes(props.item.state))}>
          <button type="button" disabled={busy()} onClick={() => {
            const action = row().mine ? "Revoke your approval for" : "Approve";
            if (window.confirm(action + " " + props.item.title + "?")) void sync(row());
          }}>{row().mine ? "Revoke approval" : "Approve"}</button>
        </Show>
      </>}
    </Show>
  </div>;
}
