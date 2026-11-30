# Phase 3 progress: UI, resilience and final demo

Goal: staff see alerts as they happen, and the system degrades gracefully under load or failure.
All five work items (23 points) are written and tested on the running stack. **Nothing is merged
yet**: each item is one branch stacked on the previous one, waiting for review.

## Status

| Order | Item | Story | Points | Plan lead | Branch |
|---|---|---|---|---|---|
| 1 | W10 | US5: notification bell and toasts | 5 | Jawad | `feature/w10-notification-bell` |
| 2 | W11 | US6: rate limiting with Redis | 5 | Sneha | `feature/w11-rate-limiting` |
| 3 | W12 | US7: visits circuit breaker and fallback | 5 | Jawad | `feature/w12-visits-fallback` |
| 4 | W13 | US8: degraded banner | 3 | Jawad | `feature/w13-degraded-banner` |
| 5 | W14 | US9 final: end-to-end test and guide | 5 | Sneha | `feature/w14-end-to-end` |

The W10 branch also makes the gateway's host port configurable (`GATEWAY_PORT` in `.env`), because
another program held port 8080 on one laptop.

## Gate 3 check

Gate 3: the final demo shows a booking, the live alert, the audit history, the rate limit and an
outage with the banner; complete architecture and deployment diagrams in the report.

| Shown in the demo | State on 2026-11-29 |
|---|---|
| Booking and live alert | Seen: a toast and the bell count in the browser within seconds |
| Audit history | Seen: `GET /api/alert/audit` |
| Rate limit | Seen: 429s for a burst, none for normal browsing |
| Outage with the banner | Seen: banner with visits-service stopped, form back by itself after restart |
| Architecture and deployment diagrams | In the project overview and the Sprint 2 report |
| Pull requests reviewed and merged | Not yet |
| Demo given | Not yet |

## What each item changed

**W10.** The AngularJS UI subscribes to `/topic/notifications` over `/ws` with a small STOMP client
written for it (no library), reconnecting after 5 seconds. A bell in the menu bar counts unseen
alerts and resets when opened, and lists the latest 20. Each alert shows a toast with the pet's
name, the visit type, the date and the time. Emergency bookings are red and stay 15 seconds; a
cancellation is grey and never shown as an emergency, as agreed in the Phase 2 review.

**W11.** `RequestRateLimiter` on every gateway route, one token bucket per client IP in Redis:
10 requests a second, bursts up to 20, then 429. If Redis is down, requests are let through, so
Redis is left out of the gateway's health. Redis added to compose.

**W12.** The visits route has its own circuit breaker (`visitsCircuitBreaker`): it opens when at least
half of the last 10 calls failed (500, 502, 503, 504 or no answer), stays open 30 seconds, then tests
recovery with 3 calls. Its fallback, `/fallback/visits`, answers every method with 503, a visit
message and `X-Petclinic-Degraded: true`. Customers, vets and alerts keep the default breaker; the
chat fallback stays for genai only.

**W13.** The visit page reads the degraded header. While it is set, a banner replaces the booking
form; the page asks again every 10 seconds and shows the form as soon as visits answer.

**W14.** `scripts/e2e-test.py` (Python standard library only) subscribes over WebSocket, books and
cancels a visit through the gateway, and checks one live alert and one audit record for each.
`scripts/phase3-smoke-test.sh` runs Phases 1 and 2, the end-to-end test, a real visits outage and the
rate limit. CI now runs it on a freshly built stack for every pull request. `SETUP.md` covers all
three phases.

## Test results

On Jawad's laptop (Windows 11, JDK 17, Docker Desktop), 2026-11-25 to 2026-11-29.

| Test | Result |
|---|---|
| api-gateway tests, including Redis rate limit and circuit breaker tests | 10/10 |
| `scripts/phase3-smoke-test.sh` | Phase 1 18/18, Phase 2 9/9, Phase 3 8/8 |
| `scripts/e2e-test.py` (inside the smoke test) | 7/7 |
| `scripts/regression-backend.sh` | 15/15 |
| Bell and toasts in a browser: emergency booking, cancellation, count reset | Worked |
| Banner in a browser: shown with visits-service stopped, gone after restart | Worked |
| CI on GitHub | Not yet run: runs when the pull requests are opened |

## How each piece was tested

| Item | Automated | On the stack |
|---|---|---|
| W10 | none: the AngularJS client has no test setup | Browser check |
| W11 | `RateLimitIntegrationTest`: real Redis, first 20 of 40 pass, the rest get 429 | `rate-limit-test.sh` |
| W12 | `VisitsCircuitBreakerTest`: opens, serves the fallback for reads and bookings without calling the service, closes after recovery | Outage in the smoke test |
| W13 | none | Browser check, and the outage in the smoke test |
| W14 | `e2e-test.py`, `phase3-smoke-test.sh` | Run in full |

## Problems on the way

- **Memory.** The laptop has 15.7 GB, and three other projects (a k3d Kubernetes cluster, `docai`,
  `contractor-platform`) start with Docker. With the PetClinic stack on top, free memory fell to
  0.2 GB and Docker killed Kafka mid-test. They were stopped for the test run; none were deleted.
- **Port 8080 taken** by the k3d cluster; the gateway's host port is now configurable.
- **A test that waited forever.** The first rate limit test had no backend, so every request
  waited out the 10-second circuit breaker; it now uses a stand-in vets-service.

## Review of pull request #5

Sneha's review on 2026-11-30: 12 comments, changes requested.

| # | Comment | Resolution |
|---|---|---|
| 1 | Owner page hides an outage | Fixed: the gateway marks the owner page with the degraded header when visits are missing, and the page shows a warning |
| 2 | Bell lookups can use up the rate limit | Fixed: pet names come from the owner page endpoint, one cached call per owner, outside the limit |
| 3 | Every client behind one address shares a bucket | Documented; `X-Forwarded-For` deliberately not used, since any client could set it |
| 4 | Alerts lost on reload or reconnect | Fixed: on every (re)connection the bell reads the latest 20 records from the audit trail and adds what it missed |
| 5 | A 500 is shown as an outage | Changed: only 502, 503, 504 and no answer open the breaker; a 500 is passed through |
| 6 | 10 seconds before the fallback | Changed: the visits breaker answers after 3 seconds |
| 7 | Owner page not rate limited | Documented in SETUP.md |
| 8 | No UI test with a stubbed WebSocket | UI checklist steps 14 to 21 added, with the recorded run; no automated UI test framework was added |
| 9 | Smoke test stops visits-service | Warning at the top of SETUP.md |
| 10 | End-to-end test always uses owner 6, pet 7 | Documented, with `OWNER_ID` and `PET_ID` |
| 11 | No STOMP heartbeats | Fixed: heartbeats every 10 seconds both ways; silence for 30 seconds closes and reopens the connection |
| 12 | 8080 still mentioned | SETUP.md says to use `GATEWAY_PORT` where it was moved |

## Known limits

- One client IP = one bucket: every browser on one laptop shares 20 requests of burst.
- `/api/gateway/owners/{id}` (the owner page) is built by the gateway itself, not routed, so the
  rate limit does not apply to it.
- No automated UI tests; W10 and W13 were checked by hand in a browser.
- Limits carried from Phase 2: the owner id is not checked, the dead-letter topic is not replayed,
  visit ids repeat after a restart.
