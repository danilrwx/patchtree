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

import type { Provider } from "./types";

export const reviewerWarning = "Review sent, but reviewer assignment could not be verified.";

// A secondary failure must never make the caller retry an already published comment.
export async function joinReview(provider: Provider, warn: (message: string) => void) {
  if (!provider.joinReview) return;
  try {
    const result = await provider.joinReview();
    if (!result || !location.protocol.endsWith("-extension:")) return;
    const detail = { repository: provider.repository, ...result };
    window.parent.document.dispatchEvent(new CustomEvent("pt-reviewers", { detail }));
  } catch {
    warn(reviewerWarning);
  }
}
