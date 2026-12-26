#!/usr/bin/env bash
set -euo pipefail

BASE_URL="${BASE_URL:-http://localhost:8080}"
USERNAME="${USERNAME:-admin}"
PASSWORD="${PASSWORD:?请提供测试账号的口令}"
STOCK_CODE="${STOCK_CODE:-sh600519}"
RUN_ANALYSIS="${RUN_ANALYSIS:-0}"
ANALYSIS_QUERY="${ANALYSIS_QUERY:-请给出短中线建议}"
MAX_WAIT_SECONDS="${MAX_WAIT_SECONDS:-120}"

TMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TMP_DIR"' EXIT

log() {
  echo "[smoke] $*"
}

request() {
  local method="$1"
  local url="$2"
  local token="${3:-}"
  local body="${4:-}"
  local out_file="$5"

  if [[ -n "$body" ]]; then
    if [[ -n "$token" ]]; then
      curl -sS -X "$method" "$url" \
        -H "Content-Type: application/json" \
        -H "Authorization: $token" \
        -d "$body" > "$out_file"
    else
      curl -sS -X "$method" "$url" \
        -H "Content-Type: application/json" \
        -d "$body" > "$out_file"
    fi
  else
    if [[ -n "$token" ]]; then
      curl -sS -X "$method" "$url" \
        -H "Authorization: $token" > "$out_file"
    else
      curl -sS -X "$method" "$url" > "$out_file"
    fi
  fi
}

json_get() {
  local file="$1"
  local expr="$2"
  python3 - <<'PY' "$file" "$expr"
import json,sys
f,expr=sys.argv[1],sys.argv[2]
obj=json.load(open(f,"r",encoding="utf-8"))
cur=obj
for part in expr.split("."):
    if part == "":
        continue
    if isinstance(cur,list):
        cur=cur[int(part)]
    else:
        cur=cur.get(part)
    if cur is None:
        break
print("" if cur is None else cur)
PY
}

assert_code_200() {
  local file="$1"
  local code
  code="$(json_get "$file" "code")"
  if [[ "$code" != "200" ]]; then
    echo "[smoke][ERROR] expected code=200, got=$code, response=$(cat "$file")" >&2
    exit 1
  fi
}

log "login -> $BASE_URL/api/auth/login"
LOGIN_BODY="{\"username\":\"$USERNAME\",\"password\":\"$PASSWORD\"}"
LOGIN_RESP="$TMP_DIR/login.json"
request "POST" "$BASE_URL/api/auth/login" "" "$LOGIN_BODY" "$LOGIN_RESP"
assert_code_200 "$LOGIN_RESP"
TOKEN="$(json_get "$LOGIN_RESP" "data.token")"
if [[ -z "$TOKEN" ]]; then
  echo "[smoke][ERROR] login token is empty" >&2
  exit 1
fi
log "login ok"

ME_RESP="$TMP_DIR/me.json"
request "GET" "$BASE_URL/api/auth/me" "$TOKEN" "" "$ME_RESP"
assert_code_200 "$ME_RESP"
log "auth/me ok"

STRATEGY_RESP="$TMP_DIR/strategy.json"
request "GET" "$BASE_URL/api/strategy/list" "$TOKEN" "" "$STRATEGY_RESP"
assert_code_200 "$STRATEGY_RESP"
log "strategy/list ok"

PROMPT_ACTIVE_RESP="$TMP_DIR/prompt_active.json"
request "GET" "$BASE_URL/api/prompt-template/active?agentRole=RESEARCHER" "$TOKEN" "" "$PROMPT_ACTIVE_RESP"
assert_code_200 "$PROMPT_ACTIVE_RESP"
log "prompt-template/active ok"

MARKET_RESP="$TMP_DIR/market.json"
request "GET" "$BASE_URL/api/market/quote/$STOCK_CODE" "$TOKEN" "" "$MARKET_RESP"
log "market/quote finished (code=$(json_get "$MARKET_RESP" "code"))"

if [[ "$RUN_ANALYSIS" != "1" ]]; then
  log "skip analysis flow (RUN_ANALYSIS=$RUN_ANALYSIS)"
  log "smoke regression finished"
  exit 0
fi

log "analysis/initiate"
INITIATE_BODY="{\"stockCode\":\"$STOCK_CODE\",\"query\":\"$ANALYSIS_QUERY\"}"
INITIATE_RESP="$TMP_DIR/initiate.json"
request "POST" "$BASE_URL/api/analysis/initiate" "$TOKEN" "$INITIATE_BODY" "$INITIATE_RESP"
assert_code_200 "$INITIATE_RESP"
SESSION_ID="$(json_get "$INITIATE_RESP" "data.meetingId")"
TICKET="$(json_get "$INITIATE_RESP" "data.ticket")"
if [[ -z "$SESSION_ID" || -z "$TICKET" ]]; then
  echo "[smoke][ERROR] sessionId or ticket is empty: $(cat "$INITIATE_RESP")" >&2
  exit 1
fi
log "analysis initiated sessionId=$SESSION_ID"

STREAM_FILE="$TMP_DIR/stream.txt"
log "analysis/stream wait up to $MAX_WAIT_SECONDS seconds"
set +e
timeout "${MAX_WAIT_SECONDS}s" curl -sS -N \
  "$BASE_URL/api/analysis/stream/$SESSION_ID?ticket=$TICKET" > "$STREAM_FILE"
STREAM_EXIT=$?
set -e
if [[ $STREAM_EXIT -ne 0 ]]; then
  log "stream timeout/exit=$STREAM_EXIT, continue"
fi

HISTORY_RESP="$TMP_DIR/history.json"
request "GET" "$BASE_URL/api/analysis/history?pageNum=1&pageSize=10" "$TOKEN" "" "$HISTORY_RESP"
assert_code_200 "$HISTORY_RESP"
log "analysis/history ok"

REPORT_RESP="$TMP_DIR/report.json"
request "GET" "$BASE_URL/api/analysis/report/$SESSION_ID/markdown" "$TOKEN" "" "$REPORT_RESP"
assert_code_200 "$REPORT_RESP"
log "analysis/report markdown ok"

log "smoke regression finished"
