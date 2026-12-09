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

// Thread interactions (reply, resolve) against a stateful mock. Nets these
// paths before the review layer is ported to Solid.
import { test, expect, seedToken } from "./fixtures";
import { mockGithubThreads, DIFF_URL, COMMENT_BODY } from "../fixtures/github";

async function openThread(context: any, page: any) {
  await mockGithubThreads(context);
  await seedToken(context, page, DIFF_URL, "github.com");
  await expect(page.locator(".pt-keyword").first()).toBeVisible({ timeout: 20000 });
  const thread = page.locator(".pt-comments-row", { hasText: COMMENT_BODY }).first();
  await expect(thread).toBeAttached({ timeout: 20000 });
  await thread.scrollIntoViewIfNeeded();
  return thread;
}

test("replying to a thread renders the reply", async ({ context, page }) => {
  const thread = await openThread(context, page);
  const reply = "e2e: a reply to the thread";

  await thread.locator(".pt-reply-btn", { hasText: "Reply" }).click();
  const ta = thread.locator(".pt-comment-form textarea").first();
  await expect(ta).toBeVisible();
  await ta.fill(reply);
  await thread.locator(".pt-comment-form button.pt-primary").first().click();

  await expect(page.locator(".pt-comments-row", { hasText: reply }).first()).toBeVisible({
    timeout: 10000,
  });
});

test("split: the comment card fills its pane, the other side keeps a diff background", async ({
  context,
  page,
}) => {
  await mockGithubThreads(context);
  await seedToken(context, page, DIFF_URL, "github.com");
  await expect(page.locator(".pt-keyword").first()).toBeVisible({ timeout: 20000 });
  // wide enough that a 720px-capped card would leave a big white gutter
  await page.setViewportSize({ width: 2400, height: 700 });
  await page.locator("#pt-view-toggle").click();

  const thread = page.locator(".pt-split .pt-comments-row", { hasText: COMMENT_BODY }).first();
  await expect(thread).toBeAttached({ timeout: 20000 });
  await thread.scrollIntoViewIfNeeded();

  // the card fills its pane — no wide white gutter to its right
  const dims = await thread.evaluate((row) => {
    const note = row.querySelector(".pt-note") as HTMLElement;
    const cell = note.closest("td") as HTMLElement;
    const voidTd = row.querySelector("td.pt-void") as HTMLElement;
    return {
      cardW: note.getBoundingClientRect().width,
      cellW: cell.getBoundingClientRect().width,
      voidBg: getComputedStyle(voidTd).backgroundColor,
    };
  });
  // card spans ~all of its pane cell (allow for padding), not capped small
  expect(dims.cardW).toBeGreaterThan(dims.cellW - 90);
  // the opposite pane isn't a transparent/white band — it keeps a diff background
  expect(dims.voidBg).not.toBe("rgba(0, 0, 0, 0)");
});

test("an open reply form doesn't stretch the Resolve button beside it", async ({
  context,
  page,
}) => {
  const thread = await openThread(context, page);
  await thread.locator(".pt-reply-btn", { hasText: "Reply" }).click();

  const form = thread.locator(".pt-comment-form");
  await expect(form).toBeVisible();
  const resolve = thread.locator(".pt-reply-btn", { hasText: "Resolve" });
  const rb = (await resolve.boundingBox())!;
  const fb = (await form.boundingBox())!;
  // Resolve stays a normal-height button (the flex row used to stretch it to
  // the form's height), and wraps below the full-width form rather than beside it
  expect(rb.height).toBeLessThan(50);
  expect(rb.y).toBeGreaterThan(fb.y + fb.height - 24);
});

test("unresolved threads can be collapsed without losing a reply in progress", async ({ context, page }) => {
  const thread = await openThread(context, page);
  await thread.getByRole("button", { name: "Reply…" }).click();
  const reply = thread.getByPlaceholder("Reply…");
  await reply.fill("Reply in progress");

  await thread.getByRole("button", { name: "Collapse thread" }).press("Enter");
  await expect(thread.getByRole("button", { name: "Expand thread" })).toHaveAttribute("aria-expanded", "false");
  await expect(reply).toBeHidden();
  await expect(thread.locator(".pt-note").first()).toBeHidden();
  await expect(page.locator("#pt-unresolved")).toBeVisible();

  await page.locator("#pt-view-toggle").click();
  await expect(page.locator(".pt-split").getByRole("button", { name: "Expand thread" })).toBeVisible();
  await page.locator("#pt-view-toggle").click();
  await thread.getByRole("button", { name: "Expand thread" }).click();
  await expect(reply).toBeVisible();
  await expect(reply).toHaveValue("Reply in progress");
});

test("resolving a thread collapses it, and its notes are marked resolved", async ({
  context,
  page,
}) => {
  const thread = await openThread(context, page);
  await thread.locator(".pt-reply-btn", { hasText: "Resolve" }).click();

  // a resolved thread collapses to a one-line summary; expand it to review
  const collapsed = page.locator(".pt-thread-collapsed").first();
  await expect(collapsed).toBeVisible({ timeout: 10000 });
  await collapsed.click();

  await expect(page.locator(".pt-reply-btn", { hasText: "Unresolve" }).first()).toBeVisible({
    timeout: 10000,
  });
  await expect(page.locator(".pt-note.pt-resolved").first()).toBeVisible({ timeout: 10000 });
});

test("editing a note updates its body", async ({ context, page }) => {
  const thread = await openThread(context, page);
  const edited = "e2e: edited note body";

  await thread.locator('.pt-note-actions button[title="Edit"]').first().click();
  // entering edit mode swaps the note body for the form, so the body text (and
  // thus the COMMENT_BODY-filtered `thread` locator) is gone — target the note's
  // own edit form directly
  const ta = page.locator(".pt-note .pt-comment-form textarea").first();
  await expect(ta).toBeVisible();
  // the edit form's primary button reads "Update", not "Comment"
  const submit = page.locator(".pt-note .pt-comment-form button.pt-primary").first();
  await expect(submit).toHaveText("Update");
  await ta.fill(edited);
  await submit.click();

  await expect(page.locator(".pt-comments-row", { hasText: edited }).first()).toBeVisible({
    timeout: 10000,
  });
  await expect(page.locator(".pt-note-body", { hasText: COMMENT_BODY })).toHaveCount(0);
});

test("deleting a note: arm shows a Confirm button, then it removes the note", async ({
  context,
  page,
}) => {
  const thread = await openThread(context, page);
  await expect(page.locator(".pt-note-body", { hasText: COMMENT_BODY }).first()).toBeVisible();

  // the trash icon (after Edit) arms → an explicit "Confirm delete" button appears
  await thread.locator('.pt-note-actions button[title="Delete"]').click();
  const confirm = thread.locator(".pt-confirm-del");
  await expect(confirm).toBeVisible();
  await expect(confirm).toContainText("Confirm delete");
  await confirm.click();

  await expect(page.locator(".pt-note-body", { hasText: COMMENT_BODY })).toHaveCount(0, {
    timeout: 10000,
  });
});
