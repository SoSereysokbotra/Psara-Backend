# Runbook: catalog migration and parity check

> **Owner:** Data owner · **Status:** exercised 2026-12-16 with the legacy demo data (S056), not yet with production data
> **Related:** P2-T4, P2-T14, spec §6.5 and §10.6, `DATA_MODEL.md` §7, ISS-018

Two one-off jobs inside `catalog-service`. The first copies the legacy products and the category tree; the second sends the same reads to both systems and compares the answers. Both only read from the legacy side. Run the second right after the first, because a product edited in between counts as a mismatch.

## 1. Before you start

- A catalog database that no user depends on yet. Product writes stay on the legacy application until P7.
- A read-only MongoDB user for the legacy database, or a restored dump of it.
- A directory with room for all photos, and the address that will serve it. The files are the input of the P7 media import.
- Secrets go in environment variables, never on the command line or in a file that Git tracks.

## 2. Where the legacy side is

The legacy repository is `khmer-craft-share` (on the owner's machine: `D:\khmer-craft-share`). Its API is `apps/api` and listens on port **3001**. Products are in the collection `products`, stores in `sellers`, accounts in `users`.

## 3. Migrate

Set the usual service settings (`DB_CATALOG_*`, `RABBITMQ_USER`, `RABBITMQ_PASSWORD`, `JWT_*`, `SERVICE_TOKEN_SECRET`), then:

| Variable | Meaning |
|---|---|
| `LEGACY_MONGO_URI`, `LEGACY_MONGO_DATABASE` | The source, read-only |
| `CATALOG_MEDIA_OUTPUT_DIR` | Where decoded photos are written |
| `CATALOG_MEDIA_BASE_URL` | Address that serves that directory, without a final slash |
| `CATALOG_MIGRATION_REPORT` | Report file; default `target/catalog-migration-report.json` |

```bash
java -jar catalog-service.jar --spring.profiles.active=migration
```

**Done when** the exit code is 0 and the report says `"clean": true`: nothing rejected, no photo skipped, all nine totals equal. Run it again; `changedProducts` must be 0.

**When it fails,** the report names each rejected product and the reason. The valid products are stored anyway. Correct the source, then run the job again. A product without a store or with a price of zero is rejected on purpose: decide per product, do not weaken the check.

## 4. Compare

Serve the photo directory at `CATALOG_MEDIA_BASE_URL`, start the legacy API on the same data, set `LEGACY_API_BASE_URL`, and allow enough requests in its rate limit (about 4 per product plus 250).

```bash
java -jar catalog-service.jar --spring.profiles.active=shadow
```

**Done when** the exit code is 0: fewer than 0.1% of the reads differ. The report (`CATALOG_SHADOW_REPORT`) lists every mismatch with its path, and counts each accepted difference with the rule behind it. `AcceptedDifference` in the code is the complete list.

Comparing against the live production API puts load on it. Prefer a legacy API started on the restored dump.

## 5. Undo

Nothing on the legacy side changes. To start over, empty the catalog tables and the photo directory and run the migration again; the ids will be the same (Q-64).
