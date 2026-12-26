#!/usr/bin/env bash

set -euo pipefail

ROOT_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
HOOK="$ROOT_DIR/.githooks/commit-msg"
TEMP_DIR=$(mktemp -d)
trap 'rm -rf "$TEMP_DIR"' EXIT

if [[ ! -x "$HOOK" ]]; then
  echo "FAIL: commit-msg Hook 不存在或不可执行: $HOOK" >&2
  exit 1
fi

assert_accepts() {
  local name=$1
  local message=$2
  local file="$TEMP_DIR/$name.txt"
  printf '%s\n' "$message" > "$file"
  if ! "$HOOK" "$file" >/dev/null 2>&1; then
    echo "FAIL: 应接受提交消息: $name" >&2
    return 1
  fi
}

assert_rejects() {
  local name=$1
  local message=$2
  local file="$TEMP_DIR/$name.txt"
  printf '%s\n' "$message" > "$file"
  if "$HOOK" "$file" >/dev/null 2>&1; then
    echo "FAIL: 应拒绝提交消息: $name" >&2
    return 1
  fi
}

assert_accepts "valid-feature" $'feat: 接入交易日历\n\n- 增加深交所主数据源\n- 补充异常降级测试'
assert_accepts "valid-scope" $'fix(calendar): 修复刷新调度阻塞\n\n- 将在线刷新改为异步执行'
assert_accepts "generated-merge" "Merge branch 'main'"
assert_accepts "generated-revert" 'Revert "feat: 接入交易日历"'
assert_accepts "generated-fixup" "fixup! feat: 接入交易日历"
assert_accepts "generated-squash" "squash! feat: 接入交易日历"
assert_accepts "generated-amend" "amend! feat: 接入交易日历"

assert_rejects "english-subject" $'feat: add trading calendar\n\n- 增加交易日历'
assert_rejects "unsupported-type" $'feature: 增加交易日历\n\n- 增加交易日历'
assert_rejects "missing-body" "feat: 增加交易日历"
assert_rejects "missing-blank-line" $'feat: 增加交易日历\n- 增加深交所数据源'
assert_rejects "non-bullet-body" $'feat: 增加交易日历\n\n增加深交所数据源'
assert_rejects "english-bullet" $'feat: 增加交易日历\n\n- add SZSE source'

echo "PASS: commit-msg Hook 格式校验通过"
