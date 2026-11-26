#!/usr/bin/env bash
# Rate limit test (W11): a burst of parallel requests from one client must be limited with 429,
# and normal browsing afterwards must not be. Exits 0 only when both hold.
#
# Usage (from the repository root, with the stack running):
#   ./scripts/rate-limit-test.sh
#
# Options (environment variables): HOST, GATEWAY_PORT (default: read from docker compose, else 8080).

set -o nounset
set -o pipefail

HOST="${HOST:-localhost}"
BURST=60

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
URL="http://${HOST}:${GATEWAY_PORT}/api/vet/vets"

echo "Sending ${BURST} requests at once to ${URL}"
statuses="$(seq "${BURST}" | xargs -P "${BURST}" -I{} curl -s -o /dev/null -w '%{http_code}\n' --max-time 20 "${URL}")"
limited="$(grep -c '^429$' <<< "${statuses}")"
passed="$(grep -c '^200$' <<< "${statuses}")"
echo "Burst: ${passed} answered 200, ${limited} limited with 429"

echo "Waiting 3 seconds for the bucket to refill, then browsing normally (2 requests a second)"
sleep 3
normal_failures=0
for _ in 1 2 3 4 5 6 7 8 9 10; do
  code="$(curl -s -o /dev/null -w '%{http_code}' --max-time 20 "${URL}")"
  [[ "${code}" == "200" ]] || normal_failures=$((normal_failures + 1))
  sleep 0.5
done
echo "Normal browsing: $((10 - normal_failures))/10 answered 200"

if (( limited > 0 && normal_failures == 0 )); then
  echo "RESULT: PASS"
  exit 0
fi
echo "RESULT: FAIL"
exit 1
