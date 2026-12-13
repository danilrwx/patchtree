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

import { test, expect, seedToken } from "./fixtures";
import { mockGithubStateful, DIFF_URL, OWNER, REPO, NUM } from "../fixtures/github";

test("the inbox keeps activity separate and reads the last opened diff offline", async ({
  page,
  context,
}) => {
  await mockGithubStateful(context);
  await context.route("https://api.github.com/**/events?*", (route) =>
    route.fulfill({
      json: [
        {
          actor: { login: "alice" },
          id: 1,
          event: "review_requested",
          requested_reviewer: { login: "bob" },
          created_at: "2026-02-01T00:00:00Z",
        },
      ],
    }),
  );
  await seedToken(context, page, DIFF_URL, "github.com");
  const sw = context.serviceWorkers()[0];
  const inbox = await sw.evaluate(
    async (ref) => {
      await chrome.storage.local.set({ "recentRequests:github.com": [ref] });
      return chrome.runtime.getURL("inbox.html");
    },
    {
      host: "github.com",
      repo: OWNER + "/" + REPO,
      number: NUM,
      url: DIFF_URL.replace(".diff", ""),
      title: "test",
    },
  );
  const open = async () => {
    await page.goto(inbox);
    await page.getByText("Недавние", { exact: true }).click();
    await page.locator("button.request").first().click();
  };
  await open();
  await expect(page.locator(".activityEvent")).toContainText("review requested · bob");
  await page.getByLabel("События").uncheck();
  await expect(page.locator(".activityEvent")).toHaveCount(0);
  await page.getByLabel("Новый комментарий").fill("unsent overview");
  await page.getByText("Дифф", { exact: true }).first().click();
  await expect(page.frameLocator("iframe").locator(".pt-file").first()).toBeVisible();
  await expect(page.frameLocator("iframe").locator(".pt-local")).toContainText("unsent overview");
  await expect
    .poll(() => page.evaluate(async () => (await (await caches.open("reading-v1")).keys()).length))
    .toBe(3);
  await context.route("https://api.github.com/**", (route) => route.abort());
  await open();
  await expect(page.locator(".offlineReview")).toContainText("Только чтение");
  await expect(page.locator(".offlineReview pre")).toContainText("dra.go");
  await expect(page.locator(".offlineReview")).toContainText("review requested · bob");
});

test("filter threads, toggle reactions, open GitHub Actions logs", async ({ page, context }) => {
  await mockGithubStateful(context);
  const api = "https://api.github.com/repos/" + OWNER + "/" + REPO;
  await context.route(api + "/issues/" + NUM + "/comments?*", (r) =>
    r.fulfill({
      json: [
        {
          id: 24,
          user: { login: "review[bot]", type: "Bot", id: 12 },
          created_at: "2026-02-01T10:00:00Z",
          body: "@me review",
        },
      ],
    }),
  );
  let votes: unknown[] = [];
  await context.route(api + "/issues/comments/24/reactions**", (r) => {
    const req = r.request();
    if (req.method() === "POST") {
      expect(req.postDataJSON().content).toBe("+1");
      votes = [{ id: 14, user: { id: 9 }, content: "+1" }];
    }
    if (req.method() === "DELETE") {
      votes = [];
      return r.fulfill({ status: 204 });
    }
    return r.fulfill({ json: votes });
  });
  await context.route(api + "/actions/runs?*", (r) =>
    r.fulfill({
      json: {
        workflow_runs: [{ id: 12, head_sha: "1".repeat(40), status: "completed", conclusion: "failure" }],
      },
    }),
  );
  await context.route(api + "/actions/runs/12/jobs?*", (r) =>
    r.fulfill({ json: { jobs: [{ id: 25, name: "unit", conclusion: "failure" }] } }),
  );
  await context.route(api + "/actions/jobs/25/logs", (r) => r.fulfill({ body: "\x1b[33mfailed\x1b[0m\n" }));
  await seedToken(context, page, DIFF_URL, "github.com");
  const inbox = await context.serviceWorkers()[0].evaluate(
    async (ref) => {
      await chrome.storage.local.set({ "recentRequests:github.com": [ref] });
      return chrome.runtime.getURL("inbox.html");
    },
    {
      host: "github.com",
      repo: OWNER + "/" + REPO,
      number: NUM,
      url: DIFF_URL.replace(".diff", ""),
      title: "test",
    },
  );
  await page.goto(inbox);
  await page.getByText("Недавние", { exact: true }).click();
  await page.locator("button.request").first().click();
  const scope = page.getByLabel("Фильтр обсуждений");
  await scope.selectOption({ label: "Боты" });
  await expect(page.locator(".threadPreview")).toHaveCount(1);
  await scope.selectOption({ label: "Мои" });
  await expect(page.locator(".threadPreview")).toHaveCount(0);
  await scope.selectOption({ label: "Упоминания" });
  await page.getByLabel("Реакции", { exact: true }).click();
  const thumb = page.getByTitle("thumbsup");
  await thumb.click();
  await expect(thumb).toHaveAttribute("aria-pressed", "true");
  await thumb.click();
  await expect(thumb).toHaveAttribute("aria-pressed", "false");
  await page.getByText("CI · Все запуски").click();
  await page.getByRole("button", { name: "Лог", exact: true }).click();
  await expect(page.locator(".jobLog")).toHaveText("failed");
});
