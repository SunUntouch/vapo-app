#!/bin/sh
# Checks before a release tag that every place carrying the version tells the same (inbox/vapo-app#66). The version itself
# stands only in androidApp/build.gradle.kts; the Gradle task checkVersion compares name and code on every build. The texts
# below are written last, so only this script looks at them. F-Droid shows no changelog when its file name is wrong.
# Usage: sh tools/check-release.sh   Exit 0 = ready for the tag, 1 = something is missing. Changes nothing.
set -eu
cd "$(dirname "$0")/.."

script="androidApp/build.gradle.kts"
name="$(sed -n 's/^ *versionName *= *"\([^"]*\)".*/\1/p' "$script")"
code="$(sed -n 's/^ *versionCode *= *\([0-9]*\).*/\1/p' "$script")"
echo "Version $name, code $code"

bad=0
problem() { echo "MISSING: $1"; bad=1; }

[ "$code" = "$(echo "$name" | awk -F. '{ print $1 * 10000 + $2 * 100 + $3 }')" ] || problem "code $code does not fit $name"

for lang in en-US de-DE; do
  file="fastlane/metadata/android/$lang/changelogs/$code.txt"
  if [ ! -s "$file" ]; then problem "$file"
  elif [ "$(wc -m <"$file")" -gt 500 ]; then problem "$file has more than 500 characters"; fi
done

escaped="$(echo "$name" | sed 's/\./\\./g')"
grep -q "^## \[$escaped\]" CHANGELOG.md || problem "section [$name] in CHANGELOG.md (still under Unreleased?)"

if git rev-parse -q --verify "refs/tags/v$name" >/dev/null; then problem "a new version, the tag v$name exists already"; fi
[ -z "$(git status --porcelain)" ] || problem "a clean checkout (git status shows changes)"

[ "$bad" -eq 0 ] && echo "Ready: git tag -a v$name -m \"Vapo Control v$name\""
exit "$bad"
