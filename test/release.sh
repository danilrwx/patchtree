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

set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
repo=$(mktemp -d)
trap 'rm -rf "$repo"' EXIT
cd "$repo"
git init --quiet -b main
git config user.name 'Release Tests'
git config user.email 'release-tests@example.invalid'
mkdir android scripts
cp "$root/scripts/"{check-android-release,changelog,release-base}.sh scripts/

commit() {
  git add android/version.properties
  git -c commit.gpgsign=false commit --quiet --allow-empty -m "$1"
}

version() { printf 'versionName=%s\nversionCode=%s\n' "$1" "$2" > android/version.properties; }
tag() { git -c tag.gpgsign=false tag "$1"; }
check_android() { bash scripts/check-android-release.sh; }
reject() {
  local message=$1 output
  if output=$(check_android 2>&1); then
    printf 'Expected rejection: %s\n' "$message" >&2
    exit 1
  fi
  grep -Fq "$message" <<< "$output"
}

version 0.1.0 1
commit 'feat: ship the first extension'
tag v1.0.0
[[ $(bash scripts/release-base.sh android) == '' ]]
[[ $(check_android) == $'name=0.1.0\ntag=android-v0.1.0\nprevious=' ]]
commit 'feat: add the Android app'
tag android-v0.1.0
commit 'fix: keep the extension changelog intact'
tag v1.0.1-rc.1
[[ $(bash scripts/release-base.sh extension) == v1.0.0 ]]
[[ $(bash scripts/release-base.sh android) == android-v0.1.0 ]]
notes=$(bash scripts/changelog.sh)
grep -Fq 'add the Android app' <<< "$notes"
grep -Fq 'keep the extension changelog intact' <<< "$notes"
if grep -Fq 'ship the first extension' <<< "$notes"; then
  printf 'The extension changelog includes a commit before its previous release.\n' >&2
  exit 1
fi
reject 'android-v0.1.0 already exists'

version 0.2.0 1
commit 'chore: keep the old Android version code'
reject 'Android versionCode 1 must exceed 1'
version 0.2.0 2
commit 'chore: increase the Android version code'
[[ $(check_android) == $'name=0.2.0\ntag=android-v0.2.0\nprevious=android-v0.1.0' ]]
tag android-v0.2.0
version 0.3.0 1
commit 'chore: regress the Android version code'
reject 'Android versionCode 1 must exceed'
version 0.3.0 3
commit 'chore: set a valid Android version'
[[ $(check_android) == $'name=0.3.0\ntag=android-v0.3.0\nprevious=android-v0.2.0' ]]

printf 'Release workflow checks passed.\n'
