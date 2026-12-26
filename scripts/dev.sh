#!/usr/bin/env bash
set -uo pipefail

PROJECT_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# 默认使用仓库自带 Maven Wrapper（固定 3.9.16）；测试或特殊环境可用 DEV_MVN_BIN 覆盖
MVN_BIN="${DEV_MVN_BIN:-$PROJECT_ROOT/mvnw}"
FRONTEND_DIR="$PROJECT_ROOT/agent-invest-frontend"
STATE_DIR="${DEV_STATE_DIR:-$PROJECT_ROOT/.dev}"
LOG_DIR="${DEV_LOG_DIR:-$STATE_DIR/logs}"
BACKEND_PORT="${DEV_BACKEND_PORT:-8888}"
FRONTEND_PORT="${DEV_FRONTEND_PORT:-3000}"
START_TIMEOUT="${DEV_START_TIMEOUT:-180}"
SKIP_CHECKS="${DEV_SKIP_CHECKS:-0}"
SKIP_COMPILE="${DEV_SKIP_COMPILE:-0}"
SKIP_READY="${DEV_SKIP_READY:-0}"
BACKEND_EXTERNAL=0
FRONTEND_EXTERNAL=0

log() {
  echo "[dev] $*"
}

warn() {
  echo "[dev][警告] $*" >&2
}

error() {
  echo "[dev][错误] $*" >&2
}

usage() {
  cat <<EOF
AgentInvest 本地开发环境一键启停

用法：
  ./scripts/dev.sh [start|stop|restart|status|logs|help]

命令：
  start              启动 PostgreSQL、Redis、后端和前端（默认命令）
  stop               停止上述服务，保留数据库和 Redis 数据卷
  restart            重启全部服务
  status             查看服务状态和访问地址
  logs [服务]        跟踪日志；服务可选 backend、frontend、infra、all
  help               显示帮助

常用环境变量：
  DEV_SKIP_COMPILE=1 跳过启动前的后端依赖安装
  DEV_START_TIMEOUT  等待服务就绪的秒数，默认 180
  DEV_BACKEND_PORT   后端端口，默认 8888
  DEV_FRONTEND_PORT  前端端口，默认 3000
EOF
}

screen_session_name() {
  echo "agent-invest-$1"
}

screen_session_pid() {
  local service="$1"
  local session_name
  session_name="$(screen_session_name "$service")"
  screen -ls 2>/dev/null \
    | sed -n "s/^[[:space:]]*\([0-9][0-9]*\)\.${session_name}[[:space:]].*/\1/p" \
    | sed -n '1p'
}

start_detached_process() {
  local service="$1"
  local working_dir="$2"
  local log_file="$3"
  shift 3

  if [[ "$(uname -s)" == "Darwin" && "$SKIP_CHECKS" != "1" ]]; then
    local session_name executable pid attempt
    session_name="$(screen_session_name "$service")"
    executable="$(command -v "$1")"
    shift
    screen -S "$session_name" -X quit >/dev/null 2>&1 || true
    (
      cd "$working_dir"
      screen -dmS "$session_name" /bin/bash -c \
        'log_file="$1"; shift; exec "$@" >>"$log_file" 2>&1' \
        agent-invest "$log_file" "$executable" "$@"
    ) || return 1

    for attempt in 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15 16 17 18 19 20; do
      pid="$(screen_session_pid "$service")"
      if [[ -n "$pid" ]] && record_process "$service" "$pid" "$working_dir"; then
        return 0
      fi
      sleep 0.1
    done
    error "screen 未能返回 ${service} 的进程 PID"
    screen -S "$session_name" -X quit >/dev/null 2>&1 || true
    return 1
  fi

  (
    cd "$working_dir"
    exec nohup "$@"
  ) >"$log_file" 2>&1 </dev/null &
  record_process "$service" "$!" "$working_dir"
}

screen_service_matches_pid() {
  local service="$1"
  local expected_pid="$2"
  [[ "$(uname -s)" == "Darwin" ]] || return 1
  [[ "$(screen_session_pid "$service")" == "$expected_pid" ]]
}

stop_screen_service() {
  local service="$1"
  screen -S "$(screen_session_name "$service")" -X quit >/dev/null 2>&1
}

process_tree_alive() {
  local process_pid
  for process_pid in $PROCESS_TREE; do
    if kill -0 "$process_pid" 2>/dev/null; then
      return 0
    fi
  done
  return 1
}

