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

// Settings controls in the gear menu must map to the CSS variables the diff
// renders with. Asserting the vars on <html> pins the control → apply path
// through the Solid rewrite regardless of internal wiring.
import { test, expect, seedToken } from "./fixtures";
import { mockGithub, DIFF_URL } from "../fixtures/github";

// The custom <Select> pins its dropdown position (fixed) when it opens; if the
// web font is still swapping, the summary shifts afterward and the menu lands on
// stale coords, so its items get intercepted. Wait for fonts before opening.
async function fontsReady(page: import("@playwright/test").Page) {
  await page.evaluate(() => document.fonts.ready);
}

test("gear settings apply to the rendered CSS variables", async ({ context, page }) => {
  await mockGithub(context);
  await seedToken(context, page, DIFF_URL, "github.com");
  await expect(page.locator(".pt-keyword").first()).toBeVisible({ timeout: 20000 });
  await fontsReady(page);

  const html = page.locator("html");
  const gearSummary = page.locator('summary[title="Settings"]');
  const gear = page.locator("details.pt-dd").filter({ has: gearSummary });
  const row = (label: string) => gear.locator(".pt-set-row", { hasText: label });
  const ensureOpen = async () => {
    if (!(await gear.evaluate((el: HTMLDetailsElement) => el.open))) await gearSummary.click();
  };

  // tab width is a nested select → open it, then pick 8 → --pt-tab
  await ensureOpen();
  await row("Tab width").locator("summary").click();
  await page.locator("body > .pt-dd-menu .pt-dd-item", { hasText: /^8$/ }).click();
  await expect(html).toHaveAttribute("style", /--pt-tab:\s*8\b/);

  // code / UI font sizes → --pt-size / --pt-ui-size
  await ensureOpen();
  const code = row("Code font size").locator("input[type=number]");
  await code.fill("18");
  await code.blur();
  await expect(html).toHaveAttribute("style", /--pt-size:\s*18px/);

  await ensureOpen();
  const ui = row("UI font size").locator("input[type=number]");
  await ui.fill("12");
  await ui.blur();
  await expect(html).toHaveAttribute("style", /--pt-ui-size:\s*12px/);

  // italic comments toggle → --pt-comment-style
  await ensureOpen();
  await row("Italic comments").locator("input[type=checkbox]").uncheck();
  await expect(html).toHaveAttribute("style", /--pt-comment-style:\s*normal/);

  // ligatures toggle flips --pt-liga to something other than its initial value
  await ensureOpen();
  const before = await html.getAttribute("style");
  await row("Ligatures").locator("input[type=checkbox]").click();
  await expect(html).not.toHaveAttribute("style", before ?? "");

  // word diff toggle flags the page root, which the chip CSS keys off
  await ensureOpen();
  await row("Word diff").locator("input[type=checkbox]").uncheck();
  await expect(html).toHaveClass(/pt-no-wd/);
  await ensureOpen();
  await row("Word diff").locator("input[type=checkbox]").check();
  await expect(html).not.toHaveClass(/pt-no-wd/);
});

test("picking a theme applies its color variables", async ({ context, page }) => {
  await mockGithub(context);
  await seedToken(context, page, DIFF_URL, "github.com");
  await expect(page.locator(".pt-keyword").first()).toBeVisible({ timeout: 20000 });
  await fontsReady(page);

  const html = page.locator("html");
  const gearSummary = page.locator('summary[title="Settings"]');
  await gearSummary.click();
  const gear = page.locator("details.pt-dd").filter({ has: gearSummary });

  const before = (await html.getAttribute("style")) ?? "";
  // the theme select is the first custom dropdown in the gear menu
  const themeSel = gear.locator(".pt-set-row", { hasText: "Theme" }).locator("summary").first();
  await themeSel.click();
  // pick the first non-active theme option
  await page.locator("body > .pt-dd-menu .pt-dd-item:not(.pt-active)").first().click();

  // a theme adds color vars, so the inline style grows / changes
  await expect(html).not.toHaveAttribute("style", before);
  await expect(html).toHaveAttribute("style", /--pt-/);
});

test("choosing a custom UI font reveals an input and applies it", async ({ context, page }) => {
  await mockGithub(context);
  await seedToken(context, page, DIFF_URL, "github.com");
  await expect(page.locator(".pt-keyword").first()).toBeVisible({ timeout: 20000 });
  await fontsReady(page);

  const gearSummary = page.locator('summary[title="Settings"]');
  await gearSummary.click();
  const gear = page.locator("details.pt-dd").filter({ has: gearSummary });

  const fontRow = gear.locator(".pt-set-row", { hasText: "UI font" });
  await fontRow.locator(".pt-select > summary").click();
  await page.locator("body > .pt-dd-menu .pt-dd-item", { hasText: "Custom" }).click();

  const input = fontRow.locator(".pt-font-ctl input");
  await expect(input).toBeVisible();
  await input.fill("Courier New");
  // the field is debounced (~400ms) before it patches the --pt-ui variable
  await expect(page.locator("html")).toHaveAttribute("style", /--pt-ui:\s*"Courier New"/, {
    timeout: 5000,
  });
});
