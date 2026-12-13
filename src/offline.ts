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

import { credentialFor } from "./providers/shared";
import { readOAuth, readingId } from "./oauth";

export async function reviewKey(url: string) {
  if (chrome.extension.inIncognitoContext) return "";
  const host = new URL(url).host;
  const oauth = await readOAuth(host);
  const token = oauth?.token ?? (await credentialFor(host, false))?.token;
  if (!token) return "";
  const hash = await crypto.subtle.digest(
    "SHA-256",
    new TextEncoder().encode((oauth?.readingId ?? (await readingId(token))) + "\n" + url),
  );
  return Array.from(new Uint8Array(hash), (n) => n.toString(16).padStart(2, "0")).join("");
}

const root = "https://patchtree.invalid/reading/";
export async function keep(key: string, value: unknown) {
  if (!key) return;
  const body = JSON.stringify(value);
  if (body.length > 8000000) return;
  const cache = await caches.open("reading-v1");
  await cache.put(root + key, new Response(body));
  const keys = await cache.keys();
  for (const old of keys.slice(0, Math.max(0, keys.length - 30))) await cache.delete(old);
}

export async function recover<T>(key: string): Promise<T | undefined> {
  if (!key) return;
  const cache = await caches.open("reading-v1");
  return (await cache.match(root + key))?.json();
}
