# Legacy Decommission Runbook (P13-T12)

> **Status:** Written procedure (S092). Staging execution (archive + restore drill) and production cutover remain pending until staging infrastructure is provisioned and the G6 quiet-period gate is met.
> **Spec:** `spring-boot-microservices-migration.md` §22.1 (P13), §22.4, §23.7 · **Phase:** `docs/phases/PHASE-P13.md` (`P13-T12`, exit gate G6)

---

## 1. Prerequisites (do not start until every box is ticked)

- [ ] **Zero legacy traffic for 14 consecutive days:** gateway access logs / metrics show `0` requests routed to `LEGACY_ORIGIN` (excluding health probes and any explicitly approved exception documented in `docs/agent/ISSUES.md`).
- [ ] **All service route switches enabled (`true`) in production** (`GATEWAY_<SERVICE>_ROUTE_ENABLED=true` for all 16 services in `platform-services/gateway/src/main/resources/gateway-routes.yml`).
- [ ] **Parity report clean:** `docs/ops/legacy-url-parity.md` shows `0` unexplained differences (`0` missing business endpoints, `0` missing `/api/v1` twins).
- [ ] **All open migration/ETL gates closed:** identity cutover (`ADR-0023`), catalog migration (`ADR-0024`), store migration (`docs/ops/store-migration.md`), payout bank reconciliation (`Q-83`), POS ETL, support ETL, analytics backfill (`P12-T14`).
- [ ] **Deprecation window elapsed (if enabled):** `GATEWAY_SUNSET` timestamp (`Q-130`) has passed, or owner explicitly waives the remaining window.
- [ ] **Token bridge removal plan ready:** `docs/ops/token-bridge-removal-plan.md` reviewed; `/.well-known/jwks.json` cutover scheduled as part of this runbook.
- [ ] **Rollback contact and window confirmed:** owner + on-call operator available for the entire execution window.

---

## 2. Step 1 — Freeze legacy writes

1. Put the legacy Express app (`D:\khmer-craft-share` deployment) into read-only / maintenance mode (or stop accepting traffic at the upstream load balancer while keeping MongoDB readable for the final export).
2. Confirm no background jobs, webhooks (ABA PayWay, Telegram, Google OAuth), or cron tasks still target the legacy hostname.
3. Record the freeze timestamp (UTC) and snapshot the last 24 h of legacy access logs to cold storage.

---

## 3. Step 2 — Final delta sync & reconciliation

1. Run each service's idempotent ETL / delta script against the frozen MongoDB snapshot (dry-run first, then apply):
   - Identity / users (`auth-service`)
   - Catalog (`catalog-service`)
   - Stores (`store-service`)
   - Orders (`order-service`)
   - Payouts (`payout-service`)
   - POS (`pos-service`)
   - Support (`support-service`)
   - Analytics backfill (`analytics-service`)
2. Compare row counts and checksums/totals between the frozen MongoDB collections and PostgreSQL schemas.
3. **Stop immediately** if any mismatch exceeds `0` unexplained rows or `$0.00` unexplained balance variance. Fix and re-run before continuing.

---

## 4. Step 3 — MongoDB archive and restore verification

1. Export a full logical dump of the frozen legacy MongoDB database:
   ```bash
   mongodump --uri="$LEGACY_MONGO_URI" --archive="legacy-final-$(date -u +%Y%m%dT%H%M%SZ).archive.gz" --gzip
   ```
2. Generate and store its SHA-256 checksum alongside the archive in object storage with retention / immutability policy matching legal/financial record requirements.
3. **Mandatory restore verification (staging or isolated container):**
   - Restore the archive into a fresh, isolated MongoDB instance (`mongorestore --gzip --archive=...`).
   - Verify collection counts match the pre-archive counts recorded in Step 2.
   - Verify a sample of users, stores, products, orders, and payouts can be queried cleanly.
   - Record the archive URI, SHA-256, archive size, restore duration, and verifying operator in `SESSION_LOG.md` / G6 evidence.
4. Destroy the temporary restore container after verification. Do **not** delete the production MongoDB volume until the agreed retention cooling-off period has passed (recommended: 30 days after final cutover).

---

## 5. Step 4 — Secret & key rotation

1. **JWT signing keys:** rotate RS256 keypair in `auth-service` following the overlap procedure (publish new `kid` alongside old `kid` in `/.well-known/jwks.json`, switch signing to the new `kid`, wait > max access-token TTL + clock skew, then retire the old `kid`).
2. **Shared gateway / internal secrets:** rotate `INTERNAL_SERVICE_SECRET` (or mTLS/workload tokens if enabled), `TRUSTED_PROXY_SECRET`, Redis credentials, RabbitMQ credentials, and database passwords that were ever shared with or accessible from the legacy environment.
3. **Third-party credentials:** revoke legacy-only ABA PayWay callback secrets, OAuth client secrets/redirect URIs pointing to legacy hosts, SMTP credentials, and object-storage keys.
4. Confirm the new Spring Boot services pass health checks (`/actuator/health/readiness`) and a synthetic login + read + checkout smoke check after rotation.

---

## 6. Step 5 — Execute token bridge removal & retire legacy upstream

1. Follow `docs/ops/token-bridge-removal-plan.md` to switch `/.well-known/jwks.json` off legacy and remove `LEGACY_ORIGIN` dependencies.
2. Remove the legacy Express process / container / deployment manifest from staging and production orchestration.
3. Remove legacy DNS records or point them to the gateway with an explicit `410 Gone` / redirect policy as approved by the owner.

---

## 7. Step 6 — Dead-code cleanup (separate follow-up PR)

Only after production runs cleanly without `LEGACY_ORIGIN`:
- Remove legacy proxy fallback routes and `LEGACY_ORIGIN` configuration from `platform-services/gateway` (keeping `/internal/**` blocked with `404`).
- Remove legacy dual-path deprecation filters once `Q-130` sunset passes (and update `API_CONTRACT_STRATEGY.md` + `GatewayRouteTableTest`).
- Remove one-off MongoDB ETL scripts or archive them under a non-runtime folder if retained for audit history.
- Run the full Maven verification (`./mvnw -B clean verify`) and `bash scripts/ci/verify-contracts.sh main HEAD`.

---

## 8. Rollback

Before Step 5 completes:
- Re-enable traffic to `LEGACY_ORIGIN` at the load balancer / flip the affected `GATEWAY_<SERVICE>_ROUTE_ENABLED=false` switches.
- Verify legacy app connects to the still-intact MongoDB volume and serves health checks.

After Step 5 completes:
- Rollback requires restoring from the verified MongoDB archive (Step 3) and re-issuing legacy credentials. Because PostgreSQL is now the system of record, **forward-fix** is preferred over reverting to legacy; any post-cutover writes in PostgreSQL would need explicit replay.

---

## 9. Staging rehearsal checklist (to tick when executed)

- [ ] Freeze dry-run completed against staging legacy instance
- [ ] Final delta sync reported 0 unexplained diffs
- [ ] `mongodump` archive created and SHA-256 recorded
- [ ] Isolated `mongorestore` verified collection counts + sample queries
- [ ] Secret/key rotation dry-run completed; smoke check green
- [ ] Legacy container stopped; gateway serves 100% of traffic with 0 `LEGACY_ORIGIN` calls
- [ ] Timings recorded in `docs/phases/PHASE-P13.md` §9 and `docs/agent/SESSION_LOG.md`
