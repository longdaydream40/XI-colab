#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."
: "${DOTNET:=dotnet}"
: "${JSON_JAR:?Set JSON_JAR to the org.json JVM jar, used as the Android JSON stand-in only on desktop}"
: "${CONTROL_TEST_HOST:=127.0.0.1}"
work=$(mktemp -d)
fixture=''
cleanup() {
  if [[ -n "$fixture" ]]; then kill "$fixture" 2>/dev/null || true; wait "$fixture" 2>/dev/null || true; fi
  rm -rf -- "$work"
}
trap cleanup EXIT
port=$(python3 -c 'import socket; s=socket.socket(); s.bind(("",0)); print(s.getsockname()[1])')
export NO_PROXY="${NO_PROXY:+${NO_PROXY},}${CONTROL_TEST_HOST}"
export no_proxy="$NO_PROXY"
url="http://$CONTROL_TEST_HOST:$port"
PYTHONPATH=. .venv/bin/python tests/live_fixture.py "$work/state" "$CONTROL_TEST_HOST" "$port" >"$work/fixture.log" 2>&1 &
fixture=$!
ready=0
for _ in {1..40}; do
  if curl --silent --fail --max-time 1 -H 'Authorization: Bearer aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa' "$url/v1/ping" >/dev/null; then
    ready=1
    break
  fi
  sleep 0.25
done
if [[ "$ready" -ne 1 ]]; then
  echo "ERROR: Live fixture failed to become ready at $url/v1/ping" >&2
  cat "$work/fixture.log" >&2 || true
  exit 1
fi
"$DOTNET" build clients/windows/XIcolab.Smoke/XIcolab.Smoke.csproj --artifacts-path "$work/dotnet" --nologo >/dev/null
"$DOTNET" "$work/dotnet/bin/XIcolab.Smoke/debug/XIcolab.Smoke.dll" "$url"
javac -cp "$JSON_JAR" -d "$work/java" \
  clients/android/sdk/src/main/java/xi/xicolab/XIcolabClient.java clients/android/sdk/Smoke.java
java -cp "$work/java:$JSON_JAR" Smoke "$url"
.venv/bin/python - "$url" <<'PYCODE'
import sys

import requests

s = requests.Session()
s.headers['Authorization'] = 'Bearer ' + 'a' * 45
url = sys.argv[1]
r = s.post(url + '/v1/session/stop', timeout=3)
r.raise_for_status()
assert r.json()['phase'] == 'stopping'
PYCODE