terminate_recorded_descendants() {
  local attempt process_pid
  [[ -n "$PROCESS_TREE" ]] || return 0
  kill -TERM $PROCESS_TREE 2>/dev/null || true
  for attempt in 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15 16 17 18 19 20; do
    process_tree_alive || return 0
    sleep 0.25
  done
  warn "子进程树未在 5 秒内退出，将强制终止"
  for process_pid in $PROCESS_TREE; do
    kill -KILL "$process_pid" 2>/dev/null || true
  done
}

pid_file() {
  echo "$STATE_DIR/$1.pid"
}

stamp_file() {
  echo "$STATE_DIR/$1.started"
}

process_stamp() {
  local pid="$1"
  ps -p "$pid" -o lstart= 2>/dev/null | sed 's/^[[:space:]]*//;s/[[:space:]]*$//'
}

process_cwd() {
  local pid="$1"
  lsof -a -p "$pid" -d cwd -Fn 2>/dev/null | sed -n 's/^n//p' | sed -n '1p'
}

remove_process_record() {
  local service="$1"
  rm -f "$(pid_file "$service")" "$(stamp_file "$service")"
}

record_process() {
  local service="$1"
  local pid="$2"
  local expected_cwd="$3"
  local stamp current_cwd
  stamp="$(process_stamp "$pid")"
  if [[ -z "$stamp" ]]; then
    current_cwd="$(process_cwd "$pid")"
    if [[ "$current_cwd" != "$expected_cwd" ]]; then
      error "无法校验 ${service} 进程（PID ${pid}）"
      return 1
    fi
    stamp="cwd:$expected_cwd"
  else
    stamp="time:$stamp"
  fi
  printf '%s\n' "$pid" > "$(pid_file "$service")"
  printf '%s\n' "$stamp" > "$(stamp_file "$service")"
}

owned_process_alive() {
  local service="$1"
  local pid_path stamp_path pid expected_stamp current_stamp
  pid_path="$(pid_file "$service")"
  stamp_path="$(stamp_file "$service")"

  [[ -f "$pid_path" && -f "$stamp_path" ]] || return 1
  pid="$(cat "$pid_path" 2>/dev/null || true)"
  [[ "$pid" =~ ^[0-9]+$ ]] || return 1
  kill -0 "$pid" 2>/dev/null || return 1

  expected_stamp="$(cat "$stamp_path" 2>/dev/null || true)"
  case "$expected_stamp" in
    time:*)
      current_stamp="$(process_stamp "$pid")"
      [[ -n "$current_stamp" && "time:$current_stamp" == "$expected_stamp" ]]
      ;;
    cwd:*)
      current_stamp="$(process_cwd "$pid")"
      [[ -n "$current_stamp" && "cwd:$current_stamp" == "$expected_stamp" ]]
      ;;
    *)
      return 1
      ;;
  esac
}

read_owned_pid() {
  local service="$1"
  cat "$(pid_file "$service")"
}

collect_descendants() {
  local parent_pid="$1"
  local child_pid
  if ! command -v pgrep >/dev/null 2>&1; then
    return 0
  fi
  for child_pid in $(pgrep -P "$parent_pid" 2>/dev/null || true); do
    collect_descendants "$child_pid"
    PROCESS_TREE="$PROCESS_TREE $child_pid"
  done
}

stop_owned_process() {
  local service="$1"
  local label="$2"
  local pid attempt process_pid

  if ! owned_process_alive "$service"; then
    remove_process_record "$service"
    log "${label}：未运行"
    return 0
  fi

  pid="$(read_owned_pid "$service")"
  PROCESS_TREE=""
  collect_descendants "$pid"
  if screen_service_matches_pid "$service" "$pid"; then
    log "正在停止${label}（PID ${pid}，screen）..."
    if stop_screen_service "$service"; then
      terminate_recorded_descendants
      remove_process_record "$service"
      log "${label}已停止"
      return 0
    fi
    warn "screen 停止失败，将改为终止脚本记录的进程树"
  fi
  log "正在停止${label}（PID ${pid}）..."

  kill -TERM $PROCESS_TREE "$pid" 2>/dev/null || true
  for attempt in 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15 16 17 18 19 20; do
    if ! kill -0 "$pid" 2>/dev/null; then
      remove_process_record "$service"
      log "${label}已停止"
      return 0
    fi
    sleep 0.25
  done

  warn "${label}未在 5 秒内退出，将终止脚本记录的进程树"
  for process_pid in $PROCESS_TREE "$pid"; do
    kill -KILL "$process_pid" 2>/dev/null || true
  done
  remove_process_record "$service"
}

