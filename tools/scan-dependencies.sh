#!/bin/sh
# Looks up the dependencies of the app in the OSV database (inbox/vapo-app#174). Run ./gradlew dependencyLists first.
#
# shipped: any finding fails. build (plugins, compilers, lint, tests): findings are only shown, except for malicious packages
# (MAL-...). Those tools only read our own sources, and the findings sit in libraries that the plugins (Android, Dokka) bring
# along, so they go away with an update of the plugin. Malicious code would run with all rights of the build.
#
# Exit: 0 = nothing to do, 1 = finding, anything else = the scan did not work.
set -eu
cd "$(dirname "$0")/.."
lists=build/dependency-lists

if ! command -v osv-scanner > /dev/null; then
    echo "osv-scanner is missing: https://google.github.io/osv-scanner/installation/" >&2
    exit 127
fi

# Prints the report, on GitHub also into the summary of the run. Returns the exit code of osv-scanner (0 clean, 1 findings,
# 127 error, 128 no packages). --no-ignore because build/ is in .gitignore.
scan() {
    report="$lists/$1.md"
    code=0
    osv-scanner scan source --recursive --no-ignore --format markdown "$lists/$1" > "$report" || code=$?
    printf '\n## Dependencies: %s\n\n' "$1" | cat - "$report" | tee -a "${GITHUB_STEP_SUMMARY:-/dev/null}"
    return "$code"
}

result=0
scan shipped || result=$?

build=0
scan build || build=$?
if [ "$build" -eq 1 ] && ! grep -q 'osv.dev/MAL-' "$lists/build.md"; then
    echo "The findings in build do not fail the scan, see the top of tools/scan-dependencies.sh."
    build=0
fi

[ "$result" -ne 0 ] || result=$build
exit "$result"
