# Runbook: store migration and parity check

> **Owner:** Data owner · **Status:** exercised 2026-12-16 with the legacy demo data (S058), not yet with production data
> **Related:** P3-T2, P3-T14, spec §6.5, `DATA_MODEL.md` §7, [`catalog-migration.md`](catalog-migration.md), Q-66, Q-68 to Q-70

Two one-off jobs inside `store-service`, built like the two catalog jobs. The first copies stores, seller applications, store categories, collections and warehouses; the second sends the same reads to both systems and compares the answers. Both only read from the legacy side.

Read [`catalog-migration.md`](catalog-migration.md) §1 and §2 first: the preparation is the same. **Migrate the catalog first.** Collections and the seller directory show products, which store-service asks catalog-service for.

## 1. Migrate

Set the usual service settings (`DB_STORE_*`, `RABBITMQ_USER`, `RABBITMQ_PASSWORD`, `JWT_*`, `SERVICE_TOKEN_SECRET`), then:

| Variable | Meaning |
|---|---|
| `LEGACY_MONGO_URI`, `LEGACY_MONGO_DATABASE` | The source, read-only |
| `STORE_MEDIA_OUTPUT_DIR` | Where decoded logos and covers are written |
| `STORE_MEDIA_BASE_URL` | Address that serves that directory, without a final slash |
| `STORE_MIGRATION_REPORT` | Report file; default `target/store-migration-report.json` |

```bash
java -jar store-service.jar --spring.profiles.active=migration
```

**Done when** the exit code is 0 and the report says `"clean": true`. Run it again; `changed` must be 0 for every collection.

**When it fails,** the report names each rejected document and the reason. The valid ones are stored anyway. The likely case is a person with more than one store: the new system allows one store per person, and the second one is refused (Q-66). Do not delete a store to make the report clean. Ask the seller which one continues.

The job publishes no events, because these stores are not new.

## 2. Compare

1. Start catalog-service on the migrated catalog and set `CATALOG_SERVICE_URI` to its address. Both services need the same `SERVICE_TOKEN_SECRET`.
2. Serve the photo directories, and start the legacy API on the same data.
3. Set `LEGACY_API_BASE_URL`, and allow enough requests in the legacy rate limit (about 6 per store plus 1 per collection).

```bash
java -jar store-service.jar --spring.profiles.active=shadow
```

**Done when** the exit code is 0: fewer than 0.1% of the reads differ. The report (`STORE_SHADOW_REPORT`) lists every mismatch with its path and counts each accepted difference. `AcceptedDifference` in the code is the complete list.

## 3. Sellers who registered before store-service ran

A seller who registered through auth-service before store-service first started has an account and no store: the message was sent when nobody listened. Start store-service once, so that its queue exists, then have auth-service send those messages again. In the `auth` schema:

```sql
-- Check the rows first. They are kept for 7 days after sending.
SELECT id, occurred_at FROM outbox_events
WHERE event_type = 'user.registered.v1' AND payload ? 'sellerIntent' AND published_at IS NOT NULL;

UPDATE outbox_events SET published_at = NULL
WHERE event_type = 'user.registered.v1' AND payload ? 'sellerIntent' AND published_at IS NOT NULL;
```

This is safe to repeat: the message keeps its id, and a seller who has a store keeps it. Buyers are not affected. **Older than 7 days** the row is gone; such a seller needs the store creation of P7. Keep the time between switching on registration in auth-service and the first start of store-service below 7 days, or start store-service first.

## 4. Undo

Nothing on the legacy side changes. To start over, empty the store tables and the photo directory and run the migration again; the ids will be the same (Q-64). Do not do this after the first seller has registered through the new system: that store exists only here.
