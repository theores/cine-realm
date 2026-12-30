#!/usr/bin/env bash
set -euo pipefail
dir="$HOME/.cache/robolectric-sdks"
mkdir -p "$dir"
# Robolectric 4.14.1, API 21, 28, 33 and 35. Validate cache hits as well as new files.
while read -r digest jar; do
  file="$dir/$jar"
  if [[ -f "$file" ]] && echo "$digest  $file" | sha256sum --check --status; then
    continue
  fi
  version="${jar#android-all-instrumented-}"
  path="org/robolectric/android-all-instrumented/${version%.jar}/$jar"
  for repo in https://maven-central.storage-download.googleapis.com/maven2 https://repo.maven.apache.org/maven2; do
    if curl -fsSL --retry 2 --retry-max-time 90 --connect-timeout 15 --max-time 180 "$repo/$path" -o "$file.part" &&
       echo "$digest  $file.part" | sha256sum --check --status; then
      mv -f "$file.part" "$file"
      break
    fi
  done
  echo "$digest  $file" | sha256sum --check
done < "$(dirname "$0")/SHA256SUMS"
echo "ROBOLECTRIC_SDK_DIR=$dir" >> "$GITHUB_ENV"
