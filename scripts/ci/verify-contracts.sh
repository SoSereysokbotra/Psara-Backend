#!/usr/bin/env bash
set -euo pipefail

base_sha="${1:?base commit is required}"
head_sha="${2:?head commit is required}"
openapi_specs=()
asyncapi_specs=()
while IFS= read -r -d '' spec; do openapi_specs+=("$spec"); done < <(find contracts/openapi -type f \( -name '*.yaml' -o -name '*.yml' -o -name '*.json' \) -print0 2>/dev/null || true)
while IFS= read -r -d '' spec; do asyncapi_specs+=("$spec"); done < <(find contracts/asyncapi -type f \( -name '*.yaml' -o -name '*.yml' -o -name '*.json' \) -print0 2>/dev/null || true)

if ((${#openapi_specs[@]} == 0 && ${#asyncapi_specs[@]} == 0)); then
  echo "No OpenAPI or AsyncAPI contracts are defined yet; P0 has no API contract to validate."
  exit 0
fi

for spec in "${openapi_specs[@]}"; do
  npx --yes @redocly/cli@2.87.0 lint "$spec"
  if git cat-file -e "$base_sha:$spec" 2>/dev/null; then
    npx --yes @redocly/cli@2.87.0 diff "$base_sha:$spec" "$head_sha:$spec" \
      --extends=diff-recommended --fail-on=major
  fi
done

for spec in "${asyncapi_specs[@]}"; do
  npx --yes @asyncapi/cli@6.2.2 validate "$spec"
done

# Validate committed golden response fixtures and gateway route-table coverage (P13-T7).
# TODO(decision): Pact consumer/provider verification (Pact broker vs OpenAPI + shared fixtures and the exact pairs
# across Q-01 vs TEST_STRATEGY.md §5) remains undecided. See Q-01 and Q-134 in docs/decisions/open-questions.md.
node -e '
const fs = require("node:fs");
const path = require("node:path");

function walk(dir) {
  let out = [];
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) out = out.concat(walk(full));
    else if (entry.name.endsWith(".json")) out.push(full);
  }
  return out.sort();
}

const fixtures = walk("contracts/fixtures");
if (fixtures.length === 0) {
  console.error("Expected at least one golden fixture under contracts/fixtures");
  process.exit(1);
}
for (const file of fixtures) {
  const buf = fs.readFileSync(file);
  if (buf.length >= 3 && buf[0] === 0xef && buf[1] === 0xbb && buf[2] === 0xbf) {
    console.error("UTF-8 BOM is forbidden in fixture:", file);
    process.exit(1);
  }
  JSON.parse(buf.toString("utf8"));
}
console.log("Validated " + fixtures.length + " golden fixture JSON files.");

const routeYml = fs.readFileSync("platform-services/gateway/src/main/resources/gateway-routes.yml", "utf8");
for (const line of routeYml.split(/\r?\n/)) {
  const m = line.match(/^([a-z0-9-]+):\s*$/);
  if (m) {
    const specPath = path.join("contracts/openapi", m[1] + ".yaml");
    if (!fs.existsSync(specPath)) {
      console.error("Missing OpenAPI contract for routed service:", specPath);
      process.exit(1);
    }
  }
}
'
