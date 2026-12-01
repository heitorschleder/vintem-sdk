#!/usr/bin/env bash
# Starts vintem from a local checkout, runs both SDKs' end-to-end suites against it, then stops it.
# Usage: scripts/e2e.sh <path to a vintem checkout>
set -euo pipefail

vintem=${1:?usage: scripts/e2e.sh <path to a vintem checkout>}
root=$(cd "$(dirname "$0")/.." && pwd)
project=vintem-sdk-e2e

# -v drops the database: the scenario pays with a card that vintem's antifraud blocks after three
# declines in an hour, so every run needs a fresh one.
trap 'docker compose -p "$project" -f "$vintem/compose.yaml" down -v' EXIT
docker compose -p "$project" -f "$vintem/compose.yaml" up -d --build --wait

export VINTEM_E2E_BASE_URL="http://localhost:${PAYMENTS_PORT:-8411}"

# The spec against the document this vintem serves (CI checks the vendored copy only).
(cd "$root" && npm run check:upstream -- "$VINTEM_E2E_BASE_URL/v3/api-docs")

(cd "$root/typescript" && npm run test:e2e)
(cd "$root/java" && ./gradlew e2eTest)
