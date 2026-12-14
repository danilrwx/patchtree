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

# Print the nearest release tag of this product on the first-parent history.
set -euo pipefail

case "${1:-}" in
  extension) prefix=v ;;
  android) prefix=android-v ;;
  *) printf 'Usage: %s extension|android [revision]\n' "$0" >&2; exit 2 ;;
esac
revision=${2:-HEAD}
pattern="^${prefix}(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)$"
options=()
tags=$(git tag --merged "$revision" --list "$prefix*")
while IFS= read -r tag; do
  if [[ "$tag" =~ $pattern ]]; then
    options+=(--match "$tag")
  fi
done <<< "$tags"

if [[ ${options[0]-} ]]; then
  git describe --tags --first-parent --abbrev=0 "${options[@]}" "$revision" 2>/dev/null || true
fi
