#!/usr/bin/env bash
# Decides whether a game test run passed. There is no list of allowed
# failures: any failing required test fails the build.
#
# Usage: check-gametest-log.sh <log-file> <gradle-exit-code> <minimum-tests>
#
# All four have to hold, because each one alone has been fooled before:
#   1. Gradle exited 0. A timeout, a crash or a failing test gives another code.
#   2. The server logged that it finished the tests and that all of them passed.
#   3. At least <minimum-tests> ran, so tests that stop being registered
#      cannot turn into a silent pass.
#   4. The server saved its worlds and shut down, so a run killed after its
#      last test is not mistaken for a clean one.
#
# Tested against small sample logs by test-gametest-guard.sh.
set -uo pipefail

LOG="${1:?log file required}"
GRADLE_EXIT="${2:?gradle exit code required}"
MINIMUM="${3:?minimum number of tests required}"

fail() {
  echo "GAME TESTS FAILED: $1"
  # What broke, without having to open the whole log.
  grep -E "LogTestReporter\]: .* failed at|^.*\]:    - [a-z]" "$LOG" 2>/dev/null | cut -c1-600
  exit 1
}

[ -f "$LOG" ] || fail "there is no log at $LOG"

COMPLETE=$(sed -nE 's/.*========= ([0-9]+) GAME TESTS COMPLETE.*/\1/p' "$LOG" | tail -1)

if [ "$GRADLE_EXIT" != "0" ]; then
  if [ "$GRADLE_EXIT" = "124" ]; then
    fail "the run was stopped by its time limit"
  fi
  fail "gradle exited with $GRADLE_EXIT"
fi
[ -n "$COMPLETE" ] || fail "the server never reported that the tests were complete"
if grep -qE "[0-9]+ required tests failed" "$LOG"; then
  fail "the server reported failing required tests"
fi
grep -qE "All [0-9]+ required tests passed" "$LOG" || fail "the server never reported that all required tests passed"
[ "$COMPLETE" -ge "$MINIMUM" ] || fail "only $COMPLETE tests ran, expected at least $MINIMUM"
grep -q "All dimensions are saved" "$LOG" || fail "the server never finished saving its worlds"

echo "All $COMPLETE game tests passed and the server shut down cleanly."
