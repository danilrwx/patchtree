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

import { analyze, sourceSnapshot } from "./index-engine";
import { expandSnapshot, type FileSnapshot, type Lookup } from "./file-index";
import { indexLanguage } from "./index-language";

declare const ReaderIndex: {
  input(): string;
  source(path: string): string | null;
  done(rows: string): void;
  failed(message: string): void;
};

async function run() {
  const snapshot: FileSnapshot & { point?: Lookup } = JSON.parse(ReaderIndex.input());
  const language = indexLanguage(snapshot.path);
  if (!language || language === "go") throw new Error("Unsupported source");
  if (snapshot.point) {
    await expandSnapshot(
      {
        async fetchFile(path) {
          const text = ReaderIndex.source(path);
          if (text == null) throw new Error("File not found");
          return text.split("\n");
        },
      },
      snapshot,
      snapshot.point,
    );
  }
  const map = await analyze(language, Promise.resolve(sourceSnapshot(snapshot.sources)));
  ReaderIndex.done(JSON.stringify(map.files[snapshot.path] ?? {}));
}

run().catch((error) => ReaderIndex.failed(String(error).slice(0, 180)));
