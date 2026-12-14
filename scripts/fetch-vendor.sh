#!/usr/bin/env bash
# Copyright 2026 Daniil Antoshin
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#     http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

# Build every grammar wasm from pinned, sha256-verified sources — one uniform
# path: fetch archive -> verify -> `tree-sitter build --wasm`. Only the
# web-tree-sitter runtime ships prebuilt (building it means an emscripten
# build of tree-sitter itself), and it is verified the same way.
#
# Grammars whose wasm already exists are skipped; FORCE=1 rebuilds everything.
# After a version bump, PRINT_SUMS=1 FORCE=1 prints fresh sha256 pins.
set -euo pipefail
cd "$(dirname "$0")/.."

WEB_TREE_SITTER=0.26.11
WEB_TREE_SITTER_SHA=18b61b4d1a4036f53523e92d294c1e07cea5150be316b654e76a496ca518f211
CLI="tree-sitter-cli@$WEB_TREE_SITTER"

# Android compiles these same pinned parsers for ARM64.
SOURCES=()
while IFS= read -r entry; do SOURCES+=("$entry"); done < <(node <<'NODE'
const pins = require("./shared/grammars/sources.json");
for (const [language, {url, sha, folder}] of Object.entries(pins)) {
  const name = language === "typescript" ? "tsx" : language;
  const [,repo,ref] = url.match(/^https:\/\/github.com\/(.+)\/archive\/(.+)\.tar\.gz$/)
    || url.match(/^https:\/\/registry.npmjs.org\/([^/]+)\/-\/.+?-(\d+\.\d+\.\d+)\.tgz$/);
  console.log(name, url.includes("registry.npmjs.org") ? "npm:"+repo : repo, ref, folder, sha);
}
NODE
)
test "${#SOURCES[@]}" -gt 0

tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
mkdir -p assets/vendor/wasm

# download $1 into $tmp/$2 and require sha256 $3
fetch_checked() {
  local url=$1 name=$2 want=$3 got
  curl -sfL "$url" -o "$tmp/$name"
  got=$(shasum -a 256 "$tmp/$name" | awk '{print $1}')
  if [ "${PRINT_SUMS:-}" = 1 ]; then
    echo "  $name $got"
    return
  fi
  if [ "$got" != "$want" ]; then
    echo "sha256 mismatch for $name: expected $want, got $got" >&2
    exit 1
  fi
}

runtime_done=0
if [ "${FORCE:-}" != 1 ] && [ -s assets/vendor/web-tree-sitter.js ] && [ -s assets/vendor/web-tree-sitter.wasm ]; then
  runtime_done=1
fi
if [ "$runtime_done" = 0 ]; then
  echo "web-tree-sitter@$WEB_TREE_SITTER"
  fetch_checked "https://registry.npmjs.org/web-tree-sitter/-/web-tree-sitter-$WEB_TREE_SITTER.tgz" \
    web-tree-sitter.tgz "$WEB_TREE_SITTER_SHA"
  if [ "${PRINT_SUMS:-}" != 1 ]; then
    tar xzf "$tmp/web-tree-sitter.tgz" -C "$tmp"
    cp "$tmp/package/web-tree-sitter.js" "$tmp/package/web-tree-sitter.wasm" assets/vendor/
  fi
fi

build_one() {
  local name=$1 repo=$2 ref=$3 sub=$4 sha=$5
  local out="$PWD/assets/vendor/wasm/tree-sitter-$name.wasm"
  if [ "${FORCE:-}" != 1 ] && [ -s "$out" ]; then return; fi
  echo "$name <- $repo@$ref"
  local dir
  if [ "${repo#npm:}" != "$repo" ]; then
    local pkg=${repo#npm:}
    fetch_checked "https://registry.npmjs.org/$pkg/-/$pkg-$ref.tgz" "$name.tgz" "$sha"
    [ "${PRINT_SUMS:-}" = 1 ] && return
    rm -rf "$tmp/package"
    tar xzf "$tmp/$name.tgz" -C "$tmp"
    dir="$tmp/package"
  else
    fetch_checked "https://github.com/$repo/archive/$ref.tar.gz" "$name.tar.gz" "$sha"
    [ "${PRINT_SUMS:-}" = 1 ] && return
    tar xzf "$tmp/$name.tar.gz" -C "$tmp"
    dir="$tmp/${repo#*/}-${ref#v}"
  fi
  [ "$sub" = . ] || dir="$dir/$sub"
  ( cd "$dir" && npx --yes "$CLI" build --wasm -o "$out" . )
}

for entry in "${SOURCES[@]}"; do
  # shellcheck disable=SC2086
  build_one $entry
done

echo "assets/vendor/ done"
