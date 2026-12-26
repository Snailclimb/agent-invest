#!/usr/bin/env bash
# Run the isolated real-HTTP acceptance suite. Requires JDK 25, pnpm, Chrome, Playwright.
set -euo pipefail
TASK_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$TASK_ROOT"
TASK_LOG="$TASK_ROOT/.dev/analysis-resume"
mkdir -p "$TASK_LOG"
for port in 18888 3001; do
  if lsof -nP -iTCP:"$port" -sTCP:LISTEN >/dev/null 2>&1; then
    echo "Port $port is in use; stop only an earlier test fixture before retrying." >&2
    exit 1
  fi
done
TASK_BACKEND_PID=''
TASK_FRONTEND_PID=''
cleanup() {
  if [[ -n "$TASK_FRONTEND_PID" ]]; then kill "$TASK_FRONTEND_PID" 2>/dev/null || true; fi
  if [[ -n "$TASK_BACKEND_PID" ]]; then kill "$TASK_BACKEND_PID" 2>/dev/null || true; fi
}
trap cleanup EXIT INT TERM
./mvnw -q test -pl agent-invest-web -am \
  -Dtest=AnalysisControllerSecurityTest -Dsurefire.failIfNoSpecifiedTests=false \
  > "$TASK_LOG/fixture-build.log" 2>&1
# The Surefire report records the exact reactor test classpath, including the current classes.
python3 - <<'PY' > "$TASK_LOG/http-fixture.log" 2>&1 &
from pathlib import Path
import os, shutil, xml.etree.ElementTree as ET
root = ET.parse('agent-invest-web/target/surefire-reports/TEST-com.agentinvest.controller.AnalysisControllerSecurityTest.xml').getroot()
cp = next(item.attrib['value'] for item in root.find('properties') if item.attrib['name'] == 'java.class.path')
agent = next(item for item in cp.split(os.pathsep) if '/mockito-core/' in item and item.endswith('.jar'))
java = str(Path(os.environ['JAVA_HOME']) / 'bin/java') if os.environ.get('JAVA_HOME') else shutil.which('java')
os.execv(java, [java, '-javaagent:' + agent, '-cp', cp, 'com.agentinvest.fixture.AnalysisResumeHttpFixture'])
PY
TASK_BACKEND_PID=$!
(
  cd agent-invest-frontend
  exec env VITE_CACHE_DIR=node_modules/.vite-analysis-resume VITE_API_PROXY_TARGET=http://127.0.0.1:18888 node node_modules/vite/bin/vite.js --host 127.0.0.1 --port 3001 --strictPort
) > "$TASK_LOG/vite-live.log" 2>&1 &
TASK_FRONTEND_PID=$!
python3 - <<'PY'
import time, urllib.request
for url in ['http://127.0.0.1:18888/fixture/stats', 'http://127.0.0.1:3001/tests/browser/analysis-resume-live.html']:
    deadline = time.monotonic() + 30
    while True:
        try:
            with urllib.request.urlopen(url, timeout=1) as response:
                if response.status == 200: break
        except OSError:
            if time.monotonic() >= deadline: raise
            time.sleep(0.25)
PY
node agent-invest-frontend/tests/browser/analysis-resume-live-acceptance.mjs
