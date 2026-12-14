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

// Playwright manages Firefox and the pages. Use Firefox's local Marionette
// interface only to load the unpacked add-on for the lifetime of this profile.
import { firefox, type BrowserContext } from "@playwright/test";
import { mkdtemp, readFile, rm, writeFile } from "node:fs/promises";
import { connect } from "node:net";
import { tmpdir } from "node:os";
import path from "node:path";
import { setTimeout as delay } from "node:timers/promises";

async function install(profile: string, directory: string) {
  let port = 0;
  const active = path.join(profile, "MarionetteActivePort");
  for (let attempt = 0; ; attempt++) {
    const announced = await readFile(active, "utf8").catch(() => "");
    port = Number(announced);
    if (Number.isInteger(port) && port > 0 && port <= 65535) break;
    if (attempt === 100) throw new Error("Firefox did not announce the requested Marionette port");
    await delay(50);
  }
  const socket = connect(port, "127.0.0.1");
  socket.setTimeout(15000, () => socket.destroy(new Error("Firefox add-on install timed out")));
  const send = (id: number, method: string, params: object) => {
    const body = JSON.stringify([0, id, method, params]);
    socket.write(`${Buffer.byteLength(body)}:${body}`);
  };
  // Marionette frames are byte-counted UTF-8. A single response can span reads.
  let buffer = Buffer.alloc(0);
  try {
    for await (const chunk of socket) {
      buffer = Buffer.concat([buffer, chunk]);
      const colon = buffer.indexOf(":");
      if (colon < 0) continue;
      const length = Number(buffer.toString("ascii", 0, colon));
      if (buffer.length < colon + 1 + length) continue;
      const reply = JSON.parse(buffer.toString("utf8", colon + 1, colon + 1 + length));
      buffer = buffer.subarray(colon + 1 + length);
      if (reply.marionetteProtocol === 3) {
        send(1, "WebDriver:NewSession", { capabilities: { alwaysMatch: {} } });
      } else if (reply[2]) {
        throw new Error(reply[2].message);
      } else if (reply[1] === 1) {
        send(2, "Addon:Install", { path: directory, temporary: true });
      } else if (reply[1] === 2 && reply[3]?.value === "patchtree@danilrwx.github.io") {
        return;
      } else {
        throw new Error("Unexpected Firefox add-on response");
      }
    }
    throw new Error("Firefox closed before loading Patchtree");
  } finally {
    socket.destroy();
  }
}

export async function withFirefox(use: (context: BrowserContext) => Promise<void>) {
  const profile = await mkdtemp(path.join(tmpdir(), "patchtree-firefox-"));
  try {
    // Marionette starts before Playwright applies firefoxUserPrefs.
    await writeFile(path.join(profile, "user.js"), 'user_pref("marionette.port", 0);\n');
    const context = await firefox.launchPersistentContext(profile, {
      headless: !(process.env.PT_HEADED || process.env.PWDEBUG),
      args: ["--marionette"],
    });
    try {
      await install(profile, path.resolve(__dirname, "../../build/firefox"));
      await use(context);
    } finally {
      await context.close();
    }
  } finally {
    await rm(profile, { recursive: true, force: true });
  }
}
