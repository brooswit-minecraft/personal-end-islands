#!/usr/bin/env bash
# Runs one game test server through gradle and checks the result.
#
# Usage: run-gametests.sh <name> <time-limit-seconds> <minimum-tests> <gradle arguments...>
#
# Leaves gametest-<name>.log, and gametest-<name>-stall.log with thread dumps
# if the run went quiet for too long (see gametest-stall-watchdog.sh).
set -uo pipefail

NAME="${1:?name required}"
LIMIT="${2:?time limit required}"
MINIMUM="${3:?minimum number of tests required}"
shift 3

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
LOG="gametest-$NAME.log"

: > "$LOG"
bash "$HERE/gametest-stall-watchdog.sh" "$LOG" "gametest-$NAME-stall.log" &
WATCHDOG=$!
timeout "$LIMIT" ./gradlew "$@" --no-daemon 2>&1 | tee -a "$LOG"
GRADLE_EXIT=${PIPESTATUS[0]}
kill "$WATCHDOG" 2>/dev/null

bash "$HERE/check-gametest-log.sh" "$LOG" "$GRADLE_EXIT" "$MINIMUM"
