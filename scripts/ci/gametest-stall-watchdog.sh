#!/usr/bin/env bash
# MINECRAFT-607, John's comment 57599: the GameTest step's existing
# 2700s inner timeout (build.yml) catches a hung run eventually, but a
# process kill at that point destroys the only evidence of WHY it hung --
# every prior occurrence of the defaultBatch stall (MINECRAFT-606 comments
# 57382/57385/57391, MINECRAFT-608 comments 57408/57429/57438, MINECRAFT-613
# comment 57599) was only diagnosable because a human happened to attach
# jcmd/jstack to the live process before it was killed. This script runs
# ALONGSIDE the real `runGameTestServer` invocation (started by the
# caller, not by this script) and, if the GameTest log stops growing for
# longer than any previously observed healthy run ever went without new
# output, captures a JVM thread dump of every live java process so the
# evidence exists before the outer timeout ever fires -- without
# shortening that outer timeout, changing the safety cap, or retrying
# anything itself.
#
# Usage: gametest-stall-watchdog.sh <log-file> <dump-file> [poll-seconds] [stall-threshold-seconds]
#
# Intended to be started in the background (`&`) by the CI step, then
# killed once the foreground `timeout ... gradlew runGameTestServer`
# invocation exits (success, known failure set, or outer-timeout kill) --
# see the "Run GameTest fixture" step in .github/workflows/build.yml.
set -uo pipefail

# --- Pure, directly testable decision: given how long it's been since the
# log last grew, has this run gone stall-silent? See
# test-gametest-stall-watchdog.sh for a unit test of this function alone,
# with no process spawning, no jcmd, no real passage of time.
#
# 300s (5 minutes) with zero new log bytes: the documented healthy
# baseline (MINECRAFT-606 comment, build.yml step comment) is ~31 minutes
# total (16m execution + ~14m shutdown) of a run that is, throughout,
# continuously producing GameTest/Gradle output -- a real run was never
# observed going anywhere near 5 full minutes without writing a single
# new line, so this threshold fires well before the point where "maybe
# it's just slow" is still a plausible explanation, without being so
# short that normal GC pauses or a slow chunk save trip it by accident.
is_stalled() {
    local now="$1" last_change="$2" threshold="${3:-300}"
    local silent=$((now - last_change))
    [ "$silent" -ge "$threshold" ]
}

main() {
    local log_file="${1:?log file required}"
    local dump_file="${2:?dump file required}"
    local poll_seconds="${3:-30}"
    local stall_threshold="${4:-300}"

    : > "$dump_file"
    local last_size=-1
    local last_change
    last_change=$(date +%s)
    local dump_count=0

    while true; do
        sleep "$poll_seconds"
        [ -f "$log_file" ] || continue
        local size
        size=$(stat -c%s "$log_file" 2>/dev/null || echo -1)
        local now
        now=$(date +%s)
        if [ "$size" != "$last_size" ]; then
            last_size="$size"
            last_change="$now"
            continue
        fi
        if is_stalled "$now" "$last_change" "$stall_threshold"; then
            dump_count=$((dump_count + 1))
            {
                echo "=== gametest-stall-watchdog: no growth in '$log_file' for $((now - last_change))s (dump #$dump_count, $(date -u +%FT%TZ)) ==="
                # Every live JVM, not a guessed single pid: the forked
                # GameTestServer process's own pid is not reliably
                # knowable from here by name/class match across NeoForge
                # versions, and dumping an extra, unrelated JVM is
                # harmless diagnostic noise -- never a correctness risk,
                # unlike guessing wrong and dumping nothing useful.
                if command -v jcmd >/dev/null 2>&1; then
                    for pid in $(jcmd 2>/dev/null | awk '{print $1}'); do
                        echo "--- jcmd $pid Thread.print ---"
                        jcmd "$pid" Thread.print 2>&1
                    done
                else
                    echo "jcmd not available on this runner -- no thread dump possible"
                fi
            } >> "$dump_file"
            # Reset the clock after each dump so a single long stall
            # produces one fresh dump per threshold window (e.g. every 5
            # minutes) instead of one per poll interval.
            last_change="$now"
        fi
    done
}

# Allow sourcing just for is_stalled() (unit test) without running main.
if [ "${BASH_SOURCE[0]}" = "${0}" ]; then
    main "$@"
fi