# 与前端 engines.node (^22.12.0 || >=24.0.0) 保持一致，排除预发布。
node_version_supported() {
  [[ "$1" =~ ^v?([0-9]+)\.([0-9]+)\.([0-9]+)$ ]] || return 1
  local major=$((10#${BASH_REMATCH[1]})) minor=$((10#${BASH_REMATCH[2]}))
  (( (major == 22 && minor >= 12) || major >= 24 ))
}

require_command() {
  local command_name="$1"
  local install_hint="$2"
  if ! command -v "$command_name" >/dev/null 2>&1; then
    error "缺少命令：${command_name}（${install_hint}）"
    return 1
  fi
}

check_prerequisites() {
  local java_version node_version
  if [[ "$SKIP_CHECKS" == "1" ]]; then
    return 0
  fi

  require_command docker "请安装并启动 Docker Desktop" || return 1
  require_command java "需要 JDK 25" || return 1
  if [[ ! -x "$MVN_BIN" ]] && ! require_command mvn "需要 Maven 3.9+（或使用仓库自带 ./mvnw）"; then
    return 1
  fi
  require_command node "需要 Node.js 22.12–22.x 或 24+" || return 1
  require_command pnpm "需要 pnpm 12.6.0" || return 1
  require_command curl "用于服务就绪检查" || return 1
  require_command lsof "用于端口占用检查" || return 1
  if [[ "$(uname -s)" == "Darwin" ]]; then
    require_command screen "macOS 后台进程托管" || return 1
  fi

  if ! (cd "$PROJECT_ROOT" && docker compose version >/dev/null 2>&1); then
    error "Docker Compose 不可用，请确认 Docker Desktop 已启动"
    return 1
  fi

  java_version="$(java -version 2>&1 | sed -n '1s/.*version "\([0-9][0-9]*\).*/\1/p')"
  node_version="$(node --version 2>/dev/null)"
  if [[ -z "$java_version" || "$java_version" -ne 25 ]]; then
    error "Java 版本不满足要求：需要 JDK 25"
    return 1
  fi
  if ! node_version_supported "$node_version"; then
    error "Node.js 版本不满足要求：需要 22.12–22.x 或 24+，当前为 ${node_version:-未知}"
    return 1
  fi
}

port_is_used() {
  local port="$1"
  lsof -nP -iTCP:"$port" -sTCP:LISTEN >/dev/null 2>&1
}

external_service_pid() {
  local port="$1"
  local expected_cwd="$2"
  local pids pid actual_cwd first_pid=""
  pids="$(lsof -nP -t -iTCP:"$port" -sTCP:LISTEN 2>/dev/null | sort -u)"
  [[ -n "$pids" ]] || return 1
  for pid in $pids; do
    actual_cwd="$(process_cwd "$pid")"
    [[ "$actual_cwd" == "$expected_cwd" ]] || return 1
    [[ -n "$first_pid" ]] || first_pid="$pid"
  done
  echo "$first_pid"
}

check_available_port() {
  local service="$1"
  local label="$2"
  local port="$3"
  if [[ "$SKIP_CHECKS" == "1" ]] || owned_process_alive "$service"; then
    return 0
  fi
  if port_is_used "$port"; then
    local expected_cwd external_pid
    if [[ "$service" == "backend" ]]; then
      expected_cwd="$PROJECT_ROOT"
    else
      expected_cwd="$FRONTEND_DIR"
    fi
    external_pid="$(external_service_pid "$port" "$expected_cwd" || true)"
    if [[ -n "$external_pid" ]]; then
      if [[ "$service" == "backend" ]]; then
        BACKEND_EXTERNAL=1
      else
        FRONTEND_EXTERNAL=1
      fi
      log "${label}已由当前仓库的外部进程启动（PID ${external_pid}），将复用且不接管停止权限"
      return 0
    fi
    error "${label}端口 ${port} 已被其他进程占用；不会停止或覆盖该进程"
    lsof -nP -iTCP:"$port" -sTCP:LISTEN >&2 || true
    return 1
  fi
}

compose() {
  (cd "$PROJECT_ROOT" && docker compose "$@")
}

install_backend_modules() {
  if [[ "$SKIP_COMPILE" == "1" ]]; then
    log "已跳过后端依赖安装（DEV_SKIP_COMPILE=1）"
    return 0
  fi
  log "正在构建并安装后端依赖模块..."
  (cd "$PROJECT_ROOT" && "$MVN_BIN" -pl agent-invest-web -am install -DskipTests)
}

install_frontend_dependencies() {
  if [[ -d "$FRONTEND_DIR/node_modules" ]]; then
    return 0
  fi
  log "首次启动：正在安装前端依赖..."
  (cd "$FRONTEND_DIR" && pnpm install --frozen-lockfile)
}

start_backend() {
  if [[ "$BACKEND_EXTERNAL" == "1" ]]; then
    log "后端已由外部进程运行，跳过重复启动"
    return 0
  fi
  if owned_process_alive backend; then
    log "后端已在运行（PID $(read_owned_pid backend)）"
    return 0
  fi
  remove_process_record backend
  log "正在启动后端，日志：$LOG_DIR/backend.log"
  start_detached_process backend "$PROJECT_ROOT" "$LOG_DIR/backend.log" \
    "$MVN_BIN" -pl agent-invest-web spring-boot:run \
    -Dspring-boot.run.profiles=dev \
    "-Dspring-boot.run.arguments=--server.port=$BACKEND_PORT"
}

start_frontend() {
  if [[ "$FRONTEND_EXTERNAL" == "1" ]]; then
    log "前端已由外部进程运行，跳过重复启动"
    return 0
  fi
  if owned_process_alive frontend; then
    log "前端已在运行（PID $(read_owned_pid frontend)）"
    return 0
  fi
  remove_process_record frontend
  log "正在启动前端，日志：$LOG_DIR/frontend.log"
  start_detached_process frontend "$FRONTEND_DIR" "$LOG_DIR/frontend.log" \
    env "VITE_API_PROXY_TARGET=${VITE_API_PROXY_TARGET:-http://127.0.0.1:$BACKEND_PORT}" \
    pnpm exec vite --host 127.0.0.1 --port "$FRONTEND_PORT" --strictPort
}

wait_for_url() {
  local label="$1"
  local url="$2"
  local service="$3"
  local waited=0

  while [[ "$waited" -lt "$START_TIMEOUT" ]]; do
    if curl -fsS --max-time 2 "$url" >/dev/null 2>&1; then
      log "${label}已就绪：$url"
      return 0
    fi
    if ! service_process_alive "$service"; then
      error "${label}进程已退出，请查看 $LOG_DIR/${service}.log"
      return 1
    fi
    sleep 1
    waited=$((waited + 1))
  done

  error "等待${label}就绪超时（${START_TIMEOUT}s），请查看 $LOG_DIR/${service}.log"
  return 1
}

service_process_alive() {
  local service="$1"
  if owned_process_alive "$service"; then
    return 0
  fi
  if [[ "$service" == "backend" && "$BACKEND_EXTERNAL" == "1" ]]; then
    external_service_pid "$BACKEND_PORT" "$PROJECT_ROOT" >/dev/null 2>&1
    return $?
  fi
  if [[ "$service" == "frontend" && "$FRONTEND_EXTERNAL" == "1" ]]; then
    external_service_pid "$FRONTEND_PORT" "$FRONTEND_DIR" >/dev/null 2>&1
    return $?
  fi
  return 1
}

start_all() {
  local backend_was_running=0 frontend_was_running=0
  mkdir -p "$STATE_DIR" "$LOG_DIR"

  owned_process_alive backend && backend_was_running=1
  owned_process_alive frontend && frontend_was_running=1

  check_prerequisites || return 1
  check_available_port backend "后端" "$BACKEND_PORT" || return 1
  check_available_port frontend "前端" "$FRONTEND_PORT" || return 1

  if [[ ! -f "$PROJECT_ROOT/.env" ]]; then
    warn "未找到 .env；可从 .env.example 复制后配置 API Key"
  fi

  log "正在启动 PostgreSQL 和 Redis，并等待健康检查通过..."
  compose up -d --wait || return 1

  if [[ "$backend_was_running" == "0" && "$BACKEND_EXTERNAL" == "0" ]]; then
    install_backend_modules || return 1
  fi
  if [[ "$frontend_was_running" == "0" && "$FRONTEND_EXTERNAL" == "0" ]]; then
    install_frontend_dependencies || return 1
  fi

  start_backend || return 1
  start_frontend || {
    [[ "$backend_was_running" == "1" ]] || stop_owned_process backend "后端"
    return 1
  }

  if [[ "$SKIP_READY" != "1" ]]; then
    if ! wait_for_url "后端" "http://127.0.0.1:$BACKEND_PORT/actuator/health" backend \
      || ! wait_for_url "前端" "http://localhost:$FRONTEND_PORT" frontend; then
      [[ "$frontend_was_running" == "1" ]] || stop_owned_process frontend "前端"
      [[ "$backend_was_running" == "1" ]] || stop_owned_process backend "后端"
      return 1
    fi
  fi

  log "启动完成"
  log "前端：http://localhost:$FRONTEND_PORT"
  log "后端：http://127.0.0.1:$BACKEND_PORT"
  log "查看状态：./scripts/dev.sh status"
  log "查看日志：./scripts/dev.sh logs"
}

stop_all() {
  mkdir -p "$STATE_DIR" "$LOG_DIR"
  if ! owned_process_alive frontend \
    && external_service_pid "$FRONTEND_PORT" "$FRONTEND_DIR" >/dev/null 2>&1; then
    log "前端：由外部进程运行，未停止"
    remove_process_record frontend
  else
    stop_owned_process frontend "前端"
  fi
  if ! owned_process_alive backend \
    && external_service_pid "$BACKEND_PORT" "$PROJECT_ROOT" >/dev/null 2>&1; then
    log "后端：由外部进程运行，未停止"
    remove_process_record backend
  else
    stop_owned_process backend "后端"
  fi

  if command -v docker >/dev/null 2>&1; then
    log "正在停止 PostgreSQL 和 Redis（保留数据卷）..."
    compose stop || warn "Docker 基础设施停止失败，请运行 docker compose ps 检查"
  else
    warn "未找到 docker，已跳过基础设施停止"
  fi
  log "停止完成"
}

print_service_status() {
  local service="$1"
  local label="$2"
  local url="$3"
  if owned_process_alive "$service"; then
    printf '[dev] %-6s 运行中  PID=%s  %s\n' "$label" "$(read_owned_pid "$service")" "$url"
  elif external_service_pid "${4}" "${5}" >/dev/null 2>&1; then
    remove_process_record "$service"
    printf '[dev] %-6s 外部运行中（脚本不会停止）  %s\n' "$label" "$url"
  else
    remove_process_record "$service"
    printf '[dev] %-6s 未运行\n' "$label"
  fi
}

show_status() {
  print_service_status backend "后端" "http://127.0.0.1:$BACKEND_PORT" "$BACKEND_PORT" "$PROJECT_ROOT"
  print_service_status frontend "前端" "http://localhost:$FRONTEND_PORT" "$FRONTEND_PORT" "$FRONTEND_DIR"
  if command -v docker >/dev/null 2>&1; then
    log "基础设施："
    compose ps 2>/dev/null || warn "无法读取 Docker Compose 状态"
  else
    warn "未找到 docker，无法读取基础设施状态"
  fi
}

show_logs() {
  local target="${1:-all}"
  mkdir -p "$LOG_DIR"
  case "$target" in
    backend)
      touch "$LOG_DIR/backend.log"
      tail -n 100 -f "$LOG_DIR/backend.log"
      ;;
    frontend)
      touch "$LOG_DIR/frontend.log"
      tail -n 100 -f "$LOG_DIR/frontend.log"
      ;;
    infra)
      compose logs -f --tail=100
      ;;
    all)
      touch "$LOG_DIR/backend.log" "$LOG_DIR/frontend.log"
      log "正在跟踪后端和前端日志；基础设施日志请用：./scripts/dev.sh logs infra"
      tail -n 100 -f "$LOG_DIR/backend.log" "$LOG_DIR/frontend.log"
      ;;
    *)
      error "未知日志目标：$target"
      usage
      return 1
      ;;
  esac
}

ACTION="${1:-start}"
case "$ACTION" in
  start)
    start_all
    ;;
  stop)
    stop_all
    ;;
  restart)
    stop_all
    start_all
    ;;
  status)
    show_status
    ;;
  logs)
    show_logs "${2:-all}"
    ;;
  help|-h|--help)
    usage
    ;;
  *)
    error "未知命令：$ACTION"
    usage
    exit 2
    ;;
esac
