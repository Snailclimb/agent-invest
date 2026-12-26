#!/usr/bin/env bash
set -euo pipefail

PROJECT_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DEV_SCRIPT="$PROJECT_ROOT/scripts/dev.sh"
TEST_ROOT="$(mktemp -d "${TMPDIR:-/tmp}/agent-invest-dev-test.XXXXXX")"
FAKE_BIN="$TEST_ROOT/bin"
STATE_DIR="$TEST_ROOT/state"
LOG_DIR="$TEST_ROOT/logs"
CALLS_FILE="$TEST_ROOT/calls.log"
TEST_BACKEND_PORT=49388
TEST_FRONTEND_PORT=49389

cleanup() {
  local exit_code=$?
  if [[ -x "$DEV_SCRIPT" ]]; then
    PATH="$FAKE_BIN:$PATH" \
      DEV_MVN_BIN=mvn \
      DEV_STATE_DIR="$STATE_DIR" \
      DEV_LOG_DIR="$LOG_DIR" \
      DEV_SKIP_CHECKS=1 \
      DEV_SKIP_READY=1 \
      DEV_BACKEND_PORT="$TEST_BACKEND_PORT" \
      DEV_FRONTEND_PORT="$TEST_FRONTEND_PORT" \
      FAKE_CALLS_FILE="$CALLS_FILE" \
      "$DEV_SCRIPT" stop >/dev/null 2>&1 || true
  fi
  rm -rf "$TEST_ROOT"
  trap - EXIT
  exit "$exit_code"
}
trap cleanup EXIT

fail() {
  echo "[test-dev][FAIL] $*" >&2
  exit 1
}

assert_contains() {
  local haystack="$1"
  local needle="$2"
  [[ "$haystack" == *"$needle"* ]] || fail "expected output to contain: $needle"
}

assert_file_contains() {
  local file="$1"
  local needle="$2"
  local attempt
  for attempt in 1 2 3 4 5 6 7 8 9 10; do
    grep -Fq -- "$needle" "$file" && return 0
    sleep 0.1
  done
  echo "[test-dev] actual contents of $file:" >&2
  sed -n '1,120p' "$file" >&2
  fail "expected $file to contain: $needle"
}

assert_process_alive() {
  local pid="$1"
  kill -0 "$pid" 2>/dev/null || fail "expected process $pid to be alive"
}

assert_process_stopped() {
  local pid="$1"
  local attempt
  for attempt in 1 2 3 4 5 6 7 8 9 10; do
    if ! kill -0 "$pid" 2>/dev/null; then
      return 0
    fi
    sleep 0.1
  done
  fail "expected process $pid to be stopped"
}

# 只加载函数和 help，不启动基础设施；覆盖引擎范围边界。
for version in v22.12.0 v22.99.0 v24.0.0 v25.0.0; do
  bash -c 'source "$1" help >/dev/null; node_version_supported "$2"' _ "$DEV_SCRIPT" "$version" \
    || fail "supported Node rejected: $version"
done
for version in v18.20.0 v19.0.0 v20.18.0 v20.19.0 v21.0.0 v22.0.0 v22.11.9 v23.0.0 v24.0.0-rc.1 invalid; do
  if bash -c 'source "$1" help >/dev/null; node_version_supported "$2"' _ "$DEV_SCRIPT" "$version"; then
    fail "unsupported Node accepted: $version"
  fi
done

mkdir -p "$FAKE_BIN"

cat > "$FAKE_BIN/docker" <<'EOF'
#!/usr/bin/env bash
echo "docker $*" >> "$FAKE_CALLS_FILE"
exit 0
EOF

cat > "$FAKE_BIN/mvn" <<'EOF'
#!/usr/bin/env bash
echo "mvn $*" >> "$FAKE_CALLS_FILE"
if [[ " $* " == *" compile "* || " $* " == *" install "* ]]; then
  exit 0
fi
trap 'exit 0' TERM INT
while true; do sleep 1; done
EOF

