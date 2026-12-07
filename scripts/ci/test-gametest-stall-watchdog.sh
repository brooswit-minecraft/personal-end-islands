#!/usr/bin/env bash
# Unit test for gametest-stall-watchdog.sh's is_stalled() decision alone
# (Jira MINECRAFT-607, John's comment 57599) -- no process spawning, no
# jcmd, no real passage of time: just the pure "has it been silent too
# long" arithmetic the watchdog's polling loop is built on.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=./gametest-stall-watchdog.sh
source "$SCRIPT_DIR/gametest-stall-watchdog.sh"

fail=0

check() {
    local description="$1" now="$2" last_change="$3" threshold="$4" expect="$5"
    local got
    if is_stalled "$now" "$last_change" "$threshold"; then got=true; else got=false; fi
    if [ "$got" != "$expect" ]; then
        echo "FAIL: $description -- expected is_stalled=$expect, got $got"
        fail=1
    else
        echo "PASS: $description"
    fi
}

check "well within threshold is not stalled" 1000 990 300 false
check "exactly at the threshold counts as stalled" 1300 1000 300 true
check "just under the threshold is not stalled" 1299 1000 300 false
check "well past the threshold is stalled" 5000 1000 300 true
check "zero elapsed is never stalled" 1000 1000 300 false
check "a custom (shorter) threshold is honored" 1050 1000 30 true

exit $fail
