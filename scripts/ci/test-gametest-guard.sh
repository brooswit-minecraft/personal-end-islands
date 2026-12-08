#!/usr/bin/env bash
# Unit test for the child-JVM exit-value check in
# .github/workflows/build.yml's "Verify GameTest failures match the known
# FakePlayer limitation exactly" step (Jira MINECRAFT-606, comment 57391;
# count dropped from 5 to 4 by MINECRAFT-616's Nether-portal-redirect
# removal -- see that step's own comment).
#
# This exercises ONLY the extraction/validation logic for the child JVM's
# own "Process '...' finished with non-zero exit value N" line -- not a
# full CI/gradle run. The real line shape (confirmed from hosted job
# 145913676707) is:
#
#   > Process 'command '/usr/lib/jvm/temurin-21-jdk-amd64/bin/java'' finished with non-zero exit value 4
#
# The positive case below (exit value 4, the documented known-failure
# count) must be ACCEPTED. The negative controls -- an otherwise identical
# log (same "All dimensions are saved" line, same shape) but with the
# child's exit value swapped to something else, or with that line entirely
# absent -- must both be REJECTED. That's what proves this check can
# actually distinguish a genuine 4-known-failure run from a different
# child-exit outcome that happens to leave an otherwise-identical-looking
# log, rather than passing by coincidence.
set -euo pipefail

# Mirrors the check added to build.yml's Verify step: find the last such
# line, extract its numeric value, and require it to equal exactly "4".
check_child_exit_is_4() {
  local log_file="$1"
  local line value
  line=$(grep -E "Process '.*' finished with non-zero exit value [0-9]+" "$log_file" | tail -1 || true)
  if [ -z "$line" ]; then
    echo "NO_LINE"
    return 1
  fi
  value=$(echo "$line" | sed -E 's/.*exit value ([0-9]+).*/\1/')
  if [ "$value" != "4" ]; then
    echo "WRONG_VALUE:$value"
    return 1
  fi
  echo "OK"
  return 0
}

tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT

cat > "$tmp/positive.log" <<'EOF'
> Task :runGameTestServer
[Server thread/INFO]: ThreadedAnvilChunkStorage: All dimensions are saved
> Process 'command '/usr/lib/jvm/temurin-21-jdk-amd64/bin/java'' finished with non-zero exit value 4
BUILD FAILED in 3m 8s
EOF

cat > "$tmp/negative_wrong_value.log" <<'EOF'
> Task :runGameTestServer
[Server thread/INFO]: ThreadedAnvilChunkStorage: All dimensions are saved
> Process 'command '/usr/lib/jvm/temurin-21-jdk-amd64/bin/java'' finished with non-zero exit value 137
BUILD FAILED in 3m 8s
EOF

cat > "$tmp/negative_absent.log" <<'EOF'
> Task :runGameTestServer
[Server thread/INFO]: ThreadedAnvilChunkStorage: All dimensions are saved
BUILD FAILED in 3m 8s
EOF

fail=0

set +e
pos_result=$(check_child_exit_is_4 "$tmp/positive.log")
pos_status=$?
set -e
if [ "$pos_status" -ne 0 ] || [ "$pos_result" != "OK" ]; then
  echo "FAIL: expected positive case (exit value 4) to be accepted, got '$pos_result' (status $pos_status)"
  fail=1
else
  echo "PASS: positive case (exit value 4) correctly accepted"
fi

set +e
neg1_result=$(check_child_exit_is_4 "$tmp/negative_wrong_value.log")
neg1_status=$?
set -e
if [ "$neg1_status" -eq 0 ]; then
  echo "FAIL: expected negative control (exit value 137) to be rejected, but it was accepted"
  fail=1
else
  echo "PASS: negative control (exit value 137) correctly rejected ($neg1_result)"
fi

set +e
neg2_result=$(check_child_exit_is_4 "$tmp/negative_absent.log")
neg2_status=$?
set -e
if [ "$neg2_status" -eq 0 ]; then
  echo "FAIL: expected negative control (exit-value line absent) to be rejected, but it was accepted"
  fail=1
else
  echo "PASS: negative control (exit-value line absent) correctly rejected ($neg2_result)"
fi

exit $fail
