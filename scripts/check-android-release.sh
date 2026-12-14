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

# Validate the version in the selected commit and emit release metadata.
set -euo pipefail
revision=${1:-HEAD}

fail() { printf '%s\n' "$*" >&2; exit 1; }

property() {
  awk -F= -v key="$1" '$1 == key { count++; value = substr($0, index($0, "=") + 1) } END { if (count != 1) exit 1; print value }'
}

version=$(git show "$revision:android/version.properties")
name=$(property versionName <<< "$version") || fail 'Set exactly one Android versionName.'
code=$(property versionCode <<< "$version") || fail 'Set exactly one Android versionCode.'
semver='(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)'
[[ "$name" =~ ^$semver$ ]] || fail 'Use an Android versionName in X.Y.Z format.'
valid_code() { [[ "$1" =~ ^[1-9][0-9]{0,9}$ ]] && (( $1 <= 2100000000 )); }
valid_code "$code" || fail 'Use an Android versionCode from 1 to 2100000000.'
[[ "$version" == "versionName=$name"$'\n'"versionCode=$code" ]] || fail 'Use exactly two lines: versionName first, then versionCode.'
tag="android-v$name"

tags=$(git tag --list 'android-v*')
while IFS= read -r released; do
  [[ "$released" =~ ^android-v$semver$ ]] || continue
  [[ "$tag" != "$released" ]] || fail "$tag already exists. Increment versionName."
  git merge-base --is-ancestor "$released" "$revision" || fail "$released is not an ancestor of the selected commit."
  previous=$(git show "$released:android/version.properties") || fail "Could not read the version at $released."
  previous_code=$(property versionCode <<< "$previous") || fail "Missing or ambiguous versionCode at $released."
  valid_code "$previous_code" || fail "Invalid versionCode at $released."
  (( code > previous_code )) || fail "Android versionCode $code must exceed $previous_code from $released."
done <<< "$tags"

printf 'name=%s\ntag=%s\nprevious=%s\n' "$name" "$tag" "$(bash scripts/release-base.sh android "$revision")"
