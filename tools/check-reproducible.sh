#!/bin/sh
# Check that the release build is bit-identical when repeated (precondition for F-Droid's reproducible
# builds, inbox/vapo-app#120, #66). Builds :androidApp:assembleRelease twice with a clean in between,
# keeps the APKs in build/repro/ and compares them. On a difference it unpacks both and lists every
# entry that differs (plus diffoscope output if diffoscope is installed).
# RUNS=5 builds five times: R8 can depend on thread timing, two equal builds may be luck. The comparison stops at the
# first build that differs from build 1.
# Usage: sh tools/check-reproducible.sh [extra Gradle arguments, e.g. --no-parallel --max-workers=1]
# Exit 0 = identical, 1 = different, other = build or tool error. Slow: not part of CI or the night run.
set -eu

root="$(cd "$(dirname "$0")/.." && pwd)"
cd "$root"
out="build/repro"
runs="${RUNS:-2}"

rm -rf "$out"
mkdir -p "$out"

other=""
run=1
while [ "$run" -le "$runs" ]; do
  echo "== Build $run of $runs =="
  # --no-build-cache and --rerun-tasks so every build really builds again instead of
  # restoring outputs of the first one.
  sh ./gradlew --console=plain --no-build-cache --rerun-tasks "$@" \
    :androidApp:clean :androidApp:assembleRelease
  # One APK after the clean, "-unsigned" in the name without a signing key
  cp androidApp/build/outputs/apk/release/*.apk "$out/build$run.apk"
  if ! cmp -s "$out/build1.apk" "$out/build$run.apk"; then other="$run"; break; fi
  run=$((run + 1))
done

if [ -z "$other" ]; then
  echo "RESULT: identical, $runs builds ($(wc -c <"$out/build1.apk") bytes)"
  exit 0
fi

echo "RESULT: build 1 and build $other differ"
for run in 1 "$other"; do
  mkdir -p "$out/unpacked$run"
  (cd "$out/unpacked$run" && unzip -q -o "../build$run.apk")
  # Entry order and per-entry metadata (time stamps, compression) from the zip directory.
  unzip -Z -l "$out/build$run.apk" | sed '1,2d;$d' >"$out/listing$run.txt"
done

echo "Entries that differ (content):"
(cd "$out/unpacked1" && find . -type f | sort) >"$out/files1.txt"
(cd "$out/unpacked$other" && find . -type f | sort) >"$out/files$other.txt"
if ! cmp -s "$out/files1.txt" "$out/files$other.txt"; then
  echo "  file lists differ:"
  diff "$out/files1.txt" "$out/files$other.txt" | sed 's/^/    /' || true
fi
content_diffs=0
while IFS= read -r entry; do
  if [ -f "$out/unpacked$other/$entry" ] && ! cmp -s "$out/unpacked1/$entry" "$out/unpacked$other/$entry"; then
    echo "  ${entry#./}"
    content_diffs=$((content_diffs + 1))
  fi
done <"$out/files1.txt"
[ "$content_diffs" -gt 0 ] || echo "  (none: only the zip container differs)"

if ! cmp -s "$out/listing1.txt" "$out/listing$other.txt"; then
  echo "Zip directory (order, time stamps, compression) differs:"
  diff "$out/listing1.txt" "$out/listing$other.txt" | head -n 40 | sed 's/^/    /' || true
fi

if command -v diffoscope >/dev/null 2>&1; then
  echo "diffoscope report: $out/diffoscope.txt"
  diffoscope --text "$out/diffoscope.txt" "$out/build1.apk" "$out/build$other.apk" || true
fi
exit 1
