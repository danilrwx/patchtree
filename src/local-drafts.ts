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

export function draftPrefix(url: string, user: unknown) {
  return user == null || chrome.extension.inIncognitoContext
    ? ""
    : "unfinished:" + JSON.stringify([url, user]) + ":";
}

export function draftKey(prefix: string, head: string, id: string) {
  return prefix + JSON.stringify([head, id]);
}

export async function readDrafts(prefix: string) {
  if (!prefix) return {};
  const all = chrome.storage.local.getKeys
    ? await chrome.storage.local.getKeys()
    : Object.keys(await chrome.storage.local.get(null));
  return chrome.storage.local.get(all.filter((k) => k.startsWith(prefix)));
}

export function writeDraft(key: string, body: string) {
  return body ? chrome.storage.local.set({ [key]: body }) : chrome.storage.local.remove(key);
}
