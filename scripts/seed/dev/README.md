# Dev seed skeleton (P0-T16)

Purpose: deterministic local/dev data for Psara (spec 22.3). This is a **skeleton** only.
Full seed data is added by the phase that owns each table (no domain tables exist in P0).

## Rules
- **Dev-profile gated:** run only with `KC_SEED_PROFILE=dev` (scripts refuse otherwise). Never run in staging/prod.
- **Idempotent:** safe to re-run; uses `ON CONFLICT DO NOTHING` / existence guards. Re-running must not duplicate rows.
- **No secrets:** only local fixture credentials from spec 22.3.
- **No domain schema creation:** schemas/tables are owned by Flyway migrations in each service.

## Files
- `seed-dev.sql` - idempotent SQL skeleton (reference-service only in P0; domain sections are TODO blocks for owning phases).
- `run-seed-dev.ps1` / `run-seed-dev.sh` - gated runners that apply the SQL to local Postgres.

## Local use
```powershell
$env:KC_SEED_PROFILE='dev'
./scripts/seed/dev/run-seed-dev.ps1
```
```bash
KC_SEED_PROFILE=dev ./scripts/seed/dev/run-seed-dev.sh
```

## Spec 22.3 data (to be wired by owning phases)
- Accounts (BCrypt cost 12): admin@khmercraft.dev/Admin#12345 (ADMIN), seller@khmercraft.dev/Seller#12345 (SELLER), seller2@khmercraft.dev/Seller#12345 (SELLER), buyer@khmercraft.dev/Buyer#12345 (BUYER)
- Stores: Angkor Silk Studio (`angkor-silk-studio`, PREMIUM, FOREST, Siem Reap, VERIFIED), Kampot Pottery (`kampot-pottery`, STARTER, CLAY, Kampot, VERIFIED)
- Categories: Handmade Crafts -> Pottery/Weaving/Bamboo Products; Agro Products -> Rice Products/Palm Sugar/Local Food/Dried Fruits
- Products (USD): 6 seeded products including Kampot Palm Sugar 4.50 (< $5)
- Platform settings: commissionRate=3, payoutSchedule=WEEKLY, payoutWeekday=5, holdDays=7, minimumPayout=10
- Payout accounts: Angkor Silk VERIFIED ABA ****1234; Kampot Pottery PENDING_VERIFICATION
- Orders: none (tests create their own)
