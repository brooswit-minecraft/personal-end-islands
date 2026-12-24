#!/usr/bin/env bash
# Checks check-gametest-log.sh against small sample logs: one good run, and
# one sample for each way a run can go wrong. The lines have the same shape as
# in a real run's log (GitHub run 48109936737).
set -euo pipefail

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT

COMPLETE='[16:58:15] [Server thread/INFO] [minecraft/GameTestServer]: ========= 24 GAME TESTS COMPLETE IN 6.079 s ======================'
PASSED='[16:58:15] [Server thread/INFO] [minecraft/GameTestServer]: All 24 required tests passed :)'
FAILED='[16:58:15] [Server thread/INFO] [minecraft/GameTestServer]: 1 required tests failed :('
REASON='[16:58:14] [Server thread/ERROR] [minecraft/LogTestReporter]: twoplayersgetseparateislands failed at 1, 2, 3! some reason'
SAVED='[16:58:21] [Server thread/INFO] [minecraft/MinecraftServer]: ThreadedAnvilChunkStorage: All dimensions are saved'

printf '%s\n' "$COMPLETE" "$PASSED" "$SAVED" > "$TMP/good.log"
printf '%s\n' "$REASON" "$COMPLETE" "$FAILED" "$SAVED" > "$TMP/one-failure.log"
printf '%s\n' "$SAVED" > "$TMP/never-finished.log"
printf '%s\n' "$COMPLETE" "$SAVED" > "$TMP/no-verdict.log"
printf '%s\n' "$COMPLETE" "$PASSED" > "$TMP/no-clean-shutdown.log"
: > "$TMP/empty.log"

failures=0

# expect <accept|reject> <what> <log> <gradle exit> <minimum tests>
expect() {
  local want="$1" what="$2" got
  if bash "$HERE/check-gametest-log.sh" "$TMP/$3" "$4" "$5" > "$TMP/output" 2>&1; then
    got=accept
  else
    got=reject
  fi
  if [ "$got" = "$want" ]; then
    echo "PASS: $what: ${got}ed"
  else
    echo "FAIL: $what: expected $want, got $got"
    cat "$TMP/output"
    failures=1
  fi
}

expect accept "every test passed" good.log 0 24
expect reject "one required test failed" one-failure.log 1 24
expect reject "one required test failed, but gradle still exited 0" one-failure.log 0 24
expect reject "gradle failed after a good looking log" good.log 1 24
expect reject "time limit hit after a good looking log" good.log 124 24
expect reject "the process was killed" good.log 137 24
expect reject "the tests never finished" never-finished.log 0 24
expect reject "no verdict in the log" no-verdict.log 0 24
expect reject "the server never shut down cleanly" no-clean-shutdown.log 0 24
expect reject "fewer tests ran than there should be" good.log 0 25
expect reject "an empty log" empty.log 0 24
expect reject "no log at all" missing.log 0 24

# A failing run has to say which test broke and why.
bash "$HERE/check-gametest-log.sh" "$TMP/one-failure.log" 1 24 > "$TMP/output" || true
if grep -q "twoplayersgetseparateislands failed at" "$TMP/output"; then
  echo "PASS: the failing test and its reason are shown"
else
  echo "FAIL: the failing test and its reason are missing"
  failures=1
fi

exit $failures