cat > "$FAKE_BIN/pnpm" <<'EOF'
#!/usr/bin/env bash
echo "pnpm $*" >> "$FAKE_CALLS_FILE"
if [[ "${1:-}" == "install" ]]; then
  exit 0
fi
trap 'exit 0' TERM INT
while true; do sleep 1; done
EOF

chmod +x "$FAKE_BIN/docker" "$FAKE_BIN/mvn" "$FAKE_BIN/pnpm"
: > "$CALLS_FILE"

run_dev() {
  PATH="$FAKE_BIN:$PATH" \
    DEV_MVN_BIN=mvn \
    DEV_STATE_DIR="$STATE_DIR" \
    DEV_LOG_DIR="$LOG_DIR" \
    DEV_SKIP_CHECKS=1 \
    DEV_SKIP_READY=1 \
    DEV_BACKEND_PORT="$TEST_BACKEND_PORT" \
    DEV_FRONTEND_PORT="$TEST_FRONTEND_PORT" \
    FAKE_CALLS_FILE="$CALLS_FILE" \
    "$DEV_SCRIPT" "$@"
}

echo "[test-dev] start works outside the repository and records owned processes"
START_OUTPUT="$(cd "$TEST_ROOT" && run_dev start)"
assert_contains "$START_OUTPUT" "启动完成"
assert_file_contains "$CALLS_FILE" "docker compose up -d"
assert_file_contains "$CALLS_FILE" "mvn -pl agent-invest-web -am install -DskipTests"
assert_file_contains "$CALLS_FILE" "mvn -pl agent-invest-web spring-boot:run -Dspring-boot.run.profiles=dev"
assert_file_contains "$CALLS_FILE" "pnpm exec vite --host 127.0.0.1"

[[ -f "$STATE_DIR/backend.pid" ]] || fail "backend pid file was not created"
[[ -f "$STATE_DIR/frontend.pid" ]] || fail "frontend pid file was not created"
BACKEND_PID="$(cat "$STATE_DIR/backend.pid")"
FRONTEND_PID="$(cat "$STATE_DIR/frontend.pid")"
assert_process_alive "$BACKEND_PID"
assert_process_alive "$FRONTEND_PID"

echo "[test-dev] repeated start is idempotent"
SECOND_OUTPUT="$(run_dev start)"
assert_contains "$SECOND_OUTPUT" "已在运行"
[[ "$(cat "$STATE_DIR/backend.pid")" == "$BACKEND_PID" ]] || fail "backend pid changed on repeated start"
[[ "$(cat "$STATE_DIR/frontend.pid")" == "$FRONTEND_PID" ]] || fail "frontend pid changed on repeated start"

echo "[test-dev] status reports both services"
STATUS_OUTPUT="$(run_dev status)"
assert_contains "$STATUS_OUTPUT" "后端"
assert_contains "$STATUS_OUTPUT" "运行中"
assert_contains "$STATUS_OUTPUT" "前端"

echo "[test-dev] stop terminates only recorded app processes and stops infrastructure"
STOP_OUTPUT="$(run_dev stop)"
assert_contains "$STOP_OUTPUT" "停止完成"
assert_file_contains "$CALLS_FILE" "docker compose stop"
assert_process_stopped "$BACKEND_PID"
assert_process_stopped "$FRONTEND_PID"
[[ ! -e "$STATE_DIR/backend.pid" ]] || fail "backend pid file still exists"
[[ ! -e "$STATE_DIR/frontend.pid" ]] || fail "frontend pid file still exists"

STOPPED_STATUS="$(run_dev status)"
assert_contains "$STOPPED_STATUS" "未运行"

echo "[test-dev] invalid actions fail with usage guidance"
if INVALID_OUTPUT="$(run_dev unexpected 2>&1)"; then
  fail "invalid action unexpectedly succeeded"
fi
assert_contains "$INVALID_OUTPUT" "用法"

echo "[test-dev][PASS] all tests passed"
