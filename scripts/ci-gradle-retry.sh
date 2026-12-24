#!/usr/bin/env bash
# Retry a cold-cache Gradle Plugin Portal resolution failure once.
# Test, compilation, packaging and signing failures retain their original exit status.
set -uo pipefail

if [[ $# -eq 0 ]]; then
    echo "Usage: $0 command [args ...]" >&2
    exit 2
fi

log="$(mktemp "${RUNNER_TEMP:-${TMPDIR:-/tmp}}/opaldesk-gradle.XXXXXX")" || exit 1
trap 'rm -f "$log"' EXIT

"$@" 2>&1 | tee "$log"
statuses=("${PIPESTATUS[@]}")
if [[ "${statuses[1]}" -ne 0 ]]; then
    exit "${statuses[1]}"
fi
result="${statuses[0]}"
if [[ "$result" -eq 0 ]]; then
    exit 0
fi

if ! grep -Fq 'Plugin Repositories (could not resolve plugin artifact ' "$log"; then
    exit "$result"
fi

echo "::warning title=Gradle plugin resolution::Retrying once after a plugin repository resolution failure."
sleep 10
"$@"
