#!/usr/bin/env bash
# Phase 3 smoke test (W14 / Gate 3): the Phase 1 and 2 checks, the end-to-end test, a visits
# outage with its fallback, and the rate limit. Exits 0 only when all pass.
# It stops visits-service for a while and starts it again, so run it on a test stack only.
#
# Usage (from the repository root, after building the images and `docker compose up -d`):
#   ./scripts/phase3-smoke-test.sh
#
# Options (environment variables): HOST, WAIT, NO_COLOR, GATEWAY_PORT as in the other scripts;
# PYTHON = the Python 3 to use (default: python3, else python).

set -o nounset
set -o pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
HOST="${HOST:-localhost}"
TIMEOUT=20

if [[ -t 1 && -z "${NO_COLOR:-}" ]]; then
  GREEN=$'\033[0;32m'; RED=$'\033[0;31m'; BOLD=$'\033[1m'; RESET=$'\033[0m'
else
  GREEN=""; RED=""; BOLD=""; RESET=""
fi

detect_gateway_port() {
  local mapping
  mapping="$(docker compose port api-gateway 8080 2> /dev/null | tr -d '\r')"
  if [[ -n "${mapping}" ]]; then
    echo "${mapping##*:}"
  else
    echo 8080
  fi
}
GATEWAY_PORT="${GATEWAY_PORT:-$(detect_gateway_port)}"
export GATEWAY_PORT
GATEWAY="http://${HOST}:${GATEWAY_PORT}"

if [[ -z "${PYTHON:-}" ]]; then
  if python3 -c 'import sys' > /dev/null 2>&1; then PYTHON=python3; else PYTHON=python; fi
fi

PASSED=0
FAILED=0

report() {
  local result="$1" name="$2" detail="$3"
  if [[ "${result}" == "0" ]]; then
    PASSED=$((PASSED + 1))
    printf '%s[PASS]%s %-44s %s\n' "${GREEN}" "${RESET}" "${name}" "${detail}"
  else
    FAILED=$((FAILED + 1))
    printf '%s[FAIL]%s %-44s %s\n' "${RED}" "${RESET}" "${name}" "${detail}"
  fi
}

# same <actual> <expected>: a command, so its status can be reported
same() {
  [[ "$1" == "$2" ]]
}

# status_and_degraded <curl args>: prints "<status> <degraded header value or ->"
status_and_degraded() {
  local headers
  headers="$(curl -s -o /dev/null -D - --max-time "${TIMEOUT}" "$@" 2> /dev/null | tr -d '\r')"
  local code degraded
  code="$(head -n 1 <<< "${headers}" | cut -d' ' -f2)"
  degraded="$(grep -i '^x-petclinic-degraded:' <<< "${headers}" | cut -d' ' -f2)"
  echo "${code:-000} ${degraded:--}"
}

"${SCRIPT_DIR}/phase2-smoke-test.sh"
PHASE2_STATUS=$?

printf '\n%sPhase 3: live alerts, resilience, rate limit%s\n' "${BOLD}" "${RESET}"

pong="$(docker exec redis redis-cli ping 2> /dev/null | tr -d '\r')"
same "${pong}" "PONG"
report "$?" "redis answers" "${pong:-no answer}"

curl -s --max-time "${TIMEOUT}" "${GATEWAY}/scripts/notifications/notification-bell.template.html" \
  | grep -q 'notification-bell'
report "$?" "bell served by the UI" "${GATEWAY}/scripts/notifications/"

"${PYTHON}" "${SCRIPT_DIR}/e2e-test.py"
report "$?" "end-to-end: booking, audit, live alert" "scripts/e2e-test.py"

echo "Stopping visits-service to check the fallback"
docker compose stop visits-service > /dev/null 2>&1
result="000 -"
for _ in $(seq 1 30); do
  result="$(status_and_degraded "${GATEWAY}/api/visit/pets/visits?petId=1")"
  [[ "${result}" == "503 true" ]] && break
  sleep 3
done
same "${result}" "503 true"
report "$?" "visits down: reads get the visits fallback" "${result}, expected 503 true"

result="$(status_and_degraded -X POST -H 'Content-Type: application/json' \
  -d '{"date":"2026-12-01","description":"during outage"}' "${GATEWAY}/api/visit/owners/1/pets/1/visits")"
same "${result}" "503 true"
report "$?" "visits down: bookings get the visits fallback" "${result}, expected 503 true"

code="$(curl -s -o /dev/null -w '%{http_code}' --max-time "${TIMEOUT}" "${GATEWAY}/api/vet/vets")"
same "${code}" "200"
report "$?" "visits down: the rest keeps working" "vets HTTP ${code}"

echo "Starting visits-service again; waiting for it and the breaker (up to 4 minutes)"
docker compose start visits-service > /dev/null 2>&1
result="000 -"
for _ in $(seq 1 80); do
  result="$(status_and_degraded "${GATEWAY}/api/visit/pets/visits?petId=1")"
  [[ "${result}" == "200 -" ]] && break
  sleep 3
done
same "${result}" "200 -"
report "$?" "visits back: normal answers again" "${result}, expected 200 -"

"${SCRIPT_DIR}/rate-limit-test.sh" > /dev/null 2>&1
report "$?" "rate limit: burst limited, browsing not" "scripts/rate-limit-test.sh"

echo
if (( PHASE2_STATUS == 0 && FAILED == 0 )); then
  echo "${GREEN}${BOLD}RESULT: Phases 1 and 2 pass, Phase 3 ${PASSED}/${PASSED} PASS${RESET}"
  exit 0
fi
echo "${RED}${BOLD}RESULT: Phase 2 script exit ${PHASE2_STATUS}; Phase 3 ${PASSED}/$((PASSED + FAILED)) passed, ${FAILED} FAILED${RESET}"
exit 1
